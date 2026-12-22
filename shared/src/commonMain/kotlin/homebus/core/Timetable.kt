package homebus.core

import homebus.core.Timetable.Companion.RAIL
import okio.BufferedSource

/**
 * Расписание одного дня в памяти телефона.
 *
 * Рейсы сгруппированы в «узоры» (Pattern): одна линия, один и тот же список остановок.
 * Внутри узора рейсы идут по времени и не обгоняют друг друга — это нужно алгоритму RAPTOR.
 */
class Timetable(
    val date: Int,
    val stopCode: IntArray,
    val stopLat: DoubleArray,
    val stopLon: DoubleArray,
    val stopName: Array<String>,
    val routes: List<Route>,
    val patterns: List<Pattern>,
) {
    class Route(val id: Int, val operator: Int, val type: Int, val shortName: String, val longName: String)

    class Pattern(
        val route: Int,
        val stops: IntArray,
        /** Битовые признаки: 1 — здесь нельзя сесть, 2 — здесь нельзя выйти. */
        val flags: ByteArray,
        /** Времена всех рейсов подряд: рейс * число остановок + остановка. */
        val times: IntArray,
        val shapes: IntArray,
    ) {
        val size get() = stops.size
        val trips get() = shapes.size
        fun time(trip: Int, pos: Int) = times[trip * stops.size + pos]
        fun canBoard(pos: Int) = flags[pos].toInt() and 1 == 0
        fun canAlight(pos: Int) = flags[pos].toInt() and 2 == 0
    }

    val stopCount get() = stopCode.size
    fun position(stop: Int) = LatLon(stopLat[stop], stopLon[stop])
    fun isRail(pattern: Pattern) = routes[pattern.route].type == RAIL

    /** Остановка -> список (узор, место в узоре), упакованный в плоские массивы. */
    private val atStart = IntArray(stopCount + 1)
    private val atPattern: IntArray
    private val atPos: IntArray
    val railStop = BooleanArray(stopCount)

    init {
        for (p in patterns) for (s in p.stops) atStart[s + 1]++
        for (i in 1..stopCount) atStart[i] += atStart[i - 1]
        atPattern = IntArray(atStart[stopCount]); atPos = IntArray(atStart[stopCount])
        val fill = atStart.copyOf()
        patterns.forEachIndexed { pi, p ->
            val rail = isRail(p)
            p.stops.forEachIndexed { pos, s ->
                atPattern[fill[s]] = pi; atPos[fill[s]++] = pos
                if (rail) railStop[s] = true
            }
        }
    }

    inline fun forEachPatternAt(stop: Int, action: (pattern: Int, pos: Int) -> Unit) {
        for (i in rangeAt(stop)) action(patternAt(i), posAt(i))
    }
    fun rangeAt(stop: Int) = atStart[stop] until atStart[stop + 1]
    fun patternAt(i: Int) = atPattern[i]
    fun posAt(i: Int) = atPos[i]

    private val grid = HashMap<Int, MutableList<Int>>().also { g ->
        for (s in 0 until stopCount) g.getOrPut(cell(stopLat[s], stopLon[s])) { mutableListOf() }.add(s)
    }

    private fun cell(lat: Double, lon: Double) = (lat / CELL).toInt() * 100_000 + (lon / CELL).toInt()

    /** Остановки не дальше [meters], от ближней к дальней. */
    fun stopsNear(p: LatLon, meters: Double): List<Pair<Int, Double>> {
        val r = (meters / (CELL * 90_000)).toInt() + 1
        val y = (p.lat / CELL).toInt(); val x = (p.lon / CELL).toInt()
        val out = ArrayList<Pair<Int, Double>>()
        for (dy in -r..r) for (dx in -r..r) grid[(y + dy) * 100_000 + x + dx]?.forEach { s ->
            val d = p.metersTo(position(s))
            if (d <= meters) out += s to d
        }
        return out.sortedBy { it.second }
    }

    companion object {
        const val RAIL = 2
        const val TRAM = 0
        private const val CELL = 0.005

        /** Читает файл HB2, который каждую ночь готовит homebus-data. */
        fun read(src: BufferedSource): Timetable {
            val magic = src.readUtf8(3)
            require(magic == "HB2") { "Неизвестный формат расписания: $magic" }
            val date = src.varint()
            val n = src.varint()
            val code = IntArray(n); val lat = DoubleArray(n); val lon = DoubleArray(n)
            val name = Array(n) { "" }
            for (i in 0 until n) {
                code[i] = src.varint()
                lat[i] = src.readIntLe() / 1e5; lon[i] = src.readIntLe() / 1e5
                name[i] = src.string()
            }
            val routes = List(src.varint()) {
                Route(src.varint(), src.varint(), src.varint(), src.string(), src.string())
            }
            val groups = LinkedHashMap<Key, MutableList<RawTrip>>()
            repeat(src.varint()) {
                val route = src.varint(); val shape = src.varint(); val len = src.varint()
                val stops = IntArray(len); val times = IntArray(len); val flags = ByteArray(len)
                var stop = 0; var time = 0
                for (i in 0 until len) {
                    stop += src.zigzag(); time += src.varint()
                    val f = src.varint()
                    stops[i] = stop; times[i] = time
                    flags[i] = ((if (f and 3 == 1) 1 else 0) or (if (f shr 2 and 3 == 1) 2 else 0)).toByte()
                }
                if (len > 1) groups.getOrPut(Key(route, stops, flags)) { mutableListOf() } += RawTrip(shape, times)
            }
            val patterns = groups.flatMap { (key, trips) -> key.toPatterns(trips) }
            return Timetable(date, code, lat, lon, name, routes, patterns)
        }
    }

    private class RawTrip(val shape: Int, val times: IntArray)

    private class Key(val route: Int, val stops: IntArray, val flags: ByteArray) {
        private val hash = (route * 31 + stops.contentHashCode()) * 31 + flags.contentHashCode()
        override fun hashCode() = hash
        override fun equals(other: Any?) =
            other is Key && route == other.route && stops.contentEquals(other.stops) && flags.contentEquals(other.flags)

        /** Рейс, который обгоняет соседа, уходит в отдельный узор. */
        fun toPatterns(trips: List<RawTrip>): List<Pattern> {
            val lanes = mutableListOf<MutableList<RawTrip>>()
            for (t in trips.sortedBy { it.times[0] }) {
                val lane = lanes.firstOrNull { l -> val last = l.last().times; t.times.indices.all { last[it] <= t.times[it] } }
                if (lane != null) lane += t else lanes += mutableListOf(t)
            }
            return lanes.map { lane ->
                val all = IntArray(lane.size * stops.size)
                lane.forEachIndexed { i, t -> t.times.copyInto(all, i * stops.size) }
                Pattern(route, stops, flags, all, IntArray(lane.size) { lane[it].shape })
            }
        }
    }
}

/** Официальные линии маршрутов для рисования на карте. */
class Shapes(private val lines: Map<Int, IntArray>) {
    operator fun get(id: Int): List<LatLon>? =
        lines[id]?.let { a -> List(a.size / 2) { LatLon(a[it * 2] / 1e5, a[it * 2 + 1] / 1e5) } }

    companion object {
        fun read(src: BufferedSource): Shapes {
            require(src.readUtf8(3) == "HS1") { "Неизвестный формат линий" }
            val count = src.varint()
            val map = HashMap<Int, IntArray>(count * 2)
            repeat(count) {
                val id = src.varint(); val n = src.varint()
                val a = IntArray(n * 2); var y = 0; var x = 0
                for (i in 0 until n) { y += src.zigzag(); x += src.zigzag(); a[i * 2] = y; a[i * 2 + 1] = x }
                map[id] = a
            }
            return Shapes(map)
        }
    }
}

internal fun BufferedSource.varint(): Int = varlong().toInt()
internal fun BufferedSource.varlong(): Long {
    var r = 0L; var shift = 0
    while (true) {
        val b = readByte().toInt()
        r = r or ((b and 127).toLong() shl shift)
        if (b and 128 == 0) return r
        shift += 7
    }
}
internal fun BufferedSource.zigzag(): Int { val v = varint(); return (v ushr 1) xor -(v and 1) }
internal fun BufferedSource.string(): String = readUtf8(varint().toLong())
