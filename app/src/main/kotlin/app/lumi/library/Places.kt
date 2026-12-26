package app.lumi.library

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lumi.data.Chapter
import app.lumi.data.CoverKind
import app.lumi.data.Pace
import app.lumi.data.Series
import app.lumi.data.SeriesCard
import app.lumi.data.ago
import app.lumi.data.count
import app.lumi.data.nextUp
import app.lumi.data.short
import app.lumi.data.time
import app.lumi.lumi
import app.lumi.novels.BookArt
import app.lumi.novels.coverCloth
import app.lumi.ui.LocalShell
import app.lumi.ui.Screen
import app.lumi.ui.components.ButtonKind
import app.lumi.ui.components.Drawn
import app.lumi.ui.components.PageTop
import app.lumi.ui.components.SeriesArt
import app.lumi.ui.components.Segments
import app.lumi.ui.components.SlantButton
import app.lumi.ui.components.Txt
import app.lumi.ui.components.buttonRoom
import app.lumi.ui.components.ownCover
import app.lumi.ui.components.tap
import app.lumi.ui.theme.Blue
import app.lumi.ui.theme.Ink
import app.lumi.ui.theme.Lumi
import app.lumi.ui.theme.LumiMotion
import app.lumi.ui.theme.LumiShape
import app.lumi.ui.theme.LumiType
import app.lumi.ui.theme.anek

// ---- how they're drawn

/** The art of any library series, a comic or a novel. */
@Composable
fun AnyArt(s: Series, modifier: Modifier, drawn: Drawn, wide: Boolean = false) = when {
    !s.novel -> SeriesArt(s, modifier, drawn, wide)
    !wide -> BookArt(s, modifier, drawn)
    // A plain cover has its title on it, and would be cut through the middle of it.
    s.ownCover() == null && (s.coverUrl == null || s.look?.cover == CoverKind.Cloth) -> Box(modifier.background(if (drawn == Drawn.Ink) Color(0xFF8C8C92) else s.coverCloth))
    else -> SeriesArt(s, modifier, drawn)
}

/** The top of the colour: a wave, from one side to the other. */
private fun Density.surface(level: Float, size: Size) = Path().apply {
    // A bit of colour from the start, and a bit of ink until the end.
    val y = size.height * (1 - (.06f + .9f * level))
    val half = 34.dp.toPx()
    var x = -half / 3
    var up = true
    moveTo(x, y)
    while (x < size.width + half / 3) {
        quadraticTo(x + half / 2, y + (if (up) -9 else 9).dp.toPx(), x + half, y)
        x += half
        up = !up
    }
}

/** Marinating: black and white art that soaks up its colour from below, as high as [level] says, from 0 to 1. */
@Composable
fun Soaked(level: () -> Float, modifier: Modifier = Modifier, shade: Float = 0f, art: @Composable (Modifier, Drawn) -> Unit) = Box(modifier) {
    art(Modifier.fillMaxSize(), Drawn.Ink)
    art(
        Modifier.fillMaxSize().drawWithContent {
            val now = level()
            if (now >= 1f) drawContent()
            else if (now > 0f) clipPath(surface(now, size).apply { lineTo(size.width * 2, size.height * 2); lineTo(-size.width, size.height * 2); close() }) { this@drawWithContent.drawContent() }
        },
        Drawn.Colour,
    )
    if (shade > 0f) Shade(shade)
    Canvas(Modifier.fillMaxSize()) {
        val now = level()
        if (now >= 1f) return@Canvas
        val line = surface(now, size)
        drawPath(line, Ink, style = Stroke(8.dp.toPx()))
        drawPath(line, Blue, style = Stroke(3.5.dp.toPx()))
    }
}

/** For [Soaked]: rises when new chapters come in while someone is looking. */
@Composable
fun rising(level: Float): State<Float> = animateFloatAsState(level, tween(if (Lumi.calm) 0 else LumiMotion.INK, easing = LumiMotion.ease), label = "marinade")

/** Dropped: pale, like something that lay around for a while. */
@Composable
fun Faded(modifier: Modifier = Modifier, art: @Composable (Modifier, Drawn) -> Unit) =
    Box(modifier.background(Lumi.colors.paper)) { art(Modifier.fillMaxSize().alpha(.56f), Drawn.Ink) }

/** A cover that came off the page. */
@Composable
private fun Fallen(s: Series, modifier: Modifier) =
    Faded(modifier.border(LumiShape.artLine, Lumi.colors.line).padding(LumiShape.artLine)) { fill, drawn -> AnyArt(s, fill, drawn) }

// ---- how a series gets there

/** A series on its way out of the page. [level] is how much of its colour a marinating one keeps, and null for a dropped one, which falls off. */
class Leaving(val seriesId: Long, val level: Float?) {
    val time: Int get() = if (level == null) FALL else SINK + 300

    companion object {
        const val FALL = 720
        const val SINK = 850
    }
}

/** From 0 to 1 while this series falls off the page, or its colour sinks. */
@Composable
fun leavingNow(seriesId: Long): Pair<Leaving?, () -> Float> {
    val leaving = LocalShell.current.leaving?.takeIf { it.seriesId == seriesId }
    val gone = remember(seriesId) { Animatable(0f) }
    LaunchedEffect(leaving) {
        if (leaving == null) gone.snapTo(0f)
        else if (leaving.level == null) gone.animateTo(1f, tween(Leaving.FALL, easing = LinearEasing))
        else gone.animateTo(1f, tween(Leaving.SINK, easing = LumiMotion.ease))
    }
    return leaving to { gone.value }
}

/** It comes loose at one corner first, and then it drops. */
fun Modifier.falling(leaving: Leaving?, at: () -> Float) = if (leaving == null || leaving.level != null) this else graphicsLayer {
    val loose = (at() / .28f).coerceAtMost(1f)
    val drop = ((at() - .28f) / .72f).coerceAtLeast(0f)
    rotationZ = 5 * loose + 12 * drop
    translationX = -24.dp.toPx() * drop
    translationY = 6.dp.toPx() * loose + drop * drop * 1000.dp.toPx()
}

// ---- the two panels at the end of the library

private const val LEAN = 13f

/** Marinating and Dropped, side by side. One of them alone gets the whole width, and without either there's nothing. */
@Composable
fun PlacePanels(cards: List<SeriesCard>, width: Float, novels: Boolean, modifier: Modifier = Modifier) {
    val (dropped, marinating) = cards.partition { it.series.dropped }
    if (cards.isEmpty()) return
    val shell = LocalShell.current
    val both = marinating.isNotEmpty() && dropped.isNotEmpty()
    val height = if (both) 214f else 176f
    val quads = remember(both, width) { cutPage(width, listOf(RowSpec(height, if (both) 2 else 1, 0f, if (both) LEAN else 0f, .52f))).single() }
    Box(modifier.fillMaxWidth().height(height.dp)) {
        if (marinating.isNotEmpty()) PlacePanel(quads.first(), "Marinating", marinating.size, { shell.open(Screen.Marinating(novels)) }) { Strips(marinating.nearest().take(3), quads.first()) }
        if (dropped.isNotEmpty()) PlacePanel(quads.last(), "Dropped", dropped.size, { shell.open(Screen.Dropped(novels)) }) { Pile(dropped.latest().take(4), quads.last()) }
    }
}

/** The one that's done first comes first. */
private fun List<SeriesCard>.nearest() = sortedByDescending { it.soaked }
private fun List<SeriesCard>.latest() = sortedByDescending { it.series.droppedAt }

@Composable
private fun PlacePanel(q: Quad, name: String, size: Int, onOpen: () -> Unit, art: @Composable BoxScope.() -> Unit) {
    val shape = remember(q) { QuadShape(q.local) }
    val c = Lumi.colors
    Box(Modifier.at(q).tap(onClick = onOpen).semantics(mergeDescendants = true) { contentDescription = "$name, $size series" }) {
        Box(
            Modifier.fillMaxSize().drawWithContent {
                drawContent()
                drawPath(shape.path(density), c.line, style = Stroke(LumiShape.artLine.toPx(), join = StrokeJoin.Miter))
            }.clip(shape).background(c.wash).clearAndSetSemantics {},
            content = art,
        )
        // A caption, in the corner where comics put them, so that nobody takes it for the title of a series.
        Row(
            Modifier.padding(start = (maxOf(q.local[0].x, 0f) + if (q.x > 9f) 1f else 12f).dp, top = 12.dp).background(Color.White).border(LumiShape.border, Ink)
                .padding(start = 11.dp, end = 11.dp, top = 7.dp, bottom = 4.dp).clearAndSetSemantics {},
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Txt(name, style = anek(16f, 700, lineHeight = 1.2f), color = Ink)
            Txt("$size", style = anek(16f, 500, lineHeight = 1.2f), color = Ink)
        }
    }
}

/** A slice of each cover, with its colour as high as it is by now. */
@Composable
private fun Strips(cards: List<SeriesCard>, q: Quad) {
    val line = Lumi.colors.line
    val step = (q.width + 2 * LEAN) / cards.size
    cards.forEachIndexed { i, card ->
        val cut = remember(q, cards.size, i) {
            val right = if (i < cards.lastIndex) 2 * LEAN else 0f
            QuadShape(listOf(Offset(if (i > 0) 2 * LEAN else 0f, 0f), Offset(step + 2 * LEAN, 0f), Offset(step + 2 * LEAN - right, q.height), Offset(0f, q.height)))
        }
        val level = rising(card.soaked)
        // A single one is wider than its panel, and would be made to fit without this.
        Box(Modifier.offset((i * step - LEAN).dp).wrapContentWidth(Alignment.Start, unbounded = true).size((step + 2 * LEAN).dp, q.height.dp).clip(cut)) {
            Soaked({ level.value }, Modifier.fillMaxSize()) { fill, drawn -> AnyArt(card.series, fill, drawn) }
        }
    }
    Canvas(Modifier.fillMaxSize()) {
        for (i in 1 until cards.size) drawLine(line, Offset((i * step + LEAN).dp.toPx(), 0f), Offset((i * step - LEAN).dp.toPx(), size.height), LumiShape.artLine.toPx())
    }
}

/** Where each cover lies: how far from the middle, how far down, and how crooked. */
private val piled = listOf(Triple(-52f, 66f, -13f), Triple(32f, 78f, 9f), Triple(-16f, 114f, -4f), Triple(74f, 122f, 19f))

@Composable
private fun Pile(cards: List<SeriesCard>, q: Quad) = cards.forEachIndexed { i, card ->
    val (x, y, turn) = piled[i]
    Fallen(card.series, Modifier.offset((q.width / 2 - 47 + x).dp, y.dp).size(94.dp, 141.dp).rotate(turn))
}

// ---- their pages

@Composable
private fun cards(novels: Boolean): List<SeriesCard>? {
    val parts = LocalContext.current.lumi
    val all by remember { parts.library.library() }.collectAsStateWithLifecycle(null)
    return remember(all) { all?.filter { it.series.novel == novels } }
}

@Composable
private fun PlaceTop(name: String, text: String) = Column {
    val shell = LocalShell.current
    PageTop(name, onBack = shell::back)
    Txt(text, Modifier.padding(start = LumiShape.margin, end = LumiShape.margin, bottom = 22.dp), color = Lumi.colors.ink2)
}

@Composable
fun MarinatingScreen(novels: Boolean) {
    val parts = LocalContext.current.lumi
    val shell = LocalShell.current
    val act = remember(shell) { SeriesActions(parts, shell) }
    val cards = (cards(novels) ?: return).filter { it.series.marinating }.nearest()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = maxWidth.value
        val quads = remember(cards.size, width) { cutPage(width, List(cards.size) { i -> RowSpec(218f, 1, if (i == cards.lastIndex) 0f else if (i % 2 == 0) 12f else -12f) }).map { it.single() } }
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                PlaceTop("Marinating", if (cards.isEmpty()) "Nothing in here now. Hold a ${if (novels) "novel" else "series"} in your library to put it here." else "Saving up chapters. Lumi stays quiet until there are enough.")
            }
            itemsIndexed(cards, key = { _, c -> c.series.id }) { i, card ->
                Box(Modifier.fillMaxWidth().height(218.dp)) {
                    MarinatingPanel(card, quads[i], { shell.open(Screen.Series(card.series.id)) }) { act.placeMenu(card) }
                }
            }
            item { Box(Modifier.buttonRoom().height(30.dp)) }
        }
    }
}

@Composable
fun DroppedScreen(novels: Boolean) {
    val parts = LocalContext.current.lumi
    val shell = LocalShell.current
    val act = remember(shell) { SeriesActions(parts, shell) }
    val cards = (cards(novels) ?: return).filter { it.series.dropped }.latest()
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            PlaceTop("Dropped", if (cards.isEmpty()) "Nothing dropped now. Hold a ${if (novels) "novel" else "series"} in your library to drop it." else "No alerts and no downloads. Your place stays.")
        }
        itemsIndexed(cards, key = { _, c -> c.series.id }) { i, card ->
            val cover = @Composable {
                Fallen(
                    card.series,
                    Modifier.padding(horizontal = 6.dp).size(136.dp, 204.dp).rotate(listOf(-7f, 6f, -4f, 8f)[i % 4]).combinedClickable(
                        interactionSource = null, indication = null, role = Role.Button, onClickLabel = "Open",
                        onLongClickLabel = "Options", onLongClick = { act.placeMenu(card) }, onClick = { shell.open(Screen.Series(card.series.id)) },
                    ).semantics { contentDescription = card.series.title },
                )
            }
            Row(
                Modifier.padding(start = LumiShape.margin, end = LumiShape.margin, top = 8.dp, bottom = 26.dp).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (i % 2 == 0) cover()
                Column(Modifier.weight(1f)) {
                    Txt(card.series.title, Modifier.semantics { heading() }, LumiType.section, maxLines = 4)
                    val next by remember(card.series.id) { parts.library.chapters(card.series.id) }.collectAsStateWithLifecycle(null)
                    val at = next?.nextUp()
                    val stopped = if (!card.begun) "Never started." else if (at == null) "All of it read." else "Stopped before ${at.short}."
                    Txt(if (next == null) "" else stopped, Modifier.padding(top = 6.dp), LumiType.small, Lumi.colors.ink2)
                    Txt("Dropped ${ago(card.series.droppedAt).lowercase()}.", Modifier.padding(bottom = 13.dp), LumiType.small, Lumi.colors.ink2)
                    SlantButton("Pick it up", { act.follow(card.series) }, kind = ButtonKind.Soft, compact = true)
                }
                if (i % 2 == 1) cover()
            }
        }
        item { Box(Modifier.buttonRoom().height(30.dp)) }
    }
}

// ---- how many chapters

/** Four numbers to choose from, all of them more than what's [unread] already. */
internal fun goalsAfter(unread: Int): List<Int> {
    val usual = listOf(5, 10, 20, 30, 50, 75, 100, 150, 200, 300, 400, 500).filter { it > unread }
    val next = (unread / 100 + 1) * 100
    return if (usual.size >= 4) usual.take(4) else List(4) { next + it * 100 }
}

/** Asks how many chapters to save up. [days] pass between two of them, if that's known. */
@Composable
fun MarinateSheet(s: Series, unread: Int, days: Int?, onChoose: (Int) -> Unit) {
    val goals = remember(unread) { goalsAfter(unread) }
    var goal by remember { mutableIntStateOf(s.goal.takeIf { it in goals } ?: goals[1]) }
    val side = Modifier.padding(horizontal = LumiShape.margin)
    SheetTitle("Marinate ${s.title}")
    val already = if (unread == 0) "" else "${count(unread, "chapter")} saved up already. "
    Txt("${already}Lumi stays quiet until there are:", side)
    Segments(goals.map { it to "$it" }, goal, { goal = it }, side.padding(top = 14.dp, bottom = 10.dp))
    if (days != null) Txt("That's in about ${time((goal - unread) * days)}, going by how often new ones come out.", side, LumiType.small, Lumi.colors.ink2)
    SlantButton(if (s.pace == Pace.Marinating) "Save" else "Marinate", { onChoose(goal) }, side.padding(top = 18.dp, bottom = 4.dp).fillMaxWidth())
}
