package homebus

import homebus.core.*
import homebus.data.AddressSearch
import homebus.data.Days
import homebus.data.Files
import homebus.data.Moment
import homebus.data.Place
import homebus.data.Towns
import homebus.platform.*
import homebus.state.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import okio.Path.Companion.toOkioPath
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files as JFiles
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Вся программа без телефона и без интернета: от знакомства до «Приехали». */
class WholeAppTest {
    private class FakePhone(dir: File) : Platform {
        override val files = dir.toPath().toOkioPath()
        // Любой запрос сразу падает: проверяем работу без сети
        override val http = HttpClient(OkHttp) { engine { addInterceptor { throw java.io.IOException("нет сети") } } }
        override val hasLocation = true
        override fun askLocation(onResult: (Boolean) -> Unit) = onResult(true)
        val fix = MutableStateFlow<Fix?>(null)
        override fun locations(): Flow<Fix> = fix.filterNotNull()
        override val canListen = false
        override fun listen(onText: (String) -> Unit) {}
        val buzzes = mutableListOf<Buzz>(); val notices = mutableListOf<String>(); var ended = 0
        override fun buzz(kind: Buzz) { buzzes += kind }
        override fun unbrotli(bytes: ByteArray) = org.brotli.dec.BrotliInputStream(bytes.inputStream()).use { it.readBytes() }
        override fun showTrip(notice: TripNotice) { "${notice.title} / ${notice.text}".let { if (notices.lastOrNull() != it) notices += it } }
        override fun endTrip() { ended++ }
    }

    private fun seed(dir: File, vararg around: Pair<LatLon, LatLon>) {
        val data = File(System.getenv("HOMEBUS_DATA"))
        data.listFiles()!!.filter { it.name.endsWith(".hb.gz") }.forEach { it.copyTo(File(dir, it.name)) }
        val index = TestData.walkIndex
        RandomAccessFile(File(data, "walk.bin"), "r").use { f ->
            File(dir, "walk-head").writeBytes(ByteArray(index.dataStart.toInt()).also(f::readFully))
            for ((a, b) in around) for (c in index.cellsFor(a, b)) index.range(c)?.let { r ->
                f.seek(r.first); File(dir, "walk-${c.name}").writeBytes(ByteArray((r.last - r.first + 1).toInt()).also(f::readFully))
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class, DelicateCoroutinesApi::class)
    @Test fun fromWelcomeToHomeOffline() = runBlocking {
        if (!TestData.ready) return@runBlocking
        val dir = JFiles.createTempDirectory("homebus").toFile()
        val here = TestData.bneiBrak; val home = Place("Дом", "", TestData.rehovotHome)
        seed(dir, here to here, home.pos to home.pos, LatLon(32.05, 34.78) to LatLon(32.09, 34.83), LatLon(31.88, 34.79) to LatLon(31.90, 34.82))
        val phone = FakePhone(dir)
        var now = Moment(TestData.timetable.date, 17 * 3600 + 34 * 60)
        val ui = newSingleThreadContext("ui")
        val scope = CoroutineScope(ui + SupervisorJob())
        val m = withContext(ui) { AppModel(phone, scope, clock = { now }).also { it.start() } }
        suspend fun until(what: String, ok: (AppState) -> Boolean): AppState {
            withTimeoutOrNull(30_000) { while (!ok(m.state.value)) delay(20) } ?: error("не дождались: $what; ${m.state.value.screen} ${m.state.value.route?.let { it.failed to it.loading }}")
            return m.state.value
        }
        suspend fun act(block: AppModel.() -> Unit) = withContext(ui) { m.block() }

        assertEquals(Screen.Welcome, m.state.value.screen)
        phone.fix.value = Fix(here, 8f, null)
        until("расписание") { it.data == Loading.Done && it.here != null }

        // Русский поиск без сети находит ивритские остановки
        act { openSearch(Purpose.SetHome); type("Давид Исраэль") }
        val found = until("подсказки") { it.search.results.isNotEmpty() }.search.results
        assertTrue("דוד ישראל" in found.first().name, found.first().name)
        act { choose(home) }
        act { finishWelcome() }
        val quick = until("ответ на плитке") { it.home is Quick.Leave }.home as Quick.Leave
        println("Плитка «Домой»: выход в ${clock(quick.at)}")

        act { goHome() }
        val r = until("маршрут") { s -> s.route?.options?.isNotEmpty() == true && s.route.let { it!! }.journey!!.legs.first().line.size > 2 }.route!!
        assertTrue(r.options.size >= 3)
        val j = r.journey!!
        assertTrue(j.rides.any { it.line.size > it.stops.size }, "линия по дорогам")
        assertTrue(j.legs.first().line.size > 2, "пеший путь по улицам")

        // Время идёт: опоздал — вариант исчез, вместо него следующие
        val first = r.options.minBy { it.leave }
        now = now.copy(seconds = first.leave + 120)
        until("поздний вариант убран") { s -> s.route!!.options.none { it.key == first.key } && s.route!!.options.size >= 3 }

        // Живой автобус: опаздывает на 4 минуты — выход сдвигается, вариант не пропадает
        val firstRide = m.state.value.route!!.journey!!.rides.first()
        val run = firstRide.before + firstRide.stops
        act { vehicles = { lines ->
            val at = run.zipWithNext().firstOrNull { (a, b) -> now.seconds - 240 in a.time..b.time }?.first ?: run.first()
            if (firstRide.run.line in lines) listOf(Vehicle(firstRide.run.line, now.date, firstRide.run.start, at.pos, 0f, now.date, now.seconds)) else emptyList()
        } }
        withContext(ui) { m.refreshLive() }
        assertTrue(firstRide.run in m.state.value.live, "живые данные дошли до маршрута")
        act { vehicles = { emptyList() } }; now = now.copy(seconds = now.seconds + 400); act { testTick() }
        withContext(ui) { m.refreshLive() }
        assertTrue(m.state.value.live.isEmpty(), "старые данные убраны, а не показаны как свежие")
        now = now.copy(seconds = now.seconds - 400); act { testTick() }

        // Едем: идём по линии маршрута вместе с расписанием
        act { startTrip() }
        val trip = m.state.value.trip!!.journey
        println("Едем: " + trip.legs.joinToString(" → ") { it::class.simpleName + " " + (it.seconds / 60) })
        fun at(t: Int): LatLon {
            val leg = trip.legs.lastOrNull { it.start <= t } ?: return trip.legs.first().line.first()
            val part = ((t - leg.start).toDouble() / leg.seconds.coerceAtLeast(1)).coerceIn(0.0, 1.0)
            if (leg is Leg.Ride) {
                val i = leg.stops.indexOfLast { it.time <= t }.coerceIn(0, leg.stops.size - 2)
                val a = leg.stops[i]; val b = leg.stops[i + 1]; val k = ((t - a.time).toDouble() / (b.time - a.time).coerceAtLeast(1)).coerceIn(0.0, 1.0)
                return LatLon(a.pos.lat + (b.pos.lat - a.pos.lat) * k, a.pos.lon + (b.pos.lon - a.pos.lon) * k)
            }
            val need = lengthMeters(leg.line) * if (leg is Leg.Transfer) (part * 3).coerceAtMost(1.0) else part
            var gone = 0.0
            for ((a, b) in leg.line.zipWithNext()) {
                val d = a.metersTo(b)
                if (gone + d >= need && d > 0) { val k = (need - gone) / d; return LatLon(a.lat + (b.lat - a.lat) * k, a.lon + (b.lon - a.lon) * k) }
                gone += d
            }
            return leg.line.last()
        }
        val phases = LinkedHashSet<Pair<Int, Phase>>()
        for (t in trip.leave..trip.arrive + 60 step 10) {
            now = now.copy(seconds = t)
            // Часы модели обновляются сами раз в 5 секунд, здесь подталкиваем вручную
            withContext(ui) { m.testTick() }
            phone.fix.value = Fix(at(t), 6f, null); delay(4)
            m.state.value.trip?.state?.let { phases += it.leg to it.phase }
        }
        until("приехали") { it.trip?.state?.phase == Phase.Arrived }
        println(phases); phone.notices.forEach { println("  🔔 $it") }
        assertEquals(trip.legs.indices.toList(), phases.map { it.first }.filter { it < trip.legs.size }.distinct(), "ни один шаг не пропущен")
        assertEquals(trip.rides.size, phone.buzzes.count { it == Buzz.GetOff } - 1, "«Выходи» по разу на рейс и «Приехали»")
        val walk = phone.notices.filter { it.startsWith("Иди к месту") }
        assertEquals(walk.distinct(), walk, "минуты в уведомлении не прыгают")
        assertTrue(phone.ended >= 1)
        act { endTrip() }
        assertEquals(Screen.Home, m.state.value.screen)
        // Адреса сохранились
        until("запись") { Files(phone.files).readText("saved.json")?.contains("\"welcomed\":true") == true }
        scope.cancel(); ui.close()
    }

    @Test fun readsServerAnswers() {
        val photon = """{"features":[{"geometry":{"coordinates":[34.82,32.09],"type":"Point"},"type":"Feature","properties":{"street":"בר כוכבא","housenumber":"23","city":"בני ברק","osm_id":1}}]}"""
        assertEquals("בר כוכבא 23", AddressSearch.parsePhoton(photon).single().name)
        val nominatim = """[{"lat":"32.09","lon":"34.82","name":"","display_name":"23, Бар Кохба, Бней-Брак","address":{"house_number":"23","road":"Бар Кохба","city":"Бней-Брак"}}]"""
        val p = AddressSearch.parseNominatim(nominatim).single()
        assertEquals("Бар Кохба 23" to "Бней-Брак", p.name to p.detail)
    }

    @Test fun townsAreInRightPlaces() {
        if (!TestData.ready) return
        for (t in Towns.all.filter { homebus.data.Region.Center.has(it.pos) })
            assertTrue(TestData.timetable.stopsNear(t.pos, 900.0).isNotEmpty(), "${t.name}: рядом нет остановок")
    }

    @Test fun daysRollOver() {
        assertEquals(20270101, Days.plus(20261231, 1)); assertEquals(20261231, Days.plus(20270101, -1))
        assertNotNull(Days.date(20261222))
    }
}
