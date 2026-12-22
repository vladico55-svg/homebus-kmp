package homebus.core

import okio.Buffer
import okio.BufferedSource
import okio.Inflater
import okio.InflaterSource
import okio.buffer

/** Оглавление файла walk.bin: где в нём лежит какой квадрат сети. */
class WalkIndex(private val cell: Double, private val lat0: Double, private val lon0: Double,
                private val places: Map<Int, LongRange>, val dataStart: Long) {
    data class Cell(val iy: Int, val ix: Int) { val name get() = "$iy-$ix" }

    fun cellOf(p: LatLon) = Cell(((p.lat - lat0) / cell).toInt(), ((p.lon - lon0) / cell).toInt())

    /** Байты квадрата в файле или null, если там нет дорожек (море). */
    fun range(c: Cell): LongRange? = places[c.iy * 10_000 + c.ix]?.let { dataStart + it.first..dataStart + it.last }

    /** Квадраты, нужные для пути между точками, с запасом по краям. */
    fun cellsFor(a: LatLon, b: LatLon, margin: Double = 0.004): List<Cell> {
        val lo = cellOf(LatLon(minOf(a.lat, b.lat) - margin, minOf(a.lon, b.lon) - margin))
        val hi = cellOf(LatLon(maxOf(a.lat, b.lat) + margin, maxOf(a.lon, b.lon) + margin))
        return (lo.iy..hi.iy).flatMap { y -> (lo.ix..hi.ix).map { Cell(y, it) } }
    }

    companion object {
        const val PREFIX = 7
        /** [head] — первые байты файла: метка, длина оглавления и само оглавление. */
        fun headerLength(head: ByteArray): Int {
            require(head.size >= PREFIX && head[0] == 'W'.code.toByte() && head[1] == 'G'.code.toByte()) { "Неизвестный формат сети" }
            return (3..6).fold(0) { acc, i -> (acc shl 8) or (head[i].toInt() and 255) }
        }

        fun read(head: ByteArray): WalkIndex {
            val len = headerLength(head)
            val s = inflate(head.copyOfRange(PREFIX, PREFIX + len))
            val cell = s.varint() / 1e6; val la = s.varint() / 1e6; val lo = s.varint() / 1e6
            s.varint(); s.varint()
            val map = HashMap<Int, LongRange>()
            repeat(s.varint()) {
                val y = s.varint(); val x = s.varint(); val off = s.varlong(); val size = s.varlong()
                map[y * 10_000 + x] = off until off + size
            }
            return WalkIndex(cell, la, lo, map, (PREFIX + len).toLong())
        }
    }
}

internal fun inflate(bytes: ByteArray): BufferedSource = InflaterSource(Buffer().write(bytes), Inflater()).buffer()

/** Пешеходная сеть из загруженных квадратов: тротуары, переходы, тихие улицы. */
class WalkNet(cells: List<ByteArray>) {
    private class Edge(val a: Int, val b: Int, val meters: Double, val cost: Double, val line: List<LatLon>)

    private val ids = HashMap<Long, Int>()
    private val nodes = ArrayList<LatLon>()
    private val edges = ArrayList<Edge>()
    private val out = ArrayList<MutableList<Int>>()

    init {
        val seen = HashSet<Long>()
        for (bytes in cells) {
            val s = inflate(bytes)
            val n = s.varint()
            val local = IntArray(n); var g = 0L; var la = 0; var lo = 0
            for (i in 0 until n) {
                g += s.zigzagLong(); la += s.zigzag(); lo += s.zigzag()
                val p = LatLon(la / 1e6, lo / 1e6)
                local[i] = ids.getOrPut(g) { nodes += p; out += mutableListOf<Int>(); nodes.size - 1 }
            }
            repeat(s.varint()) {
                val a = local[s.varint()]; val b = local[s.varint()]
                val dm = s.varint(); val cls = s.readByte().toInt()
                var y = kotlin.math.round(nodes[a].lat * 1e5).toInt(); var x = kotlin.math.round(nodes[a].lon * 1e5).toInt()
                val line = ArrayList<LatLon>(); line += nodes[a]
                repeat(s.varint()) { y += s.zigzag(); x += s.zigzag(); line += LatLon(y / 1e5, x / 1e5) }
                line += nodes[b]
                // Участок на границе лежит в обоих квадратах — берём один раз
                if (seen.add((minOf(a, b).toLong() shl 32 or maxOf(a, b).toLong()) * 31 + dm)) {
                    val e = edges.size
                    edges += Edge(a, b, dm / 10.0, dm / 10.0 * COST[cls.coerceIn(0, 4)], line)
                    out[a] += e; if (a != b) out[b] += e
                }
            }
        }
    }

    private class Snap(val edge: Int, val at: OnLine, val toA: Double, val toB: Double)

    private fun snaps(p: LatLon): List<Snap> {
        val k = 0.0045
        return edges.indices.asSequence().filter { i ->
            val e = edges[i]; val a = nodes[e.a]
            kotlin.math.abs(a.lat - p.lat) < k * 2 && kotlin.math.abs(a.lon - p.lon) < k * 2
        }.mapNotNull { i -> nearestOnLine(p, edges[i].line)?.let { i to it } }
            .filter { it.second.meters < 250 }.sortedBy { it.second.meters }.take(6)
            .map { (i, at) ->
                val l = edges[i].line
                val before = lengthMeters(l.subList(0, at.segment + 1) + at.point)
                Snap(i, at, before, (edges[i].meters - before).coerceAtLeast(0.0))
            }.toList()
    }

    class Path(val line: List<LatLon>, val meters: Double)

    /** A*: кратчайший удобный путь по улицам. null — сеть здесь не связана. */
    fun route(from: LatLon, to: LatLon): Path? {
        val s = snaps(from); val t = snaps(to)
        if (s.isEmpty() || t.isEmpty()) return null
        val cost = DoubleArray(nodes.size) { Double.MAX_VALUE }
        val via = IntArray(nodes.size) { -1 }
        val started = HashMap<Int, Snap>()
        val heap = Heap()
        fun h(n: Int) = nodes[n].metersTo(to)
        for (sn in s) {
            val e = edges[sn.edge]; val f = e.cost / e.meters.coerceAtLeast(0.1)
            for ((n, m) in listOf(e.a to sn.toA, e.b to sn.toB)) {
                val c = sn.at.meters * OFF_ROAD + m * f
                if (c < cost[n]) { cost[n] = c; via[n] = -2; started[n] = sn; heap.push(c + h(n), n) }
            }
        }
        val ends = HashMap<Int, MutableList<Pair<Snap, Double>>>()
        for (sn in t) {
            val e = edges[sn.edge]; val f = e.cost / e.meters.coerceAtLeast(0.1)
            ends.getOrPut(e.a) { mutableListOf() } += sn to sn.at.meters * OFF_ROAD + sn.toA * f
            ends.getOrPut(e.b) { mutableListOf() } += sn to sn.at.meters * OFF_ROAD + sn.toB * f
        }
        var bestCost = Double.MAX_VALUE; var bestNode = -1; var bestSnap: Snap? = null
        // Оба конца на одном участке улицы
        var direct: Path? = null
        for (a in s) for (b in t) if (a.edge == b.edge) {
            val l = edges[a.edge].line
            val fwd = a.at.position <= b.at.position
            val piece = if (fwd) cutLine(l, a.at, b.at) else cutLine(l, b.at, a.at).reversed()
            val c = (a.at.meters + b.at.meters) * OFF_ROAD + lengthMeters(piece)
            if (c < bestCost) { bestCost = c; direct = path(listOf(from) + piece + to) }
        }
        while (true) {
            val n = heap.pop() ?: break
            if (heap.lastKey >= bestCost) break
            if (heap.lastKey > cost[n] + h(n) + 1e-6) continue
            ends[n]?.forEach { (sn, extra) -> if (cost[n] + extra < bestCost) { bestCost = cost[n] + extra; bestNode = n; bestSnap = sn; direct = null } }
            for (ei in out[n]) {
                val e = edges[ei]; val m = if (e.a == n) e.b else e.a
                val c = cost[n] + e.cost
                if (c < cost[m]) { cost[m] = c; via[m] = ei; heap.push(c + h(m), m) }
            }
        }
        direct?.let { return it }
        val goal = bestSnap ?: return null
        val back = ArrayList<List<LatLon>>()
        var n = bestNode
        while (via[n] >= 0) {
            val e = edges[via[n]]
            back += if (e.b == n) e.line else e.line.reversed()
            n = if (e.b == n) e.a else e.b
        }
        val first = started.getValue(n)
        val points = ArrayList<LatLon>()
        points += from
        points += half(first, n).let { it }
        for (l in back.asReversed()) points += l
        points += half(goal, bestNode).reversed()
        points += to
        return path(points)
    }

    /** От привязанной точки участка до его конца [node]. */
    private fun half(s: Snap, node: Int): List<LatLon> {
        val e = edges[s.edge]; val l = e.line
        return if (node == e.a) listOf(s.at.point) + l.subList(0, s.at.segment + 1).reversed()
        else listOf(s.at.point) + l.subList(s.at.segment + 1, l.size)
    }

    private fun path(points: List<LatLon>): Path {
        val clean = points.filterIndexed { i, p -> i == 0 || p.metersTo(points[i - 1]) > 0.5 }
        return Path(clean, lengthMeters(clean))
    }

    private class Heap {
        private var keys = DoubleArray(256); private var vals = IntArray(256); private var size = 0
        var lastKey = 0.0
        fun push(k: Double, v: Int) {
            if (size == keys.size) { keys = keys.copyOf(size * 2); vals = vals.copyOf(size * 2) }
            var i = size++
            while (i > 0) { val p = (i - 1) / 2; if (keys[p] <= k) break; keys[i] = keys[p]; vals[i] = vals[p]; i = p }
            keys[i] = k; vals[i] = v
        }
        fun pop(): Int? {
            if (size == 0) return null
            val v = vals[0]; lastKey = keys[0]
            val k = keys[--size]; val w = vals[size]
            var i = 0
            while (true) {
                var c = i * 2 + 1
                if (c >= size) break
                if (c + 1 < size && keys[c + 1] < keys[c]) c++
                if (keys[c] >= k) break
                keys[i] = keys[c]; vals[i] = vals[c]; i = c
            }
            keys[i] = k; vals[i] = w
            return v
        }
    }

    companion object {
        /** Тротуар приятнее большой улицы, лестница тяжелее ровной дорожки. */
        private val COST = doubleArrayOf(1.0, 1.05, 1.15, 1.35, 1.4)
        private const val OFF_ROAD = 1.6
    }
}

private fun BufferedSource.zigzagLong(): Long { val v = varlong(); return (v ushr 1) xor -(v and 1) }
