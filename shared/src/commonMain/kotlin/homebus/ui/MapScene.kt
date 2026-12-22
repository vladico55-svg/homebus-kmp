package homebus.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import homebus.core.LatLon

/** Что нарисовать на карте. Библиотека карты спрятана за этим описанием. */
data class MapScene(
    val dark: Boolean,
    val frame: Frame,
    val lines: List<MapLine> = emptyList(),
    val marks: List<MapMark> = emptyList(),
    val here: LatLon? = null,
    val course: Float? = null,
    /** Место, занятое панелями: маршрут должен попасть в свободную часть. */
    val left: Dp = 0.dp, val top: Dp = 0.dp, val right: Dp = 0.dp, val bottom: Dp = 0.dp,
    val onMoved: (LatLon) -> Unit = {},
)

data class MapLine(val points: List<LatLon>, val color: Color, val halo: Color, val faded: Boolean = false)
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
