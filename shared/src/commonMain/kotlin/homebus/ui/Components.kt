package homebus.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import homebus.core.Leg
import homebus.core.Mode
import homebus.res.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** Кирпичики, из которых собраны все экраны. */

@Composable
fun Label(text: String, style: TextStyle, modifier: Modifier = Modifier, color: Color = App.colors.ink, align: TextAlign = TextAlign.Start) =
    BasicText(text, modifier, style.copy(color = color, textAlign = align))

/** Слово никогда не рвётся посередине: если самое длинное не влезает, весь текст становится чуть меньше. */
@Composable
fun FitLabel(text: String, style: TextStyle, modifier: Modifier = Modifier, color: Color = App.colors.ink, align: TextAlign = TextAlign.Start) {
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier, if (align == TextAlign.Center) Alignment.Center else Alignment.CenterStart) {
        val room = constraints.maxWidth
        val fitted = remember(text, style, room) {
            val widest = text.split(' ', '\n').maxOfOrNull { measurer.measure(it, style, softWrap = false).size.width } ?: 0
            if (widest <= room || room == 0) style
            else (room.toFloat() / (widest + 2)).let { k -> style.copy(fontSize = style.fontSize * k, lineHeight = style.lineHeight * k) }
        }
        Label(text, fitted, color = color, align = align)
    }
}

@Composable
fun Icon(icon: DrawableResource, color: Color = App.colors.ink, size: Dp = 24.dp, label: String? = null) =
    Image(painterResource(icon), label, Modifier.size(size), colorFilter = ColorFilter.tint(color))

/** Плавающая поверхность: в светлой теме тень, в тёмной — тонкая рамка, тени там не видно. */
@Composable
fun Modifier.floating(shape: Shape, color: Color = App.colors.surface): Modifier {
    val edge = App.colors.edge
    return this.shadow(8.dp, shape).background(color, shape).then(if (edge != null) Modifier.border(1.dp, edge, shape) else Modifier)
}

/** Карта под карточкой не должна ловить её нажатия. */
fun Modifier.blocksMap(): Modifier = pointerInput(Unit) { detectTapGestures { } }

@Composable
fun RoundButton(icon: DrawableResource, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) =
    Box(modifier.size(Size.button).floating(CircleShape).clip(CircleShape).clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
        .semantics { contentDescription = label }, Alignment.Center) { Icon(icon, size = 26.dp) }

@Composable
fun PlainIconButton(icon: DrawableResource, label: String, color: Color = App.colors.ink, onClick: () -> Unit) =
    Box(Modifier.size(Size.touch).clip(CircleShape).clickable(role = Role.Button, onClick = onClick)
        .semantics { contentDescription = label }, Alignment.Center) { Icon(icon, color) }

@Composable
fun MainButton(text: String, modifier: Modifier = Modifier, colors: Pair2 = App.colors.action, onClick: () -> Unit) =
    Box(modifier.fillMaxWidth().heightIn(min = Size.button).clip(RoundedCornerShape(Size.card)).background(colors.bg)
        .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp), Alignment.Center) {
        Label(text, App.type.button, color = colors.on, align = TextAlign.Center)
    }

@Composable
fun QuietButton(text: String, modifier: Modifier = Modifier, color: Color = App.colors.ink, icon: DrawableResource? = null, selected: Boolean = false, onClick: () -> Unit) {
    val shape = RoundedCornerShape(Size.chip)
    val on = if (selected) App.colors.surface else color
    Row(modifier.heightIn(min = Size.touch).clip(shape).background(if (selected) App.colors.ink else App.colors.soft)
        .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 10.dp, vertical = 8.dp),
        Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
        if (icon != null) Icon(icon, on, 20.dp)
        Label(text, App.type.body, color = on, align = TextAlign.Center)
    }
}

/** Лист снизу. Скругление только сверху, снизу — отступ под системную полосу. */
@Composable
fun BottomSheet(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(topStart = Size.sheet, topEnd = Size.sheet)
    Column(modifier.fillMaxWidth().floating(shape).clip(shape).blocksMap(), content = content)
}

/** Плитка главного экрана: квадрат со значком и ответом «когда выходить». */
@Composable
fun Tile(icon: DrawableResource, title: String, answer: String, colors: Pair2, modifier: Modifier = Modifier, onClick: () -> Unit) =
    Column(modifier.fillMaxWidth().sizeIn(minHeight = 128.dp).clip(RoundedCornerShape(Size.tile)).background(colors.bg)
        .clickable(role = Role.Button, onClick = onClick).padding(8.dp),
        Arrangement.spacedBy(4.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Icon(icon, colors.on, 36.dp)
        FitLabel(title, App.type.button, color = colors.on, align = TextAlign.Center)
        FitLabel(answer, App.type.small, color = colors.on, align = TextAlign.Center)
    }

fun Mode.icon() = when (this) { Mode.Bus -> Res.drawable.ic_bus; Mode.Train -> Res.drawable.ic_train; Mode.Tram -> Res.drawable.ic_tram }

@Composable
fun Leg.Ride.title(): String = when (mode) {
    Mode.Bus -> stringResource(Res.string.step_bus, number)
    Mode.Train -> stringResource(Res.string.step_train)
    Mode.Tram -> stringResource(Res.string.step_tram, number).trim()
}

data class StepLook(val icon: DrawableResource, val title: String, val colors: Pair2)

@Composable
fun Leg.look(): StepLook = when (this) {
    is Leg.Walk -> StepLook(Res.drawable.ic_walk, stringResource(Res.string.step_walk), App.colors.walk)
    is Leg.Transfer -> StepLook(Res.drawable.ic_transfer, stringResource(Res.string.step_transfer), App.colors.transfer)
    is Leg.Ride -> StepLook(mode.icon(), title(), App.colors.of(mode))
}

/** Полоса шага: значок, название, число. Все одной высоты, на одних осях. */
@Composable
fun StepBar(look: StepLook, value: String, unit: String?, height: Dp, selected: Boolean = false, live: String? = null, onClick: (() -> Unit)? = null) =
    Row(Modifier.fillMaxWidth().heightIn(min = height).padding(top = 2.dp).background(look.colors.bg)
        .then(if (selected) Modifier.border(3.dp, look.colors.on) else Modifier)
        .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
        .padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Icon(look.icon, look.colors.on, 30.dp)
        Column(Modifier.weight(1f)) {
            FitLabel(look.title, App.type.strong, Modifier.fillMaxWidth(), look.colors.on)
            if (live != null) LiveNote(live, look.colors.on)
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Label(value, App.type.button, color = look.colors.on)
            if (unit != null) Label(unit, App.type.small, color = look.colors.on)
        }
    }

/** Кружок с ореолом и слова: данные идут с самого автобуса, а не из расписания. */
@Composable
fun LiveNote(text: String, color: Color, modifier: Modifier = Modifier) =
    Row(modifier, Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Box(Modifier.size(12.dp).background(color.copy(alpha = .3f), CircleShape), Alignment.Center) { Box(Modifier.size(6.dp).background(color, CircleShape)) }
        Label(text, App.type.small, color = color)
    }

/** Края прокручиваемого списка плавно тают: видно, что там есть ещё. */
fun Modifier.fadingEdges(top: Dp = 16.dp, bottom: Dp = 16.dp): Modifier =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        val t = top.toPx(); val b = bottom.toPx()
        if (t > 0) drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black), 0f, t), size = size.copy(height = t), blendMode = BlendMode.DstIn)
        if (b > 0) drawRect(Brush.verticalGradient(listOf(Color.Black, Color.Transparent), size.height - b, size.height),
            topLeft = androidx.compose.ui.geometry.Offset(0f, size.height - b), size = size.copy(height = b), blendMode = BlendMode.DstIn)
    }

/** Ползунок с крупной ручкой. */
@Composable
fun Slider(value: Float, onChange: (Float) -> Unit, label: String, modifier: Modifier = Modifier) {
    val c = App.colors
    BoxWithConstraints(modifier.fillMaxWidth().height(Size.touch)
        .semantics {
            contentDescription = label
            progressBarRangeInfo = ProgressBarRangeInfo(value, 0f..1f)
            setProgress { onChange(it.coerceIn(0f, 1f)); true }
        }
        .pointerInput(Unit) { detectTapGestures { onChange((it.x / size.width).coerceIn(0f, 1f)) } }
        .pointerInput(Unit) { detectHorizontalDragGestures { change, _ -> onChange((change.position.x / size.width).coerceIn(0f, 1f)) } },
        Alignment.CenterStart) {
        val w = maxWidth - 32.dp
        Box(Modifier.fillMaxWidth().height(8.dp).background(c.line, CircleShape))
        Box(Modifier.width(w * value + 16.dp).height(8.dp).background(c.action.bg, CircleShape))
        Box(Modifier.offset(x = w * value).size(32.dp).background(c.action.bg, CircleShape).border(4.dp, c.surface, CircleShape))
    }
}
