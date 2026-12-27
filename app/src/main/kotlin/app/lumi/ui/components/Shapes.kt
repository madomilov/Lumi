package app.lumi.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import app.lumi.ui.theme.Blue
import app.lumi.ui.theme.Ink
import app.lumi.ui.theme.Lumi
import app.lumi.ui.theme.LumiShape
import app.lumi.ui.theme.LumiType
import app.lumi.ui.theme.anek
import kotlin.math.roundToInt

/** Buttons: the right edge leans in towards the bottom. */
val SlantRight = GenericShape { size, _ ->
    val slant = size.height * 11f / 50f
    lineTo(size.width, 0f)
    lineTo(size.width - slant, size.height)
    lineTo(0f, size.height)
    close()
}

/** Speech bubble for "3 new". The tail hangs below the box, towards the left. */
@Composable
fun SpeechBubble(text: String, modifier: Modifier = Modifier) {
    val shape = remember { PathParser().parsePathString("M40 1C66 1 79 7 79 20C79 33 66 38 40 38C37 38 34 38 31 37.8L17 50L20 36.4C7 34 1 29 1 20C1 7 14 1 40 1Z").toPath() }
    Box(
        modifier.height(42.dp).width(IntrinsicSize.Max).drawBehind {
            val stretched = Path().apply {
                addPath(shape)
                transform(androidx.compose.ui.graphics.Matrix().apply { scale(size.width / 80f, size.height / 42f) })
            }
            drawPath(stretched, Color.White)
            drawPath(stretched, Ink, style = Stroke(LumiShape.border.toPx(), join = StrokeJoin.Miter))
        }.padding(start = 15.dp, end = 15.dp, bottom = 3.dp),
        contentAlignment = Alignment.Center,
    ) { Txt(text, style = LumiType.bubble, color = Ink, maxLines = 1) }
}

/** How much of a [PageMarker] is behind the book. */
val PAGE_MARKER_TUCK = 6.dp

/** Like a paper marker between the pages of a book, for "3 new". It goes behind the cover and sticks out above it. */
@Composable
fun PageMarker(text: String, modifier: Modifier = Modifier) = Box(
    modifier.background(Blue).border(LumiShape.border, Ink).padding(start = 9.dp, end = 9.dp, top = 5.dp, bottom = PAGE_MARKER_TUCK),
    contentAlignment = Alignment.Center,
) { Txt(text, style = anek(14f, 750, lineHeight = 1.2f), color = Ink, maxLines = 1) }

/** Puts a [PageMarker] above the top edge of what it's in, all but the part behind it. */
fun Modifier.stickingOut() = layout { content, limits ->
    val marker = content.measure(limits.copy(minWidth = 0, minHeight = 0))
    layout(marker.width, 0) { marker.place(0, PAGE_MARKER_TUCK.roundToPx() - marker.height) }
}

/** One choice out of a few, side by side. */
@Composable
fun <T> Segments(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    val c = Lumi.colors
    Row(modifier.fillMaxWidth().height(IntrinsicSize.Min).border(LumiShape.border, c.ink).padding(LumiShape.border).selectableGroup()) {
        options.forEachIndexed { i, (value, name) ->
            val on = value == selected
            if (i > 0) Box(Modifier.width(LumiShape.border).fillMaxHeight().background(c.ink))
            Box(
                Modifier.weight(1f).heightIn(min = 44.dp).background(if (on) c.blue else Color.Transparent)
                    .selectable(on, role = Role.RadioButton, interactionSource = null, indication = null) { onSelect(value) },
                contentAlignment = Alignment.Center,
            ) { Txt(name, style = anek(16f, if (on) 750 else 600), color = if (on) c.onBlue else c.ink, maxLines = 1) }
        }
    }
}

/** The slider with a skewed handle. */
@Composable
fun SlantSlider(value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit, label: String, modifier: Modifier = Modifier, step: Float = 1f) {
    val c = Lumi.colors
    val change by rememberUpdatedState(onChange)
    fun snap(v: Float) = ((v / step).roundToInt() * step).coerceIn(range)
    Canvas(
        modifier.fillMaxWidth().height(44.dp)
            .semantics {
                contentDescription = label
                progressBarRangeInfo = ProgressBarRangeInfo(value, range)
                setProgress { change(snap(it)); true }
            }
            .pointerInput(range, step) {
                val knob = 16.dp.toPx()
                fun at(x: Float) = snap(range.start + ((x - knob / 2) / (size.width - knob)).coerceIn(0f, 1f) * (range.endInclusive - range.start))
                awaitEachGesture {
                    val down = awaitFirstDown()
                    change(at(down.position.x))
                    down.consume()
                    drag(down.id) { change(at(it.position.x)); it.consume() }
                }
            },
    ) {
        val knob = 16.dp.toPx()
        val h = 28.dp.toPx()
        val f = ((value - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f)
        val x = f * (size.width - knob)
        val y = size.height / 2
        val track = 6.dp.toPx()
        drawRect(c.hair, Offset(0f, y - track / 2), Size(size.width, track))
        drawRect(c.ink, Offset(0f, y - track / 2), Size(x + knob / 2, track))
        val lean = h * .088f
        val path = Path().apply {
            moveTo(x + lean, y - h / 2); lineTo(x + knob + lean, y - h / 2)
            lineTo(x + knob - lean, y + h / 2); lineTo(x - lean, y + h / 2); close()
        }
        drawPath(path, c.blue)
        drawPath(path, Ink, style = Stroke(LumiShape.border.toPx(), join = StrokeJoin.Miter))
    }
}

/** Lines of a blue pencil sketch: [bold] ones and the thin [light] ones beside them. Paths are SVG data. */
class Pencil(val width: Float, val height: Float, val bold: List<String>, val light: List<String> = emptyList())

/** Anything that isn't here yet is drawn like this. */
@Composable
fun PencilSketch(sketch: Pencil, modifier: Modifier = Modifier, stretch: Boolean = false, color: Color = Lumi.colors.pencil) {
    val bold = remember(sketch) { sketch.bold.map { PathParser().parsePathString(it).toPath() } }
    val light = remember(sketch) { sketch.light.map { PathParser().parsePathString(it).toPath() } }
    Canvas(modifier) {
        val sx = size.width / sketch.width
        val sy = if (stretch) size.height / sketch.height else sx
        pencilLines(bold, light, color, sx, sy)
    }
}

private fun DrawScope.pencilLines(bold: List<Path>, light: List<Path>, color: Color, sx: Float, sy: Float) {
    // Lines keep the same width however big the sketch is.
    val dot = density / minOf(sx, sy)
    scale(sx, sy, Offset.Zero) {
        light.forEach { drawPath(it, color, .6f, Stroke(1f * dot, cap = StrokeCap.Round, join = StrokeJoin.Round)) }
        bold.forEach { drawPath(it, color, style = Stroke(1.7f * dot, cap = StrokeCap.Round, join = StrokeJoin.Round)) }
    }
}
