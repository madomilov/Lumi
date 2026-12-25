package app.lumi.reader

import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.lumi.data.Chapter
import app.lumi.data.ChapterPage
import app.lumi.data.ChapterPages
import app.lumi.data.PageState
import app.lumi.data.numberText
import app.lumi.data.short
import app.lumi.data.title
import app.lumi.lumi
import app.lumi.ui.LocalShell
import app.lumi.ui.components.IconButton
import app.lumi.ui.components.Icons
import app.lumi.ui.components.LinkButton
import app.lumi.ui.components.Pencil
import app.lumi.ui.components.PencilSketch
import app.lumi.ui.components.SlantButton
import app.lumi.ui.components.Txt
import app.lumi.ui.components.tap
import app.lumi.ui.theme.Ink
import app.lumi.ui.theme.Lumi
import app.lumi.ui.theme.LumiMotion
import app.lumi.ui.theme.LumiShape
import app.lumi.ui.theme.LumiType
import app.lumi.ui.theme.anek
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlin.math.roundToInt

/** One piece of the strip. */
private sealed interface Piece {
    val key: String

    /** A page that isn't here yet. Shares its key with the page's first slice, so the place on screen stays put. */
    data class Frame(val page: ChapterPage) : Piece {
        override val key get() = "${page.index}/0"
    }

    data class Slice(val image: PageImage, val index: Int) : Piece {
        override val key get() = "${image.page}/$index"
    }

    data object End : Piece {
        override val key get() = "end"
    }
}

private val frame = Pencil(
    412f, 560f,
    bold = listOf("M12 16L400 10L402 250L10 262Z", "M10 282L402 270L398 546L14 550Z"),
    light = listOf("M4 20L408 5M16 4L8 556M396 2L406 552", "M40 60L180 220M84 50L240 230M250 300L360 510M210 310L300 520"),
)

@OptIn(FlowPreview::class)
@Composable
fun ReaderScreen(chapterId: Long) {
    val parts = LocalContext.current.lumi
    val shell = LocalShell.current
    val model = viewModel { ReaderModel(parts, chapterId) }
    val open = model.open

    Immersive(hideBars = !model.controls)

    BoxWithConstraints(Modifier.fillMaxSize().background(Color.White)) {
        val width = constraints.maxWidth
        when {
            open != null -> androidx.compose.runtime.key(open) { Strip(model, open, width) }
            model.problem != null -> Column(Modifier.align(Alignment.Center).padding(horizontal = 26.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Txt("This chapter won't open", Modifier.padding(bottom = 6.dp), LumiType.sheetTitle, Ink)
                Txt(model.problem!!, Modifier.padding(bottom = 18.dp), color = Ink)
                SlantButton("Try again", model::load, icon = Icons.Refresh)
            }
            else -> PencilSketch(frame, Modifier.padding(top = 70.dp).fillMaxWidth().aspectRatio(412f / 560f))
        }
        val chapter = open?.chapter
        AnimatedVisibility(
            model.controls,
            enter = slideInVertically(tween<IntOffset>(if (Lumi.calm) 0 else 240, easing = LumiMotion.ease)) { -it },
            exit = slideOutVertically(tween<IntOffset>(if (Lumi.calm) 0 else 240, easing = LumiMotion.ease)) { -it },
        ) { TopBar(chapter, model.series?.title.orEmpty(), shell::back) }
    }
}

@OptIn(FlowPreview::class)
@Composable
private fun Strip(model: ReaderModel, open: ChapterPages, width: Int) {
    val pieces = open.pages.flatMap { page ->
        val image = model.images[page.index]
        if (image == null) listOf(Piece.Frame(page)) else List(image.slices) { Piece.Slice(image, it) }
    } + Piece.End
    val start = model.startAt
    // Until the first page is ready, every page is one piece, so the page number is also its place in the list.
    val list = rememberLazyListState(start?.page ?: 0)

    // Goes back to the exact spot, once the page it's on is ready.
    if (start != null) {
        LaunchedEffect(open) {
            val image = snapshotFlow { model.images[start.page] }.filter { it != null }.first()!!
            val y = (start.offset * image.height).toInt().coerceIn(0, image.height - 1)
            val slice = y / PageImage.SLICE
            val index = snapshotFlow { model.piecesBefore(open, start.page) }.first()
            list.scrollToItem(index + slice, ((y - image.top(slice)) * width.toFloat() / image.width).roundToInt())
            model.arrived()
        }
    }

    LaunchedEffect(open, width) {
        snapshotFlow { list.place(width, model) }.distinctUntilChanged().collect { it?.let { p -> model.want(p.page) } }
    }
    LaunchedEffect(open, width) {
        snapshotFlow { list.place(width, model) }.debounce(500).distinctUntilChanged().collect { it?.let(model::save) }
    }
    LifecycleStartEffect(open, width) { onStopOrDispose { list.place(width, model)?.let(model::save) } }
    LaunchedEffect(open) {
        snapshotFlow { list.layoutInfo.visibleItemsInfo.any { it.key == Piece.End.key } && model.images.size == open.pages.size }.first { it }
        model.finished()
    }
    // Decodes the next slices before they scroll in.
    LaunchedEffect(open) {
        snapshotFlow { list.layoutInfo.visibleItemsInfo.lastOrNull()?.key as? String }.distinctUntilChanged().collect { key ->
            val (page, slice) = key?.split('/')?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 2 } ?: return@collect
            model.next(open, page, slice, 4).forEach { (image, i) -> model.slices.load(image, i) }
        }
    }
    LaunchedEffect(open) {
        snapshotFlow { list.isScrollInProgress }.filter { it }.collect { if (model.startAt == null) model.controls = false }
    }

    LazyColumn(Modifier.fillMaxSize().tap(label = "Show or hide the controls", role = null) { model.controls = !model.controls }, state = list) {
        items(pieces, key = { it.key }, contentType = { it::class }) { piece ->
            when (piece) {
                is Piece.Frame -> FramePiece(piece.page) { model.retry(piece.page.index) }
                is Piece.Slice -> SlicePiece(model.slices, piece.image, piece.index, width)
                Piece.End -> EndPiece(open.chapter, model.next, model::show)
            }
        }
    }
}

private fun ReaderModel.piecesBefore(open: ChapterPages, page: Int): Int = (0 until page).sumOf { images[open.pages[it].index]?.slices ?: 1 }

/** The slices after this one, across pages. */
private fun ReaderModel.next(open: ChapterPages, page: Int, slice: Int, count: Int): List<Pair<PageImage, Int>> = buildList {
    var p = page
    var s = slice + 1
    while (size < count && p < open.pages.size) {
        val image = images[p] ?: break
        if (s < image.slices) add(image to s++) else { p++; s = 0 }
    }
}

/** What's at the top of the screen now. */
private fun LazyListState.place(width: Int, model: ReaderModel): Place? {
    val first = layoutInfo.visibleItemsInfo.firstOrNull() ?: return null
    val (page, slice) = (first.key as String).split('/').mapNotNull { it.toIntOrNull() }.takeIf { it.size == 2 } ?: return null
    val image = model.images[page] ?: return Place(page, 0f)
    val y = image.top(slice) + firstVisibleItemScrollOffset * image.width.toFloat() / width
    return Place(page, (y / image.height).coerceIn(0f, 1f))
}

@Composable
private fun SlicePiece(cache: SliceCache, image: PageImage, slice: Int, width: Int) {
    // Rounded from the page's top, so slices meet exactly and no line shows between them.
    val scale = width.toFloat() / image.width
    val height = (image.top(slice + 1) * scale).roundToInt() - (image.top(slice) * scale).roundToInt()
    var bitmap by remember(image, slice) { mutableStateOf(cache.get(image, slice)) }
    LaunchedEffect(image, slice) { if (bitmap == null) bitmap = cache.load(image, slice) }
    Canvas(
        Modifier.layout { measurable, _ ->
            val p = measurable.measure(Constraints.fixed(width, height))
            layout(width, height) { p.place(0, 0) }
        }.semantics { if (slice == 0) contentDescription = "Page ${image.page + 1}" },
    ) { bitmap?.let { drawImage(it, dstSize = IntSize(width, height), filterQuality = FilterQuality.Medium) } }
}

@Composable
private fun FramePiece(page: ChapterPage, onRetry: () -> Unit) {
    val state by page.state.collectAsStateWithLifecycle()
    Box(Modifier.fillMaxWidth().aspectRatio(412f / 560f), contentAlignment = Alignment.Center) {
        PencilSketch(frame, Modifier.fillMaxSize())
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

@Composable
private fun EndPiece(chapter: Chapter, next: Chapter?, onNext: (Chapter) -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(Color.White).padding(start = 26.dp, end = 26.dp, top = 44.dp, bottom = 56.dp).navigationBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Txt("End of ${chapter.short}", Modifier.padding(bottom = 6.dp), LumiType.sheetTitle, Ink)
        if (next != null) {
            Txt("Next: ${next.title}", Modifier.padding(bottom = 18.dp), color = Ink)
            SlantButton("Read ${next.short}", { onNext(next) }, icon = Icons.Play)
        } else {
            Txt("That's the newest one.", color = Ink)
        }
    }
}

@Composable
private fun TopBar(chapter: Chapter?, series: String, onBack: () -> Unit) {
    val c = Lumi.colors
    Column(Modifier.fillMaxWidth().background(c.paper).tap(role = null) {}.statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(59.5.dp).padding(horizontal = 6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(Icons.Back, "Back", onBack)
            Column(Modifier.weight(1f)) {
                val title = chapter?.let { ch -> ch.numberText?.takeIf { ch.title != "Chapter $it" }?.let { "$it. ${ch.title}" } ?: ch.title }
                Txt(title ?: "Opening", style = anek(17f, 700, lineHeight = 1.25f), maxLines = 1)
                Txt(series, style = LumiType.small, color = c.ink2, maxLines = 1)
            }
        }
        Box(Modifier.fillMaxWidth().height(LumiShape.border).background(c.ink))
    }
}

/** Uses the whole screen while reading, and keeps it on. */
@Composable
private fun Immersive(hideBars: Boolean) {
    val window = LocalActivity.current?.window ?: return
    val view = LocalView.current
    val bars = remember(window) { WindowCompat.getInsetsController(window, view) }
    LaunchedEffect(hideBars) {
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (hideBars) bars.hide(WindowInsetsCompat.Type.systemBars()) else bars.show(WindowInsetsCompat.Type.systemBars())
    }
    DisposableEffect(window) {
        view.keepScreenOn = true
        onDispose {
            view.keepScreenOn = false
            bars.show(WindowInsetsCompat.Type.systemBars())
        }
    }
}
