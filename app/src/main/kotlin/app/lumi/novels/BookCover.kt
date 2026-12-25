package app.lumi.novels

import androidx.compose.ui.geometry.Size
import app.lumi.data.CoverKind
import app.lumi.data.SpineKind
import app.lumi.ui.components.MovedArt
import app.lumi.ui.components.ownCover
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import app.lumi.data.Series
import app.lumi.lumi
import app.lumi.ui.components.CoverArt
import app.lumi.ui.components.Drawn
import app.lumi.ui.components.Txt
import app.lumi.ui.theme.Ink
import app.lumi.ui.theme.anek
import coil3.Image
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Spines of books whose cover wasn't seen yet, or that have none. */
internal val CLOTH = listOf(0xFF2F4858, 0xFF7A3B3B, 0xFF3C5A3E, 0xFF5B4A7A, 0xFF8A6A2F, 0xFF27606B, 0xFF6B3F5C, 0xFF44505C).map(::Color)

private fun clothOf(title: String) = CLOTH[Math.floorMod(title.hashCode(), CLOTH.size)]

/** The colour of a novel's spine: the user's, or the one there's most of on its cover. */
val Series.cloth: Color
    get() {
        val look = look
        return when {
            look?.spine == SpineKind.Colour && look.colour != null -> Color(look.colour)
            look?.cover == CoverKind.Own && look.pictureColour != null -> Color(look.pictureColour)
            else -> coverCloth
        }
    }

/** What a cover without a picture is made of. */
val Series.coverCloth: Color get() = (look?.cloth?.takeIf { look.cover == CoverKind.Cloth } ?: spine)?.let(::Color) ?: clothOf(title)

/** Black or white, whichever can be read on it. */
val Color.words: Color get() = if (luminance() > .3f) Ink else Color.White

/** The cover of a novel as it was printed. Without one, it's a plain book with its title on it. */
@Composable
fun BookArt(s: Series, modifier: Modifier = Modifier, drawn: Drawn = Drawn.Colour, onSize: (Size) -> Unit = {}) {
    val parts = LocalContext.current.lumi
    val own = s.ownCover()
    var lost by remember(own) { mutableStateOf(false) }
    val x = s.look?.x ?: .5f
    val y = s.look?.y ?: .5f
    if (own != null && !lost) return MovedArt(own, modifier, drawn, x, y, onSize = onSize, onFail = { lost = true })
    var failed by remember(s.coverUrl) { mutableStateOf(false) }
    if (s.coverUrl == null || failed || s.look?.cover == CoverKind.Cloth) return PlainCover(s.title, modifier, if (drawn == Drawn.Ink) null else s.coverCloth, s.author)
    CoverArt(s.coverUrl, s.sourceId, modifier, drawn, x, y, onSize = onSize, onFail = { failed = true }, onImage = { image ->
        // Every spine gets its colour from its own cover, once.
        if (s.spine == null && s.id > 0) parts.scope.launch(Dispatchers.Default) {
            val colour = runCatching { spineOf(image) }.getOrNull() ?: return@launch
            parts.database.series().setSpine(s.id, colour.toArgb())
        }
    })
}

/** A book without a cover: cloth, and its title. [cloth] is null when it's drawn in ink. */
@Composable
fun PlainCover(title: String, modifier: Modifier = Modifier, cloth: Color? = clothOf(title), author: String? = null) {
    val back = cloth ?: Color.White
    BoxWithConstraints(modifier.background(back).clearAndSetSemantics {}) {
        val w = maxWidth.value
        val words = back.words
        // At the top of a spine there's only room for a bit of print.
        if (w <= 64) return@BoxWithConstraints Column(Modifier.fillMaxSize(), Arrangement.spacedBy(5.dp, Alignment.CenterVertically)) {
            repeat(2) { Box(Modifier.fillMaxWidth().height(3.dp).background(words)) }
        }
        Box(Modifier.padding(start = (w * .055f).dp).fillMaxSize().padding(end = (w * .9f).dp).background(words.copy(alpha = .16f)))
        Column(Modifier.fillMaxSize().padding(start = (w * .14f).dp, end = (w * .08f).dp, top = (w * .16f).dp, bottom = (w * .1f).dp), verticalArrangement = Arrangement.SpaceBetween) {
            Column {
                Box(Modifier.fillMaxWidth(.3f).height((w * .02f).coerceAtLeast(1.5f).dp).background(words))
                Txt(title, Modifier.padding(top = (w * .06f).dp), anek((w * .115f).coerceIn(9f, 34f), 800, 92f, 1.12f), words, maxLines = 5)
            }
            if (!author.isNullOrBlank() && w > 80) Txt(author, style = anek((w * .06f).coerceIn(9f, 17f), 600, lineHeight = 1.2f), color = words, maxLines = 2)
        }
    }
}

/** The colour there's most of on a cover. Bright ones count for more, because grey and black say little about a book. */
internal fun spineOf(image: Image): Color? {
    // Pictures on screen live in the graphics chip, where their pixels can't be read.
    return spineOf(sample(image.toBitmap().copy(Bitmap.Config.ARGB_8888, false)))
}

/** A few hundred pixels from all over a picture. */
internal fun sample(picture: Bitmap): IntArray {
    val small = Bitmap.createScaledBitmap(picture, 24, 36, true)
    return IntArray(small.width * small.height).also { small.getPixels(it, 0, small.width, 0, 0, small.width, small.height) }
}

internal fun spineOf(pixels: IntArray): Color? {
    class Heap { var weight = 0f; var r = 0f; var g = 0f; var b = 0f }
    val heaps = HashMap<Int, Heap>()
    for (p in pixels) {
        val r = p shr 16 and 255
        val g = p shr 8 and 255
        val b = p and 255
        val high = maxOf(r, g, b)
        val low = minOf(r, g, b)
        val strength = if (high == 0) 0f else (high - low) / high.toFloat()
        // Nearly white and nearly black are mostly paper and shadow.
        val weight = .15f + strength * (if (high < 40) .2f else 1f)
        val heap = heaps.getOrPut((r shr 5 shl 6) or (g shr 5 shl 3) or (b shr 5)) { Heap() }
        heap.weight += weight; heap.r += r * weight; heap.g += g * weight; heap.b += b * weight
    }
    val top = heaps.values.maxByOrNull { it.weight } ?: return null
    return Color(top.r / top.weight / 255f, top.g / top.weight / 255f, top.b / top.weight / 255f)
}
