package homebus.core

import kotlin.math.abs

/** Машина на линии, как её передал перевозчик. Времена — секунды от полуночи дня [date]. */
data class Vehicle(
    val line: Int, val date: Int, val start: Int, val pos: LatLon,
    val bearing: Float, val recordedDate: Int, val recorded: Int,
)

/** Рейс: линия и время отправления с первой остановки. Так его называет и расписание, и живые данные. */
data class RunId(val line: Int, val start: Int)

/** Что известно о рейсе прямо сейчас. */
data class LiveRide(
    val pos: LatLon, val bearing: Float,
    /** Опоздание в секундах; меньше нуля — едет раньше расписания. */
    val delay: Int,
    /** Когда получена точка: секунды от полуночи дня поездки. */
    val at: Int,
    /** Сколько остановок осталось до посадки; 0 — подъезжает; меньше нуля — уже проехал её. */
    val stopsAway: Int,
    val departed: Boolean,
)

typealias Live = Map<RunId, LiveRide>

/** Разбирает снимок SIRI: несколько мегабайт текста по всей стране, поэтому берём только нужные линии и без лишних объектов. */
object SiriSnapshot {
    fun read(text: String, lines: Set<Int>): List<Vehicle> {
        val out = ArrayList<Vehicle>()
        var at = text.indexOf(MARK)
        while (at >= 0) {
            val end = text.indexOf(MARK, at + MARK.length).let { if (it < 0) text.length else it }
            val line = value(text, "\"LineRef\"", at, end)?.toIntOrNull()
            if (line != null && line in lines) vehicle(text, at, end, line)?.let { out += it }
            at = if (end == text.length) -1 else end
        }
        return out
    }

    private fun vehicle(t: String, from: Int, to: Int, line: Int): Vehicle? {
        val recorded = value(t, MARK, from, to) ?: return null
        val start = value(t, "\"OriginAimedDepartureTime\"", from, to) ?: return null
        val lat = value(t, "\"Latitude\"", from, to)?.toDoubleOrNull() ?: return null
        val lon = value(t, "\"Longitude\"", from, to)?.toDoubleOrNull() ?: return null
        if (lat !in 29.0..34.0 || lon !in 34.0..36.0) return null
        return Vehicle(line, day(start) ?: return null, second(start) ?: return null, LatLon(lat, lon),
            value(t, "\"Bearing\"", from, to)?.toFloatOrNull() ?: 0f, day(recorded) ?: return null, second(recorded) ?: return null)
    }

    /** Время записано как 2026-12-22T16:46:03+02:00 — уже по Израилю. */
    private fun day(s: String): Int? = if (s.length < 19) null else (s.substring(0, 4) + s.substring(5, 7) + s.substring(8, 10)).toIntOrNull()
    private fun second(s: String): Int? {
        val h = s.substring(11, 13).toIntOrNull() ?: return null
        val m = s.substring(14, 16).toIntOrNull() ?: return null
        val c = s.substring(17, 19).toIntOrNull() ?: return null
        return h * 3600 + m * 60 + c
    }

    private fun value(t: String, key: String, from: Int, to: Int): String? {
        val k = t.indexOf(key, from)
        if (k < 0 || k >= to) return null
        val a = t.indexOf('"', k + key.length)
        val b = if (a < 0) -1 else t.indexOf('"', a + 1)
        return if (b < 0 || b > to) null else t.substring(a + 1, b)
    }

    private const val MARK = "\"RecordedAtTime\""
}

/**
 * Сопоставляет машину с рейсом и считает опоздание: где она должна быть по расписанию и где есть.
 * null — данные старые или машина далеко от маршрута: лучше ничего не показать, чем обмануть.
 */
fun liveRide(ride: Leg.Ride, v: Vehicle, recorded: Int, now: Int): LiveRide? {
    val age = now - recorded
    if (age > LIVE_TRUST || age < -120) return null
    val stops = ride.before + ride.stops
    if (stops.size < 2) return null
    val board = ride.before.size
    val origin = stops.first()
    if (v.pos.metersTo(origin.pos) < 250 && recorded <= origin.time + 60)
        return LiveRide(v.pos, v.bearing, maxOf(0, now - origin.time), recorded, board, departed = false)

    var best: Triple<Double, Int, Double>? = null // цена, место, расписание
    for (i in 0 until stops.size - 1) {
        val near = nearestOnLine(v.pos, listOf(stops[i].pos, stops[i + 1].pos)) ?: continue
        // Между дальними остановками дорога сильно уходит от прямой
        val room = 350 + stops[i].pos.metersTo(stops[i + 1].pos) * 0.35
        if (near.meters > room) continue
        val planned = stops[i].time + (stops[i + 1].time - stops[i].time) * near.fraction
        // Маршрут может пройти рядом дважды: выбираем то место, где опоздание правдоподобнее
        val cost = near.meters + abs(recorded - planned) * 0.3
        if (best == null || cost < best.first) best = Triple(cost, i, planned)
    }
    val (_, segment, planned) = best ?: return null
    val delay = (recorded - planned).toInt()
    if (delay !in -900..5400) return null
    return LiveRide(v.pos, v.bearing, delay, recorded, board - segment - 1, departed = true)
}

const val LIVE_TRUST = 6 * 60

/** Насколько сдвинуть выход из дома: автобус может нагнать опоздание, поэтому берём не всё. */
fun safeShift(delay: Int): Int = if (delay > 0) (delay * 0.6).toInt() / 60 * 60 else delay

fun Journey.leave(live: Live): Int = leave + (rides.firstOrNull()?.let { live[it.run] }?.let { safeShift(it.delay) } ?: 0)

/** Приезд с поправкой на последний рейс, о котором есть живые данные. */
fun Journey.arrive(live: Live): Int = arrive + (rides.lastOrNull()?.let { live[it.run]?.delay } ?: 0).coerceAtLeast(-120)

/** Первая пересадка, на которую опоздавший рейс не успевает, или null. */
fun Journey.brokenTransfer(live: Live, fromLeg: Int = 0): Int? = legs.indices.firstOrNull { i ->
    val t = legs[i] as? Leg.Transfer ?: return@firstOrNull false
    if (i < fromLeg) return@firstOrNull false
    val a = legs[i - 1] as Leg.Ride; val b = legs[i + 1] as Leg.Ride
    val late = live[a.run]?.delay ?: return@firstOrNull false
    val walk = (t.meters / WalkingRules().metersPerSecond).toInt()
    a.end + late + walk > b.start + maxOf(0, live[b.run]?.delay ?: 0) + 30
}
