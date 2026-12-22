package homebus.platform

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import homebus.core.LatLon
import homebus.ui.Frame
import homebus.ui.MapScene
import homebus.ui.MarkKind
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow

/** На компьютере настоящей карты нет: для снимков экранов хватает линий и точек на тех же местах. */
@Composable
actual fun HomeMap(scene: MapScene, modifier: Modifier) = Canvas(modifier) {
    drawRect(if (scene.dark) Color(0xFF1B2432) else Color(0xFFEFEFEA))
    val l = scene.left.toPx(); val t = scene.top.toPx()
    val w = size.width - l - scene.right.toPx(); val h = size.height - t - scene.bottom.toPx()
    val f = scene.frame
    val pts = if (f is Frame.Fit) f.points else listOf((f as Frame.Center).pos)
    val k = cos(pts[0].lat * PI / 180)
    val cy = (pts.maxOf { it.lat } + pts.minOf { it.lat }) / 2; val cx = (pts.maxOf { it.lon } + pts.minOf { it.lon }) / 2
    val scale = if (f is Frame.Fit) min(w / ((pts.maxOf { it.lon } - pts.minOf { it.lon }) * k + 1e-6), h / (pts.maxOf { it.lat } - pts.minOf { it.lat } + 1e-6)).toDouble()
    else 256 * 2.0.pow((f as Frame.Center).zoom) / 360 * density
    fun at(p: LatLon) = Offset((l + w / 2 + (p.lon - cx) * k * scale).toFloat(), (t + h / 2 - (p.lat - cy) * scale).toFloat())
    for (line in scene.lines) {
        val path = Path().apply { line.points.forEachIndexed { i, p -> at(p).let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) } } }
        val a = if (line.faded) .35f else 1f
        drawPath(path, line.halo, a, Stroke(11.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawPath(path, line.color, a, Stroke(7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
    for (m in scene.marks) {
        val r = if (m.kind == MarkKind.Home) 16.dp.toPx() else 6.dp.toPx()
        drawCircle(if (m.kind == MarkKind.Home) Color(0xFFFFCB3D) else Color.White, r, at(m.pos))
        drawCircle(Color(0xFF14213A), r, at(m.pos), style = Stroke(3.dp.toPx()))
    }
    for (b in scene.buses) { drawRoundRect(b.colors.on, at(b.pos) - Offset(19.dp.toPx(), 13.dp.toPx()), androidx.compose.ui.geometry.Size(38.dp.toPx(), 26.dp.toPx()), androidx.compose.ui.geometry.CornerRadius(13.dp.toPx())); drawRoundRect(b.colors.bg, at(b.pos) - Offset(17.dp.toPx(), 11.dp.toPx()), androidx.compose.ui.geometry.Size(34.dp.toPx(), 22.dp.toPx()), androidx.compose.ui.geometry.CornerRadius(11.dp.toPx())) }
    scene.here?.let { drawCircle(Color.White, 12.dp.toPx(), at(it)); drawCircle(Color(0xFF1779C9), 9.dp.toPx(), at(it)) }
}

@Composable
actual fun BackButton(enabled: Boolean, onBack: () -> Unit) {}

@Composable
actual fun LightStatusIcons(light: Boolean) {}
