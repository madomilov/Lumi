package app.lumi.reader

import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberScrollable2DState
import androidx.compose.foundation.gestures.scrollable2D
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lumi.data.ChapterPage
import app.lumi.data.PageState
import app.lumi.data.ReaderSettings
import app.lumi.ui.components.LinkButton
import app.lumi.ui.components.Pencil
import app.lumi.ui.components.PencilSketch
import app.lumi.ui.components.Txt
import app.lumi.ui.theme.Ink
import app.lumi.ui.theme.Lumi
import app.lumi.ui.theme.LumiMotion
import app.lumi.ui.theme.LumiType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.floor
import kotlin.math.roundToInt

/** One piece of the strip. */
sealed interface Piece {
    val section: Section
    val key: String

    /** A page that isn't here yet. Shares its key with the page's first slice, so the place on screen stays put. */
    class Frame(override val section: Section, val page: ChapterPage) : Piece {
        override val key = "${section.chapter.id}/${page.index}/0"
    }

    class Slice(override val section: Section, val image: PageImage, val index: Int) : Piece {
        override val key = "${section.chapter.id}/${image.page}/$index"
    }

    /** What comes after the pages. Or, when [instead], what shows until they're found: it then holds the first page's place. */
    class End(override val section: Section, val instead: Boolean) : Piece {
        override val key = if (instead) "${section.chapter.id}/0/0" else "${section.chapter.id}/end"
    }
}

/** What's on screen: the chapter in the middle of it, and where the top of the screen is in that chapter. */
data class Spot(val section: Section, val y: Float)

/** Where everything in the strip is, how wide it is, and moving it. */
@Stable
class StripState(val list: LazyListState, private val model: ReaderModel) {
    var view by mutableStateOf(IntSize.Zero)
    var width by mutableIntStateOf(0)
        private set
    private var pan by mutableFloatStateOf(0f)
    var zoom by mutableFloatStateOf(1f)
        private set

    /** True while the map is being dragged. */
    var dragging by mutableStateOf(false)

    val left: Int get() = if (width <= view.width) (view.width - width) / 2 else pan.roundToInt()

    /** The height of the screen in strip widths. */
    val screen: Float get() = if (width == 0) 1f else view.height.toFloat() / width

    val pieces: List<Piece> by derivedStateOf {
        model.sections.flatMap { s ->
            s.pages?.pages.orEmpty().flatMap { page ->
                val image = s.images[page.index]
                if (image == null) listOf(Piece.Frame(s, page)) else List(image.slices) { Piece.Slice(s, image, it) }
            } + Piece.End(s, instead = s.pages == null)
        }
    }
    private val byKey: Map<Any, Piece> by derivedStateOf { pieces.associateBy { it.key } }

    fun top(piece: Piece): Float = when (piece) {
        is Piece.Frame -> piece.section.tops[piece.page.index]
        is Piece.Slice -> piece.section.tops[piece.image.page] + piece.image.top(piece.index).toFloat() / piece.image.width
        is Piece.End -> piece.section.height
    }

    /** The chapter at [at] pixels from the top of the screen, and how far down that chapter [from] is. */
    fun spot(at: Float, from: Float = 0f): Spot? {
        if (width == 0) return null
        val items = list.layoutInfo.visibleItemsInfo
        val item = items.find { at < it.offset + it.size } ?: items.lastOrNull() ?: return null
        val piece = byKey[item.key] ?: return null
        return Spot(piece.section, top(piece) + (from - item.offset) / width)
    }

    val now: Spot? by derivedStateOf { spot(view.height * .5f) }

    /** How far through the chapter, from 0 to 1. */
    fun progress(spot: Spot): Float = (spot.y / (spot.section.height - screen).coerceAtLeast(.001f)).coerceIn(0f, 1f)

    /** Puts [y] of a chapter at [at] pixels from the top of the screen. */
    fun goTo(section: Section, y: Float, at: Float = 0f) {
        val pieces = pieces
        val end = section.height
        val index: Int
        if (y >= end) {
            index = pieces.indexOfFirst { it is Piece.End && it.section === section }
        } else {
            val page = section.pageAt(y)
            val image = section.images[page]
            val slice = if (image == null) 0 else floor((y - section.tops[page]) * image.width / PageImage.SLICE).toInt().coerceIn(0, image.slices - 1)
            index = pieces.indexOfFirst { it.section === section && (it is Piece.Frame && it.page.index == page || it is Piece.Slice && it.image.page == page && it.index == slice) }
        }
        if (index < 0) return
        list.requestScrollToItem(index, ((y - top(pieces[index])) * width - at).roundToInt())
    }

    /** Changes the width and keeps the same spot at the top of the screen. */
    fun resize(base: Int) {
        val w = (base * zoom).roundToInt()
        if (w == width || w == 0) return
        val spot = spot(0f)
        width = w
        pan = pan.coerceIn(minOf(0f, (view.width - w).toFloat()), 0f)
        if (spot != null) goTo(spot.section, spot.y)
    }

    /** Zooms in to twice the size around [point], or back out. */
    suspend fun zoomAt(point: Offset, base: Int, calm: Boolean) {
        val spot = spot(point.y, point.y) ?: return
        if (spot.y >= spot.section.height) return
        val x = ((point.x - left) / width).coerceIn(0f, 1f)
        zoom = if (zoom > 1f) 1f else 2f
        val from = width
        val to = (base * zoom).roundToInt()
        fun step(w: Int) {
            width = w
            pan = (point.x - x * w).coerceIn(minOf(0f, (view.width - w).toFloat()), 0f)
            goTo(spot.section, spot.y, point.y)
        }
        if (calm) return step(to)
        list.scroll(MutatePriority.UserInput) {
            var start = 0L
            while (true) {
                val t = withFrameNanos { now -> if (start == 0L) start = now; (now - start) / 1e6f / LumiMotion.CONTROL }
                step((from + (to - from) * LumiMotion.ease.transform(t.coerceIn(0f, 1f))).roundToInt())
                if (t >= 1f) break
            }
        }
    }

    /** Moves by a drag when zoomed in. Returns the part that was used. */
    fun drag(by: Offset): Offset {
        val before = pan
        pan = (pan + by.x).coerceIn(minOf(0f, (view.width - width).toFloat()), 0f)
        return Offset(pan - before, -list.dispatchRawDelta(-by.y))
    }

    /** The slices after the last one on screen. */
    fun ahead(count: Int): List<Piece.Slice> {
        val last = list.layoutInfo.visibleItemsInfo.lastOrNull() ?: return emptyList()
        val from = pieces.indexOfFirst { it.key == last.key }
        return if (from < 0) emptyList() else pieces.subList(from + 1, (from + 1 + count).coerceAtMost(pieces.size)).filterIsInstance<Piece.Slice>()
    }
}

val PageFrame = Pencil(
    412f, 560f,
    bold = listOf("M14 24L398 14L396 540L16 546Z"),
    light = listOf("M8 30L404 18M20 10L22 552M392 10L390 552", "M40 70L180 220M84 60L240 230M250 300L360 510M210 310L300 520"),
)

/** The pages, one under the other, with what comes after each chapter. */
@OptIn(FlowPreview::class)
@Composable
fun Strip(model: ReaderModel, strip: StripState, prefs: ReaderSettings, end: @Composable (Section) -> Unit) {
    val calm = Lumi.calm
    val scope = rememberCoroutineScope()
    val settings by rememberUpdatedState(prefs)
    val base = (strip.view.width * prefs.stripWidth).roundToInt()
    val density = LocalDensity.current
    val list = strip.list

    LaunchedEffect(base) { strip.resize(base) }

    // Goes back to the exact spot, once the page it's on is ready.
    LaunchedEffect(strip) {
        snapshotFlow { model.sections.firstOrNull { it.startAt != null && it.pages != null }.takeIf { strip.width > 0 } }.collectLatest { section ->
            val start = section?.startAt ?: return@collectLatest
            strip.goTo(section, section.tops[start.page])
            val page = section.pages!!.pages[start.page]
            snapshotFlow { section.images[start.page] != null }.let { ready ->
                val waiting = launch { page.state.filter { it is PageState.Failed }.first(); section.startAt = null }
                ready.first { it }
                waiting.cancel()
            }
            val image = section.images[start.page] ?: return@collectLatest
            strip.goTo(section, section.tops[start.page] + start.offset * image.height / image.width)
            section.startAt = null
        }
    }
    // Next, previous and the chapter list.
    LaunchedEffect(strip) {
        snapshotFlow { model.goTo }.collect { if (it != null) { strip.goTo(it, 0f); model.goTo = null } }
    }

    // Loads what's near. While the map is dragged past pages, only where it rests.
    LaunchedEffect(strip) {
        snapshotFlow { strip.now?.let { it.section to it.section.pageAt(it.y) } }.distinctUntilChanged().collectLatest { at ->
            if (strip.dragging) delay(120)
            if (at != null) model.want(at.first, at.second)
        }
    }
    LaunchedEffect(strip) {
        snapshotFlow { list.layoutInfo.visibleItemsInfo.lastOrNull()?.key to strip.pieces.size }.distinctUntilChanged().collect {
            strip.ahead(4).forEach { model.slices.load(it.image, it.index) }
        }
    }
    // Starts the next chapter before this one ends.
    LaunchedEffect(strip) {
        snapshotFlow {
            val last = model.sections.lastOrNull()
            val now = strip.now
            settings.flowIntoNext && last?.pages != null && last.startAt == null && now?.section === last && now.y + strip.screen * 2.5f > last.height
        }.distinctUntilChanged().collect { if (it) model.flow() }
    }
    LaunchedEffect(strip) {
        snapshotFlow {
            val now = strip.now
            model.sections.filter { s ->
                // The bottom of the strip came on screen, or is already above it.
                when {
                    now == null || s.pages == null || s.startAt != null -> false
                    now.section === s -> now.y + strip.screen >= s.height - .01f && s.images.containsKey(s.pages!!.pages.lastIndex)
                    else -> model.sections.indexOf(s) < model.sections.indexOf(now.section)
                }
            }
        }.distinctUntilChanged().collect { it.forEach(model::finished) }
    }
    fun save() {
        val now = strip.now ?: return
        val s = now.section
        if (s.pages == null) return
        val y = now.y.coerceIn(0f, s.height)
        val page = s.pageAt(y)
        model.save(s, Place(page, ((y - s.tops[page]) / (s.tops[page + 1] - s.tops[page])).coerceIn(0f, 1f)), strip.progress(now))
    }
    LaunchedEffect(strip) { snapshotFlow { strip.now }.debounce(400).collect { save() } }
    LifecycleStartEffect(strip) { onStopOrDispose { save() } }

    val drag = rememberScrollable2DState { strip.drag(it) }
    LaunchedEffect(strip) {
        snapshotFlow { list.isScrollInProgress || drag.isScrollInProgress }.filter { it }.collect { model.controls = false }
    }
    LaunchedEffect(model.auto) {
        if (!model.auto) return@LaunchedEffect
        while (true) {
            try {
                list.scroll {
                    var last = withFrameNanos { it }
                    while (true) {
                        val now = withFrameNanos { it }
                        scrollBy((now - last) / 1e9f * settings.autoScrollSpeed * density.density)
                        last = now
                        if (!list.canScrollForward) break
                    }
                }
                model.auto = false
                model.controls = true
                return@LaunchedEffect
            } catch (e: CancellationException) {
                // A finger moved the strip. Goes on from there once it lets go.
                currentCoroutineContext().ensureActive()
                // At least one frame, because a finger can hold the strip before it counts as scrolling.
                do withFrameNanos { } while (list.isScrollInProgress)
            }
        }
    }

    fun toggle() {
        if (model.auto) { model.auto = false; model.controls = true } else model.controls = !model.controls
    }
    val (paper, _) = prefs.background.colours
    LazyColumn(
        Modifier.fillMaxSize().background(paper).onSizeChanged { strip.view = it }
            .semantics { onClick("Show or hide the controls") { toggle(); true } }
            // A strip that scrolls by itself takes every touch as a hand on it, so a tap has to be caught earlier.
            .pointerInput(strip) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    if (!model.auto) return@awaitEachGesture
                    val up = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                        while (true) {
                            val c = awaitPointerEvent(PointerEventPass.Initial).changes.first()
                            if ((c.position - down.position).getDistance() > viewConfiguration.touchSlop) return@withTimeoutOrNull null
                            if (!c.pressed) return@withTimeoutOrNull c
                        }
                        @Suppress("UNREACHABLE_CODE") null
                    }
                    if (up != null) { up.consume(); toggle() }
                }
            }
            .pointerInput(strip) {
                detectTapGestures(
                    onDoubleTap = { p ->
                        model.controls = false
                        scope.launch { strip.zoomAt(p, (strip.view.width * settings.stripWidth).roundToInt(), calm) }
                    },
                    onTap = { p ->
                        val y = p.y / size.height
                        if (settings.tapToMove && !model.auto && !model.controls && (y < .25f || y > .75f)) {
                            val by = (if (y > .5f) 1 else -1) * size.height * .78f
                            scope.launch { if (calm) list.scroll { scrollBy(by) } else list.animateScrollBy(by) }
                        } else {
                            toggle()
                        }
                    },
                )
            }
            .scrollable2D(drag, enabled = strip.zoom > 1f)
            // Until it's at the right spot, the pencil page behind it shows.
            .graphicsLayer { alpha = if (model.sections.any { it.startAt != null }) 0f else 1f }
            .drawWithContent {
                drawContent()
                if (settings.warmth > 0) drawRect(Warm, alpha = settings.warmth * .5f, blendMode = BlendMode.Multiply)
                if (settings.brightness < 1) drawRect(Color.Black, alpha = (1 - settings.brightness) * .8f)
            },
        state = list,
        userScrollEnabled = strip.zoom <= 1f,
    ) {
        items(strip.pieces, key = { it.key }, contentType = { it::class }) { piece ->
            when (piece) {
                is Piece.Frame -> FramePiece(strip, piece.page) { model.retry(piece.section, piece.page.index) }
                is Piece.Slice -> SlicePiece(strip, model.slices, piece)
                is Piece.End -> Box(Modifier.fillMaxWidth().background(paper)) { end(piece.section) }
            }
        }
    }
}

private val Warm = Color(0xFFFF8A1F)

/** Measures at the strip's width and places it where the strip is, without composing again. */
private fun Modifier.inStrip(strip: StripState, height: (width: Int) -> Int) = layout { measurable, _ ->
    val w = strip.width
    val h = height(w)
    val p = measurable.measure(Constraints.fixed(w, h))
    layout(strip.view.width, h) { p.place(strip.left, 0) }
}

@Composable
private fun SlicePiece(strip: StripState, cache: SliceCache, piece: Piece.Slice) {
    val image = piece.image
    val slice = piece.index
    var bitmap by remember(image, slice) { mutableStateOf(cache.get(image, slice)) }
    LaunchedEffect(image, slice) { if (bitmap == null) bitmap = cache.load(image, slice) }
    Spacer(
        Modifier.inStrip(strip) { w ->
            // Rounded from the page's top, so slices meet exactly and no line shows between them.
            val scale = w.toFloat() / image.width
            (image.top(slice + 1) * scale).roundToInt() - (image.top(slice) * scale).roundToInt()
        }.semantics { if (slice == 0) contentDescription = "Page ${image.page + 1}" }.drawBehind {
            val b = bitmap
            if (b == null) drawRect(Color.White)
            else drawImage(b, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.Medium)
        },
    )
}

@Composable
private fun FramePiece(strip: StripState, page: ChapterPage, onRetry: () -> Unit) {
    val state by page.state.collectAsStateWithLifecycle()
    Box(Modifier.inStrip(strip) { (it * Section.FRAME).roundToInt() }.background(Color.White), contentAlignment = Alignment.Center) {
        PencilSketch(PageFrame, Modifier.fillMaxSize())
        val s = state
        if (s is PageState.Failed) {
            Column(Modifier.padding(40.dp).background(Color.White).padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Txt("Page ${page.index + 1} didn't load", style = LumiType.row, color = Ink)
                Txt(s.message, color = Ink)
                LinkButton("Try again", onRetry, color = Color(0xFF17607F))
            }
        }
    }
}
