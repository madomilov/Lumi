package app.lumi.library

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import app.lumi.ui.components.clockRoom
import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import app.lumi.data.Chapter
import app.lumi.data.Series
import app.lumi.data.SeriesCard
import app.lumi.data.count
import app.lumi.data.numberText
import app.lumi.data.short
import app.lumi.data.title
import app.lumi.ui.components.ButtonKind
import app.lumi.ui.components.CoverTitle
import app.lumi.ui.components.Drawn
import app.lumi.ui.components.Icon
import app.lumi.ui.components.Icons
import app.lumi.ui.components.SeriesArt
import app.lumi.ui.components.SlantButton
import app.lumi.ui.components.SpeechBubble
import app.lumi.ui.components.Txt
import app.lumi.ui.sharedCover
import app.lumi.ui.theme.Ink
import app.lumi.ui.theme.Lumi
import app.lumi.ui.theme.LumiShape
import app.lumi.ui.theme.anek

/** A shape from corners in dp. */
class QuadShape(private val corners: List<Offset>) : Shape {
    fun path(density: Float) = Path().apply {
        corners.forEachIndexed { i, p -> if (i == 0) moveTo(p.x * density, p.y * density) else lineTo(p.x * density, p.y * density) }
        close()
    }

    override fun createOutline(size: androidx.compose.ui.geometry.Size, layoutDirection: androidx.compose.ui.unit.LayoutDirection, density: androidx.compose.ui.unit.Density) =
        androidx.compose.ui.graphics.Outline.Generic(path(density.density))
}

/** Panels this much wider than high show the banner instead of the cover. */
private const val WIDE = 1.3f

val Quad.wide: Boolean get() = width > height * WIDE

private val onArt = Shadow(Color(0xB3000000), Offset(0f, 2f), 8f)

/** Text on top of art. */
@Composable
private fun ArtText(text: String, size: Float, modifier: Modifier = Modifier, maxLines: Int = 1) =
    Txt(text, modifier, anek(size, 600, lineHeight = 1.25f).copy(shadow = onArt), Color.White, maxLines = maxLines)

/** Puts a panel where it belongs in its row. It may be larger than the row, because its edges hang out. */
internal fun Modifier.at(q: Quad) = layout { content, limits ->
    val size = content.measure(Constraints.fixed(q.width.dp.roundToPx(), q.height.dp.roundToPx()))
    layout(limits.constrainWidth(size.width), limits.constrainHeight(size.height)) { size.place(q.x.dp.roundToPx(), q.y.dp.roundToPx()) }
}

/** One series on the library page. */
@Composable
fun Panel(spec: PanelSpec<SeriesCard>, next: Chapter?, onOpen: () -> Unit, onHold: () -> Unit, onRead: (Chapter) -> Unit) {
    val card = spec.item
    val s = card.series
    val q = spec.quad
    val hero = spec.kind == PanelKind.Hero
    val ink = card.caughtUp
    val (tl, tr, br, bl) = q.local
    val left = maxOf(tl.x, bl.x)
    val say = when {
        s.ready -> "Done marinating, ${count(card.unread, "chapter")} to read"
        card.fresh > 0 -> count(card.fresh, "new chapter")
        card.unread > 0 -> "${card.unread} to read"
        else -> "Caught up"
    }

    val (leaving, gone) = leavingNow(s.id)
    val sinks = leaving?.level
    Framed(q, s.id, "${s.title}. $say", onOpen, onHold, Modifier.falling(leaving, gone), art = {
        // On its way to the marinade the colour goes down to where it will rise from.
        if (sinks != null) Soaked({ 1 - (1 - sinks) * gone() }, Modifier.fillMaxSize()) { fill, drawn -> SeriesArt(s, fill, drawn, q.wide) }
        else SeriesArt(s, Modifier.fillMaxSize(), if (ink) Drawn.Ink else Drawn.Colour, q.wide)
        Shade(if (hero) .82f else .66f)
    }) {
        if (hero) {
            HeroWords(q, s.title, next?.heading.orEmpty()) {
                if (next != null) {
                    val word = if (next.started) "Continue" else "Read"
                    SlantButton("$word ${next.numberText ?: ""}".trim(), { onRead(next) }, icon = Icons.Play, kind = ButtonKind.White)
                }
            }
        } else {
            Words(q, s.title, if (ink) 24f else 32f) {
                if (!ink && card.said == null) ArtText("${card.unread} to read", 14f)
                if (!ink && s.pinned) {
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Pin, size = 15.dp, color = Color.White, on = true)
                        ArtText("Pinned", 14f)
                    }
                }
            }
            card.said?.takeIf { sinks == null }?.let { said ->
                val top = maxOf(tl.y, tr.y)
                val place = if (spec.bubbleLeft) {
                    Modifier.align(Alignment.TopStart).padding(start = (left + 10).dp, top = (top + 12).dp)
                } else {
                    Modifier.align(Alignment.TopEnd).padding(end = (q.width - minOf(tr.x, br.x * .4f + tr.x * .6f) + 9).dp, top = (top + 10).dp)
                }
                SpeechBubble(said, place.clearAndSetSemantics {}.widthIn(min = 74.dp))
            }
        }
    }
}

/** A series that Lumi suggests. [coverId] is the series page it opens to, once there is one. */
@Composable
fun IdeaPanel(spec: PanelSpec<Idea>, coverId: Long, onOpen: () -> Unit, onHold: () -> Unit, onAdd: () -> Unit, onSkip: () -> Unit) {
    val s = spec.item.series
    val q = spec.quad
    val hero = spec.kind == PanelKind.Hero
    val why = "Because you read ${spec.item.because}"
    Framed(q, coverId, "${s.title}. Suggestion. $why", onOpen, onHold, art = {
        SeriesArt(s, Modifier.fillMaxSize(), Drawn.Colour, q.wide)
        Shade(if (hero) .82f else .66f)
    }) {
        if (hero) {
            // A caption, in the corner where comics put them.
            Box(
                Modifier.align(Alignment.TopStart).clockRoom().padding(start = 14.dp, top = 70.dp)
                    .background(Color.White).border(LumiShape.border, Ink).padding(start = 11.dp, end = 11.dp, top = 6.dp, bottom = 4.dp),
            ) { Txt("You're caught up. Try this one?", Modifier.semantics { heading() }, anek(15f, 700, lineHeight = 1.25f), Ink) }
            HeroWords(q, s.title, why) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SlantButton("Add", onAdd, icon = Icons.Plus, kind = ButtonKind.White)
                    SlantButton("Not for me", onSkip, colours = Ink to Color.White)
                }
            }
        } else {
            Words(q, s.title, 32f) { ArtText(why, 14f, Modifier.widthIn(max = q.room.dp), 2) }
        }
    }
}

/** A series on the Marinating page. Its colour rises with every chapter. */
@Composable
fun MarinatingPanel(card: SeriesCard, q: Quad, onOpen: () -> Unit, onHold: () -> Unit) {
    val s = card.series
    val level = rising(card.soaked)
    val saved = "${card.unread} of ${s.goal} saved up"
    Framed(q, s.id, "${s.title}. $saved", onOpen, onHold, art = { Soaked({ level.value }, Modifier.fillMaxSize(), .66f) { fill, drawn -> AnyArt(s, fill, drawn, q.wide) } }) {
        Words(q, s.title, 32f) {
            // In a box, because the edge of the colour may be right behind it.
            Txt(saved, Modifier.background(Color.White).border(LumiShape.border, Ink).padding(start = 8.dp, end = 8.dp, top = 5.dp, bottom = 3.dp), anek(14.5f, 700, lineHeight = 1.2f), Ink, maxLines = 1)
        }
    }
}

/** The art of a panel, cut to its shape. Its cover moves to the page of the series with [coverId]. */
@Composable
private fun Framed(
    q: Quad, coverId: Long, say: String, onOpen: () -> Unit, onHold: () -> Unit, modifier: Modifier = Modifier, art: @Composable BoxScope.() -> Unit,
    words: @Composable BoxScope.() -> Unit,
) {
    val shape = remember(q) { QuadShape(q.local) }
    val line = Lumi.colors.line
    Box(Modifier.at(q).then(modifier)) {
        Box(
            Modifier.fillMaxSize().sharedCover(coverId)
                .drawWithContent {
                    drawContent()
                    drawPath(shape.path(density), line, style = Stroke(LumiShape.artLine.toPx(), join = StrokeJoin.Miter))
                }
                .clip(shape)
                .combinedClickable(
                    interactionSource = null, indication = null, role = Role.Button,
                    onClickLabel = "Open", onLongClickLabel = "Options", onLongClick = onHold, onClick = onOpen,
                )
                .semantics { contentDescription = say },
            content = art,
        )
        words()
    }
}

/** The title on the top panel, a line about it, and what can be done with it. */
@Composable
private fun BoxScope.HeroWords(q: Quad, title: String, text: String, buttons: @Composable () -> Unit) =
    Column(Modifier.align(Alignment.BottomStart).padding(start = 18.dp, end = 18.dp, bottom = (q.height - q.local[3].y + 34).dp)) {
        CoverTitle(title, 46f, (q.width * .72f).dp, (q.height * .3f).dp, Modifier.clearAndSetSemantics {})
        ArtText(text, 16f, Modifier.padding(top = 10.dp, bottom = 12.dp), 2)
        buttons()
    }

/** Where the art's straight part starts on the left. */
private val Quad.inner: Float get() = maxOf(local[0].x, local[3].x)
/** How wide the words on a panel can be. */
internal val Quad.room: Float
    get() {
        val (_, tr, br, _) = local
        // The words are in the lower half, where a panel that leans to the left ends sooner than at the top.
        val end = minOf((tr.x + br.x) / 2, br.x)
        return minOf(end - inner - 19, if (wide) width * .56f else width * .86f)
    }

/** The title on any other panel, and small lines below it. */
@Composable
private fun BoxScope.Words(q: Quad, title: String, size: Float, lines: @Composable ColumnScope.() -> Unit) {
    val (_, _, br, bl) = q.local
    // How far the lower edge rises above the panel's lowest point.
    val rise = maxOf(br.y, bl.y) - minOf(br.y, bl.y)
    Column(
        Modifier.align(Alignment.BottomStart).padding(start = (q.inner + 11).dp, bottom = (rise + if (q.wide) 14 else 12).dp).clearAndSetSemantics {},
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        CoverTitle(title, if (q.wide) 36f else size, q.room.dp, (q.height * if (q.wide) .5f else .36f).dp)
        lines()
    }
}

/** Darkens the lower part of art, so that a title on it can be read. */
@Composable
fun BoxScope.Shade(strength: Float, modifier: Modifier = Modifier) = Box(
    modifier.matchParentSize().background(
        Brush.verticalGradient(.3f to Color.Transparent, .62f to Ink.copy(alpha = strength * .45f), 1f to Ink.copy(alpha = strength)),
    ),
)

private val Chapter.heading: String
    get() {
        val name = short.replaceFirstChar { it.uppercase() }
        return if (title.equals(name, ignoreCase = true) || numberText == null) name else "$name, $title"
    }
