package homebus

import homebus.core.*
import homebus.data.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class LiveTest {
    private fun p(m: Int) = LatLon(31.9 + m / 111_320.0, 34.8)
    /** Десять остановок через 500 м и 2 минуты; человек садится на пятой. */
    private val all = List(10) { StopPoint(it, "о$it", p(it * 500), 36_000 + it * 120) }
    private val ride = Leg.Ride(Mode.Bus, "66", "", all.drop(5), all.drop(5).map { it.pos }, RunId(77, 36_000), all.take(5))
    private fun v(m: Int, at: Int) = Vehicle(77, 20261222, 36_000, p(m), 0f, 20261222, at)
    private fun live(m: Int, at: Int, now: Int = at + 40) = liveRide(ride, v(m, at), at, now)

    @Test fun delayAndDistance() {
        // На 1000-м метре должен быть через 4 минуты после старта, а он там через 9
        val late = assertNotNull(live(1000, 36_000 + 540))
        assertEquals(300, late.delay); assertTrue(late.stopsAway in 2..3); assertTrue(late.departed)
        assertEquals(0, assertNotNull(live(1000, 36_240)).delay)
        assertTrue(assertNotNull(live(3000, 36_720)).stopsAway < 0, "уже проехал")
        assertFalse(assertNotNull(live(0, 35_900)).departed)
    }

    @Test fun oldOrStrangeDataIsNotShown() {
        assertNull(live(1000, 36_240, now = 36_240 + 700), "старое")
        assertNull(liveRide(ride, v(1000, 36_240).copy(pos = LatLon(32.5, 35.1)), 36_240, 36_260), "далеко от маршрута")
        assertNull(live(1000, 36_240, now = 36_000), "из будущего")
    }

    @Test fun readsSnapshotTolerantly() {
        val t = """{"Siri": {"x": [{"RecordedAtTime": "2026-12-22T16:46:03+02:00", "MonitoredVehicleJourney": {"LineRef": "77", "OriginAimedDepartureTime":"2026-12-22T15:45:00+02:00", "VehicleLocation": {"Longitude": "34.828971", "Latitude": "32.033336"}, "Bearing": "182"}},
            {"RecordedAtTime": "2026-12-22T16:46:03+02:00", "MonitoredVehicleJourney": {"LineRef": "78", "OriginAimedDepartureTime": "2026-12-22T15:45:00+02:00"}},
            {"RecordedAtTime": "2026-12-22T16:46:09+02:00", "MonitoredVehicleJourney": {"LineRef": "77", "OriginAimedDepartureTime": "2026-12-22T15:55:00+02:00"}}]}}"""
        val one = SiriSnapshot.read(t, setOf(77)).single()
        assertEquals(15 * 3600 + 45 * 60, one.start); assertEquals(16 * 3600 + 46 * 60 + 3, one.recorded); assertEquals(20261222, one.date)
        assertTrue(SiriSnapshot.read("", setOf(1)).isEmpty())
        assertEquals("2026/12/22/14/46", LiveFeed.path(java.time.Instant.parse("2026-12-22T14:46:30Z").epochSecond / 60))
    }

    @Test fun missedByLiveData() {
        val j = Journey(20261222, listOf(Leg.Walk(36_300, 36_540, listOf(p(2400), p(2500)), 100, all[5]), ride), p(4500))
        val e = TripEngine(j)
        e.update(36_550, p(2500))
        val gone = mapOf(ride.run to LiveRide(p(3200), 0f, -100, 36_590, -2, true))
        assertEquals(Alert.Missed, e.update(36_600, p(2500), gone).alert)
        // Опоздание сдвигает ожидание, а не считается пропуском
        val e2 = TripEngine(j); e2.update(36_550, p(2500))
        val late = e2.update(36_600 + 400, p(2500), mapOf(ride.run to LiveRide(p(1000), 0f, 600, 36_960, 3, true)))
        assertNull(late.alert); assertEquals(200, late.secondsLeft)
    }

    /** С настоящим интернетом: сколько рейсов из настоящих маршрутов находятся на карте. Включается переменной HOMEBUS_LIVE. */
    @Test fun realBusesRightNow() = runBlocking {
        if (!TestData.ready || System.getenv("HOMEBUS_LIVE") == null) return@runBlocking
        val now = Days.now(); val tt = TestData.timetable
        if (tt.date != now.date) { println("расписание на другой день"); return@runBlocking }
        val feed = LiveFeed(Download(HttpClient(OkHttp)), { b -> org.brotli.dec.BrotliInputStream(b.inputStream()).use { it.readBytes() } })
        val planner = Planner(tt)
        val trips = with(TestData) { listOf(bneiBrak to rehovotHome, telAvivCenter to rehovotHome, rehovotHome to telAvivCenter, holon to petahTikva, rishon to holon, batYam to bneiBrak) }
        val rides = trips.flatMap { planner.plan(it.first, it.second, When.Now, now.seconds) }.flatMap { it.rides }.distinctBy { it.run }.filter { it.run.start < now.seconds }
        val t0 = System.nanoTime(); val all = feed.vehicles(rides.map { it.run.line }.toSet()); println("скачать и разобрать: ${(System.nanoTime() - t0) / 1_000_000} мс, машин ${all.size}")
        var hit = 0
        for (r in rides) {
            val l = all.filter { it.line == r.run.line && it.start == r.run.start }.mapNotNull { liveRide(r, it, it.recorded, now.seconds) }.maxByOrNull { it.at }
            if (l != null) hit++
            println("  ${r.mode} ${r.number} с ${clock(r.run.start)}, посадка ${clock(r.start)}: " + (l?.let { "опоздание ${it.delay / 60} мин, до посадки ${it.stopsAway} ост., точке ${now.seconds - it.at} с, выехал ${it.departed}" } ?: "нет данных"))
        }
        println("Живых рейсов: $hit из ${rides.size}")
    }
}
