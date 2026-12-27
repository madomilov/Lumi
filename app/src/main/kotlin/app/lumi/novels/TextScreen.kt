package app.lumi.novels

import app.lumi.reader.keepsPlace
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.lumi.data.PageStore
import app.lumi.data.ReaderBackground
import app.lumi.data.ReaderSettings
import app.lumi.data.TextSettings
import app.lumi.data.numberText
import app.lumi.data.title
import app.lumi.engine.SourceImage
import app.lumi.lumi
import app.lumi.reader.ChapterMap
import app.lumi.reader.EndOfChapter
import app.lumi.reader.PageFrame
import app.lumi.reader.ReaderFrame
import app.lumi.reader.Scrolling
import app.lumi.reader.colours
import app.lumi.reader.readerLight
import app.lumi.reader.readerTaps
import app.lumi.ui.LocalShell
import app.lumi.ui.components.PencilSketch
import app.lumi.ui.theme.Lumi
import app.lumi.ui.theme.LumiShape
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filterNotNull
import java.io.File
import kotlin.math.roundToInt

/** A bit softer than the bars' colour on dark backgrounds, because there's a lot of it. */
val ReaderBackground.words: Color
    get() = when (this) {
        ReaderBackground.White -> Color(0xFF15131C)
        ReaderBackground.Grey -> Color(0xFFF3F5F7)
        ReaderBackground.Black -> Color(0xFFD3D8DD)
    }

/** The reader for novels. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TextScreen(chapterId: Long, prefs: ReaderSettings, onChapter: (Long) -> Unit) {
    val parts = LocalContext.current.lumi
    val shell = LocalShell.current
    val fonts = LocalFontFamilyResolver.current
    val saved by parts.text.now.collectAsStateWithLifecycle()
    val text = saved ?: return
    val model = viewModel { TextModel(parts, chapterId, fonts) }
    val list = rememberLazyListState()
    val strip = remember(model, list) { TextStrip(list, model) }

    val density = LocalDensity.current
    // The top bar goes away while reading, but the text keeps its place.
    val top = WindowInsets.statusBarsIgnoringVisibility.getTop(density) + with(density) { 62.dp.roundToPx() }
    val look by rememberUpdatedState(
        strip.view.width.takeIf { it > 0 }?.let { Look(text.copy(autoScrollSpeed = 0f), it, top, density.density, density.fontScale) },
    )
    LaunchedEffect(strip) { snapshotFlow { look }.filterNotNull().conflate().collect { strip.restyle(it) } }

    val (paper, front) = prefs.background.colours
    ReaderFrame(
        model, strip, prefs, onChapter,
        onSettings = { shell.showSheet(clear = true, low = true) { TextSettingsSheet() } },
        // It would lie on top of the text that the settings are changing.
        mapShown = !shell.sheetOpen,
        map = { section ->
            ChapterMap(strip, section, paper, front, shape = { room ->
                val scale = room / section.height
                val wide = (strip.view.width * scale).coerceIn(30.dp.toPx(), 52.dp.toPx())
                Size(wide, minOf(room, section.height * wide / strip.view.width * 1.6f))
            }) { drawText(section, prefs.background.words) }
        },
    ) {
        if (model.sections.any { it.startAt != null }) WaitingText(text)
        TextList(model, strip, prefs, text)
    }
}

@Composable
private fun TextList(model: TextModel, strip: TextStrip, prefs: ReaderSettings, text: TextSettings) {
    val (paper, _) = prefs.background.colours
    val words = prefs.background.words

    // Goes back to the exact spot.
    LaunchedEffect(strip) {
        snapshotFlow { model.sections.firstOrNull { it.startAt != null && it.ready } }.collect { section ->
            strip.goTo(section ?: return@collect, section.yOf(section.startAt!!))
            section.startAt = null
        }
    }
    Scrolling(model, strip, prefs, text.autoScrollSpeed)

    LazyColumn(
        Modifier.fillMaxSize().background(paper).onSizeChanged { strip.view = it }
            .readerTaps(model, strip, prefs)
            .keepsPlace(strip)
            .graphicsLayer { alpha = if (model.sections.any { it.startAt != null }) 0f else 1f }
            .readerLight(prefs),
        state = strip.list,
    ) {
        items(strip.items, key = { it.key }, contentType = { it.end }) { item ->
            if (item.end) Box(Modifier.fillMaxWidth().background(paper)) { EndOfChapter(model, item.section, prefs) { WaitingText(text) } }
            else Piece(item, words, model.series?.sourceId)
        }
    }
}

/** As wide as the screen, and as high as the chapter's layout says. */
private fun Modifier.asHighAs(height: () -> Float) = layout { measurable, constraints ->
    val h = height().roundToInt()
    val p = measurable.measure(Constraints.fixed(constraints.maxWidth, h))
    layout(p.width, h) { p.place(0, 0) }
}

@Composable
private fun Piece(item: TextItem, color: Color, sourceId: Long?) {
    val section = item.section
    val laid = section.laid?.getOrNull(item.index) ?: return
    if (laid.block is Block.Picture) return Picture(item, laid, laid.block, sourceId)
    Spacer(
        Modifier.asHighAs { laid.height }.drawBehind { drawPiece(laid, color) }.semantics {
            when (val block = laid.block) {
                null -> {
                    val c = section.chapter
                    text = AnnotatedString(listOfNotNull(c.numberText?.let { "Chapter $it" }, c.title.takeIf { laid.lines != null }).joinToString(", "))
                    heading()
                }
                is Block.Words -> {
                    text = block.text
                    if (block.kind == Block.Kind.Heading) heading()
                }
                else -> contentDescription = "A pause"
            }
        },
    )
}

private fun DrawScope.drawPiece(piece: Laid, color: Color) {
    piece.number?.let { drawText(it, color, Offset(piece.left, piece.above)) }
    piece.lines?.let { drawText(it, color, Offset(piece.left, piece.above + piece.numberHeight)) }
    if ((piece.block as? Block.Words)?.kind == Block.Kind.Quote) {
        drawRect(color.copy(alpha = .35f), Offset(piece.left - 14.dp.toPx(), piece.above), Size(LumiShape.border.toPx(), piece.lines?.size?.height?.toFloat() ?: 0f))
    }
    if (piece.block == Block.Break) {
        val side = 9.dp.toPx()
        val gap = 9.dp.toPx()
        val lean = side * .249f / 2
        val from = size.width / 2 - (3 * side + 2 * gap) / 2
        val path = Path()
        for (i in 0..2) {
            val x = from + i * (side + gap)
            path.moveTo(x + lean, piece.above); path.lineTo(x + side + lean, piece.above)
            path.lineTo(x + side - lean, piece.above + side); path.lineTo(x - lean, piece.above + side); path.close()
        }
        drawPath(path, color.copy(alpha = .55f))
    }
}

@Composable
private fun Picture(item: TextItem, laid: Laid, picture: Block.Picture, sourceId: Long?) {
    val section = item.section
    val density = LocalDensity.current
    Box(Modifier.asHighAs { laid.height + section.picture(item.index).height }) {
        val size = section.picture(item.index)
        val known = section.pictures[item.index] != null
        val place = Modifier.layout { measurable, constraints ->
            val p = measurable.measure(Constraints.fixed(size.width, size.height))
            layout(constraints.maxWidth, constraints.maxHeight) { p.place((constraints.maxWidth - size.width) / 2, laid.above.roundToInt()) }
        }
        if (!known) PencilSketch(PageFrame, place, stretch = true)
        val from: Any? = remember(picture, section.text, sourceId) {
            when {
                picture.address.startsWith(PageStore.SAVED) -> section.text?.folder?.let { File(it, picture.address.removePrefix(PageStore.SAVED)) }
                sourceId != null -> SourceImage(sourceId, picture.address)
                else -> null
            }
        }
        if (from != null) AsyncImage(
            from, picture.about.ifEmpty { "Picture" }, place, contentScale = ContentScale.Fit,
            onState = { state ->
                if (state is AsyncImagePainter.State.Success && !known) {
                    val image = state.result.image
                    section.pictures[item.index] = IntSize(image.width.coerceAtLeast(1), image.height.coerceAtLeast(1)).let {
                        // A large picture may come smaller than it is. Its shape is what counts then.
                        if (it.width * density.density < size.width && it.width >= size.width) IntSize(size.width, size.width * it.height / it.width) else it
                    }
                }
            },
        )
    }
}

/** The chapter in small, one stroke for each line. */
private fun DrawScope.drawText(section: TextSection, color: Color) {
    val all = section.laid ?: return
    val look = section.look ?: return
    val across = size.width / look.width
    val down = size.height / section.height
    val soft = color.copy(alpha = .62f)
    // Lines closer together than this would run into one grey block.
    val least = 2.6.dp.toPx()
    val stroke = 1.1.dp.toPx()
    all.forEachIndexed { i, piece ->
        val y = (section.tops[i] + piece.above) * down
        val x = piece.left * across
        when (val block = piece.block) {
            null -> {
                val h = (piece.height - piece.above - piece.below) * down
                drawRect(color, Offset(x, y + h * .15f), Size(size.width * .6f, (h * .6f).coerceAtLeast(4.dp.toPx())))
            }
            Block.Break -> drawRect(color, Offset(size.width * .42f, y), Size(size.width * .16f, 2.dp.toPx()))
            is Block.Picture -> section.picture(i).let { drawRect(soft, Offset((look.width - it.width) / 2 * across, y), Size(it.width * across, it.height * down)) }
            is Block.Words -> {
                val lines = piece.lines ?: return@forEachIndexed
                val h = lines.size.height * down
                val n = (h / least).toInt().coerceIn(1, lines.lineCount)
                for (k in 0 until n) {
                    val line = (k + 1) * lines.lineCount / n - 1
                    val at = y + (k + .5f) * h / n
                    drawRect(soft, Offset(x + lines.getLineLeft(line) * across, at - stroke / 2), Size((lines.getLineRight(line) - lines.getLineLeft(line)) * across, stroke))
                }
                if (block.kind == Block.Kind.Heading) drawRoundRect(color, Offset(x, y), Size(lines.getLineRight(0) * across, (h * .6f).coerceAtLeast(stroke)), CornerRadius.Zero)
            }
        }
    }
}

/** Lines in blue pencil, where text will be. */
@Composable
fun WaitingText(text: TextSettings, modifier: Modifier = Modifier) {
    val color = Lumi.colors.pencil
    val screen = LocalConfiguration.current.screenHeightDp.dp
    Canvas(modifier.fillMaxWidth().height(screen)) {
        val page = minOf(size.width, 680.dp.toPx())
        val margin = text.margin.dp.toPx()
        val left = (size.width - page) / 2 + margin
        val wide = page - 2 * margin
        val step = text.size.dp.toPx() * text.spacing
        val pen = 1.7.dp.toPx()
        val from = 130.dp.toPx()
        drawPencil(color, left, from, wide * .24f, 34.dp.toPx(), pen)
        drawPencil(color, left, from + 48.dp.toPx(), wide * .66f, 20.dp.toPx(), pen)
        var y = from + 104.dp.toPx()
        var n = 0
        while (y < size.height) {
            val last = n % 5 == 4
            drawLine(color, Offset(left, y + (n * 7 % 3 - 1)), Offset(left + wide * if (last) .34f + (n * 13 % 40) / 100f else .94f + (n * 11 % 7) / 100f, y + (n * 5 % 3 - 1)), pen)
            y += if (last) step * 1.6f else step
            n++
        }
    }
}

private fun DrawScope.drawPencil(color: Color, x: Float, y: Float, w: Float, h: Float, pen: Float) = withTransform({}) {
    drawLine(color, Offset(x, y), Offset(x + w, y - pen), pen)
    drawLine(color, Offset(x + w, y - pen), Offset(x + w - pen, y + h), pen)
    drawLine(color, Offset(x + w - pen, y + h), Offset(x - pen, y + h + pen), pen)
    drawLine(color, Offset(x - pen, y + h + pen), Offset(x, y), pen)
}
