package homebus.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import homebus.core.*
import homebus.data.Place
import homebus.data.PlaceKind
import homebus.data.Saved
import homebus.data.near
import homebus.platform.BackButton
import homebus.platform.HomeMap
import homebus.platform.LightStatusIcons
import homebus.res.*
import homebus.state.*
import homebus.state.AppModel.Companion.DAY
import org.jetbrains.compose.resources.stringResource


/** Карта одна на всю программу, экраны выезжают поверх: человек не теряет, где он. */
@Composable
fun HomeBusApp(model: AppModel) {
    val state by model.state.collectAsState()
    HomeBusTheme { HomeBusScreen(state, model) }
}

@Composable
fun HomeBusScreen(s: AppState, m: AppModel?) {
    Box(Modifier.fillMaxSize().background(App.colors.soft)) {
        if (s.screen != Screen.Welcome) HomeMap(scene(s, m), Modifier.fillMaxSize())
        when (s.screen) {
            Screen.Welcome -> WelcomeScreen(s, m)
            Screen.Home -> HomeScreen(s, m)
            Screen.Search -> SearchScreen(s, m)
            Screen.PickOnMap -> PickScreen(s, m)
            Screen.Route -> RouteScreen(s, m)
            Screen.Trip -> TripScreen(s, m)
        }
    }
    LightStatusIcons(App.colors.dark || (s.screen == Screen.Route && s.route?.journey != null))
    BackButton(s.screen in setOf(Screen.Search, Screen.PickOnMap, Screen.Route)) { m?.back() }
}

/** Переводит состояние программы в рисунок на карте. */
@Composable
private fun scene(s: AppState, m: AppModel?): MapScene {
    val c = App.colors
    val center = s.here ?: s.saved.lastSeen ?: AppModel.DEFAULT
    val base = MapScene(c.dark, Frame.Center(center, 15.5, id = "home${s.recenter}"), here = s.here, course = s.course,
        top = 120.dp, bottom = 180.dp, onMoved = { m?.mapMoved(it) })

    fun color(l: Leg): Color = when (l) { is Leg.Walk, is Leg.Transfer -> c.mapWalk; is Leg.Ride -> c.mapOf(l.mode) }
    fun marks(j: Journey) = j.rides.flatMap { listOf(MapMark(it.board.pos, MarkKind.Stop), MapMark(it.alight.pos, MarkKind.Stop)) } +
        MapMark(j.destination, MarkKind.Home)

    val r = s.route; val j = r?.journey; val t = s.trip
    val shown = if (s.screen == Screen.Trip) t?.journey else j
    val trainName = stringResource(Res.string.step_train)
    // В пути свой автобус уже под человеком: рисуем только те, что ещё впереди
    val buses = shown?.legs.orEmpty().mapIndexedNotNull { i, l ->
        val bus = (l as? Leg.Ride)?.let { s.live[it.run] }
        if (bus == null || l !is Leg.Ride || (s.screen == Screen.Trip && i <= (t?.state?.leg ?: 0)) || (s.screen == Screen.Route && r?.leg != null && r.leg != i)) null
        else MapBus(bus.pos, bus.bearing, l.mode, if (l.mode == Mode.Train) trainName else l.number, c.of(l.mode))
    }
    return when {
        s.screen == Screen.PickOnMap -> base.copy(frame = Frame.Center(center, 16.0, id = "pick"), top = 0.dp, bottom = 0.dp)
        s.screen == Screen.Route && j != null -> {
            val leg = r.leg?.let { j.legs.getOrNull(it) }
            // Нажал на автобус, который ещё едет сюда, — видно и его, и остановку
            val coming = (leg as? Leg.Ride)?.let { s.live[it.run] }?.takeIf { it.stopsAway >= 0 }
            val focus = if (coming != null) listOf(coming.pos, (leg as Leg.Ride).board.pos) else leg?.line ?: j.legs.flatMap { it.line }
            base.copy(
                frame = Frame.Fit(focus, leg?.let { gentleTurn(it.line.first(), it.line.last()) } ?: 0.0, "route${j.key}${r.leg}${focus.size}${coming?.at ?: ""}"),
                lines = j.legs.mapIndexed { i, l -> MapLine(l.line, color(l), c.mapHalo, r.leg != null && r.leg != i) },
                marks = marks(j), buses = buses, left = panelWidth() + 28.dp, top = 72.dp, right = 28.dp, bottom = if (leg == null) 170.dp else (if ((leg as? Leg.Ride)?.let { it.run in s.live } == true) 410.dp else 340.dp) * LocalDensity.current.fontScale.coerceIn(1f, 1.4f),
            )
        }
        s.screen == Screen.Trip && t != null -> {
            val now = t.journey.legs.getOrNull(t.state.leg)
            val lines = t.journey.legs.mapIndexedNotNull { i, l ->
                when {
                    i < t.state.leg -> null                         // пройденное стирается
                    i == t.state.leg -> MapLine(remainingLine(l.line, s.here), color(l), c.mapHalo)
                    else -> MapLine(l.line, color(l), c.mapHalo, faded = true)
                }
            }
            val follow = s.here
            val walking = now is Leg.Walk || now is Leg.Transfer
            val coming = (t.journey.legs.getOrNull(t.state.leg + 1) as? Leg.Ride)?.let { it to s.live[it.run] }
                ?.takeIf { (n, b) -> t.state.phase == Phase.Wait && b != null && b.stopsAway >= 0 && b.pos.metersTo(n.board.pos) in 150.0..8000.0 }
            val frame = when {
                // Ждём на остановке: в кадре и она, и подъезжающий автобус
                coming != null -> Frame.Fit(listOf(coming.second!!.pos, coming.first.board.pos), 0.0, "bus${t.state.leg}${s.recenter}-${coming.second!!.at}")
                follow != null && walking -> Frame.Center(follow, 17.3, s.course?.toDouble() ?: 0.0,
                    id = "walk${s.recenter}-${(follow.lat * 8000).toInt()}-${(follow.lon * 8000).toInt()}-${((s.course ?: 0f) / 20).toInt()}")
                now is Leg.Ride && follow != null -> Frame.Fit(remainingLine(now.line, follow).ifEmpty { now.line }, 0.0, "ride${t.state.leg}${s.recenter}-${t.state.stopsLeft}")
                now != null -> Frame.Fit(now.line, 0.0, "leg${t.state.leg}${s.recenter}")
                else -> Frame.Center(t.to.pos, 16.5, id = "end")
            }
            base.copy(frame = frame, lines = lines, marks = marks(t.journey), buses = buses, left = 40.dp, right = 40.dp, top = 300.dp, bottom = 260.dp)
        }
        else -> base
    }
}

/** С крупным шрифтом панель шире, но карте всегда остаётся не меньше трети. */
@Composable
private fun panelWidth() = Size.panel * (1f + (LocalDensity.current.fontScale - 1f).coerceIn(0f, 1f) * 0.25f)

// ---------------------------------------------------------------- Знакомство

@Composable
private fun WelcomeScreen(s: AppState, m: AppModel?) {
    val step = when { !s.locationAllowed && s.saved.home == null -> 0; s.saved.home == null -> 1; s.saved.work == null -> 2; else -> 3 }
    LaunchedEffect(step) { if (step == 3) m?.finishWelcome() }
    val homeName = stringResource(Res.string.home_place); val workName = stringResource(Res.string.work_tile)
    val c = App.colors
    val (icon, colors) = when (step) { 0 -> Res.drawable.ic_locate to c.walk; 1 -> Res.drawable.ic_home to c.home; else -> Res.drawable.ic_work to c.transfer }
    Column(Modifier.fillMaxSize().background(c.surface).safeDrawingPadding().padding(Size.edge)) {
        Row(Modifier.fillMaxWidth().padding(top = 16.dp), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
            repeat(3) { Box(Modifier.width(if (it == step) 32.dp else 12.dp).height(12.dp).background(if (it <= step) c.action.bg else c.line, CircleShape)) }
        }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), Arrangement.spacedBy(16.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            Box(Modifier.size(128.dp).background(colors.bg, RoundedCornerShape(40.dp)), Alignment.Center) { Icon(icon, colors.on, 72.dp) }
            Label(stringResource(listOf(Res.string.welcome_1_title, Res.string.welcome_2_title, Res.string.welcome_3_title)[step.coerceAtMost(2)]),
                App.type.title, Modifier.padding(top = 16.dp), align = TextAlign.Center)
            Label(stringResource(listOf(Res.string.welcome_1_text, Res.string.welcome_2_text, Res.string.welcome_3_text)[step.coerceAtMost(2)]),
                App.type.body, color = c.sub, align = TextAlign.Center)
        }
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            when (step) {
                0 -> {
                    MainButton(stringResource(Res.string.welcome_1_button)) { m?.allowLocation() }
                    QuietButton(stringResource(Res.string.welcome_find), Modifier.fillMaxWidth(), icon = Res.drawable.ic_search) { m?.openSearch(Purpose.SetHome) }
                }
                1 -> {
                    MainButton(stringResource(Res.string.welcome_find)) { m?.openSearch(Purpose.SetHome) }
                    if (s.here != null) QuietButton(stringResource(Res.string.welcome_here), Modifier.fillMaxWidth(), icon = Res.drawable.ic_locate) { m?.useHere(Purpose.SetHome, homeName) }
                }
                2 -> {
                    MainButton(stringResource(Res.string.welcome_find)) { m?.openSearch(Purpose.SetWork) }
                    if (s.here != null && s.here.metersTo(s.saved.home!!.pos) > 300)
                        QuietButton(stringResource(Res.string.welcome_here_work), Modifier.fillMaxWidth(), icon = Res.drawable.ic_locate) { m?.useHere(Purpose.SetWork, workName) }
                    QuietButton(stringResource(Res.string.skip), Modifier.fillMaxWidth()) { m?.finishWelcome() }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- Главный экран

@Composable
private fun BoxScope.HomeScreen(s: AppState, m: AppModel?) {
    Column(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 12.dp, start = 16.dp, end = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.floating(RoundedCornerShape(Size.card)).padding(horizontal = 28.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Label(clock(s.now - 30), App.type.clock)
            if (s.date > 0) Label(dateLine(s.date), App.type.note, color = App.colors.sub)
        }
        val note = when {
            !s.locationAllowed -> stringResource(Res.string.no_location) to (stringResource(Res.string.allow) to { m?.allowLocation() })
            s.data == Loading.Failed -> stringResource(Res.string.data_failed) to (stringResource(Res.string.retry) to { m?.retryData() })
            s.data == Loading.Busy -> stringResource(Res.string.data_loading) to null
            else -> null
        }
        if (note != null) Column(Modifier.padding(top = 8.dp).widthIn(max = 420.dp).floating(RoundedCornerShape(Size.card)).padding(16.dp),
            Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
            Label(note.first, App.type.body, align = TextAlign.Center)
            note.second?.let { (t, go) -> QuietButton(t, Modifier.fillMaxWidth()) { go() } }
        }
    }
    Column(Modifier.align(Alignment.BottomCenter)) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp), Arrangement.SpaceBetween, Alignment.Bottom) {
            Label(stringResource(Res.string.attribution), App.type.small, Modifier.weight(1f).padding(end = 8.dp), App.colors.sub)
            RoundButton(Res.drawable.ic_locate, stringResource(Res.string.where_am_i)) { m?.recenter() }
        }
        // Плитки всегда одной высоты — по самой высокой
        val density = LocalDensity.current
        var tallest by remember(density.fontScale) { mutableStateOf(0.dp) }
        val same = Modifier.heightIn(min = tallest).onSizeChanged { with(density) { it.height.toDp() }.let { h -> if (h > tallest) tallest = h } }
        BottomSheet {
            Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp).widthIn(max = 480.dp).align(Alignment.CenterHorizontally),
                Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Tile(Res.drawable.ic_home, stringResource(Res.string.home_tile), answer(s.home, s), App.colors.home, Modifier.weight(1f).then(same)) { m?.goHome() }
                val label = stringResource(Res.string.search)
                Box(Modifier.size(72.dp).clip(CircleShape).background(App.colors.action.bg).clickable(role = Role.Button) { m?.openSearch() }
                    .semantics { contentDescription = label }, Alignment.Center) { Icon(Res.drawable.ic_search, App.colors.action.on, 34.dp) }
                Tile(Res.drawable.ic_work, stringResource(Res.string.work_tile), answer(s.work, s), Pair2(App.colors.soft, App.colors.ink), Modifier.weight(1f).then(same)) { m?.goWork() }
            }
        }
    }
}

@Composable
private fun answer(q: Quick, s: AppState): String = when (q) {
    Quick.NoAddress -> stringResource(Res.string.tile_no_address)
    Quick.Counting -> stringResource(Res.string.tile_counting)
    Quick.Here -> stringResource(Res.string.tile_here)
    Quick.Unknown -> stringResource(Res.string.tile_unknown)
    is Quick.Leave -> {
        val left = q.at - s.now + (homebus.data.Days.toEpoch(q.date) - homebus.data.Days.toEpoch(s.date)) * DAY
        when {
            left < 60 -> stringResource(Res.string.tile_leave_now)
            left < 3600 -> stringResource(Res.string.tile_leave_in, stringResource(Res.string.minutes_short, minutesLeft(left)))
            else -> stringResource(Res.string.tile_leave_at, clock(q.at))
        }
    }
}

// ---------------------------------------------------------------- Поиск

@Composable
private fun BoxScope.SearchScreen(s: AppState, m: AppModel?) {
    val q = s.search
    val focus = LocalFocusManager.current
    val field = remember { FocusRequester() }
    LaunchedEffect(q.purpose, q.editingTime) { if (!q.editingTime && m != null) runCatching { field.requestFocus() } }

    // Нажал мимо поля — клавиатура уходит
    Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures { focus.clearFocus() } })
    BottomSheet(Modifier.align(Alignment.BottomCenter).statusBarsPadding().padding(top = 72.dp)) {
        if (q.editingTime) { TimePicker(q.time, s.now, m); return@BottomSheet }
        val list = rememberLazyListState()
        val dragged by list.interactionSource.collectIsDraggedAsState()
        LaunchedEffect(dragged) { if (dragged) focus.clearFocus() }
        // Новые подсказки — смотрим с начала списка
        LaunchedEffect(q.results, q.purpose) { if (!dragged) list.requestScrollToItem(0) }
        LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth().fadingEdges(), list, contentPadding = PaddingValues(top = 16.dp, bottom = 8.dp)) {
            if (q.query.isBlank()) startRows(s.saved, q, m) else resultRows(s.saved, q, m)
        }
        Column(Modifier.navigationBarsPadding().imePadding().padding(horizontal = 16.dp).padding(bottom = 12.dp), Arrangement.spacedBy(8.dp)) {
            SearchField(q, field, m)
            if (q.purpose == Purpose.Go) Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(8.dp)) {
                QuietButton(q.origin?.name ?: stringResource(Res.string.from_here), Modifier.weight(1f).fillMaxHeight(), icon = Res.drawable.ic_locate) { m?.chooseOrigin() }
                QuietButton(q.time.label(), Modifier.weight(1f).fillMaxHeight(), icon = Res.drawable.ic_clock) { focus.clearFocus(); m?.editTime(true) }
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.startRows(saved: Saved, q: SearchState, m: AppModel?) {
    if (q.purpose == Purpose.SetOrigin) item { ActionRow(Res.drawable.ic_locate, Res.string.from_here) { m?.originHere() } }
    item { ActionRow(Res.drawable.ic_map, Res.string.pick_on_map) { m?.pickOnMap() } }
    items(saved.favorites, { "f" + it.name + it.pos }) { PlaceRow(it, true, Res.drawable.ic_star, m) }
    items(saved.recent, { "r" + it.name + it.pos }) { PlaceRow(it, false, Res.drawable.ic_history, m) }
    if (q.purpose == Purpose.Go) {
        item { ActionRow(Res.drawable.ic_edit, Res.string.change_home) { m?.openSearch(Purpose.SetHome) } }
        item { ActionRow(Res.drawable.ic_edit, Res.string.change_work) { m?.openSearch(Purpose.SetWork) } }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.resultRows(saved: Saved, q: SearchState, m: AppModel?) {
    items(q.results, { "s" + it.name + it.pos }) { p ->
        PlaceRow(p, saved.favorites.any { it.near(p) }, when (p.kind) { PlaceKind.Stop -> Res.drawable.ic_bus; PlaceKind.Town -> Res.drawable.ic_map; else -> Res.drawable.ic_place }, m)
    }
    item {
        when (q.online) {
            Loading.Idle -> if (q.query.trim().length > 2) ActionRow(Res.drawable.ic_search, null, stringResource(Res.string.find_exact, q.query.trim())) { m?.findAddress() }
            Loading.Busy -> NoteRow(stringResource(Res.string.finding))
            Loading.Failed -> NoteRow(stringResource(Res.string.find_failed))
            Loading.Done -> if (q.results.isEmpty()) NoteRow(stringResource(Res.string.find_nothing))
        }
    }
    item { ActionRow(Res.drawable.ic_map, Res.string.pick_on_map) { m?.pickOnMap() } }
}

@Composable
private fun NoteRow(text: String) = Label(text, App.type.body, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), App.colors.sub, TextAlign.Center)

@Composable
private fun ActionRow(icon: org.jetbrains.compose.resources.DrawableResource, text: org.jetbrains.compose.resources.StringResource?, plain: String = "", onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().heightIn(min = Size.button).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Icon(icon, App.colors.action.bg)
        Label(text?.let { stringResource(it) } ?: plain, App.type.body, Modifier.weight(1f), App.colors.action.bg)
    }

@Composable
private fun PlaceRow(p: Place, favorite: Boolean, icon: org.jetbrains.compose.resources.DrawableResource, m: AppModel?) {
    val c = App.colors
    val star = icon == Res.drawable.ic_star
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { m?.choose(p) }.padding(start = 16.dp, end = 4.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Icon(icon, if (star) c.star else if (p.kind == PlaceKind.Stop) c.mapBus else c.sub)
        Row(Modifier.weight(1f).heightIn(min = 60.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Label(p.name, App.type.body, Modifier.fillMaxWidth())
                if (p.detail.isNotBlank()) Label(if (p.kind == PlaceKind.Stop) stringResource(Res.string.stop_number, p.detail) else p.detail, App.type.note, Modifier.fillMaxWidth(), c.sub)
            }
            PlainIconButton(if (favorite) Res.drawable.ic_star else Res.drawable.ic_star_empty,
                stringResource(if (favorite) Res.string.remove_favorite else Res.string.add_favorite), if (favorite) c.star else c.sub) { m?.toggleFavorite(p) }
        }
    }
    Box(Modifier.padding(start = 56.dp, end = 16.dp).fillMaxWidth().height(1.dp).background(c.line))
}

@Composable
private fun SearchField(q: SearchState, focus: FocusRequester, m: AppModel?) {
    val c = App.colors
    val hint = stringResource(when (q.purpose) {
        Purpose.Go -> Res.string.where_to; Purpose.SetHome -> Res.string.find_home; Purpose.SetWork -> Res.string.find_work; Purpose.SetOrigin -> Res.string.where_from
    })
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).border(2.dp, c.ink, RoundedCornerShape(Size.card)).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Res.drawable.ic_search, c.sub)
        Box(Modifier.weight(1f).padding(horizontal = 12.dp), Alignment.CenterStart) {
            if (q.query.isEmpty()) Label(hint, App.type.body, color = c.sub)
            // Поле хранит текст само, чтобы буквы не терялись при быстром наборе
            var text by remember { mutableStateOf(q.query) }
            LaunchedEffect(q.edited) { text = q.query }
            BasicTextField(text, { text = it; m?.type(it, byHand = true) }, Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = hint },
                textStyle = App.type.body.copy(color = c.ink), singleLine = true, cursorBrush = SolidColor(c.action.bg),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { m?.findAddress() }))
        }
        // ✕ стирает текст, а если стирать нечего — закрывает поиск
        PlainIconButton(Res.drawable.ic_close, stringResource(if (q.query.isEmpty()) Res.string.close else Res.string.clear)) {
            if (q.query.isEmpty()) m?.back() else m?.type("")
        }
        if (m == null || m.canListen) PlainIconButton(Res.drawable.ic_mic, stringResource(Res.string.speak)) { m?.listen() }
    }
}

@Composable
private fun TimePicker(time: When, now: Int, m: AppModel?) {
    val start = when (time) { When.Now -> (now / 300 + 1) * 300; is When.LeaveAt -> time.seconds; is When.ArriveBy -> time.seconds }
    var arrive by remember { mutableStateOf(time is When.ArriveBy) }
    var tomorrow by remember { mutableStateOf(start >= DAY) }
    var at by remember { mutableStateOf(start % DAY) }
    fun move(by: Int) { at = (at + by + DAY) % DAY }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.size(Size.touch))
            Label(stringResource(Res.string.time_title), App.type.title, Modifier.weight(1f), align = TextAlign.Center)
            PlainIconButton(Res.drawable.ic_close, stringResource(Res.string.close)) { m?.editTime(false) }
        }
        Two({ QuietButton(stringResource(Res.string.time_leave), it, selected = !arrive) { arrive = false } }, { QuietButton(stringResource(Res.string.time_arrive), it, selected = arrive) { arrive = true } })
        Two({ QuietButton(stringResource(Res.string.today), it, selected = !tomorrow) { tomorrow = false } }, { QuietButton(stringResource(Res.string.tomorrow), it, selected = tomorrow) { tomorrow = true } })
        Label(clock(at), App.type.hero)
        Slider(at / (DAY - 900f), { at = (it * 95).toInt() * 900 }, stringResource(Res.string.time_slider))
        Two({ QuietButton(stringResource(Res.string.five_less), it) { move(-300) } }, { QuietButton(stringResource(Res.string.five_more), it) { move(300) } })
        MainButton(stringResource(Res.string.done)) { val sec = at + if (tomorrow) DAY else 0; m?.setTime(if (arrive) When.ArriveBy(sec) else When.LeaveAt(sec)) }
        QuietButton(stringResource(Res.string.now), Modifier.fillMaxWidth(), icon = Res.drawable.ic_clock) { m?.setTime(When.Now) }
    }
}

@Composable
private fun Two(a: @Composable (Modifier) -> Unit, b: @Composable (Modifier) -> Unit) =
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(8.dp)) { a(Modifier.weight(1f).fillMaxHeight()); b(Modifier.weight(1f).fillMaxHeight()) }

@Composable
private fun BoxScope.PickScreen(s: AppState, m: AppModel?) {
    val name = stringResource(when (s.search.purpose) { Purpose.SetHome -> Res.string.home_place; Purpose.SetWork -> Res.string.work_tile; else -> Res.string.picked_point })
    // Кончик значка указывает ровно в центр карты
    Box(Modifier.align(Alignment.Center).offset(y = (-26).dp)) { Icon(Res.drawable.ic_place, App.colors.danger, 60.dp) }
    Label(stringResource(Res.string.pick_hint), App.type.body, Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(16.dp)
        .floating(RoundedCornerShape(Size.card)).padding(horizontal = 20.dp, vertical = 14.dp), align = TextAlign.Center)
    Column(Modifier.align(Alignment.BottomCenter)) {
        BottomSheet {
            Column(Modifier.navigationBarsPadding().padding(16.dp), Arrangement.spacedBy(8.dp)) {
                MainButton(stringResource(Res.string.pick_here)) { m?.confirmPick(name) }
                QuietButton(stringResource(Res.string.close), Modifier.fillMaxWidth()) { m?.back() }
            }
        }
    }
}

// ---------------------------------------------------------------- Маршрут

@Composable
private fun BoxScope.RouteScreen(s: AppState, m: AppModel?) {
    val r = s.route ?: return
    val j = r.journey; val c = App.colors
    if (j == null) {
        BottomSheet(Modifier.align(Alignment.BottomCenter)) {
            Column(Modifier.navigationBarsPadding().fillMaxWidth().padding(16.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
                Icon(if (r.loading) Res.drawable.ic_wait else Res.drawable.ic_warning, c.sub, 48.dp)
                Label(stringResource(if (r.loading) Res.string.looking_route else if (r.failed) Res.string.route_failed else Res.string.route_nothing), App.type.title, align = TextAlign.Center)
                if (r.failed) MainButton(stringResource(Res.string.retry)) { m?.retryRoute() }
                QuietButton(stringResource(Res.string.close), Modifier.fillMaxWidth()) { m?.closeRoute() }
            }
        }
        return
    }
    Box(Modifier.fillMaxWidth().background(c.head).windowInsetsTopHeight(WindowInsets.statusBars))
    Row(Modifier.fillMaxSize()) {
        Column(Modifier.width(panelWidth()).fillMaxHeight().floating(RoundedCornerShape(0.dp)).blocksMap()) {
            LeaveHeader(j, s)
            BoxWithConstraints(Modifier.weight(1f)) {
                // Мало шагов — полосы тянутся до низа; много — прокрутка, но не мельче обычного
                val each = (maxHeight / (j.legs.size + 1)).coerceAtLeast(Size.step)
                val scroll = rememberScrollState()
                Column(Modifier.fillMaxWidth().verticalScroll(scroll)) {
                    j.legs.forEachIndexed { i, l ->
                        StepBar(l.look(), minutes(l.seconds).coerceAtLeast(1).toString(), stringResource(Res.string.min), each, r.leg == i,
                            (l as? Leg.Ride)?.let { s.live[it.run] }?.let { lateness(it, short = true) }) { m?.showLeg(i) }
                    }
                    StepBar(finish(r.to, s.saved, c), clock(j.arrive(s.live)), null, each)
                }
            }
            Column(Modifier.navigationBarsPadding().padding(12.dp), Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    ArrowButton(Res.drawable.ic_prev, stringResource(Res.string.previous_option), r.options.size > 1) { m?.showOption(-1) }
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Label(stringResource(Res.string.option_of, r.index + 1, r.options.size), App.type.strong)
                        optionName(r, j)?.let { Label(it, App.type.small, color = c.sub, align = TextAlign.Center) }
                    }
                    ArrowButton(Res.drawable.ic_next, stringResource(Res.string.next_option), r.options.size > 1) { m?.showOption(1) }
                }
                MainButton(stringResource(Res.string.start_trip)) { m?.startTrip() }
            }
        }
        Spacer(Modifier.weight(1f))
    }
    val leg = r.leg?.let { j.legs.getOrNull(it) }
    if (leg == null) Column(Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(16.dp), Arrangement.spacedBy(12.dp)) {
        RoundButton(Res.drawable.ic_close, stringResource(Res.string.close_route)) { m?.closeRoute() }
    } else StepSheet(leg, s, m)
}

@Composable
private fun finish(to: Place, saved: Saved, c: Palette): StepLook =
    if (saved.home?.near(to) == true) StepLook(Res.drawable.ic_home, stringResource(Res.string.at_home), c.home)
    else StepLook(Res.drawable.ic_place, stringResource(Res.string.on_place), c.home)

@Composable
private fun ArrowButton(icon: org.jetbrains.compose.resources.DrawableResource, label: String, enabled: Boolean, onClick: () -> Unit) =
    Box(Modifier.size(Size.touch).clip(RoundedCornerShape(Size.chip)).background(App.colors.soft)
        .clickable(enabled, role = Role.Button, onClick = onClick).semantics { contentDescription = label }, Alignment.Center) {
        Icon(icon, if (enabled) App.colors.ink else App.colors.line, 28.dp)
    }

@Composable
private fun optionName(r: RouteState, j: Journey): String? = when {
    j.walkOnly -> stringResource(Res.string.option_walk)
    Planner.best(r.options) == r.index -> stringResource(Res.string.option_best)
    j.hasTrain -> stringResource(Res.string.option_train)
    j.transfers == 0 -> stringResource(Res.string.option_direct)
    else -> null
}

/** Главный ответ: когда выходить. */
@Composable
private fun LeaveHeader(j: Journey, s: AppState) {
    val c = App.colors
    val leave = j.leave(s.live)
    val left = AppModel.until(j, leave, s)
    val (small, big) = when {
        left < 60 -> stringResource(Res.string.go_out_now) to stringResource(Res.string.now_big)
        left < 3600 -> stringResource(Res.string.go_out_in) to stringResource(Res.string.minutes_short, minutesLeft(left))
        j.date != s.date && left > 4 * 3600 -> stringResource(Res.string.tomorrow_prefix, stringResource(Res.string.go_out_at).lowercase()) to clock(leave)
        else -> stringResource(Res.string.go_out_at) to clock(leave)
    }
    Column(Modifier.fillMaxWidth().background(c.head).statusBarsPadding().padding(horizontal = 8.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Label(small, App.type.body, color = c.headSub, align = TextAlign.Center)
        FitLabel(big, App.type.hero, color = c.amber, align = TextAlign.Center)
    }
}

/** Подробности шага: где сесть и где выйти, названия как на табличке. */
@Composable
private fun BoxScope.StepSheet(leg: Leg, s: AppState, m: AppModel?) {
    val look = leg.look(); val c = App.colors
    BottomSheet(Modifier.align(Alignment.BottomCenter)) {
        Column(Modifier.navigationBarsPadding().padding(16.dp), Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(Size.touch).background(look.colors.bg, CircleShape), Alignment.Center) { Icon(look.icon, look.colors.on, 28.dp) }
                Label(look.title, App.type.title, Modifier.weight(1f), align = TextAlign.Center)
                PlainIconButton(Res.drawable.ic_close, stringResource(Res.string.close)) { m?.showLeg(null) }
            }
            when (leg) {
                is Leg.Ride -> {
                    s.live[leg.run]?.let { LiveCard(it, look.colors, s.now) }
                    StopLine(stringResource(Res.string.get_on) + ", " + stringResource(Res.string.stop_number, leg.board.code.toString()), leg.board)
                    StopLine(stringResource(Res.string.get_off) + ", " + stringResource(Res.string.stop_number, leg.alight.code.toString()), leg.alight)
                    val n = stringResource(stopsWord(leg.stopsToRide), leg.stopsToRide)
                    Label("$n, ${duration(leg.seconds)}", App.type.body, Modifier.fillMaxWidth(), c.sub, TextAlign.Center)
                    if (leg.mode == Mode.Train) Label(stringResource(Res.string.platform_hint), App.type.note, Modifier.fillMaxWidth(), c.sub, TextAlign.Center)
                }
                is Leg.Walk -> {
                    leg.toStop?.let { StopLine(stringResource(Res.string.walk_to_stop, it.code.toString()), it, time = false) }
                    Label("${distance(leg.meters)}, ${duration(leg.seconds)}", App.type.body, Modifier.fillMaxWidth(), if (leg.toStop == null) c.ink else c.sub, TextAlign.Center)
                }
                is Leg.Transfer -> {
                    StopLine(stringResource(Res.string.get_on) + ", " + stringResource(Res.string.stop_number, leg.to.code.toString()), leg.to)
                    Label(if (leg.meters < 40) stringResource(Res.string.transfer_same, duration(leg.seconds)) else stringResource(Res.string.transfer_walk, distance(leg.meters)),
                        App.type.body, Modifier.fillMaxWidth(), c.sub, TextAlign.Center)
                }
            }
        }
    }
}

/** «Вовремя», «+4 мин»: одними словами во всей программе. */
@Composable
private fun lateness(b: LiveRide, short: Boolean): String {
    val m = b.delay / 60
    return when {
        !b.departed && m < 2 -> stringResource(if (short) Res.string.live_waiting_short else Res.string.live_waiting)
        m in -1..1 -> stringResource(Res.string.live_on_time)
        m > 0 -> stringResource(if (short) Res.string.live_late_short else Res.string.live_late, m)
        else -> stringResource(if (short) Res.string.live_early_short else Res.string.live_early, -m)
    }
}

/** Где автобус прямо сейчас и насколько свежи данные. */
@Composable
private fun LiveCard(b: LiveRide, colors: Pair2, now: Int) =
    Column(Modifier.fillMaxWidth().background(colors.bg, RoundedCornerShape(Size.chip)).padding(horizontal = 16.dp, vertical = 10.dp), Arrangement.spacedBy(2.dp), Alignment.CenterHorizontally) {
        if (b.departed && b.stopsAway >= 0) Label(
            if (b.stopsAway == 0) stringResource(Res.string.live_arriving) else stringResource(Res.string.live_away, stringResource(stopsWord(b.stopsAway), b.stopsAway)),
            App.type.strong, color = colors.on, align = TextAlign.Center)
        LiveNote(lateness(b, short = false), colors.on)
        Label(freshness(b, now), App.type.small, color = colors.on, align = TextAlign.Center)
    }

@Composable
private fun freshness(b: LiveRide, now: Int): String {
    val age = (now - b.at % DAY + DAY) % DAY
    return if (age < 90 || age > DAY / 2) stringResource(Res.string.live_fresh) else stringResource(Res.string.live_age, age / 60)
}

@Composable
private fun StopLine(label: String, stop: StopPoint, time: Boolean = true) =
    Row(Modifier.fillMaxWidth().background(App.colors.soft, RoundedCornerShape(Size.chip)).padding(horizontal = 16.dp, vertical = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Label(label, App.type.note, color = App.colors.sub)
            Label(stop.name, App.type.strong)
        }
        if (time) Label(clock(stop.time), App.type.button)
    }

// ---------------------------------------------------------------- В пути

@Composable
private fun BoxScope.TripScreen(s: AppState, m: AppModel?) {
    val t = s.trip ?: return
    val legs = t.journey.legs; val st = t.state; val c = App.colors
    val leg = legs.getOrNull(st.leg)
    val ride = leg as? Leg.Ride
    val next = legs.drop(st.leg + 1).firstOrNull()
    val nextRide = next as? Leg.Ride
    val colors = when { st.phase == Phase.Arrived -> c.home; ride != null -> c.of(ride.mode); st.phase == Phase.Wait && nextRide != null -> c.of(nextRide.mode); else -> c.walk }

    // Предупреждаем о пересадке заранее, пока ещё можно выбрать другой путь
    val broken = t.journey.brokenTransfer(s.live, st.leg) != null
    val warned = t.missed || broken
    Column(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(12.dp).widthIn(max = 520.dp), Arrangement.spacedBy(8.dp)) {
        Column(Modifier.fillMaxWidth().floating(RoundedCornerShape(Size.sheet), colors.bg).padding(horizontal = 16.dp, vertical = 16.dp),
            Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
            @Composable fun small(x: String) = Label(x, App.type.body, color = colors.on, align = TextAlign.Center)
            @Composable fun big(x: String) = FitLabel(x, App.type.hero, color = colors.on, align = TextAlign.Center)
            @Composable fun stop(p: StopPoint) {
                Label(stringResource(Res.string.your_stop) + ", " + p.code, App.type.note, color = colors.on, align = TextAlign.Center)
                Label(p.name, App.type.title, color = colors.on, align = TextAlign.Center)
            }
            when {
                st.phase == Phase.Arrived -> { Icon(Res.drawable.ic_home, colors.on, 56.dp); big(stringResource(Res.string.arrived_title)); small(stringResource(Res.string.arrived_text)) }
                ride != null && st.stopsLeft == 0 -> { small(ride.title()); big(stringResource(Res.string.exit_now)); stop(ride.alight) }
                ride != null -> {
                    if (st.stopsLeft == 1) { small(stringResource(Res.string.exit_next, ride.title())); big(stringResource(Res.string.get_ready)) }
                    else { small(stringResource(Res.string.exit_in, ride.title())); big(stringResource(stopsWord(st.stopsLeft), st.stopsLeft)) }
                    StopsLeft(ride.mode, st.stopsLeft, colors)
                    stop(ride.alight)
                }
                nextRide != null && st.phase == Phase.Wait -> {
                    if (st.secondsLeft < 60) small(stringResource(Res.string.bus_now, nextRide.title())).also { big(clock(nextRide.start)) }
                    else { small(stringResource(Res.string.bus_in, nextRide.title())); big(stringResource(minutesWord(minutesLeft(st.secondsLeft)), minutesLeft(st.secondsLeft))) }
                    s.live[nextRide.run]?.let { b ->
                        LiveNote((if (b.departed && b.stopsAway > 0) stringResource(Res.string.live_away, stringResource(stopsWord(b.stopsAway), b.stopsAway)) + ", " else "") + lateness(b, short = false).replaceFirstChar { it.lowercase() }, colors.on)
                    } ?: Label(stringResource(Res.string.live_none), App.type.small, color = colors.on)
                    stop(nextRide.board)
                }
                nextRide != null -> {
                    small(stringResource(Res.string.walk_to)); big(distance(st.metersLeft)); stop(nextRide.board)
                    Label(stringResource(Res.string.bus_in, nextRide.title()) + " " + stringResource(Res.string.minutes_short, minutesLeft(st.secondsLeft)), App.type.strong, color = colors.on, align = TextAlign.Center)
                }
                else -> { small(stringResource(Res.string.walk_home)); big(distance(st.metersLeft)); Label(t.to.name, App.type.title, color = colors.on, align = TextAlign.Center) }
            }
        }
        if (warned && st.phase != Phase.Arrived) Column(Modifier.fillMaxWidth().floating(RoundedCornerShape(Size.sheet)).padding(16.dp), Arrangement.spacedBy(8.dp)) {
            Label(stringResource(if (t.missed) Res.string.missed_text else Res.string.transfer_risk), App.type.body, Modifier.fillMaxWidth(), align = TextAlign.Center)
            MainButton(stringResource(Res.string.replan)) { m?.replan() }
        }
    }
    Column(Modifier.align(Alignment.BottomCenter)) {
        // Когда вверху предупреждение, места мало: главное — кнопка «Найти другой путь»
        if (st.phase != Phase.Arrived && !warned) Box(Modifier.fillMaxWidth().padding(end = 16.dp, bottom = 16.dp), Alignment.CenterEnd) {
            RoundButton(Res.drawable.ic_locate, stringResource(Res.string.where_am_i)) { m?.recenter() }
        }
        BottomSheet {
            Column(Modifier.navigationBarsPadding().padding(16.dp), Arrangement.spacedBy(12.dp)) {
                if (st.phase == Phase.Arrived) { MainButton(stringResource(Res.string.done)) { m?.endTrip() }; return@Column }
                Rail(legs, st.leg)
                Row(Modifier.fillMaxWidth()) {
                    val atHome = s.saved.home?.near(t.to) == true
                    Fact(stringResource(Res.string.then), next?.look()?.title ?: stringResource(if (atHome) Res.string.home_place else Res.string.on_place), Modifier.weight(1f))
                    Fact(stringResource(if (atHome) Res.string.home_at else Res.string.there_at), clock(t.journey.arrive(s.live)), Modifier.weight(1f))
                }
                QuietButton(stringResource(Res.string.end_trip), Modifier.fillMaxWidth(), c.danger) { m?.endTrip() }
            }
        }
    }
}

@Composable
private fun Fact(small: String, big: String, modifier: Modifier) = Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
    Label(small, App.type.small, color = App.colors.sub); Label(big, App.type.strong, align = TextAlign.Center)
}

/** Остановки до выхода; длинный путь сворачивается до шести точек. */
@Composable
private fun StopsLeft(mode: Mode, left: Int, colors: Pair2) = Row(Modifier.widthIn(max = 280.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Icon(mode.icon(), colors.on, 30.dp)
    repeat(left.coerceAtMost(6)) { i ->
        Box(Modifier.weight(1f).height(4.dp).background(colors.on))
        val end = i == left.coerceAtMost(6) - 1
        Box(Modifier.size(if (end) 26.dp else 16.dp).background(colors.bg, CircleShape).border(if (end) 8.dp else 4.dp, colors.on, CircleShape))
    }
}

/** Весь путь одной строкой: пройдено, сейчас, впереди. */
@Composable
private fun Rail(legs: List<Leg>, current: Int) {
    val c = App.colors
    val label = stringResource(Res.string.progress_label, current + 1, legs.size + 1)
    Row(Modifier.fillMaxWidth().semantics { contentDescription = label }, verticalAlignment = Alignment.CenterVertically) {
        val small = legs.size > 6
        legs.forEachIndexed { i, l ->
            val look = l.look(); val done = i < current; val now = i == current
            val colors = if (done) c.passed else look.colors
            Box(Modifier.size(if (now) 44.dp else if (small) 28.dp else 34.dp).background(colors.bg, CircleShape).then(if (now) Modifier.border(3.dp, c.ink, CircleShape) else Modifier), Alignment.Center) {
                Icon(if (done) Res.drawable.ic_check else look.icon, colors.on, if (now) 26.dp else if (small) 18.dp else 22.dp)
            }
            Box(Modifier.weight(1f).height(4.dp).background(if (done) c.passed.bg else c.line))
        }
        Box(Modifier.size(if (small) 28.dp else 34.dp).background(c.home.bg, CircleShape), Alignment.Center) { Icon(Res.drawable.ic_home, c.home.on, if (small) 18.dp else 22.dp) }
    }
}
