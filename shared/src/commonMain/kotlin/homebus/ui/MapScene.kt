package homebus.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import homebus.core.LatLon
import homebus.core.Mode
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

/** Что нарисовать на карте. Библиотека карты спрятана за этим описанием. */
data class MapScene(
    val dark: Boolean,
    val frame: Frame,
    val lines: List<MapLine> = emptyList(),
    val marks: List<MapMark> = emptyList(),
    val here: LatLon? = null,
    val course: Float? = null,
    /** Автобусы и поезда в реальном времени. */
    val buses: List<MapBus> = emptyList(),
    /** Место, занятое панелями: маршрут должен попасть в свободную часть. */
    val left: Dp = 0.dp, val top: Dp = 0.dp, val right: Dp = 0.dp, val bottom: Dp = 0.dp,
    val onMoved: (LatLon) -> Unit = {},
)

data class MapLine(val points: List<LatLon>, val color: Color, val halo: Color, val faded: Boolean = false)
data class MapBus(val pos: LatLon, val bearing: Float, val mode: Mode, val label: String, val colors: Pair2)
enum class MarkKind { Home, Stop, Exit }
data class MapMark(val pos: LatLon, val kind: MarkKind)

/** Куда смотрит карта. Она двигается сама, только когда меняется [id]: руками сдвинутую карту не дёргаем. */
sealed interface Frame {
    val id: Any
    data class Center(val pos: LatLon, val zoom: Double, val bearing: Double = 0.0, override val id: Any) : Frame
    data class Fit(val points: List<LatLon>, val bearing: Double = 0.0, override val id: Any) : Frame
}

/** Поворот к отрезку: начало ближе к низу, но не больше 45°, чтобы не терять север. */
fun gentleTurn(from: LatLon, to: LatLon): Double {
    val b = from.bearingTo(to)
    return (if (b > 180) b - 360 else b).coerceIn(-45.0, 45.0)
}

/** Центр и масштаб, при которых все точки занимают свободное окно карты целиком. Размеры в dp. */
data class Fitted(val center: LatLon, val zoom: Double)

fun fit(points: List<LatLon>, bearing: Double, width: Double, height: Double, maxZoom: Double = 17.5): Fitted {
    // Проекция Меркатора: весь мир — квадрат со стороной 1
    fun x(p: LatLon) = (p.lon + 180) / 360
    fun y(p: LatLon) = 0.5 - ln(tan(PI / 4 + p.lat * PI / 360)) / (2 * PI)
    val a = bearing * PI / 180
    val turned = points.map { p -> (x(p) * cos(a) + y(p) * sin(a)) to (-x(p) * sin(a) + y(p) * cos(a)) }
    val x0 = turned.minOf { it.first }; val x1 = turned.maxOf { it.first }
    val y0 = turned.minOf { it.second }; val y1 = turned.maxOf { it.second }
    val scale = min(width.coerceAtLeast(40.0) / (x1 - x0).coerceAtLeast(1e-9), height.coerceAtLeast(40.0) / (y1 - y0).coerceAtLeast(1e-9))
    val cx = (x0 + x1) / 2; val cy = (y0 + y1) / 2
    val mx = cx * cos(a) - cy * sin(a); val my = cx * sin(a) + cy * cos(a)
    val lat = (atan(exp((0.5 - my) * 2 * PI)) * 2 - PI / 2) * 180 / PI
    return Fitted(LatLon(lat, mx * 360 - 180), min(log2(scale / 512), maxZoom))
}
