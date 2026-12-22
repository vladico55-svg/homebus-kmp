package homebus.core

enum class Phase { Walk, Wait, Ride, Arrived }

/** Что сказать человеку прямо сейчас. */
data class TripState(
    val leg: Int,
    val phase: Phase,
    /** Остановок до выхода; только в транспорте. */
    val stopsLeft: Int = 0,
    val secondsLeft: Int = 0,
    val metersLeft: Int = 0,
    val alert: Alert? = null,
)

enum class Alert { GetReady, GetOff, BusSoon, Missed, Arrived }

/**
 * Ведёт по маршруту. Чистая логика без телефона: на вход время и место, на выход — состояние.
 * Поэтому всю поездку можно проверить автоматически.
 */
class TripEngine(val journey: Journey) {
    private var leg = 0
    private var ridePosition = 0
    private var waiting = false
    private var atStopSince = -1
    private var lastFix = -1
    private val told = HashSet<String>()

    private var lastHere: LatLon? = null
    private var live: Live = emptyMap()

    /** [fix] — новая точка GPS или null, если просто прошло время. */
    fun update(now: Int, fix: LatLon?, live: Live = emptyMap()): TripState {
        this.live = live
        if (fix != null) { lastFix = now; lastHere = fix }
        val gps = lastFix >= 0 && now - lastFix < GPS_TRUST
        // Между точками считаем, что человек там же: числа не должны прыгать
        val here = if (gps) lastHere else null
        while (true) {
            val step = journey.legs.getOrNull(leg) ?: return TripState(journey.legs.size, Phase.Arrived, alert = once("end", Alert.Arrived))
            val state = when (step) {
                is Leg.Walk -> walk(step, now, here, gps)
                is Leg.Transfer -> transfer(step, now, here, gps)
                is Leg.Ride -> ride(step, now, here, gps)
            }
            if (state != null) return state
            leg++; ridePosition = 0; waiting = false; atStopSince = -1
        }
    }

    private fun walk(s: Leg.Walk, now: Int, here: LatLon?, gps: Boolean): TripState? {
        val target = s.line.last()
        val next = journey.legs.getOrNull(leg + 1) as? Leg.Ride
        if (next != null) return approach(next, target, s.line, s.meters, s.seconds, now, here, gps)
        val left = metersAlong(s.line, here, s.meters)
        if (here != null && here.metersTo(target) < ARRIVE_RADIUS) return null
        if (!gps && now >= s.end) return null
        return TripState(leg, Phase.Walk, secondsLeft = secondsFor(left, s), metersLeft = left)
    }

    private fun transfer(s: Leg.Transfer, now: Int, here: LatLon?, gps: Boolean): TripState? {
        val next = journey.legs[leg + 1] as Leg.Ride
        return approach(next, s.to.pos, s.line, s.meters, s.seconds, now, here, gps)
    }

    /** Дойти до остановки, дождаться и заметить, что человек уже поехал. */
    private fun approach(next: Leg.Ride, stop: LatLon, line: List<LatLon>, meters: Int, seconds: Int, now: Int, here: LatLon?, gps: Boolean): TripState? {
        val bus = live[next.run]
        val due = next.start + (bus?.delay ?: 0)
        val untilBus = due - now
        val distance = here?.metersTo(stop)
        if (distance != null) {
            if (distance < STOP_RADIUS) { waiting = true; if (atStopSince < 0) atStopSince = now }
            // Уехал от остановки вдоль маршрута примерно в срок — значит, сел
            val along = nearestOnLine(here, next.line)
            val rolled = along != null && along.meters < 80 && lengthMeters(cutLine(next.line, OnLine(0, 0.0, next.line[0], 0.0), along)) > 150
            if (waiting && rolled && distance > 150 && untilBus < 180) return null
        } else if (!gps) {
            if (untilBus <= 0) return null
            if (untilBus < seconds / 4 || meters < 30) waiting = true
        }
        // Живые данные видят, что автобус уже проехал остановку, а человек ещё на ней
        val passed = bus != null && bus.departed && bus.stopsAway < 0 && bus.pos.metersTo(next.board.pos) > 250 && now > next.start - 120
        if (passed && here != null && bus!!.pos.metersTo(here) < 150 && distance!! > 100) return null // едет в этом самом автобусе
        if (passed || now > due + MISSED_AFTER) return TripState(leg, if (waiting) Phase.Wait else Phase.Walk, secondsLeft = untilBus, alert = once("missed$leg", Alert.Missed))
        if (waiting) {
            val alert = if (untilBus in 0..120) once("soon$leg", Alert.BusSoon) else null
            return TripState(leg, Phase.Wait, secondsLeft = untilBus, alert = alert)
        }
        val left = metersAlong(line, here, meters)
        return TripState(leg, Phase.Walk, secondsLeft = untilBus, metersLeft = left)
    }

    private fun ride(s: Leg.Ride, now: Int, here: LatLon?, gps: Boolean): TripState? {
        val last = s.stops.size - 1
        val passed = if (here != null) {
            val stopsLine = s.stops.map { it.pos }
            val direct = s.stops.indices.filter { it >= ridePosition && here.metersTo(s.stops[it].pos) < 70 }.maxOrNull()
            val seg = nearestOnLine(here, stopsLine, ridePosition, minOf(ridePosition + 4, last - 1))
            maxOf(ridePosition, direct ?: 0, seg?.takeIf { it.meters < 600 }?.segment ?: 0)
        } else if (!gps) s.stops.indexOfLast { it.time <= now }.coerceAtLeast(ridePosition) else ridePosition
        ridePosition = passed.coerceAtMost(last)
        val left = last - ridePosition
        if (left == 0) {
            if (here == null && !gps) return null
            if (atStopSince < 0) atStopSince = now
            // Вышел и отошёл — или стоит на остановке уже полминуты
            val off = here == null || here.metersTo(s.alight.pos) > 45 || now - atStopSince > 30
            if (off && "off$leg" in told) return null
            return TripState(leg, Phase.Ride, 0, alert = once("off$leg", Alert.GetOff))
        }
        return TripState(leg, Phase.Ride, left, (s.end + (live[s.run]?.delay ?: 0) - now).coerceAtLeast(0),
            alert = if (left == 1) once("ready$leg", Alert.GetReady) else null)
    }

    private fun metersAlong(line: List<LatLon>, here: LatLon?, meters: Int): Int =
        if (here == null) meters else {
            val at = nearestOnLine(here, line)
            (lengthMeters(remainingLine(line, here)) + (at?.meters ?: 0.0)).toInt()
        }

    private fun secondsFor(left: Int, s: Leg.Walk) = if (s.meters <= 0) 0 else (left.toDouble() / s.meters * s.seconds).toInt()
    private fun once(id: String, a: Alert) = if (told.add(id)) a else null

    companion object {
        const val STOP_RADIUS = 45.0
        const val ARRIVE_RADIUS = 35.0
        const val MISSED_AFTER = 5 * 60
        const val GPS_TRUST = 90
    }
}
