package app.lumi.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lumi.engine.SourceImage
import app.lumi.ui.theme.Ink
import app.lumi.ui.theme.Lumi
import app.lumi.ui.theme.LumiMotion
import app.lumi.ui.theme.anek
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
) {
    var ready by remember(url) { mutableStateOf(false) }
    val amount by animateFloatAsState(
        if (drawn == Drawn.Ink) 1f else 0f,
        tween(if (Lumi.calm) 0 else LumiMotion.INK),
        label = "ink",
    )
    Box(modifier.clipToBounds().background(Lumi.colors.paper), contentAlignment = Alignment.Center) {
        if (!ready) PencilSketch(sketch, Modifier.fillMaxHeight().aspectRatio(104f / 148f, matchHeightConstraintsFirst = true))
        if (url != null) {
            AsyncImage(
                model = SourceImage(sourceId, url),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                alignment = BiasAlignment((cropX ?: .5f) * 2 - 1, (cropY ?: .22f) * 2 - 1),
                colorFilter = if (amount > 0f) ink(amount) else null,
                onState = { ready = it is AsyncImagePainter.State.Success },
            )
        }
    }
}

/**
 * A series title on top of art: heavy, wide, white, with an ink outline. It shrinks from [size] to fit
 * into [maxLines].
 */
@Composable
fun CoverTitle(text: String, size: Float, modifier: Modifier = Modifier, maxLines: Int = 3) {
    val style = anek(size, 800, 125f, 1f, -.01f)
    val fit = TextAutoSize.StepBased(minFontSize = 13.sp, maxFontSize = size.sp, stepSize = 1.sp)
    val edge = with(LocalDensity.current) { (size * .16f).coerceIn(3.5f, 7f).dp.toPx() }
    // The line height has to follow the size that fits, so it's set in em.
    val base = style.copy(lineHeight = androidx.compose.ui.unit.TextUnit(1.02f, androidx.compose.ui.unit.TextUnitType.Em))
    Box(modifier) {
        val outline = base.merge(TextStyle(color = Ink, drawStyle = Stroke(edge, join = StrokeJoin.Round)))
        BasicText(text, Modifier.clearAndSetSemantics {}, outline, overflow = TextOverflow.Ellipsis, maxLines = maxLines, autoSize = fit)
        BasicText(text, style = base.copy(color = Color.White), overflow = TextOverflow.Ellipsis, maxLines = maxLines, autoSize = fit)
    }
}
