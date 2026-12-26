package app.lumi.novels

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import app.lumi.data.OwnLook
import app.lumi.library.Half
import app.lumi.library.up
import app.lumi.ui.components.clockRoom
import app.lumi.ui.theme.LumiMotion
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import app.lumi.ui.components.clockInsets
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lumi.data.Chapter
import app.lumi.data.SeriesCard
import app.lumi.data.numberText
import app.lumi.data.short
import app.lumi.data.title
import app.lumi.library.CheckNow
import app.lumi.library.PlacePanels
import app.lumi.library.falling
import app.lumi.library.leavingNow
import androidx.compose.ui.zIndex
import app.lumi.library.LibraryModel
import app.lumi.library.SeriesActions
import app.lumi.lumi
import app.lumi.sources.rememberAddSource
import app.lumi.ui.LocalShell
import app.lumi.ui.Screen
import app.lumi.ui.components.ButtonKind
import app.lumi.ui.components.Drawn
import app.lumi.ui.components.EmptyPage
import app.lumi.ui.components.Icons
import app.lumi.ui.components.Pencil
import app.lumi.ui.components.SlantButton
import app.lumi.ui.components.SpeechBubble
import app.lumi.ui.components.Txt
import app.lumi.ui.components.tap
import app.lumi.ui.theme.Lumi
import app.lumi.ui.theme.LumiShape
import app.lumi.ui.theme.LumiType
import app.lumi.ui.theme.anek
import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.coroutines.flow.map
import java.text.Collator
import kotlin.math.abs
import kotlin.math.roundToInt

/** A shelf with a few books, before there are any. */
private val roughShelf = Pencil(
    412f, 262f,
    bold = listOf(
        "M27 233L25 37L91 35L89 231", "M95 231L97 55L137 57L135 233", "M143 232L141 27L189 25L187 231", "M193 233L195 47L231 49L233 231",
        "M262 231L306 42L347 52L303 241", "M4 234L408 232M6 244L406 241",
    ),
    light = listOf(
        "M23 41L94 33M31 26L29 236M30 80L86 78", "M93 61L141 52M100 46L99 236M100 100L132 98", "M139 31L192 22M146 16L145 236M146 71L184 69",
        "M191 53L236 44M198 38L197 236M198 92L228 90", "M0 238L412 229M60 92Q78 110 60 150M296 84L334 93",
    ),
)

/** The Library's other half. */
@OptIn(ExperimentalFoundationApi::class, FlowPreview::class)
@Composable
fun ShelfPage(model: LibraryModel, all: List<SeriesCard>, half: Half) {
    val (cards, away) = remember(all) { all.partition { it.series.onPage } }
    if (cards.isEmpty()) return EmptyShelf(half, away)
    val parts = LocalContext.current.lumi
    val shell = LocalShell.current
    val act = remember(shell) { SeriesActions(parts, shell) }
    val addBook = rememberAddBook()
    val next by model.novelInFront.next.collectAsStateWithLifecycle()
    val hours by remember { parts.settings.data.map { it.checkEveryHours } }.collectAsStateWithLifecycle(6)
    // While a book's looks change, the shelf shows it like that already. It's kept until the library says the same.
    var dress by remember { mutableStateOf<Dressing?>(null) }
    var worn by remember { mutableStateOf<Pair<Long, OwnLook?>?>(null) }
    LaunchedEffect(cards, worn) { worn?.let { (id, look) -> if (cards.none { it.series.id == id && it.series.look != look }) worn = null } }
    val now = dress?.let { it.id to it.look } ?: worn
    val shown = if (now == null) cards else remember(cards, now) { cards.map { if (it.series.id == now.first) it.copy(series = it.series.copy(look = now.second)) else it } }
    val books = remember(shown) { shown.onShelf() }
    val sorted = remember(shown) { shown.sortedWith(compareBy(Collator.getInstance()) { it.series.title.replace(Regex("^(The|An?) "), "") }) }

    var chosen by rememberSaveable { mutableLongStateOf(0L) }
    val order = books.map { it.series.id }
    var known by rememberSaveable { mutableStateOf(longArrayOf()) }
    // The book in front stays there while the others move, unless it's gone or a new one arrives.
    val at = remember(order) {
        if (known.isNotEmpty()) order.firstOrNull { it !in known }?.let { chosen = it }
        known = order.toLongArray()
        Animatable(order.indexOf(chosen).coerceAtLeast(0).toFloat())
    }
    val front by remember(at, books) { derivedStateOf { at.value.roundToInt().coerceIn(0, books.lastIndex) } }
    LaunchedEffect(order, front) {
        chosen = order[front]
        model.novelInFront.show(order[front])
    }

    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val shut by animateFloatAsState(if (dress?.spine == true) 1f else 0f, tween(if (Lumi.calm) 0 else LumiMotion.COVER, easing = LumiMotion.ease), label = "shut")
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = maxWidth.value
        val density = LocalDensity.current.density
        val status = with(LocalDensity.current) { clockInsets.getTop(this).toDp().value }
        val height = (maxHeight.value - status - 74 - BUBBLE_ROOM - 12 - 260).coerceIn(270f, 384f)
        // The wall goes from the very top of the screen down to the plank.
        val scene = status + 74 + BUBBLE_ROOM + height
        val below = maxHeight - scene.dp
        SideEffect {
            half.up = { list.up() }
            half.art = { list.up() < scene * density - status * density / 2 }
        }

        val index = shell.dress?.let { id -> order.indexOf(id) } ?: -1
        LaunchedEffect(shell.dress, index) {
            if (index < 0) return@LaunchedEffect
            val card = books[index]
            val one = Dressing(card.series.id, card.series.look ?: OwnLook())
            dress = one
            // As high as everything below the plank, with the tabs. The sheet's own edges come on top of that.
            shell.showSheet(clear = true, low = true, through = true) { DressSheet(one, card.series, below + 16.dp, shell::hideSheet) }
            shell.dress = null
            scope.launch { list.animateScrollToItem(0) }
            scope.launch { if (abs(at.value - index) > 0f) at.animateTo(index.toFloat(), tween(LumiMotion.COVER, easing = LumiMotion.ease)) }
        }
        dress?.let { one ->
            LaunchedEffect(one) { snapshotFlow { one.look }.drop(1).debounce(300).collect { parts.library.setLook(one.id, it) } }
            // However it ends, the last change is kept.
            DisposableEffect(one) { onDispose { parts.scope.launch { parts.library.setLook(one.id, one.look) } } }
            if (!shell.sheetOpen) SideEffect { worn = one.id to one.look.takeUnless { it.untouched }; dress = null }
        }

        LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(bottom = 10.dp), userScrollEnabled = dress == null) {
            item(key = "shelf") {
                Column {
                    Box(Modifier.fillMaxWidth().height(scene.dp)) {
                        Wall(books, { at.value }, Modifier.matchParentSize())
                        Shelf(
                            books, height, width, at, { shell.open(Screen.Series(it.series.id)) }, { act.novelMenu(it.series, held = true) }, addBook,
                            Modifier.align(Alignment.BottomCenter), dress, { shut },
                        )
                        // While a book is being changed, a finger on the shelf moves its picture.
                        dress?.let { one ->
                            val size = remember(books, height) { books.firstOrNull { it.series.id == one.id }?.let { BookSize(it, height) } }
                            if (size != null) Box(Modifier.matchParentSize().pointerInput(one, size.height, size.spine) {
                                val cover = Size(size.cover.dp.toPx(), size.height.dp.toPx())
                                val back = Size(size.spine.dp.toPx(), size.height.dp.toPx())
                                detectTransformGestures { _, by, pinch, _ -> one.drag(by, pinch, cover, back) }
                            }.clearAndSetSemantics {})
                        }
                    }
                    Plank()
                    val card = books[front]
                    Box(Modifier.graphicsLayer {
                        val off = at.value - at.value.roundToInt()
                        alpha = (1 - abs(off) * 1.7f).coerceIn(0f, 1f)
                        translationX = -off * 60 * density
                    }) { About(card, next.takeIf { it?.seriesId == card.series.id }) }
                }
            }
            item(key = "all") {
                Row(
                    Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 30.dp, bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Txt(if (cards.size == 1) "Your novel" else "All ${cards.size} novels", Modifier.semantics { heading() }, LumiType.section)
                        val done = cards.count { it.caughtUp }
                        Txt(if (done > 0) "A to Z. $done caught up" else "A to Z", Modifier.padding(top = 3.dp), LumiType.small, Lumi.colors.ink2)
                    }
                    SlantButton("Add a book", addBook, icon = Icons.Plus, kind = ButtonKind.Soft, compact = true)
                }
            }
            items(sorted.chunked(3), key = { "row ${it.first().series.id}" }) { row ->
                Row(Modifier.zIndex(if (row.any { it.series.id == shell.leaving?.seriesId }) 1f else 0f).padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { card ->
                        SmallBook(card, Modifier.weight(1f), { shell.open(Screen.Series(card.series.id)) }) { act.novelMenu(card.series, held = true) }
                    }
                    repeat(3 - row.size) { Box(Modifier.weight(1f)) }
                }
            }
            if (cards.any { !it.series.fromFiles }) item(key = "check") {
                Row(
                    Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 26.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val every = when (hours) { 1 -> "every hour"; 24 -> "every day"; else -> "every $hours hours" }
                    Txt("Lumi looks for new chapters $every.", Modifier.weight(1f), LumiType.small, Lumi.colors.ink2)
                    CheckNow()
                }
            }
            if (away.isNotEmpty()) item(key = "places") { PlacePanels(away, width, novels = true, Modifier.padding(top = 16.dp)) }
        }
    }
}

/** What the book in front is, and the way into it. */
@Composable
private fun About(card: SeriesCard, next: Chapter?) {
    val shell = LocalShell.current
    val s = card.series
    val c = Lumi.colors
    val open = { shell.open(Screen.Series(s.id)) }
    val done = s.fromFiles || s.status == SManga.COMPLETED || s.status == SManga.PUBLISHING_FINISHED
    Column(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 14.dp)) {
        Column(Modifier.fillMaxWidth().tap(onClick = open)) {
            Txt(s.title, style = anek(27f, 800, 92f, 1.08f, -.01f), maxLines = 2)
            val line = when {
                card.total == 0 -> "Its chapters aren't here yet"
                card.caughtUp -> if (done) "You finished it" else "You're caught up"
                !card.begun -> "${app.lumi.data.count(card.total, "chapter")}, not started"
                next == null -> ""
                else -> next.short.replaceFirstChar { it.uppercase() }.let { name -> if (next.numberText == null || next.title.equals(name, ignoreCase = true)) name else "$name, ${next.title}" }
            }
            Txt(line, Modifier.padding(top = 5.dp).heightIn(min = 21.dp), anek(16.5f, 500, lineHeight = 1.3f), maxLines = 1)
        }
        val part = if (card.total == 0) 0f else (card.total - card.unread) / card.total.toFloat()
        Box(Modifier.padding(top = 12.dp).fillMaxWidth().height(6.dp).background(c.hair)) { Box(Modifier.fillMaxWidth(part).height(6.dp).background(c.blueInk)) }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Txt(if (card.caughtUp) "All read" else "${card.unread} to read", style = anek(14.5f, 500), color = c.ink2)
            Txt(app.lumi.data.count(card.total, "chapter"), style = anek(14.5f, 500), color = c.ink2)
        }
        if (card.caughtUp) SlantButton("See its chapters", open, Modifier.fillMaxWidth(), kind = ButtonKind.Soft)
        else {
            val word = if (next?.started == true) "Continue" else if (card.begun) "Read" else "Start"
            SlantButton("$word ${next?.numberText ?: ""}".trim(), { if (next != null) shell.open(Screen.Reader(next.id)) }, Modifier.fillMaxWidth(), icon = Icons.Play)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SmallBook(card: SeriesCard, modifier: Modifier, onOpen: () -> Unit, onHold: () -> Unit) {
    val s = card.series
    val c = Lumi.colors
    val state = when {
        !card.caughtUp -> if (card.begun) "${card.unread} to read" else "Not started"
        s.fromFiles || s.status == SManga.COMPLETED || s.status == SManga.PUBLISHING_FINISHED -> "Finished"
        else -> "Caught up"
    }
    val (leaving, gone) = leavingNow(s.id)
    Column(
        modifier.zIndex(if (leaving != null) 1f else 0f).falling(leaving, gone).combinedClickable(
            interactionSource = null, indication = null, role = Role.Button,
            onClickLabel = "Open", onLongClickLabel = "Options", onLongClick = onHold, onClick = onOpen,
        ).semantics(mergeDescendants = true) { card.said?.let { contentDescription = it } },
    ) {
        Box {
            BookArt(
                s, Modifier.fillMaxWidth().aspectRatio(2f / 3f).border(LumiShape.border, if (c.night) Color.Transparent else c.ink),
                if (card.caughtUp) Drawn.Ink else Drawn.Colour,
            )
            card.said?.let { SpeechBubble(it, Modifier.align(Alignment.TopEnd).offset(5.dp, (-13).dp).clearAndSetSemantics {}) }
        }
        Txt(s.title, Modifier.padding(top = 7.dp), anek(15f, 650, lineHeight = 1.2f), maxLines = 2)
        Txt(state, Modifier.padding(top = 1.dp), anek(14f, 450, lineHeight = 1.3f), c.ink2, maxLines = 1)
    }
}

@Composable
private fun EmptyShelf(half: Half, away: List<SeriesCard>) {
    val shell = LocalShell.current
    val sources by LocalContext.current.lumi.sources.entries.collectAsStateWithLifecycle()
    val addSource = rememberAddSource()
    val addBook = rememberAddBook()
    val some = (sources ?: return).any { it.on && it.source.isNovels }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = maxWidth.value
        val scroll = rememberScrollState()
        SideEffect { half.up = { scroll.value.toFloat() }; half.art = { false } }
        Column(Modifier.fillMaxSize().verticalScroll(scroll).clockRoom()) {
            Spacer(Modifier.height(74.dp))
            Spacer(Modifier.height(20.dp))
            EmptyPage(
                roughShelf, "Your shelf is empty",
                if (some) "Search your sources for a novel, or add a book you already own as an EPUB file."
                else "Add a source for novels, or a book you already own as an EPUB file.",
                wide = true,
            ) {
                if (some) SlantButton("Find a novel", { shell.openTab(Screen.Search) }, icon = Icons.Search)
                else SlantButton("Add a source", addSource, icon = Icons.Plus)
                SlantButton("Add a book file", addBook, Modifier.padding(top = 8.dp), icon = Icons.Folder, kind = ButtonKind.Soft)
            }
            PlacePanels(away, width, novels = true)
        }
    }
}
