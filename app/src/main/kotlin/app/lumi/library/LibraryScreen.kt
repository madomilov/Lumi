package app.lumi.library

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.zIndex
import app.lumi.ui.theme.LumiMotion
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import app.lumi.ui.components.clockRoom
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.lumi.data.SeriesCard
import app.lumi.lumi
import app.lumi.novels.ShelfPage
import app.lumi.novels.isNovels
import app.lumi.settings.rememberRestore
import app.lumi.sources.rememberAddSource
import app.lumi.ui.LocalShell
import app.lumi.ui.Screen
import app.lumi.ui.StatusStrip
import app.lumi.ui.components.BoxButton
import app.lumi.ui.components.ButtonKind
import app.lumi.ui.components.EmptyPage
import app.lumi.ui.components.Icons
import app.lumi.ui.components.LinkButton
import app.lumi.ui.components.Pencil
import app.lumi.ui.components.SlantButton
import app.lumi.ui.components.Txt
import app.lumi.ui.theme.Ink
import app.lumi.ui.theme.Lumi
import app.lumi.ui.theme.LumiShape
import app.lumi.ui.theme.LumiType
import app.lumi.updates.words
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

/** The first comic page, before anything is drawn on it. */
internal val blankPage = Pencil(
    412f, 476f,
    bold = listOf(
        "M10 76L402 76L402 262L10 296Z", "M10 308L206 291L186 460L10 460Z", "M218 290L402 274L402 460L198 460Z",
        "M262 102A44 56 0 1 0 262 214A44 56 0 1 0 262 102Z", "M219 166Q266 180 304 160M264 102Q276 158 262 214",
        "M96 336A30 38 0 1 0 96 412A30 38 0 1 0 96 336Z", "M67 380Q92 390 125 376M94 336Q84 374 96 412",
        "M304 322A33 42 0 1 0 304 406A33 42 0 1 0 304 322Z", "M272 370Q306 380 336 366M306 322Q314 364 304 406",
    ),
    light = listOf(
        "M6 80L406 73M14 70L12 302M398 70L405 268", "M10 200Q120 150 220 210T402 190M40 90L150 240M70 90L170 230",
        "M244 212Q238 246 196 268M282 212Q288 242 338 256", "M80 410Q74 436 40 456M112 410Q118 436 156 456",
    ),
)

/** Panels hang out of their rows by up to this much, so rows have to be drawn a bit before they're due. */
private const val HANG = 26

@Composable
fun LibraryScreen() {
    val parts = LocalContext.current.lumi
    val model = viewModel { LibraryModel(parts) }
    val novels by model.novels.collectAsStateWithLifecycle()
    val cards by model.cards.collectAsStateWithLifecycle()
    val books by model.books.collectAsStateWithLifecycle()
    val side = if (novels ?: return) 1 else 0
    val shell = LocalShell.current
    val scope = rememberCoroutineScope()
    val pager = remember { PagerState(side) { 2 } }
    val halves = remember { listOf(Half(), Half()) }
    val calm = Lumi.calm
    // From 0, the comics, to 1, the novels.
    val at = remember(pager) { { (pager.currentPage + pager.currentPageOffsetFraction).coerceIn(0f, 1f) } }
    suspend fun turn(to: Int) = if (calm) pager.scrollToPage(to) else pager.animateScrollToPage(to, animationSpec = tween(LumiMotion.COVER, easing = LumiMotion.ease))

    // Adding something changes the setting, and the page follows. After a swipe it's the other way round.
    LaunchedEffect(side) { if (pager.currentPage != side) turn(side) }
    LaunchedEffect(pager) {
        snapshotFlow { pager.currentPage.takeIf { !pager.isScrollInProgress } }.drop(1).filterNotNull().collect(model::turnTo)
    }
    // The other half is made ready once this one is there, so that the first swipe doesn't have to wait for it.
    var both by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(500); both = true }

    Box(Modifier.fillMaxSize().clipToBounds()) {
        val paper = Lumi.colors.paper
        HorizontalPager(pager, Modifier.fillMaxSize(), key = { it }, beyondViewportPageCount = if (both) 1 else 0, userScrollEnabled = !shell.sheetOpen) { page ->
            if (page == 0) {
                // The comics stay where they are, and the novels slide over them.
                Box(Modifier.fillMaxSize().graphicsLayer { translationX = at().let { if (it < 1f) it * size.width else 0f } }) {
                    cards?.let { all -> if (all.isEmpty()) Blank(halves[0]) else Page(model, all, halves[0]) }
                }
            } else {
                Box(Modifier.fillMaxSize().zIndex(1f).drawWithContent {
                    val now = at()
                    if (now >= 1f) return@drawWithContent drawContent()
                    val left = (1 - now) * size.width
                    clipPath(slant(now, size).apply { translate(Offset(-left, 0f)) }) {
                        val more = 2 * SEAM_ROOM.toPx()
                        drawRect(paper, Offset(-more, 0f), Size(size.width + more, size.height))
                        this@drawWithContent.drawContent()
                    }
                }) { books?.let { ShelfPage(model, it, halves[1]) } }
            }
        }
        Seam(at)
        Header(at, halves) { novels ->
            shell.hideSheet()
            scope.launch { turn(if (novels) 1 else 0) }
        }
        StatusStrip { halves[pager.currentPage].art() }
    }
}

/** What the parts above both halves have to know about one of them. */
@Stable
class Half {
    /** How far it's scrolled, in pixels. */
    var up by mutableStateOf({ 0f })

    /** Whether there's art behind the clock. */
    var art by mutableStateOf({ false })
}

/** The edge between the halves leans like the gap between two panels. It starts and ends this far off the screen. */
private val SEAM_ROOM = 46.dp
private val LEAN = 30.dp

private fun Density.edge(at: Float, width: Float) = (width + SEAM_ROOM.toPx()) * (1 - at) - SEAM_ROOM.toPx() * at

/** Everything to the right of the edge. */
private fun Density.slant(at: Float, size: Size) = Path().apply {
    val x = edge(at, size.width)
    moveTo(x + LEAN.toPx(), 0f)
    lineTo(size.width + 1, 0f); lineTo(size.width + 1, size.height)
    lineTo(x - LEAN.toPx(), size.height)
    close()
}

@Composable
private fun Seam(at: () -> Float) {
    val c = Lumi.colors
    Canvas(Modifier.fillMaxSize()) {
        val now = at()
        if (now <= 0f || now >= 1f) return@Canvas
        val x = edge(now, size.width)
        // A bit longer than the screen, so that the ends don't show.
        val from = Offset(x + LEAN.toPx() * 1.1f, -size.height * .05f)
        val to = Offset(x - LEAN.toPx() * 1.1f, size.height * 1.05f)
        drawLine(c.line, from, to, 13.dp.toPx())
        drawLine(c.paper, from, to, 7.dp.toPx())
    }
}

@Composable
private fun Page(model: LibraryModel, all: List<SeriesCard>, half: Half) {
    val (cards, away) = remember(all) { all.partition { it.series.onPage && !it.finished } }
    val parts = LocalContext.current.lumi
    val shell = LocalShell.current
    val act = remember(shell) { SeriesActions(parts, shell) }
    val next by model.comicInFront.next.collectAsStateWithLifecycle()
    val list = rememberLazyListState()

    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
        val width = maxWidth.value
        val height = maxHeight.value
        val page = remember(cards, width, height) { layOutLibrary(cards, width, height, { it.unread }, { it.news }, { it.begun }) }
        val hero = page.lit.firstOrNull()?.panels?.first()?.item
        LaunchedEffect(hero?.series?.id) { model.comicInFront.show(hero?.series?.id) }
        // Everything is read, so suggestions get the space at the top.
        val now by model.ideas.collectAsStateWithLifecycle()
        val found = now?.ideas.orEmpty().take(Ideas.SHOWN)
        val ideas = remember(found, width, height) { layOutIdeas(found, width, height) }
        val art by rememberUpdatedState(hero != null || found.isNotEmpty())

        // A list follows the panel it showed first when that moves. At the top of the page, the top is what matters.
        val drawn = remember { arrayOfNulls<Any>(1) }
        SideEffect {
            if (drawn[0] != page to ideas) {
                drawn[0] = page to ideas
                Snapshot.withoutReadObservation { if (list.firstVisibleItemIndex == 0) list.requestScrollToItem(0, list.firstVisibleItemScrollOffset) }
            }
        }

        @Composable
        // A panel that falls off the page does that in front of the others.
        fun RowOf(row: PageRow<SeriesCard>) = Box(Modifier.zIndex(if (row.panels.any { it.item.series.id == shell.leaving?.seriesId }) 1f else 0f).fillMaxWidth().height(row.height.dp)) {
            row.panels.forEach { p ->
                val s = p.item.series
                Panel(
                    p,
                    next.takeIf { p.kind == PanelKind.Hero && it?.seriesId == s.id },
                    onOpen = { shell.open(Screen.Series(s.id)) },
                    onHold = { act.panelMenu(p.item, p.quad) },
                    onRead = { shell.open(Screen.Reader(it.id)) },
                )
            }
        }

        LazyColumn(
            Modifier.layout { measurable, limits ->
                val more = HANG.dp.roundToPx()
                val content = measurable.measure(limits.copy(minHeight = limits.maxHeight + 2 * more, maxHeight = limits.maxHeight + 2 * more))
                layout(limits.maxWidth, limits.maxHeight) { content.place(0, -more) }
            },
            list,
            contentPadding = PaddingValues(top = HANG.dp, bottom = (HANG + 10).dp),
        ) {
            items(page.lit, key = { "lit ${it.panels.first().item.series.id}" }) { RowOf(it) }
            if (hero == null) {
                items(ideas.lit, key = { "idea ${it.panels.first().item.id}" }) { row ->
                    Box(Modifier.fillMaxWidth().height(row.height.dp)) {
                        row.panels.forEach { p ->
                            val idea = p.item
                            val add = { model.open(idea) { id -> shell.askWhereYouAre(parts, id) } }
                            IdeaPanel(
                                p, model.opened[idea.id] ?: -idea.id,
                                onOpen = { model.open(idea) { id -> shell.open(Screen.Series(id)) } },
                                onHold = { act.ideaMenu(idea, add) { model.open(idea) { id -> shell.saveForLater(parts, id) } } },
                                onAdd = add,
                                onSkip = { act.skip(idea) },
                            )
                        }
                    }
                }
                if (found.isEmpty()) item(key = "nothing left") { NothingLeft(now?.looking == true, all = all.any { it.series.onPage }) }
            }
            item(key = "caught up") { CaughtUpHead(page.ink.isNotEmpty(), if (hero == null) ideas.overhang else page.overhang) }
            items(page.ink, key = { "ink ${it.panels.first().item.series.id}" }) { RowOf(it) }
            if (away.isNotEmpty()) item(key = "places") { PlacePanels(away, width, novels = false, Modifier.padding(top = if (page.ink.isEmpty()) 0.dp else 26.dp)) }
        }
        SideEffect {
            half.up = { list.up() }
            half.art = { art && list.up() < 380 * list.density() }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListState.density() = layoutInfo.visibleItemsInfo.firstOrNull()?.let { it.size / 460f } ?: 3f

/** How far a list is scrolled, as long as its first item is there. */
internal fun androidx.compose.foundation.lazy.LazyListState.up(): Float = if (firstVisibleItemIndex == 0) firstVisibleItemScrollOffset.toFloat() else 1e6f

/** Lumi's name, its two halves and the settings button. It stays while the halves change, and scrolls away with the one that's open. */
@Composable
private fun Header(at: () -> Float, halves: List<Half>, onTurn: (novels: Boolean) -> Unit) = Row(
    Modifier.layout { measurable, limits ->
        val content = measurable.measure(limits)
        val (comics, novels) = halves.map { it.up().coerceAtMost(content.height * 1.2f) }
        val up = comics + (novels - comics) * at()
        layout(content.width, content.height) { if (up < content.height * 1.1f) content.place(0, -up.roundToInt()) }
    }.fillMaxWidth().clockRoom().padding(14.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
) {
    val shell = LocalShell.current
    NameMark()
    Sides(at, onTurn, Modifier.padding(horizontal = 9.dp).weight(1f, fill = false).widthIn(max = 226.dp).fillMaxWidth())
    BoxButton(Icons.Settings, "Settings", { shell.open(Screen.Settings) })
}

/** Everything is read, and there's nothing to suggest. Without [all], everything in the library is in one of the places at its end. */
@Composable
private fun NothingLeft(looking: Boolean, all: Boolean) {
    val shell = LocalShell.current
    // The sketch leaves room at the top for the header, like the page it stands for.
    Column(Modifier.clockRoom()) {
        EmptyPage(
            blankPage, if (all) "You're caught up with everything" else "Nothing on the page now",
            if (!all) "The series you're reading go here, in full colour." else if (looking) "Looking for something you might like." else "The next new chapter goes here, in full colour.",
            wide = true,
        ) { SlantButton("Find a series", { shell.openTab(Screen.Search) }, icon = Icons.Search) }
    }
}

@Composable
private fun CaughtUpHead(some: Boolean, overhang: Float) {
    Row(
        Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = (overhang + 16).dp, bottom = 34.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Txt(if (some) "Caught up" else "Nothing caught up yet", Modifier.semantics { heading() }, LumiType.heading)
            Txt(if (some) "Waiting for new chapters." else "Series wait here for new chapters.", Modifier.padding(top = 3.dp), LumiType.small, Lumi.colors.ink2)
        }
        CheckNow()
    }
}

/** Asks all sources for new chapters now. */
@Composable
fun CheckNow(modifier: Modifier = Modifier) {
    val parts = LocalContext.current.lumi
    val shell = LocalShell.current
    val running by parts.checker.running.collectAsStateWithLifecycle()
    val turn = if (running && !Lumi.calm) {
        rememberInfiniteTransition(label = "check").animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing)), "turn").value
    } else 0f
    SlantButton(
        if (running) "Checking" else "Check now",
        { parts.scope.launch { shell.say(parts.checker.check().words()) } },
        modifier, Icons.Refresh, ButtonKind.Soft, compact = true, enabled = !running, iconModifier = Modifier.rotate(turn),
    )
}

@Composable
private fun Blank(half: Half) {
    val shell = LocalShell.current
    val sources by LocalContext.current.lumi.sources.entries.collectAsStateWithLifecycle()
    val addSource = rememberAddSource()
    val restore = rememberRestore()
    val count = sources?.count { it.on && !it.source.isNovels } ?: return
    val title = if (count > 0) "Nothing on the page yet" else "Your library starts blank"
    val text = if (count > 0) {
        "${if (count == 1) "1 source" else "$count sources"} ready. Search ${if (count == 1) "it" else "them"} and the series you add will fill these panels."
    } else {
        "Lumi comes without any sources. Add one, and Lumi can search it and load chapters from it."
    }
    val scroll = rememberScrollState()
    SideEffect { half.up = { scroll.value.toFloat() }; half.art = { false } }
    Box(Modifier.fillMaxSize().verticalScroll(scroll)) {
        // The sketch leaves room at the top for the header, like the page it stands for.
        Column(Modifier.clockRoom()) {
            EmptyPage(blankPage, title, text, wide = true) {
                if (count > 0) SlantButton("Find a series", { shell.openTab(Screen.Search) }, icon = Icons.Search)
                else SlantButton("Add a source", addSource, icon = Icons.Plus)
                LinkButton("Restore from a backup", restore, Modifier.padding(top = 8.dp))
            }
        }
    }
}

/** Lumi's name in its white box. */
@Composable
private fun NameMark(modifier: Modifier = Modifier) = Box(
    modifier.height(46.dp).background(Color.White).border(LumiShape.border, Ink).padding(start = 14.dp, end = 14.dp, top = 2.dp),
    contentAlignment = Alignment.Center,
) { Txt("Lumi", Modifier.semantics { heading() }, LumiType.mark, Ink) }
