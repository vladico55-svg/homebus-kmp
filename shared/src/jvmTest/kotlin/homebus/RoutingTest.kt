package homebus

import homebus.core.*
import kotlin.random.Random
import kotlin.system.measureTimeMillis
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RoutingTest {
    private val pairs = with(TestData) {
        listOf(
            "Реховот→Бней-Брак" to (rehovotHome to bneiBrak), "Бней-Брак→Реховот" to (bneiBrak to rehovotHome),
            "Билу→дом" to (biluCenter to rehovotHome), "дом→Билу" to (rehovotHome to biluCenter),
            "Реховот→Тель-Авив" to (rehovotHome to telAvivCenter), "Тель-Авив→Реховот" to (telAvivCenter to rehovotHome),
            "Реховот→Бат-Ям" to (rehovotHome to batYam), "Бат-Ям→Реховот" to (batYam to rehovotHome),
            "Реховот→аэропорт" to (rehovotHome to airport), "аэропорт→Реховот" to (airport to rehovotHome),
            "Реховот→Ришон" to (rehovotHome to rishon), "Ришон→Холон" to (rishon to holon),
            "Холон→Петах-Тиква" to (holon to petahTikva), "Петах-Тиква→Раанана" to (petahTikva to raanana),
            "Раанана→Тель-Авив" to (raanana to telAvivCenter), "Нетания→Тель-Авив" to (netanya to telAvivCenter),
            "Тель-Авив→Нетания" to (telAvivCenter to netanya), "Нес-Циона→Бней-Брак" to (nessZiona to bneiBrak),
            "Билу→Ришон" to (biluCenter to rishon), "Бат-Ям→Бней-Брак" to (batYam to bneiBrak),
        )
    }

    @Test fun twentyReferenceTrips() {
        if (!TestData.ready) return
        val planner = Planner(TestData.timetable)
        val now = 17 * 3600 + 34 * 60
        for ((name, p) in pairs) {
            val list: List<Journey>
            val ms = measureTimeMillis { list = planner.plan(p.first, p.second, When.Now, now) }
            println("$name (${ms} мс, ${list.size})")
            list.forEachIndexed { i, j ->
                println("  ${if (i == Planner.best(list)) "*" else " "} ${clock(j.leave)}–${clock(j.arrive)} ${j.seconds / 60} мин: " +
                    j.legs.joinToString(" ") { l -> when (l) { is Leg.Walk -> "пеш${l.seconds / 60}"; is Leg.Transfer -> "пер${l.seconds / 60}"; is Leg.Ride -> "[${l.mode} ${l.number}]" } })
                check(j, now)
            }
            assertTrue(list.count { !it.walkOnly } >= 3, "$name: вариантов ${list.size}")
            assertTrue(list.size <= 6)
        }
    }

    private fun check(j: Journey, now: Int) {
        assertTrue(j.leave >= now)
        j.legs.zipWithNext { a, b -> assertTrue(a.end <= b.start, "шаги пересекаются") }
        j.legs.filterIsInstance<Leg.Ride>().forEach { r -> r.stops.zipWithNext { a, b -> assertTrue(a.time <= b.time) } }
        assertTrue(j.transfers <= 3)
    }

    @Test fun arriveByIsRespected() {
        if (!TestData.ready) return
        val planner = Planner(TestData.timetable)
        val nine = 9 * 3600
        val list = planner.plan(TestData.rehovotHome, TestData.bneiBrak, When.ArriveBy(nine), 6 * 3600)
        list.forEach { println("к 9:00: ${clock(it.leave)}–${clock(it.arrive)} ${it.key}") }
        assertTrue(list.isNotEmpty())
        assertTrue(list.all { it.arrive <= nine })
        assertTrue(list.maxOf { it.arrive } > nine - 1800, "слишком рано")
    }

    /** RAPTOR сверяется с простым независимым перебором (связи по времени). */
    @Test fun sameAnswerAsIndependentSearch() {
        if (!TestData.ready) return
        val tt = TestData.timetable
        val rules = WalkingRules()
        val raptor = Raptor(tt, rules)
        val rnd = Random(5)
        var compared = 0
        repeat(40) {
            val a = LatLon(31.85 + rnd.nextDouble() * 0.35, 34.76 + rnd.nextDouble() * 0.12)
            val b = LatLon(31.85 + rnd.nextDouble() * 0.35, 34.76 + rnd.nextDouble() * 0.12)
            val from = tt.stopsNear(a, 1200.0).map { (s, d) -> s to rules.seconds(d) }
            val to = tt.stopsNear(b, 1200.0).associate { (s, d) -> s to rules.seconds(d) }
            if (from.isEmpty() || to.isEmpty()) return@repeat
            val t = 7 * 3600 + rnd.nextInt(12 * 3600)
            val fast = raptor.search(from, to, t).lastOrNull()?.let { r ->
                val ride = r.legs.last() as RawLeg.Ride
                tt.patterns[ride.pattern].time(ride.trip, ride.alight) + r.egress.second
            }
            val slow = Reference(tt, rules).search(from, to, t)
            assertEquals(slow, fast, "поездка $it")
            compared++
        }
        println("Сверено с независимым поиском: $compared поездок")
        assertTrue(compared > 25)
    }

    @Test fun walkingPathFollowsStreets() {
        if (!TestData.ready) return
        val a = TestData.rehovotHome; val b = LatLon(31.8925, 34.8110)
        val net: WalkNet; val load = measureTimeMillis { net = TestData.walkNet(a, b) }
        val path: WalkNet.Path?; val ms = measureTimeMillis { path = net.route(a, b) }
        assertNotNull(path)
        val straight = a.metersTo(b)
        println("Пешком: ${path.meters.toInt()} м, по прямой ${straight.toInt()} м, точек ${path.line.size}, загрузка $load мс, поиск $ms мс")
        assertTrue(path.meters in straight..straight * 1.8)
        assertTrue(path.line.size > 8)
        val same = net.route(a, LatLon(a.lat + 0.0002, a.lon))
        assertNotNull(same); assertTrue(same.meters < 200)
    }

    @Test fun ridesFollowOfficialLines() {
        if (!TestData.ready) return
        val planner = Planner(TestData.timetable)
        var shaped = 0; var all = 0
        for ((_, p) in pairs) for (j in planner.plan(p.first, p.second, When.Now, 10 * 3600)) for (r in j.rides) {
            val s = planner.withShape(r, TestData.shapes); all++
            if (s !== r) { shaped++; assertTrue(s.line.last().metersTo(r.alight.pos) < 450) }
        }
        println("Линии по дорогам: $shaped из $all")
        assertTrue(shaped > all * 0.9)
    }

    /** Маршрут всегда целиком в свободном окне карты, при любом повороте. */
    @Test fun cameraShowsWholeRoute() {
        val pts = listOf(TestData.bneiBrak, TestData.telAvivCenter, TestData.rehovotHome)
        for (b in listOf(0.0, 30.0, -45.0)) {
            val f = homebus.ui.fit(pts, b, 140.0, 600.0)
            val k = 512 * Math.pow(2.0, f.zoom); val a = Math.toRadians(b)
            fun merc(p: LatLon) = (p.lon + 180) / 360 to 0.5 - Math.log(Math.tan(Math.PI / 4 + Math.toRadians(p.lat) / 2)) / (2 * Math.PI)
            val (cx, cy) = merc(f.center)
            val screen = pts.map { p -> val (x, y) = merc(p); val dx = (x - cx) * k; val dy = (y - cy) * k; (dx * Math.cos(a) + dy * Math.sin(a)) to (-dx * Math.sin(a) + dy * Math.cos(a)) }
            assertTrue(screen.all { Math.abs(it.first) <= 70.01 && Math.abs(it.second) <= 300.01 }, "поворот $b: $screen")
            assertTrue(screen.any { Math.abs(it.first) > 69 || Math.abs(it.second) > 299 }, "мелко")
        }
    }

    @Test fun russianNamesFindHebrewStops() {
        val e = { s: String -> NameSearch.Entry(s) }
        assertTrue(NameSearch.match("Бар Кохба", e("ז'בוטינסקי/בר כוכבא")) > 0)
        assertTrue(NameSearch.match("Герцль", e("הרצל/ביל\"ו")) > 0)
        assertTrue(NameSearch.match("Жаботинский", e("ז'בוטינסקי/בר כוכבא")) > 0)
        assertTrue(NameSearch.match("Вейцман", e("ויצמן/הרצל")) > 0)
        assertTrue(NameSearch.match("בר כוכבא", e("בר כוכבא/הרצל")) == 100)
        assertEquals(0, NameSearch.match("Реховот", e("בר כוכבא")))
        if (!TestData.ready) return
        for (q in listOf("Бар Кохба", "Герцль", "Вейцман", "Ковнер", "Билу Центр", "Давид Исраэль", "Бен Гурион", "Арлозоров", "Жаботинский")) {
            val hits = TestData.timetable.stopName.distinct().map { it to NameSearch.match(q, e(it)) }.filter { it.second > 0 }.sortedByDescending { it.second }
            println("$q: ${hits.size} → ${hits.take(4).map { it.first }}")
        }
    }
}

/** Независимая проверка: перебор всех переездов в порядке времени, по кругам. Медленно, но просто. */
private class Reference(val tt: Timetable, val rules: WalkingRules) {
    fun search(from: List<Pair<Int, Int>>, to: Map<Int, Int>, t: Int): Int? {
        // ready[остановка][предыдущий был поездом]
        var ready = HashMap<Int, IntArray>()
        for ((s, w) in from) ready[s] = intArrayOf(t + w, t + w)
        var best = Int.MAX_VALUE
        for (k in 1..Raptor.MAX_RIDES) {
            val arr = HashMap<Int, IntArray>()
            for (p in tt.patterns) {
                val rail = tt.isRail(p)
                if (p.stops.none { it in ready }) continue
                for (trip in 0 until p.trips) {
                    var on = false
                    for (pos in 0 until p.size) {
                        val s = p.stops[pos]; val time = p.time(trip, pos)
                        if (on && p.canAlight(pos)) { val a = arr.getOrPut(s) { intArrayOf(BIG, BIG) }; val i = if (rail) 1 else 0; if (time < a[i]) a[i] = time }
                        val r = ready[s]
                        if (!on && r != null && p.canBoard(pos)) {
                            val same = r[if (rail) 1 else 0]; val other = r[if (rail) 0 else 1]
                            on = if (k == 1) same + rules.firstBoardBuffer <= time
                            else same + rules.transferBuffer <= time || other + rules.modeChangeBuffer <= time
                        }
                    }
                }
            }
            for ((s, w) in to) arr[s]?.let { best = minOf(best, it.min() + w) }
            val next = HashMap<Int, IntArray>()
            fun put(s: Int, v: Int, i: Int) { val a = next.getOrPut(s) { intArrayOf(BIG, BIG) }; if (v < a[i]) a[i] = v }
            for ((s, a) in arr) for (i in 0..1) if (a[i] < BIG) {
                put(s, a[i], i)
                val reach = if (tt.railStop[s]) rules.railTransferMeters else rules.transferMeters
                for ((q, d) in tt.stopsNear(tt.position(s), rules.railTransferMeters))
                    if (q != s && (d <= reach || tt.railStop[q])) put(q, a[i] + rules.seconds(d), i)
            }
            ready = next
        }
        return best.takeIf { it < Int.MAX_VALUE }
    }
    private companion object { const val BIG = Int.MAX_VALUE / 2 }
}
