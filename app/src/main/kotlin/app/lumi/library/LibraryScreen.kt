package app.lumi.library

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
import androidx.compose.foundation.layout.statusBarsPadding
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
    val pager = remember { PagerState(side) { 2 } }
    val calm = Lumi.calm
    // The switch and adding something change the setting, and the page follows. After a swipe it's the other way round.
    LaunchedEffect(side) {
        if (pager.currentPage != side) if (calm) pager.scrollToPage(side) else pager.animateScrollToPage(side)
    }
    LaunchedEffect(pager) {
        snapshotFlow { pager.currentPage.takeIf { !pager.isScrollInProgress } }.drop(1).filterNotNull().collect(model::turnTo)
    }
    HorizontalPager(pager, Modifier.fillMaxSize(), key = { it }) { page ->
        Box(Modifier.fillMaxSize()) {
            if (page == 1) books?.let { ShelfPage(model, it) { Header(novels = true) } }
            else cards?.let { all -> if (all.isEmpty()) Blank() else Page(model, all) { pager.currentPage == 0 } }
        }
    }
}

@Composable
private fun Page(model: LibraryModel, cards: List<SeriesCard>, inFront: () -> Boolean) {
    val parts = LocalContext.current.lumi
    val shell = LocalShell.current
    val act = remember(shell) { SeriesActions(parts, shell) }
    val next by model.comicInFront.next.collectAsStateWithLifecycle()
    val list = rememberLazyListState()

    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
        val width = maxWidth.value
        val height = maxHeight.value
        val page = remember(cards, width, height) { layOutLibrary(cards, width, height, { it.unread }, { it.fresh }, { it.begun }) }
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
        fun RowOf(row: PageRow<SeriesCard>) = Box(Modifier.fillMaxWidth().height(row.height.dp)) {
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
                                onHold = { act.ideaMenu(idea, add) },
                                onAdd = add,
                                onSkip = { act.skip(idea) },
                            )
                        }
                    }
                }
                if (found.isEmpty()) item(key = "nothing left") { NothingLeft(now?.looking == true) }
            }
            item(key = "caught up") { CaughtUpHead(page.ink.isNotEmpty(), if (hero == null) ideas.overhang else page.overhang) }
            items(page.ink, key = { "ink ${it.panels.first().item.series.id}" }) { RowOf(it) }
        }
        Header(novels = false, Modifier.layout { measurable, limits ->
            // Scrolls away with the page.
            val content = measurable.measure(limits)
            val up = if (list.firstVisibleItemIndex == 0) list.firstVisibleItemScrollOffset else Int.MAX_VALUE / 2
            layout(content.width, content.height) { if (up < 2 * content.height) content.place(0, -up) }
        })
        StatusStrip { inFront() && art && list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset < 380 * list.density() }
    }
}

private fun androidx.compose.foundation.lazy.LazyListState.density() = layoutInfo.visibleItemsInfo.firstOrNull()?.let { it.size / 460f } ?: 3f

/** Lumi's name, its two halves and the settings button. */
@Composable
private fun Header(novels: Boolean, modifier: Modifier = Modifier) = Row(
    modifier.fillMaxWidth().statusBarsPadding().padding(14.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
) {
    val shell = LocalShell.current
    NameMark()
    Sides(novels, Modifier.padding(horizontal = 9.dp).weight(1f, fill = false).widthIn(max = 226.dp).fillMaxWidth())
    BoxButton(Icons.Settings, "Settings", { shell.open(Screen.Settings) })
}

/** Everything is read, and there's nothing to suggest. */
@Composable
private fun NothingLeft(looking: Boolean) {
    val shell = LocalShell.current
    // The sketch leaves room at the top for the header, like the page it stands for.
    Column(Modifier.statusBarsPadding()) {
        EmptyPage(
            blankPage, "You're caught up with everything",
            if (looking) "Looking for something you might like." else "The next new chapter goes here, in full colour.",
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
            Txt(if (some) "Waiting for new chapters." else "Series you finish turn to ink here.", Modifier.padding(top = 3.dp), LumiType.small, Lumi.colors.ink2)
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
private fun Blank() {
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
    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        // The sketch leaves room at the top for the header, like the page it stands for.
        Column(Modifier.statusBarsPadding()) {
            EmptyPage(blankPage, title, text, wide = true) {
                if (count > 0) SlantButton("Find a series", { shell.openTab(Screen.Search) }, icon = Icons.Search)
                else SlantButton("Add a source", addSource, icon = Icons.Plus)
                LinkButton("Restore from a backup", restore, Modifier.padding(top = 8.dp))
            }
        }
        Header(novels = false)
    }
}

/** Lumi's name in its white box. */
@Composable
private fun NameMark(modifier: Modifier = Modifier) = Box(
    modifier.height(46.dp).background(Color.White).border(LumiShape.border, Ink).padding(start = 14.dp, end = 14.dp, top = 2.dp),
    contentAlignment = Alignment.Center,
) { Txt("Lumi", Modifier.semantics { heading() }, LumiType.mark, Ink) }
