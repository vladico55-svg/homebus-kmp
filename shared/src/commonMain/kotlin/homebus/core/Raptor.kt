package homebus.core

/** Кусочек найденного пути. Времена — секунды от начала суток расписания. */
internal sealed interface RawLeg {
    data class Ride(val pattern: Int, val trip: Int, val board: Int, val alight: Int) : RawLeg
    data class Walk(val from: Int, val to: Int, val seconds: Int) : RawLeg
}

internal class RawJourney(val access: Pair<Int, Int>, val legs: List<RawLeg>, val egress: Pair<Int, Int>)

/**
 * RAPTOR: ищет самый ранний приезд для каждого числа пересадок.
 * Круг k отвечает на вопрос «куда можно доехать, сев в транспорт k раз».
 */
internal class Raptor(private val tt: Timetable, private val walking: WalkingRules) {
    private val n = tt.stopCount
    private val rides = MAX_RIDES + 1

    // Приезд на транспорте и готовность к посадке (после возможного перехода пешком)
    private val arrive = Array(rides) { IntArray(n) }
    private val ready = Array(rides) { IntArray(n) }
    private val readyRail = Array(rides) { BooleanArray(n) }
    private val byPattern = Array(rides) { IntArray(n) }
    private val byTrip = Array(rides) { IntArray(n) }
    private val byBoard = Array(rides) { IntArray(n) }
    private val byAlight = Array(rides) { IntArray(n) }
    private val walkFrom = Array(rides) { IntArray(n) }
    private val bestArrive = IntArray(n)
    private val bestReady = IntArray(n)
    private val queue = IntArray(tt.patterns.size)
    private val near = arrayOfNulls<IntArray>(n)

    /** Соседние остановки: пары (остановка, секунды пешком). */
    private fun neighbours(stop: Int): IntArray = near[stop] ?: run {
        val reach = if (tt.railStop[stop]) walking.railTransferMeters else walking.transferMeters
        val list = tt.stopsNear(tt.position(stop), walking.railTransferMeters)
            .filter { (s, d) -> s != stop && (d <= reach || tt.railStop[s]) }
        IntArray(list.size * 2) { i -> if (i % 2 == 0) list[i / 2].first else walking.seconds(list[i / 2].second) }
    }.also { near[stop] = it }

    fun search(
        from: List<Pair<Int, Int>>, to: Map<Int, Int>, depart: Int, maxRides: Int = MAX_RIDES,
        allowed: (Timetable.Route) -> Boolean = { true },
    ): List<RawJourney> {
        for (k in 0 until rides) { arrive[k].fill(NEVER); ready[k].fill(NEVER) }
        bestArrive.fill(NEVER); bestReady.fill(NEVER)
        val access = HashMap<Int, Int>()
        var marked = mutableListOf<Int>()
        for ((s, w) in from) if (depart + w < ready[0][s]) {
            ready[0][s] = depart + w; bestReady[s] = depart + w; access[s] = w; marked += s
        }
        var bestGoal = NEVER
        val goals = ArrayList<RawJourney>()

        for (k in 1..maxRides) {
            queue.fill(-1)
            val active = mutableListOf<Int>()
            for (s in marked) tt.forEachPatternAt(s) { p, pos ->
                if (queue[p] == -1) { active += p; queue[p] = pos } else if (pos < queue[p]) queue[p] = pos
            }
            val reached = LinkedHashSet<Int>()
            for (pi in active) {
                val p = tt.patterns[pi]
                if (!allowed(tt.routes[p.route])) continue
                val rail = tt.isRail(p)
                var trip = -1; var boarded = -1
                for (pos in queue[pi] until p.size) {
                    val s = p.stops[pos]
                    if (trip >= 0 && p.canAlight(pos)) {
                        val t = p.time(trip, pos)
                        if (t < bestArrive[s] && t < bestGoal) {
                            arrive[k][s] = t; bestArrive[s] = t
                            byPattern[k][s] = pi; byTrip[k][s] = trip; byBoard[k][s] = boarded; byAlight[k][s] = pos
                            reached += s
                        }
                    }
                    val r = ready[k - 1][s]
                    if (r < NEVER && p.canBoard(pos) && pos < p.size - 1) {
                        val need = r + if (k == 1) walking.firstBoardBuffer
                        else if (rail != readyRail[k - 1][s]) walking.modeChangeBuffer else walking.transferBuffer
                        if (trip < 0 || need <= p.time(trip, pos)) {
                            val better = earliest(p, pos, need, trip)
                            if (better >= 0 && better != trip) { trip = better; boarded = pos }
                        }
                    }
                }
            }
            val next = LinkedHashSet<Int>()
            fun improve(s: Int, t: Int, from: Int, rail: Boolean) {
                if (t < bestReady[s] && t < bestGoal) {
                    ready[k][s] = t; bestReady[s] = t; walkFrom[k][s] = from; readyRail[k][s] = rail; next += s
                }
            }
            for (s in reached) improve(s, arrive[k][s], s, tt.isRail(tt.patterns[byPattern[k][s]]))
            for (s in reached) {
                val rail = tt.isRail(tt.patterns[byPattern[k][s]])
                val nb = neighbours(s)
                for (i in nb.indices step 2) improve(nb[i], arrive[k][s] + nb[i + 1], s, rail)
            }
            var goal = -1
            for ((s, w) in to) if (arrive[k][s] < NEVER && arrive[k][s] + w < bestGoal) { bestGoal = arrive[k][s] + w; goal = s }
            if (goal >= 0) goals += trace(k, goal, access, to.getValue(goal))
            if (next.isEmpty()) break
            marked = next.toMutableList()
        }
        return goals
    }

    private fun trace(k: Int, goal: Int, access: Map<Int, Int>, egress: Int): RawJourney {
        val legs = ArrayDeque<RawLeg>()
        var s = goal
        for (r in k downTo 1) {
            val p = tt.patterns[byPattern[r][s]]
            legs.addFirst(RawLeg.Ride(byPattern[r][s], byTrip[r][s], byBoard[r][s], byAlight[r][s]))
            s = p.stops[byBoard[r][s]]
            if (r > 1) {
                val f = walkFrom[r - 1][s]
                if (f != s) {
                    val nb = neighbours(f)
                    val i = (nb.indices step 2).first { nb[it] == s }
                    legs.addFirst(RawLeg.Walk(f, s, nb[i + 1]))
                    s = f
                }
            }
        }
        return RawJourney(s to access.getValue(s), latestDepartures(legs.toList()), goal to egress)
    }

    /** Не выходить раньше времени: каждый рейс, кроме последнего, меняем на самый поздний подходящий. */
    private fun latestDepartures(legs: List<RawLeg>): List<RawLeg> {
        val out = legs.toMutableList()
        var nextRide: RawLeg.Ride? = null
        var walk = 0
        for (i in out.indices.reversed()) when (val leg = out[i]) {
            is RawLeg.Walk -> walk = leg.seconds
            is RawLeg.Ride -> {
                val next = nextRide
                var ride: RawLeg.Ride = leg
                if (next != null) {
                    val p = tt.patterns[leg.pattern]; val np = tt.patterns[next.pattern]
                    val buffer = if (tt.isRail(p) != tt.isRail(np)) walking.modeChangeBuffer else walking.transferBuffer
                    val deadline = np.time(next.trip, next.board) - walk - buffer
                    var t = leg.trip
                    while (t + 1 < p.trips && p.time(t + 1, leg.alight) <= deadline) t++
                    ride = leg.copy(trip = t)
                }
                out[i] = ride; nextRide = ride; walk = 0
            }
        }
        return out
    }

    private fun earliest(p: Timetable.Pattern, pos: Int, time: Int, current: Int): Int {
        var lo = 0; var hi = if (current >= 0) current else p.trips
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (p.time(mid, pos) >= time) hi = mid else lo = mid + 1
        }
        return if (lo < p.trips && p.time(lo, pos) >= time) lo else -1
    }

    companion object {
        const val NEVER = Int.MAX_VALUE / 2
        const val MAX_RIDES = 4
    }
}

/** Как люди ходят и сколько запаса им нужно. Спокойный шаг: программа и для пожилых. */
data class WalkingRules(
    val metersPerSecond: Double = 1.15,
    /** Улицы длиннее прямой линии. */
    val detour: Double = 1.3,
    val accessMeters: Double = 1200.0,
    val railAccessMeters: Double = 2200.0,
    val transferMeters: Double = 350.0,
    val railTransferMeters: Double = 500.0,
    val firstBoardBuffer: Int = 60,
    val transferBuffer: Int = 120,
    val modeChangeBuffer: Int = 240,
) {
    fun seconds(straightMeters: Double) = (straightMeters * detour / metersPerSecond).toInt()
}
