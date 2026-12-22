package homebus.state

import homebus.core.*
import homebus.data.*
import homebus.platform.Buzz
import homebus.platform.Fix
import homebus.platform.Platform
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Единственное место, где меняется состояние программы.
 * Экраны только показывают [state] и сообщают о нажатиях.
 */
class AppModel(
    private val platform: Platform,
    private val scope: CoroutineScope,
    private val clock: () -> Moment = { Days.now() },
    private val notices: TripNotices = TripNotices(),
    background: CoroutineDispatcher = Dispatchers.Default,
) {
    private val files = Files(platform.files)
    private val store = SavedStore(files)
    private val data = TransitData(files, Download(platform.http))
    private val addresses = AddressSearch(platform.http)
    private val feed = LiveFeed(Download(platform.http), platform::unbrotli)
    /** Откуда берутся живые данные; в проверках подменяется. */
    internal var vehicles: suspend (Set<Int>) -> List<Vehicle> = feed::vehicles
    private var visible = true
    private var liveJob: Job? = null
    /** Поиск маршрутов хранит рабочие таблицы, поэтому считает строго по одному. */
    private val work = background.limitedParallelism(1)

    private val _state = MutableStateFlow(AppState())
    val state = _state.asStateFlow()

    private var planner: Pair<Timetable, Planner>? = null
    private var searchJob: Job? = null
    private var routeJob: Job? = null
    private var quickJob: Job? = null
    private var locationJob: Job? = null
    private var engine: TripEngine? = null
    private var quickAt: LatLon? = null
    private var quickTime = -1

    fun start() {
        val saved = store.load(); val m = clock()
        _state.update {
            it.copy(screen = if (saved.welcomed) Screen.Home else Screen.Welcome, saved = saved, date = m.date, now = m.seconds,
                here = null, locationAllowed = platform.hasLocation)
        }
        if (platform.hasLocation) followLocation()
        scope.launch { while (isActive) { tick(); delay(TICK) } }
        scope.launch { loadData() }
        liveJob = scope.launch { while (isActive) { refreshLive(); delay(LIVE_EVERY) } }
    }

    /** Окно открыли или свернули: живые данные качаем, только когда их кто-то видит или идёт поездка. */
    fun setVisible(on: Boolean) { visible = on; if (on) scope.launch { refreshLive() } }

    // ---------- Время и место

    private fun tick() {
        val m = clock()
        _state.update { it.copy(date = m.date, now = m.seconds) }
        advanceTrip(null)
        dropLateOptions()
        val s = _state.value
        if (s.screen == Screen.Home && (quickTime < 0 || m.seconds - quickTime !in 0..60)) refreshQuick()
    }

    /** Для проверок: прожить один такт часов. */
    internal fun testTick() = tick()

    fun allowLocation() = platform.askLocation { ok ->
        _state.update { it.copy(locationAllowed = ok) }
        if (ok) followLocation()
    }

    private fun followLocation() {
        if (locationJob?.isActive == true) return
        locationJob = scope.launch { platform.locations().collect(::onFix) }
    }

    private fun onFix(fix: Fix) {
        if (fix.accuracy > 150 && _state.value.here != null) return
        val first = _state.value.here == null
        _state.update { it.copy(here = fix.pos, course = fix.course ?: it.course, recenter = if (first) it.recenter + 1 else it.recenter) }
        advanceTrip(fix.pos)
        if (_state.value.screen == Screen.Home && (quickAt?.metersTo(fix.pos) ?: 1e9) > 150) {
            save { it.copy(lastSeen = fix.pos) }
            refreshQuick()
        }
    }

    private val place get() = _state.value.run { here ?: saved.lastSeen }

    // ---------- Данные

    private suspend fun loadData() {
        _state.update { it.copy(data = Loading.Busy) }
        val region = Region.of(place ?: DEFAULT, null)
        val ok = withContext(work) { quietly { data.timetable(region, clock().date) } } != null
        _state.update { it.copy(data = if (ok) Loading.Done else Loading.Failed) }
        if (ok) { quickTime = -1; refreshQuick(); withContext(Dispatchers.Default) { data.prefetch(region, clock().date) } }
    }

    fun retryData() { scope.launch { loadData() } }

    /**
     * Варианты на выбранное время. После полуночи ещё едут вчерашние рейсы,
     * а если сегодня уже ничего нет — ищем первый рейс следующего дня.
     */
    private suspend fun plan(from: LatLon, to: LatLon, time: When): List<Journey> = withContext(work) {
        val m = clock(); val region = Region.of(from, to)
        suspend fun on(date: Int, w: When, now: Int): List<Journey> = plannerFor(region, date).plan(from, to, w, now)
        if (time == When.Now && m.seconds < NIGHT_ENDS) {
            val late = quietly { on(Days.plus(m.date, -1), When.Now, m.seconds + DAY) }.orEmpty()
            if (late.any { !it.walkOnly && it.leave < m.seconds + DAY + 3600 }) return@withContext late
        }
        // Время больше суток — это завтра
        val chosen = when (time) { When.Now -> null; is When.LeaveAt -> time.seconds; is When.ArriveBy -> time.seconds }
        if (chosen != null && chosen >= DAY) return@withContext on(Days.plus(m.date, 1),
            if (time is When.ArriveBy) When.ArriveBy(chosen - DAY) else When.LeaveAt(chosen - DAY), 0)
        val today = on(m.date, time, m.seconds)
        if (time is When.ArriveBy || today.any { !it.walkOnly } || from.metersTo(to) < 1200) return@withContext today
        for (i in 1..2) {
            val next = quietly { on(Days.plus(m.date, i), When.LeaveAt(NIGHT_ENDS), 0) }.orEmpty().filter { !it.walkOnly }
            if (next.isNotEmpty()) return@withContext next + today
        }
        today
    }

    private suspend fun plannerFor(region: Region, date: Int): Planner {
        val tt = data.timetable(region, date)
        return planner?.takeIf { it.first === tt }?.second ?: Planner(tt).also { planner = tt to it }
    }

    // ---------- Главный экран

    private fun refreshQuick() {
        val s = _state.value
        val from = place
        fun initial(p: Place?, old: Quick): Quick = when {
            p == null -> Quick.NoAddress
            from == null -> Quick.Unknown
            from.metersTo(p.pos) < 150 -> Quick.Here
            old is Quick.Leave -> old
            else -> Quick.Counting
        }
        _state.update { it.copy(home = initial(s.saved.home, it.home), work = initial(s.saved.work, it.work)) }
        if (from == null || s.data != Loading.Done) return
        quickAt = from; quickTime = s.now
        quickJob?.cancel()
        quickJob = scope.launch {
            suspend fun leave(p: Place?): Quick? {
                if (p == null || from.metersTo(p.pos) < 150) return null
                val list = quietly { plan(from, p.pos, When.Now) } ?: return Quick.Unknown
                val best = list.getOrNull(Planner.best(list)) ?: return Quick.Unknown
                return Quick.Leave(best.leave, best.date)
            }
            leave(s.saved.home)?.let { q -> _state.update { it.copy(home = q) } }
            leave(s.saved.work)?.let { q -> _state.update { it.copy(work = q) } }
        }
    }

    fun goHome() = goOrSet(_state.value.saved.home, Purpose.SetHome)
    fun goWork() = goOrSet(_state.value.saved.work, Purpose.SetWork)
    private fun goOrSet(p: Place?, purpose: Purpose) { if (p == null) openSearch(purpose) else openRoute(p) }
    fun recenter() = _state.update { it.copy(recenter = it.recenter + 1) }

    // ---------- Поиск

    fun openSearch(purpose: Purpose = Purpose.Go) {
        _state.update { it.copy(screen = Screen.Search, search = SearchState(purpose = purpose, origin = it.search.origin.takeIf { purpose == Purpose.Go }, time = When.Now)) }
    }

    fun type(text: String, byHand: Boolean = false) {
        _state.update { it.copy(search = it.search.copy(query = text, online = Loading.Idle, edited = it.search.edited + if (byHand) 0 else 1)) }
        searchJob?.cancel()
        if (text.isBlank()) { _state.update { it.copy(search = it.search.copy(results = emptyList())) }; return }
        searchJob = scope.launch {
            val near = place
            val local = withContext(work) {
                addresses.offline(text, quietly { data.timetable(Region.of(near ?: DEFAULT, null), clock().date) }, near)
            }
            show(text, local)
            // Русский ввод сервер подсказок не понимает — точный адрес ищем по кнопке
            if (text.trim().length < 3 || text.any { it in 'а'..'я' || it in 'А'..'Я' }) return@launch
            delay(350)
            quietly { addresses.suggest(text) }?.let { found ->
                // Город с русским названием важнее такого же из интернета
                val towns = local.filter { it.kind == PlaceKind.Town }
                val others = found.filterNot { f -> towns.any { t -> t.detail == f.name && t.pos.metersTo(f.pos) < 5000 } }
                show(text, merge(towns + others, local))
            }
        }
    }

    fun findAddress() {
        val text = _state.value.search.query.trim()
        if (text.length < 2) return
        searchJob?.cancel()
        _state.update { it.copy(search = it.search.copy(online = Loading.Busy)) }
        searchJob = scope.launch {
            val found = quietly { addresses.address(text) }
            _state.update { st ->
                if (st.search.query.trim() != text) st
                else st.copy(search = st.search.copy(online = if (found == null) Loading.Failed else Loading.Done,
                    results = merge(found.orEmpty(), st.search.results)))
            }
        }
    }

    private fun merge(first: List<Place>, second: List<Place>) =
        (first + second).fold(emptyList<Place>()) { acc, p -> if (acc.any { it.near(p) }) acc else acc + p }.take(15)

    private fun show(text: String, list: List<Place>) =
        _state.update { if (it.search.query == text) it.copy(search = it.search.copy(results = list)) else it }

    fun listen() = platform.listen { text -> if (text.isNotBlank()) { type(text); if (text.any { it in 'а'..'я' }) findAddress() } }
    val canListen get() = platform.canListen

    fun choose(p: Place) {
        platform.buzz(Buzz.Tap)
        when (_state.value.search.purpose) {
            Purpose.Go -> openRoute(p)
            Purpose.SetHome -> { save { it.copy(home = p) }; afterAddress() }
            Purpose.SetWork -> { save { it.copy(work = p) }; afterAddress() }
            Purpose.SetOrigin -> _state.update {
                it.copy(screen = Screen.Search, search = it.search.copy(purpose = Purpose.Go, origin = p, query = "", edited = it.search.edited + 1, results = emptyList()))
            }
        }
    }

    private fun afterAddress() {
        quickTime = -1
        _state.update { it.copy(screen = if (it.saved.welcomed) Screen.Home else Screen.Welcome, home = Quick.Counting, work = Quick.Counting) }
        refreshQuick()
    }

    fun toggleFavorite(p: Place) { platform.buzz(Buzz.Tap); save { it.toggleFavorite(p) } }
    fun chooseOrigin() = _state.update { it.copy(search = it.search.copy(purpose = Purpose.SetOrigin, query = "", edited = it.search.edited + 1, results = emptyList())) }
    fun originHere() = _state.update { it.copy(search = it.search.copy(purpose = Purpose.Go, origin = null, query = "", edited = it.search.edited + 1, results = emptyList())) }
    fun editTime(open: Boolean) = _state.update { it.copy(search = it.search.copy(editingTime = open)) }
    fun setTime(w: When) = _state.update { it.copy(search = it.search.copy(time = w, editingTime = false)) }

    // ---------- Точка на карте

    fun pickOnMap() = _state.update { it.copy(screen = Screen.PickOnMap, pick = null) }
    fun mapMoved(center: LatLon) { if (_state.value.screen == Screen.PickOnMap) _state.update { it.copy(pick = center) } }
    fun confirmPick(name: String) {
        val p = _state.value.pick ?: return
        scope.launch {
            // Подпись — ближайшая остановка: её легко узнать
            val near = withContext(work) { quietly { data.timetable(Region.of(p, null), clock().date).let { tt -> tt.stopsNear(p, 500.0).firstOrNull()?.let { tt.stopName[it.first] } } } }
            choose(Place(name, near.orEmpty(), p, PlaceKind.MapPoint))
        }
    }

    /** «Я сейчас дома» в знакомстве. */
    fun useHere(purpose: Purpose, name: String) {
        val p = _state.value.here ?: return
        _state.update { it.copy(search = it.search.copy(purpose = purpose), pick = p) }
        confirmPick(name)
    }

    fun finishWelcome() { save { it.copy(welcomed = true) }; _state.update { it.copy(screen = Screen.Home) }; quickTime = -1; refreshQuick() }

    // ---------- Живые автобусы

    private var liveBusy = false

    internal suspend fun refreshLive() {
        val s = _state.value
        val journeys = when {
            s.trip != null && engine != null -> listOf(s.trip.journey)
            s.screen == Screen.Route && visible -> s.route?.options.orEmpty()
            else -> emptyList()
        }
        if (journeys.isEmpty()) { if (s.live.isNotEmpty()) { _state.update { it.copy(live = emptyMap()) } }; feed.forget(); return }
        // Живые данные есть только о рейсах, которые идут сейчас или скоро выйдут
        val rides = journeys.flatMap { j -> j.rides.map { j to it } }.filter { (j, r) -> until(j, r.run.start, s) < 1200 && until(j, r.end, s) > -5400 }
        if (rides.isEmpty() || liveBusy) return
        liveBusy = true
        try {
            val found = withContext(work) { quietly { vehicles(rides.map { it.second.run.line }.toSet()) } }
            _state.update { st ->
                val live = HashMap<RunId, LiveRide>()
                for ((j, r) in rides) {
                    val now = st.now + (Days.toEpoch(st.date) - Days.toEpoch(j.date)) * DAY
                    // Нет сети — держим прежнюю точку, пока она не устарела
                    st.live[r.run]?.takeIf { now - it.at < LIVE_TRUST }?.let { live[r.run] = it }
                    found?.filter { it.line == r.run.line && it.start + (Days.toEpoch(it.date) - Days.toEpoch(j.date)) * DAY == r.run.start }
                        ?.mapNotNull { v -> liveRide(r, v, v.recorded + (Days.toEpoch(v.recordedDate) - Days.toEpoch(j.date)) * DAY, now) }
                        ?.maxByOrNull { it.at }?.let { live[r.run] = it }
                }
                st.copy(live = live)
            }
            advanceTrip(null)
        } finally { liveBusy = false }
    }

    // ---------- Маршрут

    fun openRoute(to: Place) {
        val s = _state.value
        val origin = s.search.origin.takeIf { s.screen == Screen.Search }
        val time = if (s.screen == Screen.Search) s.search.time else When.Now
        save { it.withRecent(to) }
        _state.update { it.copy(screen = Screen.Route, route = RouteState(to, origin, time)) }
        findRoute(keep = false)
    }

    fun retryRoute() { _state.update { it.copy(route = it.route?.copy(loading = true, failed = false)) }; findRoute(keep = false) }

    private fun findRoute(keep: Boolean) {
        val r = _state.value.route ?: return
        routeJob?.cancel()
        routeJob = scope.launch {
            val from = r.from?.pos ?: awaitPlace()
            val list = from?.let { quietly { plan(it, r.to.pos, r.time) } }
            if (list == null) { _state.update { it.copy(route = it.route?.copy(loading = false, failed = true)) }; return@launch }
            _state.update { st ->
                val old = st.route ?: return@update st
                val current = old.journey?.key
                val all = if (keep) (old.options + list).distinctBy { it.key }.sortedBy { it.leave + (it.date - st.date) * DAY }.take(6) else list
                val at = all.indexOfFirst { it.key == current }.takeIf { keep && it >= 0 } ?: Planner.best(all)
                st.copy(route = old.copy(loading = false, options = all, index = at))
            }
            refreshLive()
            refine()
        }
    }

    private suspend fun awaitPlace(): LatLon? {
        repeat(20) { if (_state.value.here != null) return _state.value.here; delay(250) }
        return place
    }

    /** Уточняет выбранный вариант: улицы вместо прямых и настоящая длина пешего пути. */
    private suspend fun refine() {
        val r = _state.value.route ?: return
        val j = r.journey ?: return
        val better = withContext(work) { improve(j) }
        _state.update { st ->
            val now = st.route ?: return@update st
            st.copy(route = now.copy(options = now.options.map { if (it.key == j.key) better else it }))
        }
    }

    private suspend fun improve(j: Journey): Journey {
        val region = Region.of(j.legs.first().line.first(), j.destination)
        val p = quietly { plannerFor(region, j.date) }
        val shapes = data.shapes(region)
        val legs = j.legs.map { leg ->
            when (leg) {
                is Leg.Ride -> p?.withShape(leg, shapes) ?: leg
                is Leg.Walk -> street(leg.line)?.let { w -> leg.copy(line = w.line, meters = w.meters.toInt()) } ?: leg
                is Leg.Transfer -> if (leg.meters < 40) leg else street(leg.line)?.let { w -> leg.copy(line = w.line, meters = w.meters.toInt()) } ?: leg
            }
        }.toMutableList()
        // Идти дольше, чем казалось по прямой? Тогда и выходить раньше
        val first = legs.first()
        if (first is Leg.Walk && legs.size > 1) {
            val sec = maxOf((first.meters / WalkingRules().metersPerSecond).toInt(), 0)
            legs[0] = first.copy(start = first.end - sec)
        }
        val last = legs.last()
        if (last is Leg.Walk) legs[legs.size - 1] = last.copy(end = last.start + (last.meters / WalkingRules().metersPerSecond).toInt())
        return j.copy(legs = legs)
    }

    private suspend fun street(line: List<LatLon>): WalkNet.Path? {
        if (line.size != 2) return null
        return data.walkNet(line[0], line[1])?.route(line[0], line[1])
    }

    fun showOption(step: Int) {
        _state.update { s ->
            val r = s.route ?: return@update s
            if (r.options.isEmpty()) s else s.copy(route = r.copy(index = (r.index + step + r.options.size) % r.options.size, leg = null))
        }
        platform.buzz(Buzz.Tap)
        scope.launch { refine() }
    }

    fun showLeg(i: Int?) = _state.update { it.copy(route = it.route?.copy(leg = if (it.route.leg == i) null else i)) }

    /** Честно: варианты, на которые уже не успеть, исчезают, вместо них ищутся следующие. */
    private fun dropLateOptions() {
        val s = _state.value; val r = s.route ?: return
        if (s.screen != Screen.Route || r.loading || r.time != When.Now) return
        fun late(j: Journey) = !j.walkOnly && until(j, j.leave(s.live), s) < -LATE
        if (r.options.none(::late)) return
        val losing = r.journey?.let(::late) == true
        val left = r.options.filterNot(::late)
        val at = if (losing) r.options.take(r.index).count { !late(it) }.coerceAtMost((left.size - 1).coerceAtLeast(0)) else left.indexOf(r.journey)
        _state.update { it.copy(route = r.copy(options = left, index = at.coerceAtLeast(0), leg = null, loading = left.isEmpty())) }
        if (losing) platform.buzz(Buzz.Lost)
        findRoute(keep = left.isNotEmpty())
    }

    // ---------- В пути

    fun startTrip() {
        val r = _state.value.route ?: return
        val j = r.journey ?: return
        platform.buzz(Buzz.Tap)
        engine = TripEngine(j)
        _state.update { it.copy(screen = Screen.Trip, trip = TripView(j, TripState(0, Phase.Walk), r.to), recenter = it.recenter + 1) }
        advanceTrip(_state.value.here)
    }

    private fun advanceTrip(here: LatLon?) {
        val e = engine ?: return
        val s = _state.value; val t = s.trip ?: return
        val now = s.now + (Days.toEpoch(s.date) - Days.toEpoch(t.journey.date)) * DAY
        val next = e.update(now, here, s.live)
        val view = t.copy(state = next, missed = (t.missed && next.phase != Phase.Ride) || next.alert == Alert.Missed)
        _state.update { it.copy(trip = view) }
        when (next.alert) {
            Alert.GetReady, Alert.BusSoon -> platform.buzz(Buzz.Soon)
            Alert.GetOff, Alert.Arrived -> platform.buzz(Buzz.GetOff)
            Alert.Missed -> platform.buzz(Buzz.Lost)
            null -> {}
        }
        if (next.phase == Phase.Arrived) { engine = null; platform.endTrip() }
        else scope.launch { platform.showTrip(notices.of(view, now, next.alert != null, s.live)) }
    }

    /** Ушёл автобус или передумал: новые варианты отсюда. */
    fun replan() {
        val t = _state.value.trip ?: return
        stopEngine()
        _state.update { it.copy(screen = Screen.Route, trip = null, route = RouteState(t.to)) }
        findRoute(keep = false)
    }

    fun endTrip() { stopEngine(); _state.update { it.copy(screen = Screen.Home, trip = null, route = null, recenter = it.recenter + 1) }; quickTime = -1; refreshQuick() }
    private fun stopEngine() { engine = null; platform.endTrip() }

    // ---------- Общее

    /** Кнопка «Назад». */
    fun back() {
        val s = _state.value
        when (s.screen) {
            Screen.Search -> when {
                s.search.editingTime -> editTime(false)
                s.search.purpose == Purpose.SetOrigin -> originHere()
                else -> closeSearch()
            }
            Screen.PickOnMap -> _state.update { it.copy(screen = Screen.Search) }
            Screen.Route -> if (s.route?.leg != null) showLeg(null) else closeRoute()
            else -> {}
        }
    }
    val canGoBack get() = _state.value.screen in setOf(Screen.Search, Screen.PickOnMap, Screen.Route)

    fun closeSearch() { searchJob?.cancel(); _state.update { it.copy(screen = if (it.saved.welcomed) Screen.Home else Screen.Welcome, search = SearchState()) } }
    fun closeRoute() { routeJob?.cancel(); _state.update { it.copy(screen = Screen.Home, route = null, search = SearchState(), recenter = it.recenter + 1) } }

    private fun save(change: (Saved) -> Saved) {
        _state.update { it.copy(saved = change(it.saved)) }
        val s = _state.value.saved
        scope.launch(Dispatchers.Default) { quietly { store.save(s) } }
    }

    companion object {
        const val DAY = 86_400
        private const val NIGHT_ENDS = 4 * 3600
        private const val LATE = 45
        private const val TICK = 5_000L
        private const val LIVE_EVERY = 30_000L
        val DEFAULT = LatLon(31.894, 34.811)

        /** Секунд до времени [time] в дне поездки. */
        fun until(j: Journey, time: Int, s: AppState): Int = time - s.now + (Days.toEpoch(j.date) - Days.toEpoch(s.date)) * DAY
    }
}
