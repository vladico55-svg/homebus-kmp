package homebus

import homebus.core.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class TripEngineTest {
    private fun p(m: Int) = LatLon(31.9 + m / 111_320.0, 34.8)
    private fun journey(): Journey {
        val stops = listOf(300, 800, 1300, 1800, 2300).mapIndexed { i, m -> StopPoint(100 + i, "ост$i", p(m), 1000 + i * 90) }
        val second = listOf(2300, 4300, 6300).mapIndexed { i, m -> StopPoint(104 + i, "вок$i", p(m), 1700 + i * 200) }
        return Journey(20261222, listOf(
            Leg.Walk(600, 860, listOf(p(0), p(300)), 300, stops[0]),
            Leg.Ride(Mode.Bus, "66", "конец", stops, stops.map { it.pos }),
            Leg.Transfer(1360, 1700, listOf(p(2300), p(2300)), 0, stops[4], second[0]),
            Leg.Ride(Mode.Train, "7", "конец", second, second.map { it.pos }),
            Leg.Walk(2100, 2360, listOf(p(6300), p(6600)), 300, null),
        ), p(6600))
    }

    /** Полная поездка с GPS: все фазы по порядку и каждое предупреждение ровно один раз. */
    @Test fun wholeTripWithGps() {
        val e = TripEngine(journey())
        val route = { t: Int -> when {
            t < 860 -> (t - 600) * 300 / 260
            t < 1000 -> 300
            t < 1360 -> 300 + (t - 1000) * 2000 / 360
            t < 1700 -> 2300
            t < 2100 -> 2300 + (t - 1700) * 10
            else -> minOf(6600, 6300 + (t - 2100) * 300 / 260)
        } }
        val phases = mutableListOf<Pair<Int, Phase>>(); val alerts = mutableListOf<Alert>()
        for (t in 600..2500 step 5) {
            val s = e.update(t, p(route(t)))
            if (phases.lastOrNull() != s.leg to s.phase) phases += s.leg to s.phase
            s.alert?.let { alerts += it }
        }
        println(phases); println(alerts)
        assertEquals(listOf(0 to Phase.Walk, 0 to Phase.Wait, 1 to Phase.Ride, 2 to Phase.Wait, 3 to Phase.Ride, 4 to Phase.Walk, 5 to Phase.Arrived), phases)
        assertEquals(listOf(Alert.BusSoon, Alert.GetReady, Alert.GetOff, Alert.BusSoon, Alert.GetReady, Alert.GetOff, Alert.Arrived), alerts)
    }

    @Test fun wholeTripWithoutGps() {
        val e = TripEngine(journey()); var last: TripState? = null
        val phases = LinkedHashSet<Int>()
        for (t in 600..2500 step 5) { last = e.update(t, null); phases += last.leg }
        assertEquals(Phase.Arrived, assertNotNull(last).phase)
        assertEquals(setOf(0, 1, 2, 3, 4, 5), phases)
    }

    @Test fun lateBusIsReportedNotSkipped() {
        val e = TripEngine(journey())
        for (t in 600..860 step 5) e.update(t, p((t - 600) * 300 / 260))
        val alerts = (860..1400 step 5).mapNotNull { e.update(it, p(300)).alert }
        assertTrue(Alert.Missed in alerts, "стоит на остановке, автобуса нет")
        assertEquals(Phase.Wait, e.update(1405, p(300)).phase)
        // Автобус всё-таки пришёл позже — программа это замечает
        var s = e.update(1410, p(300))
        for (i in 0..20) s = e.update(1420 + i * 5, p(300 + i * 40))
        assertEquals(1 to Phase.Ride, s.leg to s.phase)
    }

    @Test fun countsStopsDown() {
        val e = TripEngine(journey())
        for (t in 600..990 step 5) e.update(t, p(minOf(300, (t - 600) * 300 / 260)))
        val seen = (1000..1355 step 5).map { e.update(it, p(300 + (it - 1000) * 2000 / 360)) }.filter { it.phase == Phase.Ride }.map { it.stopsLeft }.distinct()
        assertEquals(listOf(4, 3, 2, 1, 0), seen.sortedDescending()); assertEquals(seen.sortedDescending(), seen)
    }
}
