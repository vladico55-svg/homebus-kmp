package homebus.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import homebus.core.Mode
import homebus.res.Res
import homebus.res.rubik
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.Font

/** Цвет фона и цвет текста на нём. */
@Immutable data class Pair2(val bg: Color, val on: Color)

/** У каждого цвета один смысл: жёлтый — дом, зелёный — действие, красный — отмена. */
@Immutable
data class Palette(
    val dark: Boolean,
    val surface: Color, val soft: Color, val ink: Color, val sub: Color, val line: Color, val edge: Color?,
    val head: Color, val onHead: Color, val headSub: Color, val amber: Color,
    val home: Pair2, val action: Pair2, val danger: Color,
    val walk: Pair2, val bus: Pair2, val transfer: Pair2, val train: Pair2, val tram: Pair2, val passed: Pair2,
    /** Те же цвета для линий на карте: темнее или ярче, чтобы не теряться. */
    val mapWalk: Color, val mapBus: Color, val mapTrain: Color, val mapTram: Color, val mapHalo: Color,
    val here: Color = Color(0xFF1779C9), val star: Color,
) {
    fun of(mode: Mode) = when (mode) { Mode.Bus -> bus; Mode.Train -> train; Mode.Tram -> tram }
    fun mapOf(mode: Mode) = when (mode) { Mode.Bus -> mapBus; Mode.Train -> mapTrain; Mode.Tram -> mapTram }
}

private fun c(v: Long) = Color(0xFF000000 or v)

val LightPalette = Palette(
    dark = false,
    surface = c(0xFFFFFF), soft = c(0xEDF1F5), ink = c(0x14213A), sub = c(0x4B586B), line = c(0xD5DCE4), edge = null,
    head = c(0x14213A), onHead = c(0xFFFFFF), headSub = c(0xC6D0DE), amber = c(0xFFD15C),
    home = Pair2(c(0xFFCB3D), c(0x2A1F00)), action = Pair2(c(0x0B6B4A), c(0xFFFFFF)), danger = c(0xB3261E),
    walk = Pair2(c(0xBFE3FB), c(0x0B3350)), bus = Pair2(c(0xBFE67C), c(0x213A00)), transfer = Pair2(c(0xDDE3EA), c(0x14213A)),
    train = Pair2(c(0x2F409F), c(0xFFFFFF)), tram = Pair2(c(0x75389C), c(0xFFFFFF)), passed = Pair2(c(0xC3CBD5), c(0x3A4657)),
    mapWalk = c(0x1779C9), mapBus = c(0x4F9310), mapTrain = c(0x2F409F), mapTram = c(0x75389C), mapHalo = c(0xFFFFFF), star = c(0x8A5A00),
)

val DarkPalette = Palette(
    dark = true,
    surface = c(0x182130), soft = c(0x263244), ink = c(0xF1F5FA), sub = c(0xB4C0CF), line = c(0x34425A), edge = c(0x435269),
    head = c(0x0C121D), onHead = c(0xFFFFFF), headSub = c(0xB4C0CF), amber = c(0xFFD15C),
    home = Pair2(c(0xF2BC2E), c(0x2A1F00)), action = Pair2(c(0x4CC896), c(0x04251A)), danger = c(0xFF9C93),
    walk = Pair2(c(0x1D4E74), c(0xE6F4FF)), bus = Pair2(c(0x47691A), c(0xF4FFE2)), transfer = Pair2(c(0x3A475B), c(0xF1F5FA)),
    train = Pair2(c(0x8E9CF5), c(0x0D143D)), tram = Pair2(c(0xC79AE8), c(0x2B0A42)), passed = Pair2(c(0x3A475B), c(0xD5DEE9)),
    mapWalk = c(0x5DB4F5), mapBus = c(0x93CF45), mapTrain = c(0x8E9CF5), mapTram = c(0xC79AE8), mapHalo = c(0x151C28), star = c(0xFFD15C),
)

/** Шаг сетки 8, поля 16, кнопки от 48. */
object Size {
    val edge = 16.dp
    val gap = 8.dp
    val touch = 48.dp
    val button = 56.dp
    val step = 56.dp
    val panel = 224.dp
    val sheet = 28.dp
    val tile = 24.dp
    val card = 20.dp
    val chip = 16.dp
}

@Immutable
data class Type(val family: FontFamily) {
    private fun s(size: Int, line: Int, weight: FontWeight) = TextStyle(
        fontFamily = family, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, fontFeatureSettings = "tnum",
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
    )
    val hero = s(44, 52, FontWeight.Bold)
    val clock = s(36, 42, FontWeight.Bold)
    val title = s(24, 30, FontWeight.Bold)
    val button = s(20, 24, FontWeight.Bold)
    val strong = s(17, 22, FontWeight.Bold)
    val body = s(17, 22, FontWeight.Medium)
    val note = s(15, 20, FontWeight.Normal)
    val small = s(14, 18, FontWeight.Medium)
}

val LocalPalette = staticCompositionLocalOf { LightPalette }
val LocalType = staticCompositionLocalOf { Type(FontFamily.Default) }

object App {
    val colors @Composable get() = LocalPalette.current
    val type @Composable get() = LocalType.current
}

@OptIn(ExperimentalResourceApi::class)
@Composable
fun HomeBusTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val family = FontFamily(listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.Bold).map {
        Font(Res.font.rubik, it, variationSettings = FontVariation.Settings(FontVariation.weight(it.weight)))
    })
    CompositionLocalProvider(
        LocalPalette provides if (dark) DarkPalette else LightPalette,
        LocalType provides Type(family), content = content,
    )
}
