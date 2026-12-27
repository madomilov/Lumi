package app.lumi.novels

import androidx.compose.ui.zIndex
import app.lumi.library.leavingNow
import app.lumi.library.falling
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.lumi.data.SpineKind
import app.lumi.lumi
import app.lumi.ui.components.MovedArt
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import app.lumi.data.SeriesCard
import app.lumi.data.count
import app.lumi.ui.components.Drawn
import app.lumi.ui.components.Icon
import app.lumi.ui.components.Icons
import app.lumi.ui.components.PAGE_MARKER_TUCK
import app.lumi.ui.components.Pencil
import app.lumi.ui.components.PencilSketch
import app.lumi.ui.components.PageMarker
import app.lumi.ui.components.Txt
import app.lumi.ui.components.tap
import app.lumi.ui.sharedCover
import app.lumi.ui.theme.Ink
import app.lumi.ui.theme.Lumi
import app.lumi.ui.theme.LumiShape
import app.lumi.ui.theme.anek
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/** The space between two books, in dp. */
private const val GAP = 4f
private const val SIDE = 18f
private const val SLOT = 44f
/** The space above the books, where page markers stick out. */
internal const val MARKER_ROOM = 40f
/** How far a finger moves for one book. */
private const val STEP = 104f
/** Books further away than this are off every screen, so they aren't drawn. */
private const val NEAR = 14

/** Something to read comes first: what the user is in the middle of, then new chapters, then the rest. Finished ones stand at the end. */
fun List<SeriesCard>.onShelf(): List<SeriesCard> {
    val recent = sortedByDescending { it.series.lastReadAt }
    val open = recent.filter { !it.caughtUp }
    val front = open.firstOrNull { it.begun } ?: open.firstOrNull()
    val rest = (open - setOfNotNull(front)).sortedByDescending { it.news > 0 }
    return listOfNotNull(front) + rest + recent.filter { it.caughtUp }
}

/** Sizes in dp. A spine is as thick as its novel is long. */
internal class BookSize(card: SeriesCard, shelf: Float) {
    val spine = (38 + 22 * minOf(1f, card.total / 2200f)).roundToInt().toFloat()
    // Real books aren't all the same height. It has to be the same every time, though.
    val height = (shelf * (.93f + .07f * Math.floorMod(card.series.title.hashCode(), 5) / 4f)).roundToInt().toFloat()
    val cover = (height * 2 / 3).roundToInt().toFloat()
}

/** Where every book stands when [at] is in front, halfway places included. */
internal class ShelfPlaces(sizes: List<BookSize>, at: Float, room: Float) {
    /** How far each book is opened, from 0 to 1. */
    val open = sizes.indices.map { (1 - abs(it - at)).coerceIn(0f, 1f) }
    val widths = sizes.mapIndexed { i, s -> s.spine + (s.cover - s.spine) * open[i] }
    val lefts: List<Float>
    val slot: Float

    init {
        // Straight from one resting place to the next, so nothing drifts away and comes back.
        val first = floor(at).toInt().coerceIn(0, sizes.lastIndex)
        val from = resting(sizes, first, room)
        val to = resting(sizes, minOf(sizes.lastIndex, first + 1), room)
        val all = from.zip(to) { a, b -> a + (b - a) * (at - first) }
        lefts = all.dropLast(1)
        slot = all.last()
    }

    /** The left edges with one book open: every book's, and the empty place's at the end. */
    private fun resting(sizes: List<BookSize>, front: Int, room: Float): List<Float> {
        val before = sizes.take(front).fold(0f) { sum, s -> sum + s.spine + GAP }
        val after = sizes.drop(front + 1).fold(SLOT + GAP) { sum, s -> sum + s.spine + GAP }
        val cover = sizes[front].cover
        // The open book keeps some spines to its left, unless what's to its right would leave a gap.
        val x = maxOf(SIDE + minOf(before, 74f), minOf(room - SIDE - cover - after, SIDE + before)).coerceAtMost(maxOf(SIDE, room - SIDE - cover))
        var left = x - before
        return List(sizes.size + 1) { i -> left.also { if (i < sizes.size) left += (if (i == front) cover else sizes[i].spine) + GAP } }
    }
}

/** Whose the current swipe is. Null until it moves. */
private class Swipe {
    var toComics: Boolean? = null
}

/** The novels as books on a shelf. The one in front shows its cover, and the others their spines. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Shelf(
    cards: List<SeriesCard>, height: Float, width: Float, at: Animatable<Float, *>,
    onOpen: (SeriesCard) -> Unit, onHold: (SeriesCard) -> Unit, onAdd: () -> Unit, modifier: Modifier = Modifier,
    /** The book in front while its looks are being changed, and how far it's closed to show its spine. */
    dress: Dressing? = null, shut: () -> Float = { 0f },
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current.density
    val calm = Lumi.calm
    val sizes = remember(cards, height) { cards.map { BookSize(it, height) } }
    val front by remember(at, sizes) { derivedStateOf { at.value.roundToInt().coerceIn(0, sizes.lastIndex) } }
    val last = cards.lastIndex.toFloat()

    fun goTo(i: Float) = scope.launch {
        val to = i.roundToInt().toFloat().coerceIn(0f, last)
        if (calm) at.snapTo(to) else at.animateTo(to, spring(dampingRatio = .93f, stiffness = 210f))
    }
    // With the first book in front, a swipe back is for the comics. One that starts further along stops at the first book.
    val swipe = remember(at) { Swipe() }
    val drag = rememberScrollableState { by ->
        if (swipe.toComics == null) swipe.toComics = by > 0 && at.value < .05f
        if (swipe.toComics == true) 0f
        else by.also { scope.launch { at.snapTo((at.value - by / density / STEP).coerceIn(0f, last)) } }
    }
    val settle = object : FlingBehavior {
        override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
            val passOn = swipe.toComics == true
            swipe.toComics = null
            if (passOn) return initialVelocity
            goTo(at.value - initialVelocity / density / 1000f * 1.4f)
            return 0f
        }
    }

    Layout(
        contents = listOf(
            {
                cards.forEachIndexed { i, card ->
                    key(card.series.id) {
                        val near = abs(i - front) <= NEAR
                        val say = if (card.series.ready) "Done marinating, ${count(card.unread, "chapter")} to read" else if (card.news > 0) count(card.news, "new chapter") else if (card.caughtUp) "Caught up" else "${card.unread} to read"
                        val (leaving, gone) = leavingNow(card.series.id)
                        Box(
                            Modifier.zIndex(if (leaving != null) 1f else 0f).falling(leaving, gone).semantics { contentDescription = "${card.series.title}. $say"; selected = i == front }
                                .combinedClickable(
                                    interactionSource = null, indication = null, role = Role.Button,
                                    onClickLabel = if (i == front) "Open" else "Take it off the shelf",
                                    onLongClickLabel = "Options", onLongClick = { onHold(card) },
                                ) { if (i == front) onOpen(card) else goTo(i.toFloat()) },
                        ) { if (near) Book(card, sizes[i], i == front, dress?.takeIf { it.id == card.series.id }) { (1 - abs(i - at.value)).coerceIn(0f, 1f) * if (i == front) 1 - shut() else 1f } }
                    }
                }
            },
            { Slot(onAdd) },
            {
                cards.forEachIndexed { i, card ->
                    if (card.news > 0) key(card.series.id) {
                        val leaves = leavingNow(card.series.id).first != null
                        PageMarker(if (i == front) card.said!! else "${card.news}", Modifier.clearAndSetSemantics {}.graphicsLayer { alpha = if (leaves) 0f else if (i == front) 1 - shut() else 1f })
                    }
                }
            },
        ),
        modifier = modifier.fillMaxWidth().height((height + MARKER_ROOM).dp).clipToBounds()
            .scrollable(drag, Orientation.Horizontal, overscrollEffect = null, flingBehavior = settle),
    ) { (books, slot, markers), limits ->
        val places = ShelfPlaces(sizes, at.value.coerceIn(0f, last), width)
        val tall = limits.maxHeight
        // A book that's closed for its spine stands in the middle of the place it had.
        val closed = shut()
        val wide = places.widths.mapIndexed { i, w -> if (i == front) w - (w - sizes[i].spine) * closed else w }
        val drawn = books.mapIndexed { i, b -> b.measure(Constraints.fixed(wide[i].dp.roundToPx(), sizes[i].height.dp.roundToPx())) }
        val add = slot.first().measure(Constraints.fixed(SLOT.dp.roundToPx(), (height * .8f).dp.roundToPx()))
        val said = markers.map { it.measure(Constraints()) }
        layout(limits.maxWidth, tall) {
            // Behind the books, so that they never cover any art.
            cards.indices.filter { cards[it].news > 0 }.forEachIndexed { k, i ->
                val w = places.widths[i]
                val x = places.lefts[i] + w / 2 + places.open[i] * (w / 2 - 54)
                said[k].place(x.dp.roundToPx() - said[k].width / 2, tall - drawn[i].height - said[k].height + PAGE_MARKER_TUCK.roundToPx())
            }
            drawn.forEachIndexed { i, b -> b.place((places.lefts[i] + (places.widths[i] - wide[i]) / 2).dp.roundToPx(), tall - b.height) }
            add.place(places.slot.dp.roundToPx(), tall - add.height)
        }
    }
}

@Composable
private fun Book(card: SeriesCard, size: BookSize, front: Boolean, dress: Dressing?, open: () -> Float) {
    val s = card.series
    val line = Lumi.colors.line
    val ink = card.caughtUp
    val cloth = if (ink) if (Lumi.colors.night) Color(0xFFD5DEE5) else Color.White else s.cloth
    val words = cloth.words
    Box(
        Modifier.fillMaxSize().then(if (front) Modifier.sharedCover(s.id) else Modifier).drawWithContent {
            drawContent()
            // It stands on the shelf, so there's no line below it.
            val w = LumiShape.artLine.toPx()
            drawRect(line, Offset.Zero, Size(w, this.size.height))
            drawRect(line, Offset(this.size.width - w, 0f), Size(w, this.size.height))
            drawRect(line, Offset.Zero, Size(this.size.width, w))
        }.clipToBounds().background(cloth),
        contentAlignment = Alignment.Center,
    ) {
        val drawn = if (ink) Drawn.Ink else Drawn.Colour
        BookArt(s, Modifier.requiredSize(size.cover.dp, size.height.dp), drawn, onSize = { dress?.coverSize = it })
        val look = s.look
        val name = look?.name?.trim()?.ifEmpty { null } ?: s.title
        val named = look?.named != false
        val parts = LocalContext.current.lumi
        val picture = remember(s.look, s.coverUrl, s.sourceId) {
            when (look?.spine) {
                SpineKind.Own -> look.spinePicture?.let(parts.pictures::file)
                SpineKind.Strip -> s.coverPicture(parts)
                else -> null
            }
        }
        var lost by remember(picture) { mutableStateOf(false) }
        val shown = Modifier.fillMaxSize().graphicsLayer { alpha = (1 - open() * 1.8f).coerceIn(0f, 1f) }.background(cloth)
        if (picture != null && look != null && !lost) return@Box Box(shown, contentAlignment = Alignment.TopCenter) {
            MovedArt(picture, Modifier.requiredSize(size.spine.dp, size.height.dp), drawn, look.spineX, look.spineY, look.spineZoom, onSize = { dress?.spineSize = it }, onFail = { lost = true })
            if (named) OutlinedName(name)
        }
        Column(
            shown,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.fillMaxWidth().height(86.dp).clipToBounds().drawWithContent {
                drawContent()
                drawRect(line, Offset(0f, this.size.height - LumiShape.artLine.toPx()), Size(this.size.width, LumiShape.artLine.toPx()))
            }, contentAlignment = Alignment.Center) { BookArt(s, Modifier.requiredSize(64.dp, 96.dp), drawn) }
            if (named) Txt(name, Modifier.padding(top = 13.dp, bottom = 10.dp).sideways(), anek(18f, 800, 92f, 1f, -.005f), words, maxLines = 1)
        }
    }
}

/** A name that can be read on any picture. */
@Composable
private fun OutlinedName(text: String) = Box(Modifier.padding(top = 11.dp, bottom = 10.dp).sideways()) {
    val style = anek(21f, 800, 100f, 1f, -.005f)
    val edge = with(LocalDensity.current) { 5.dp.toPx() }
    BasicText(text, Modifier.clearAndSetSemantics {}, style.copy(color = Ink, drawStyle = Stroke(edge, join = StrokeJoin.Round)), maxLines = 1, overflow = TextOverflow.Ellipsis)
    BasicText(text, style = style.copy(color = Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** Text from top to bottom, the way it's printed on a spine. */
private fun Modifier.sideways() = layout { content, limits ->
    val text = content.measure(Constraints(maxWidth = limits.maxHeight))
    layout(text.height, text.width) {
        text.placeWithLayer((text.height - text.width) / 2, (text.width - text.height) / 2) { rotationZ = 90f }
    }
}

private val empty = Pencil(44f, 100f, bold = listOf("M2 100L3 2L42 1L42 100"))

/** The place for one more book. */
@Composable
private fun Slot(onAdd: () -> Unit) = Box(Modifier.tap(onClick = onAdd).semantics { contentDescription = "Add a book" }, contentAlignment = Alignment.Center) {
    // Pencil blue would get lost on a wall that can have any colour.
    val on = if (Lumi.colors.night) Color.White else Ink
    PencilSketch(empty, Modifier.fillMaxSize(), stretch = true, color = on)
    Icon(Icons.Plus, color = on)
}

/** What the books stand on. */
@Composable
internal fun Plank() {
    val ink = Lumi.colors.ink
    androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(12.dp)) {
        drawPath(
            androidx.compose.ui.graphics.Path().apply {
                lineTo(size.width, 0f); lineTo(size.width, 5.dp.toPx()); lineTo(0f, size.height); close()
            },
            ink,
        )
    }
}
