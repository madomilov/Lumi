package app.lumi.ui.components

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lumi.ui.theme.Ink
import app.lumi.ui.theme.Lumi
import app.lumi.ui.theme.LumiMotion
import app.lumi.ui.theme.LumiShape
import app.lumi.ui.theme.LumiType

/**
 * Where the clock is, and Android's buttons. It's the same whether they're showing or not, so no page moves when they
 * come back after reading.
 */
@OptIn(ExperimentalLayoutApi::class)
val clockInsets: WindowInsets @Composable get() = WindowInsets.statusBarsIgnoringVisibility

@OptIn(ExperimentalLayoutApi::class)
val buttonInsets: WindowInsets @Composable get() = WindowInsets.navigationBarsIgnoringVisibility

@Composable fun Modifier.clockRoom() = windowInsetsPadding(clockInsets)
@Composable fun Modifier.buttonRoom() = windowInsetsPadding(buttonInsets)

@Composable
fun Txt(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LumiType.body,
    color: Color = Lumi.colors.ink,
    maxLines: Int = Int.MAX_VALUE,
    align: TextAlign = TextAlign.Unspecified,
) = BasicText(
    text,
    modifier,
    style.copy(color = color, textAlign = align),
    maxLines = maxLines,
    overflow = if (maxLines == Int.MAX_VALUE) TextOverflow.Clip else TextOverflow.Ellipsis,
)

/** Icons say nothing to screen readers. The button around one needs its own label. */
@Composable
fun Icon(icon: LumiIcon, modifier: Modifier = Modifier, size: Dp = 24.dp, color: Color = Lumi.colors.ink, on: Boolean = false) {
    fun parse(all: List<String>): List<Path> = all.map { PathParser().parsePathString(it).toPath() }
    val strokes = remember(icon) { parse(icon.strokes) }
    val fills = remember(icon) { parse(icon.fills) }
    val either = remember(icon) { parse(icon.fillWhenOn) }
    Canvas(modifier.size(size)) {
        scale(this.size.width / 24f, pivot = Offset.Zero) {
            val line = Stroke(2.1f, cap = StrokeCap.Square, join = StrokeJoin.Miter)
            strokes.forEach { drawPath(it, color, style = line) }
            fills.forEach { drawPath(it, color, style = Fill) }
            either.forEach {
                if (on) drawPath(it, color, style = Fill)
                drawPath(it, color, style = line)
            }
        }
    }
}

/** A click without ripples. The design answers a press by moving or changing colour instead. */
@Composable
fun Modifier.tap(label: String? = null, role: Role? = Role.Button, enabled: Boolean = true, onClick: () -> Unit): Modifier =
    clickable(remember { MutableInteractionSource() }, null, enabled, label, role, onClick)

enum class ButtonKind { Ink, Soft, White, Danger }

/** The slanted button. Main ones are 50 high, [compact] ones 46. */
@Composable
fun SlantButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: LumiIcon? = null,
    kind: ButtonKind = ButtonKind.Ink,
    compact: Boolean = false,
    enabled: Boolean = true,
    iconModifier: Modifier = Modifier,
    /** Background and text, where the page has its own colours. */
    colours: Pair<Color, Color>? = null,
) {
    val c = Lumi.colors
    val (back, front) = colours ?: when (kind) {
        ButtonKind.Ink -> c.ink to c.onInk
        ButtonKind.Soft -> c.wash to c.ink
        ButtonKind.White -> Color.White to Ink
        ButtonKind.Danger -> c.danger to c.onDanger
    }
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) .975f else 1f, tween(120), label = "press")
    Row(
        modifier
            .scale(scale)
            .clip(SlantRight)
            .background(back)
            .clickable(source, null, enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = if (compact) 46.dp else 50.dp)
            .padding(start = if (compact) 14.dp else 20.dp, end = if (compact) 22.dp else 26.dp, top = 4.dp, bottom = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(9.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val shown = if (enabled) front else front.copy(alpha = .5f)
        if (icon != null) Icon(icon, iconModifier, 22.dp, shown)
        Txt(text, style = if (compact) LumiType.button.copy(fontSize = LumiType.body.fontSize) else LumiType.button, color = shown, maxLines = 1)
    }
}

@Composable
fun LinkButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color = Lumi.colors.blueInk) {
    Box(modifier.tap(onClick = onClick).heightIn(min = 44.dp), contentAlignment = Alignment.CenterStart) {
        Txt(text, style = LumiType.body.merge(app.lumi.ui.theme.anek(16f, 650, lineHeight = 1.4f)).copy(textDecoration = TextDecoration.Underline), color = color)
    }
}

/** The white box with an ink border that sits on top of art. The same by day and night. */
@Composable
fun BoxButton(icon: LumiIcon, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.size(46.dp).background(Color.White).border(LumiShape.border, Ink).tap(onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, color = Ink) }
}

@Composable
fun IconButton(icon: LumiIcon, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color = Lumi.colors.ink) {
    Box(
        modifier.size(46.dp).tap(onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, color = color) }
}

@Composable
fun Switch(on: Boolean, modifier: Modifier = Modifier) {
    val c = Lumi.colors
    val x by animateFloatAsState(if (on) 1f else 0f, tween(if (Lumi.calm) 0 else 180, easing = LumiMotion.ease), label = "switch")
    Canvas(modifier.size(52.dp, 30.dp)) {
        val b = LumiShape.border.toPx()
        drawRect(if (on) c.blue else c.paper)
        val edge = if (on && c.night) c.blue else c.ink
        drawRect(edge, Offset(b / 2, b / 2), Size(size.width - b, size.height - b), style = Stroke(b))
        val knob = 19.dp.toPx()
        drawRect(if (on) Ink else c.ink, Offset(5.5.dp.toPx() + x * 22.dp.toPx(), 5.5.dp.toPx()), Size(knob, knob))
    }
}

/** A row with a title, a small line below and something at the end. */
@Composable
fun Row2(
    title: String,
    small: String?,
    modifier: Modifier = Modifier,
    icon: LumiIcon? = null,
    onClick: (() -> Unit)? = null,
    end: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier.fillMaxWidth().then(if (onClick != null) Modifier.tap(onClick = onClick) else Modifier)
            .heightIn(min = 64.dp).padding(horizontal = LumiShape.margin, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon)
        Column(Modifier.weight(1f)) {
            Txt(title, style = LumiType.row)
            if (!small.isNullOrEmpty()) Txt(small, style = LumiType.small, color = Lumi.colors.ink2)
        }
        end()
    }
}

@Composable
fun SwitchRow(title: String, small: String?, on: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Row(
        modifier.fillMaxWidth()
            .toggleable(on, remember { MutableInteractionSource() }, null, enabled, Role.Switch, onChange)
            .heightIn(min = 64.dp).padding(horizontal = LumiShape.margin, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Txt(title, style = LumiType.row)
            if (!small.isNullOrEmpty()) Txt(small, style = LumiType.small, color = Lumi.colors.ink2)
        }
        Switch(on)
    }
}

@Composable
fun PageTop(title: String, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null, end: @Composable () -> Unit = {}) {
    Row(
        modifier.clockRoom().fillMaxWidth().heightIn(min = 74.dp)
            .padding(start = if (onBack == null) LumiShape.margin else 8.dp, end = LumiShape.margin, top = 20.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) IconButton(Icons.Back, "Back", onBack)
        Txt(title, Modifier.weight(1f).semantics { heading() }, LumiType.pageTitle)
        end()
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) = Txt(
    text,
    modifier.padding(start = LumiShape.margin, end = LumiShape.margin, top = 26.dp, bottom = 8.dp).semantics { heading() },
    LumiType.section,
)

@Composable
fun Hairline(modifier: Modifier = Modifier) =
    Box(modifier.padding(horizontal = LumiShape.margin).fillMaxWidth().height(1.dp).background(Lumi.colors.hair))

@Composable
fun Chip(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, selected: Boolean = false) {
    val c = Lumi.colors
    Box(
        modifier.height(44.dp).background(if (selected) c.ink else c.wash).tap(onClick = onClick)
            .defaultMinSize(minWidth = 44.dp).padding(start = 15.dp, end = 15.dp, top = 3.dp),
        contentAlignment = Alignment.Center,
    ) { Txt(text, style = app.lumi.ui.theme.anek(15.5f, 600), color = if (selected) c.onInk else c.ink, maxLines = 1) }
}

/** The small blue "New" tag. */
@Composable
fun NewTag(modifier: Modifier = Modifier) = Txt(
    "New",
    modifier.background(Lumi.colors.blue).padding(start = 7.dp, end = 7.dp, top = 1.dp),
    app.lumi.ui.theme.anek(13.5f, 700, lineHeight = 1.35f),
    Lumi.colors.onBlue,
)

/** The washed box for things the reader should know, with an optional link. */
@Composable
fun Notice(text: String, modifier: Modifier = Modifier, action: String? = null, onAction: () -> Unit = {}) {
    Row(
        modifier.fillMaxWidth().background(Lumi.colors.wash).padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Txt(text, Modifier.weight(1f))
        if (action != null) LinkButton(action, onAction)
    }
}

/** A page with nothing on it yet: a pencil sketch, one line about why, and the button for the next step. */
@Composable
fun EmptyPage(sketch: Pencil, title: String, text: String, modifier: Modifier = Modifier, wide: Boolean = false, actions: @Composable () -> Unit) {
    val picture = Modifier.fillMaxWidth().aspectRatio(sketch.width / sketch.height)
    if (wide) PencilSketch(sketch, modifier.then(picture))
    Column((if (wide) Modifier else modifier).fillMaxWidth().padding(start = LumiShape.margin, end = LumiShape.margin, bottom = 30.dp)) {
        if (!wide) PencilSketch(sketch, picture)
        Txt(title, Modifier.padding(top = if (wide) 8.dp else 20.dp, bottom = 8.dp).semantics { heading() }, LumiType.emptyTitle)
        Txt(text, Modifier.padding(bottom = 18.dp).widthIn(max = 330.dp), color = Lumi.colors.ink2)
        actions()
    }
}
