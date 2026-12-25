package app.lumi.reader

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.lumi.data.Chapter
import app.lumi.data.numberText
import app.lumi.data.short
import app.lumi.data.title
import app.lumi.ui.components.ChapterNumber
import app.lumi.ui.components.Icon
import app.lumi.ui.components.IconButton
import app.lumi.ui.components.Icons
import app.lumi.ui.components.LumiIcon
import app.lumi.ui.components.Txt
import app.lumi.ui.components.tap
import app.lumi.ui.theme.Blue
import app.lumi.ui.theme.Ink
import app.lumi.ui.theme.Lumi
import app.lumi.ui.theme.LumiShape
import app.lumi.ui.theme.LumiType
import app.lumi.ui.theme.anek
import kotlin.math.roundToInt

/** "48. A letter in his hand" */
val Chapter.heading: String get() = numberText?.takeIf { title != "Chapter $it" }?.let { "$it. $title" } ?: title

@Composable
fun TopBar(chapter: Chapter?, series: String, onBack: () -> Unit, onSeries: () -> Unit, onSettings: () -> Unit) {
    val c = Lumi.colors
    Column(Modifier.fillMaxWidth().background(c.paper).tap(role = null) {}.statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(59.5.dp).padding(horizontal = 6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(Icons.Back, "Close reader", onBack)
            Column(Modifier.weight(1f).heightIn(min = 46.dp).tap("Open the series page", onClick = onSeries), verticalArrangement = Arrangement.Center) {
                Txt(chapter?.heading ?: "Opening", style = anek(17f, 700, lineHeight = 1.25f), maxLines = 1)
                Txt(series, style = LumiType.small.copy(lineHeight = LumiType.small.fontSize * 1.25f), color = c.ink2, maxLines = 1)
            }
            IconButton(Icons.Tune, "Reader settings", onSettings)
        }
        Box(Modifier.fillMaxWidth().height(LumiShape.border).background(c.ink))
    }
}

@Composable
fun BottomBar(model: ReaderModel, section: Section?, onList: () -> Unit) {
    val c = Lumi.colors
    val before = section?.let(model::before)
    val after = section?.let(model::after)
    Column(Modifier.fillMaxWidth().background(c.paper).tap(role = null) {}.navigationBarsPadding()) {
        Box(Modifier.fillMaxWidth().height(LumiShape.border).background(c.ink))
        Row(Modifier.fillMaxWidth().height(63.5.dp)) {
            BarButton(before?.let { "Previous: ${it.short}" } ?: "No earlier chapter", Modifier.width(82.dp), before != null, onClick = { before?.let(model::show) }) {
                Icon(Icons.Back)
                before?.numberText?.let { Txt(it, style = number, maxLines = 1) }
            }
            // "168 of 171" needs more room than "48 of 61".
            BarButton("Chapters", Modifier.weight(if (model.chapters.size < 100) 1f else 1.45f), section != null, onClick = onList) {
                Icon(Icons.List)
                val at = model.chapters.indexOfFirst { it.id == section?.chapter?.id }
                if (at >= 0) Txt(if (model.chapters.size < 1000) "${at + 1} of ${model.chapters.size}" else "${at + 1}", style = number, maxLines = 1)
            }
            BarButton(if (model.auto) "Stop scrolling" else "Scroll by itself", Modifier.weight(1f), section?.pages != null, on = model.auto, onClick = {
                model.auto = !model.auto
                if (model.auto) model.controls = false
            }) { AutoLabel(if (model.auto) Icons.Pause else Icons.Play, if (model.auto) "Stop" else "Auto", if (model.auto) c.onBlue else c.ink) }
            BarButton(after?.let { "Next: ${it.short}" } ?: "No later chapter", Modifier.width(82.dp), after != null, onClick = { after?.let(model::show) }) {
                after?.numberText?.let { Txt(it, style = number, maxLines = 1) }
                Icon(Icons.Next)
            }
        }
    }
}

private val number = anek(16f, 650).copy(fontFeatureSettings = "tnum")

@Composable
private fun AutoLabel(icon: LumiIcon, text: String, color: Color) {
    Icon(icon, color = color)
    Txt(text, style = number, color = color, maxLines = 1)
}

@Composable
private fun BarButton(label: String, modifier: Modifier, enabled: Boolean, on: Boolean = false, onClick: () -> Unit, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier.fillMaxHeight().background(if (on) Lumi.colors.blue else Color.Transparent).tap(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = label }.alpha(if (enabled) 1f else .35f),
        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/** Progress through the chapter on the right edge, for when the controls are hidden. */
@Composable
fun Thread(strip: StripState, modifier: Modifier = Modifier) {
    Canvas(modifier.width(4.dp).fillMaxHeight()) {
        val f = strip.now?.takeIf { it.section.pages != null }?.let(strip::progress) ?: return@Canvas
        drawRect(Ink.copy(alpha = .25f))
        val h = size.height * f
        if (h > 0) {
            drawRect(Ink, Offset(-1f, 0f), Size(size.width + 1f, h + 1f))
            drawRect(Blue, size = Size(size.width, h))
        }
    }
}

/**
 * The whole chapter in small, with a frame around the part on screen. Drag it to move. A chapter too
 * long to fit keeps a width that can still be read, and the map slides along with the place in it.
 */
@Composable
fun ChapterMap(strip: StripState, section: Section, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    BoxWithConstraints(modifier.width(62.dp).fillMaxHeight()) {
        val room = constraints.maxHeight.toFloat()
        val widest = with(density) { 52.dp.toPx() }
        val narrowest = with(density) { 40.dp.toPx() }
        val tall by rememberUpdatedState(section.height)
        val width = (room / section.height).coerceIn(narrowest, widest)
        val whole = section.height * width
        val shown = minOf(whole, room)
        val slide = { (whole - shown) * (strip.now?.takeIf { it.section === section }?.let(strip::progress) ?: 0f) }
        val seen by rememberUpdatedState(shown)

        fun move(y: Float) {
            strip.goTo(section, ((y / seen).coerceIn(0f, 1f) * tall - strip.screen / 2).coerceAtLeast(0f))
        }
        Box(
            Modifier.fillMaxSize()
                .semantics {
                    contentDescription = "Position in chapter"
                    progressBarRangeInfo = ProgressBarRangeInfo(strip.now?.let(strip::progress) ?: 0f, 0f..1f)
                    setProgress { strip.goTo(section, it * (section.height - strip.screen).coerceAtLeast(0f)); true }
                }
                .pointerInput(section) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        if (down.position.y > seen + 24.dp.toPx()) return@awaitEachGesture
                        down.consume()
                        strip.dragging = true
                        try {
                            move(down.position.y)
                            drag(down.id) { move(it.position.y); it.consume() }
                        } finally {
                            strip.dragging = false
                        }
                    }
                },
            contentAlignment = Alignment.TopEnd,
        ) {
            val w = with(density) { width.toDp() }
            val line = LumiShape.border
            Box(
                Modifier.size(w, with(density) { shown.toDp() }).drawBehind {
                    val edge = 5.dp.toPx()
                    drawRect(Color.White, Offset(-edge, -edge), Size(size.width + 2 * edge, size.height + 2 * edge))
                },
            ) {
                Box(Modifier.fillMaxSize().clipToBounds()) {
                    Canvas(Modifier.width(w).requiredHeight(with(density) { whole.toDp() }).align(Alignment.TopStart).graphicsLayer { translationY = (whole - shown) / 2 - slide() }) {
                        val tops = section.tops
                        for (i in 0 until tops.size - 1) {
                            val y = (tops[i] * width).roundToInt()
                            val h = (tops[i + 1] * width).roundToInt() - y
                            val thumb = section.thumbs[i]
                            if (thumb != null) {
                                drawImage(thumb, dstOffset = IntOffset(0, y), dstSize = IntSize(size.width.roundToInt(), h))
                            } else {
                                val b = 1.7.dp.toPx()
                                val gap = 3.dp.toPx()
                                drawRect(Color(0xFF3F9FC4), Offset(gap, y + gap), Size(size.width - 2 * gap, h - 2 * gap), style = Stroke(b))
                                drawLine(Color(0x993F9FC4), Offset(gap, y + gap), Offset(size.width - gap, y + h - gap), b / 2)
                            }
                        }
                    }
                }
                Canvas(Modifier.fillMaxSize()) {
                    val b = line.toPx()
                    drawRect(Ink, Offset(-b / 2, -b / 2), Size(size.width + b, size.height + b), style = Stroke(b))
                    val now = strip.now?.takeIf { it.section === section } ?: return@Canvas
                    val s = slide()
                    val from = (now.y * width - s).coerceIn(0f, size.height)
                    val to = ((now.y + strip.screen) * width - s).coerceIn(0f, size.height)
                    val least = 12.dp.toPx()
                    val high = (to - from).coerceAtLeast(least)
                    val y = from.coerceAtMost(size.height - high)
                    val out = 7.dp.toPx()
                    val edge = 3.5.dp.toPx()
                    val white = 2.dp.toPx()
                    val box = Size(size.width + 2 * out, high)
                    drawRect(Color.White, Offset(-out - white / 2, y - white / 2), Size(box.width + white, box.height + white), style = Stroke(white))
                    drawRect(Color(0x2E9FD8EE), Offset(-out, y), box)
                    drawRect(Color(0xFF17607F), Offset(-out + edge / 2, y + edge / 2), Size(box.width - edge, box.height - edge), style = Stroke(edge))
                }
            }
        }
    }
}

/** Every chapter, newest first, opened at the one on screen. */
@Composable
fun ColumnScope.ChapterList(chapters: List<Chapter>, current: Long?, title: Boolean = true, onPick: (Chapter) -> Unit) {
    if (title) Txt("Chapters", Modifier.padding(start = LumiShape.margin, end = LumiShape.margin, bottom = 8.dp), LumiType.sheetTitle)
    val newest = chapters.asReversed()
    val high = LocalConfiguration.current.screenHeightDp
    val at = newest.indexOfFirst { it.id == current }.coerceAtLeast(0)
    val state = rememberLazyListState((at - high * .3f / 58).roundToInt().coerceAtLeast(0))
    LazyColumn(Modifier.weight(1f, fill = false), state) {
        items(newest, key = { it.id }) { chapter ->
            val c = Lumi.colors
            val here = chapter.id == current
            val quiet = chapter.read && !here
            Row(
                Modifier.fillMaxWidth().background(if (here) c.blue else Color.Transparent).tap { onPick(chapter) }
                    .heightIn(min = 58.dp).padding(horizontal = LumiShape.margin, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val color = if (here) c.onBlue else if (quiet) c.ink2 else c.ink
                ChapterNumber(chapter, color, quiet)
                Txt(chapter.title, Modifier.weight(1f), if (quiet) anek(17f, 450, lineHeight = 1.25f) else LumiType.row, color, maxLines = 2)
            }
        }
    }
}
