package app.lumi.ui.components

import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.layout.ScaleFactor
import app.lumi.data.CoverKind
import app.lumi.lumi
import coil3.request.ImageRequest
import java.io.File
import android.util.LruCache
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lumi.data.Series
import app.lumi.engine.SourceImage
import app.lumi.ui.theme.Ink
import app.lumi.ui.theme.Lumi
import app.lumi.ui.theme.LumiMotion
import app.lumi.ui.theme.anek
import coil3.Image
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter

/** How a cover is drawn. This is the rule the whole design follows. */
enum class Drawn {
    /** Something to read. */
    Colour,
    /** Caught up. */
    Ink,
}

private val sketch = Pencil(
    104f, 148f,
    bold = listOf("M3 4L101 2L102 145L2 146Z", "M52 29A26 33 0 1 0 52 95A26 33 0 1 0 52 29Z", "M27 68Q56 76 78 65M51 29Q60 62 52 95"),
    light = listOf("M0 7L104 4M4 0L5 148", "M42 94Q40 112 12 126M62 94Q64 112 92 126"),
)

/** Colour at 0, black and white with a bit more contrast at 1. */
private fun ink(amount: Float) = ColorFilter.colorMatrix(
    ColorMatrix().apply {
        setToSaturation(1f - amount)
        val contrast = 1f + .19f * amount
        val lift = -.06f * amount * 255
        for (row in 0..2) {
            for (col in 0..2) this[row, col] *= contrast
            this[row, 4] = lift
        }
    },
)

/**
 * The cover of a series, cropped to fill its box. While it loads, or when there is none, it's a blue
 * pencil sketch.
 *
 * @param cropX where to crop from, 0 to 1. Null picks a good place: the middle, and the upper part,
 * because that's where faces are on nearly every cover.
 */
@Composable
fun CoverArt(
    url: String?,
    sourceId: Long,
    modifier: Modifier = Modifier,
    drawn: Drawn = Drawn.Colour,
    cropX: Float? = null,
    cropY: Float? = null,
    onSize: (Size) -> Unit = {},
    onFail: () -> Unit = {},
    onImage: (Image) -> Unit = {},
) = Art(url?.let { SourceImage(sourceId, it) }, modifier, drawn, cropX ?: .5f, cropY ?: .22f, onSize, onFail, onImage)

/** The picture that the user put on it instead of its own cover. */
@Composable
fun Series.ownCover(): File? = look?.takeIf { it.cover == CoverKind.Own }?.picture?.let { LocalContext.current.lumi.pictures.file(it) }

/** Any picture, moved to [x] and [y] from 0 to 1, and [zoom] times as large as it takes to fill its box. */
@Composable
fun MovedArt(model: Any, modifier: Modifier, drawn: Drawn, x: Float, y: Float, zoom: Float = 1f, onSize: (Size) -> Unit = {}, onFail: () -> Unit = {}, onImage: (Image) -> Unit = {}) =
    Art(model, modifier, drawn, x, y, onSize, onFail, onImage, zoom)

private class Zoomed(private val zoom: Float) : ContentScale {
    override fun computeScaleFactor(srcSize: Size, dstSize: Size): ScaleFactor =
        maxOf(dstSize.width / srcSize.width, dstSize.height / srcSize.height).let { ScaleFactor(it * zoom, it * zoom) }
}

/** The art of a library series. Panels much wider than a cover use its AniList banner, if it has one. */
@Composable
fun SeriesArt(s: Series, modifier: Modifier = Modifier, drawn: Drawn = Drawn.Colour, wide: Boolean = false, onSize: (Size) -> Unit = {}) {
    val own = s.ownCover()
    var lost by remember(own) { mutableStateOf(false) }
    if (own != null && !lost) return Art(own, modifier, drawn, s.cropX ?: .5f, s.cropY ?: .22f, onSize, onFail = { lost = true })
    var failed by remember(s.bannerUrl) { mutableStateOf(false) }
    if (wide && s.bannerUrl != null && !failed) {
        Art(s.bannerUrl, modifier, drawn, s.bannerX ?: .5f, .5f, onSize, onFail = { failed = true })
    } else {
        CoverArt(s.coverUrl, s.sourceId, modifier, drawn, s.cropX, s.cropY, onSize = onSize)
    }
}

@Composable
private fun Art(model: Any?, modifier: Modifier, drawn: Drawn, x: Float, y: Float, onSize: (Size) -> Unit, onFail: () -> Unit = {}, onImage: (Image) -> Unit = {}, zoom: Float = 1f) {
    var ready by remember(model) { mutableStateOf(false) }
    val amount by animateFloatAsState(
        if (drawn == Drawn.Ink) 1f else 0f,
        tween(if (Lumi.calm) 0 else LumiMotion.INK),
        label = "ink",
    )
    Box(modifier.clipToBounds().background(Lumi.colors.paper), contentAlignment = Alignment.Center) {
        if (!ready) PencilSketch(sketch, Modifier.fillMaxHeight().aspectRatio(104f / 148f, matchHeightConstraintsFirst = true))
        if (model != null) {
            val context = LocalContext.current
            // A close-up needs every pixel there is.
            val close = zoom != 1f
            val asked = remember(model, close) { if (close) ImageRequest.Builder(context).data(model).size(coil3.size.Size.ORIGINAL).build() else model }
            AsyncImage(
                model = asked,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = if (close) remember(zoom) { Zoomed(zoom) } else ContentScale.Crop,
                alignment = BiasAlignment(x * 2 - 1, y * 2 - 1),
                colorFilter = if (amount > 0f) ink(amount) else null,
                onState = {
                    ready = it is AsyncImagePainter.State.Success
                    if (it is AsyncImagePainter.State.Success) { onSize(it.painter.intrinsicSize); onImage(it.result.image) }
                    if (it is AsyncImagePainter.State.Error) onFail()
                },
            )
        }
    }
}

/**
 * A series title on top of art: heavy, wide, white, with an ink outline. It's as large as fits, up to
 * [size], and never breaks a word unless even the smallest size is too wide.
 */
@Composable
fun CoverTitle(text: String, size: Float, width: Dp, height: Dp, modifier: Modifier = Modifier, maxLines: Int = 3) {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    fun style(at: Float) = anek(at, 800, 125f, 1f, -.01f).copy(lineBreak = LineBreak.Heading)
    val key = listOf(text, size, width, height, maxLines, density.density, density.fontScale)
    val fits = fitting[key] ?: remember(key) {
        val w = with(density) { width.roundToPx() }
        val h = with(density) { height.roundToPx() }
        generateSequence(size) { it - 1f }.takeWhile { it > SMALLEST }.firstOrNull {
            val l = measurer.measure(text, style(it), maxLines = maxLines, constraints = Constraints(maxWidth = w))
            // A line can run past its box without that counting as overflow.
            !l.hasVisualOverflow && l.size.height <= h && (0 until l.lineCount).all { line -> l.getLineRight(line) <= w } && (0 until l.lineCount - 1).all { line -> text[l.getLineEnd(line) - 1].let { c -> !c.isLetterOrDigit() } }
        } ?: SMALLEST
    }.also { fitting.put(key, it) }
    val edge = with(density) { (fits * .17f).coerceIn(3.2f, 7f).dp.toPx() }
    Box(modifier.widthIn(max = width)) {
        val outline = style(fits).merge(TextStyle(color = Ink, drawStyle = Stroke(edge, join = StrokeJoin.Round)))
        BasicText(text, Modifier.clearAndSetSemantics {}, outline, overflow = TextOverflow.Ellipsis, maxLines = maxLines)
        BasicText(text, style = style(fits).copy(color = Color.White), overflow = TextOverflow.Ellipsis, maxLines = maxLines)
    }
}

private const val SMALLEST = 13f

/** The sizes found before. Without them, coming back to the library would try them all again for every title on it. */
private val fitting = LruCache<List<Any>, Float>(300)
