package homebus.core

import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot

/** Точка на земле. Расстояния считаются на плоскости: в пределах Израиля погрешность незаметна. */
@Serializable
data class LatLon(val lat: Double, val lon: Double) {
    fun metersTo(o: LatLon): Double =
        hypot((lat - o.lat) * METERS_PER_DEGREE, (lon - o.lon) * METERS_PER_DEGREE * cos((lat + o.lat) * PI / 360))

    /** Направление на другую точку: 0 — север, 90 — восток. */
    fun bearingTo(o: LatLon): Double {
        val dy = o.lat - lat
        val dx = (o.lon - lon) * cos(lat * PI / 180)
        return (atan2(dx, dy) * 180 / PI + 360) % 360
    }

    companion object { const val METERS_PER_DEGREE = 111_320.0 }
}

/** Ближайшее место на ломаной: номер отрезка, доля внутри него, сама точка и расстояние до неё. */
data class OnLine(val segment: Int, val fraction: Double, val point: LatLon, val meters: Double) {
    val position: Double get() = segment + fraction
}

fun nearestOnLine(p: LatLon, line: List<LatLon>, fromSegment: Int = 0, toSegment: Int = line.size - 2): OnLine? {
    if (line.isEmpty()) return null
    if (line.size == 1) return OnLine(0, 0.0, line[0], p.metersTo(line[0]))
    val k = cos(p.lat * PI / 180)
    var best: OnLine? = null
    for (i in fromSegment.coerceAtLeast(0)..toSegment.coerceAtMost(line.size - 2)) {
        val a = line[i]; val b = line[i + 1]
        val dx = (b.lon - a.lon) * k; val dy = b.lat - a.lat
        val len = dx * dx + dy * dy
        val t = if (len == 0.0) 0.0
        else ((((p.lon - a.lon) * k) * dx + (p.lat - a.lat) * dy) / len).coerceIn(0.0, 1.0)
        val q = LatLon(a.lat + (b.lat - a.lat) * t, a.lon + (b.lon - a.lon) * t)
        val d = p.metersTo(q)
        if (best == null || d < best.meters) best = OnLine(i, t, q, d)
    }
    return best
}

fun lengthMeters(line: List<LatLon>): Double = line.zipWithNext { a, b -> a.metersTo(b) }.sum()

/** Часть ломаной между двумя местами на ней. */
fun cutLine(line: List<LatLon>, from: OnLine, to: OnLine): List<LatLon> {
    if (to.position <= from.position) return listOf(from.point, to.point)
    return buildList {
        add(from.point)
        for (i in from.segment + 1..to.segment) add(line[i])
        add(to.point)
    }.distinctConsecutive()
}

/** То, что осталось пройти: всё до текущего места убирается. */
fun remainingLine(line: List<LatLon>, here: LatLon?): List<LatLon> {
    if (here == null || line.size < 2) return line
    val at = nearestOnLine(here, line) ?: return line
    return buildList {
        add(at.point)
        for (i in at.segment + 1 until line.size) add(line[i])
    }.distinctConsecutive()
}

private fun List<LatLon>.distinctConsecutive(): List<LatLon> =
    filterIndexed { i, p -> i == 0 || p != this[i - 1] }
