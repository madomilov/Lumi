package app.lumi.library

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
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
private fun Modifier.at(q: Quad) = layout { content, limits ->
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
    val corners = remember(q) { q.local }
    val shape = remember(corners) { QuadShape(corners) }
    val line = Lumi.colors.line
    val (tl, tr, br, bl) = corners
    val left = maxOf(tl.x, bl.x)
    // How far the lower edge rises above the panel's lowest point.
    val rise = maxOf(br.y, bl.y) - minOf(br.y, bl.y)
    val say = when {
        card.fresh > 0 -> count(card.fresh, "new chapter")
        card.unread > 0 -> "${card.unread} to read"
        else -> "Caught up"
    }

    Box(Modifier.at(q)) {
        Box(
            Modifier.fillMaxSize().sharedCover(s.id)
                .drawWithContent {
                    drawContent()
                    drawPath(shape.path(density), line, style = Stroke(LumiShape.artLine.toPx(), join = StrokeJoin.Miter))
                }
                .clip(shape)
                .combinedClickable(
                    interactionSource = null, indication = null, role = Role.Button,
                    onClickLabel = "Open", onLongClickLabel = "Options", onLongClick = onHold, onClick = onOpen,
                )
                .semantics { contentDescription = "${s.title}. $say" },
        ) {
            SeriesArt(s, Modifier.fillMaxSize(), if (ink) Drawn.Ink else Drawn.Colour, q.wide)
            Shade(if (hero) .82f else .66f)
        }
        if (hero) {
            Column(Modifier.align(Alignment.BottomStart).padding(start = 18.dp, end = 18.dp, bottom = (q.height - bl.y + 34).dp)) {
                CoverTitle(s.title, 46f, (q.width * .72f).dp, (q.height * .3f).dp, Modifier.clearAndSetSemantics {})
                ArtText(if (next != null) next.heading else if (ink) "All caught up" else "", 16f, Modifier.padding(top = 10.dp, bottom = 12.dp), 2)
                if (next != null) {
                    val word = if (next.started) "Continue" else "Read"
                    SlantButton("$word ${next.numberText ?: ""}".trim(), { onRead(next) }, icon = Icons.Play, kind = ButtonKind.White)
                }
            }
        } else {
            val room = minOf(q.width - left - 22, if (q.wide) q.width * .56f else q.width * .86f)
            Column(
                Modifier.align(Alignment.BottomStart).padding(start = (left + 11).dp, bottom = (rise + if (q.wide) 14 else 12).dp).clearAndSetSemantics {},
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                CoverTitle(s.title, if (q.wide) 36f else if (ink) 24f else 32f, room.dp, (q.height * if (q.wide) .5f else .36f).dp)
                if (!ink && card.fresh == 0) ArtText("${card.unread} to read", 14f)
                if (!ink && s.pinned) {
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Pin, size = 15.dp, color = Color.White, on = true)
                        ArtText("Pinned", 14f)
                    }
                }
            }
            if (card.fresh > 0) {
                val top = maxOf(tl.y, tr.y)
                val place = if (spec.bubbleLeft) {
                    Modifier.align(Alignment.TopStart).padding(start = (left + 10).dp, top = (top + 12).dp)
                } else {
                    Modifier.align(Alignment.TopEnd).padding(end = (q.width - minOf(tr.x, br.x * .4f + tr.x * .6f) + 9).dp, top = (top + 10).dp)
                }
                SpeechBubble("${card.fresh} new", place.clearAndSetSemantics {}.widthIn(min = 74.dp))
            }
        }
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
