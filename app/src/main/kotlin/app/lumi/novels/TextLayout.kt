package app.lumi.novels

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lumi.data.Chapter
import app.lumi.data.TextFont
import app.lumi.data.TextSettings
import app.lumi.data.numberText
import app.lumi.data.title
import app.lumi.ui.theme.BookFont
import app.lumi.ui.theme.ClearFont
import app.lumi.ui.theme.PlainFont
import app.lumi.ui.theme.anek
import kotlin.math.ceil
import kotlin.math.roundToInt

val TextFont.family: FontFamily
    get() = when (this) {
        TextFont.Book -> BookFont
        TextFont.Lumi -> PlainFont
        TextFont.Clear -> ClearFont
    }

/** How text looks with these settings, without a colour. */
fun TextSettings.style() = TextStyle(
    fontFamily = font.family,
    fontSize = size.sp,
    lineHeight = (size * spacing).sp,
    lineBreak = LineBreak.Paragraph,
    // For novels in Arabic or Hebrew.
    textDirection = TextDirection.Content,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
)

/** Everything that decides where lines end. When any of it changes, the text is laid out again. */
data class Look(
    val text: TextSettings,
    /** Of the screen, in pixels. */
    val width: Int,
    /** What the top bar covers, in pixels. */
    val top: Int,
    val density: Float,
    val fontScale: Float,
)

/** A piece of a chapter that knows its lines. Everything is in pixels. */
class Laid(
    /** Null for the chapter's own title. */
    val block: Block?,
    val lines: TextLayoutResult?,
    /** The large chapter number above a title. */
    val number: TextLayoutResult?,
    val left: Float,
    val above: Float,
    val below: Float,
) {
    val numberHeight: Float get() = number?.size?.height?.toFloat() ?: 0f

    /** Pictures have no lines. They're as high as they turn out to be. */
    val height: Float get() = ceil(above + numberHeight + (lines?.size?.height ?: 0) + below)
}

/** Wider lines than this are hard to read, so on a tablet the text stays in the middle. */
private const val WIDEST = 680

/** The width that text gets, and what's left of it on the left side. */
fun Look.column(): Pair<Float, Float> {
    val page = minOf(width.toFloat(), WIDEST * density)
    val margin = text.margin * density
    return (page - 2 * margin).coerceAtLeast(120f) to (width - page) / 2 + margin
}

/**
 * Finds out where every line of a chapter goes. It takes a moment for a long one, so not on the main thread. Afterwards
 * every place in the chapter is known exactly, without having to scroll there first.
 *
 * @param first whether it starts under the top bar. Later ones follow another chapter.
 */
fun lay(chapter: Chapter, blocks: List<Block>, look: Look, first: Boolean, fonts: FontFamily.Resolver): List<Laid> {
    val density = Density(look.density, look.fontScale)
    val measurer = TextMeasurer(fonts, density, LayoutDirection.Ltr, cacheSize = 0)
    val (wide, left) = look.column()
    val body = look.text.style()
    val size = with(density) { look.text.size.sp.toPx() }
    fun measure(text: AnnotatedString, style: TextStyle, width: Float) = measurer.measure(text, style, constraints = Constraints(maxWidth = width.roundToInt()))

    val number = chapter.numberText
    val title = chapter.title.takeIf { number == null || it != "Chapter $number" }
    val pieces = ArrayList<Laid>(blocks.size + 1)
    pieces += with(density) {
        Laid(
            null,
            title?.let { measure(AnnotatedString(it), TITLE, wide) },
            number?.let { measure(AnnotatedString(it), NUMBER, wide) },
            left, if (first) look.top + 24.dp.toPx() else 34.dp.toPx(), 26.dp.toPx(),
        )
    }
    for (block in blocks) pieces += when (block) {
        Block.Break -> Laid(block, null, null, left, .7f * size, .7f * size + with(density) { 9.dp.toPx() } + .95f * size)
        is Block.Picture -> Laid(block, null, null, left, .2f * size, 1.15f * size)
        is Block.Words -> {
            val inset = if (block.kind == Block.Kind.Quote) size else 0f
            val style = when (block.kind) {
                Block.Kind.Heading -> body.copy(fontSize = (look.text.size * 1.2f).sp, lineHeight = (look.text.size * 1.5f).sp, fontWeight = FontWeight.Bold)
                else -> body
            }.let { if (block.centred) it.copy(textAlign = TextAlign.Center) else it }
            // A text that's as wide as its longest line can't be in the middle of the screen.
            val width = (wide - inset).roundToInt()
            val lines = measurer.measure(block.text, style, constraints = Constraints(minWidth = width, maxWidth = width))
            Laid(block, lines, null, left + inset, if (block.kind == Block.Kind.Heading) .7f * size else 0f, if (block.kind == Block.Kind.Heading) .6f * size else .95f * size)
        }
    }
    return pieces
}

private val NUMBER = anek(50f, 800, 85f, 1f, -.01f).copy(fontFeatureSettings = "tnum")
private val TITLE = anek(27f, 800, 112f, 1.08f).copy(lineBreak = LineBreak.Heading)
