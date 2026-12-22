package homebus.core

sealed interface When {
    data object Now : When
    data class LeaveAt(val seconds: Int) : When
    data class ArriveBy(val seconds: Int) : When
}

/** Собирает из поиска 3–5 вариантов, которые человеку действительно подходят. */
class Planner(private val tt: Timetable, val rules: WalkingRules = WalkingRules()) {
    private val raptor = Raptor(tt, rules)

    fun plan(from: LatLon, to: LatLon, time: When, now: Int, want: Int = 5): List<Journey> {
        val walk = walkOnly(from, to, startOf(time, now, from, to))
        val start = stopsAround(from); val goal = stopsAround(to).toMap()
        if (start.isEmpty() || goal.isEmpty()) return listOfNotNull(walk)
        val found = LinkedHashMap<String, Journey>()

        // Больше двух пересадок — только когда иначе не доехать
        val rides = if (raptor.search(start, goal, startOf(time, now, from, to), 3).isEmpty()) Raptor.MAX_RIDES else 3

        fun collect(from0: Int, until: Int, limit: Int, runs: Int, accept: (Journey) -> Boolean) {
            var t = from0
            repeat(runs) {
                if (t > until || prune(found.values, walk).size >= limit) return
                val js = raptor.search(start, goal, t, rides).map { build(it, from, to) }
                if (js.isEmpty()) return
                js.filter { it.leave >= from0 && accept(it) }.forEach { found.getOrPut(it.key) { it } }
                // Самый быстрый вариант — последний; дальше ищем то, что отправляется после него
                t = maxOf(t, js.last().leave) + 60
            }
        }
        when (time) {
            When.Now -> collect(now, now + HORIZON, want, 30) { true }
            is When.LeaveAt -> collect(time.seconds, time.seconds + HORIZON, want, 30) { true }
            is When.ArriveBy -> {
                val probe = raptor.search(start, goal, time.seconds - 7200).lastOrNull()?.let { build(it, from, to) }
                val need = probe?.seconds ?: 5400
                val earliest = maxOf(time.seconds - need * 2 - 2400, now)
                collect(earliest, time.seconds, Int.MAX_VALUE, 45) { it.arrive <= time.seconds }
            }
        }
        val good = prune(found.values, walk)
        val chosen = if (time is When.ArriveBy) good.sortedByDescending { it.leave }.take(want) else good.take(want)
        val walkFits = walk != null && (chosen.isEmpty() || walk.seconds <= 45 * 60)
        return (chosen + listOfNotNull(walk.takeIf { walkFits })).distinctBy { it.key }
            .sortedWith(compareBy({ it.walkOnly && walk!!.seconds > 15 * 60 }, { it.leave }, { it.arrive }))
    }

    private fun startOf(time: When, now: Int, from: LatLon, to: LatLon) = when (time) {
        When.Now -> now
        is When.LeaveAt -> time.seconds
        is When.ArriveBy -> time.seconds - rules.seconds(from.metersTo(to))
    }

    private fun walkOnly(from: LatLon, to: LatLon, start: Int): Journey? {
        val d = from.metersTo(to)
        if (d > 6000) return null
        val end = start + rules.seconds(d)
        return Journey(tt.date, listOf(Leg.Walk(start, end, listOf(from, to), (d * rules.detour).toInt(), null)), to)
    }

    /** Убирает варианты, которые хуже другого во всём: выйти раньше, приехать позже и не проще. */
    private fun prune(all: Collection<Journey>, walk: Journey?): List<Journey> = all.filter { a ->
        val slowerThanWalking = walk != null && a.seconds >= walk.seconds
        !slowerThanWalking && all.none { b -> b !== a && dominates(b, a) }
    }.sortedBy { it.leave }

    private fun dominates(b: Journey, a: Journey): Boolean {
        val ease = { j: Journey -> j.transfers * TRANSFER_COST + j.walkSeconds / 2 }
        val notWorse = b.leave >= a.leave && b.arrive <= a.arrive
        if (notWorse && ease(b) <= ease(a) + 180) return b.leave > a.leave || b.arrive < a.arrive || ease(b) < ease(a) || b.key < a.key
        // Уверенность важнее скорости: пара сэкономленных минут не стоит лишней пересадки
        return b.leave >= a.leave - 120 && b.transfers < a.transfers && b.arrive <= a.arrive + 300
    }

    private fun stopsAround(p: LatLon): List<Pair<Int, Int>> {
        val near = tt.stopsNear(p, rules.railAccessMeters)
        fun within(m: Double) = near.filter { (s, d) -> d <= m || tt.railStop[s] }
        return within(rules.accessMeters).ifEmpty { near }.map { (s, d) -> s to rules.seconds(d) }
    }

    private fun stop(s: Int, time: Int) = StopPoint(tt.stopCode[s], tt.stopName[s], tt.position(s), time)

    private fun build(raw: RawJourney, from: LatLon, to: LatLon): Journey {
        val legs = ArrayList<Leg>()
        val first = raw.legs.first() as RawLeg.Ride
        val firstTime = tt.patterns[first.pattern].time(first.trip, first.board)
        val (accessStop, accessSec) = raw.access
        val board = stop(accessStop, firstTime)
        val leave = firstTime - accessSec - rules.firstBoardBuffer
        legs += Leg.Walk(leave, leave + accessSec, listOf(from, board.pos), (from.metersTo(board.pos) * rules.detour).toInt(), board)
        var previous: Leg.Ride? = null
        for (leg in raw.legs) if (leg is RawLeg.Ride) {
            val ride = ride(leg)
            previous?.let { p ->
                val d = p.alight.pos.metersTo(ride.board.pos)
                legs += Leg.Transfer(p.end, ride.start, listOf(p.alight.pos, ride.board.pos), (d * rules.detour).toInt(), p.alight, ride.board)
            }
            legs += ride; previous = ride
        }
        val last = previous!!
        legs += Leg.Walk(last.end, last.end + raw.egress.second, listOf(last.alight.pos, to),
            (last.alight.pos.metersTo(to) * rules.detour).toInt(), null)
        return Journey(tt.date, legs, to)
    }

    private fun ride(leg: RawLeg.Ride): Leg.Ride {
        val p = tt.patterns[leg.pattern]; val r = tt.routes[p.route]
        val stops = (leg.board..leg.alight).map { stop(p.stops[it], p.time(leg.trip, it)) }
        val mode = when (r.type) { Timetable.RAIL -> Mode.Train; Timetable.TRAM -> Mode.Tram; else -> Mode.Bus }
        return Leg.Ride(mode, r.shortName, tt.stopName[p.stops.last()], stops, stops.map { it.pos },
            RunId(r.id, p.time(leg.trip, 0)), (0 until leg.board).map { stop(p.stops[it], p.time(leg.trip, it)) })
            .also { shapeIds[it.board to it.number] = p.shapes[leg.trip] }
    }

    private val shapeIds = HashMap<Pair<StopPoint, String>, Int>()

    /** Рисует рейс по официальной линии, а не прямыми между остановками. */
    fun withShape(ride: Leg.Ride, shapes: Shapes?): Leg.Ride {
        val line = shapeIds[ride.board to ride.number]?.let { shapes?.get(it) } ?: return ride
        val a = nearestOnLine(ride.board.pos, line) ?: return ride
        // Линия может проходить мимо остановки дважды: конец ищем только после начала
        val b = nearestOnLine(ride.alight.pos, line, a.segment) ?: return ride
        if (a.meters > 400 || b.meters > 400 || b.position <= a.position) return ride
        return ride.copy(line = cutLine(line, a, b))
    }

    companion object {
        private const val HORIZON = 3 * 3600
        private const val TRANSFER_COST = 360

        /** Меньше — лучше: приезд, но с ценой пересадок, ходьбы и долгой дороги. */
        fun score(j: Journey): Double = j.arrive + j.transfers * 360 + j.walkSeconds * 0.4 + j.seconds * 0.3
        fun best(list: List<Journey>): Int = list.indices.minByOrNull { score(list[it]) } ?: 0
    }
}
