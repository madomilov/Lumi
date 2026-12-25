package app.lumi.novels

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import app.lumi.AppParts
import app.lumi.data.CoverKind
import app.lumi.data.Series
import app.lumi.data.SeriesCard
import app.lumi.engine.SourceImage
import app.lumi.lumi
import app.lumi.ui.theme.Lumi
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** What's on the cover of a novel now: the user's picture, the source's, or nothing when it's plain cloth. */
internal fun Series.coverPicture(parts: AppParts): Any? = when (look?.cover) {
    CoverKind.Cloth -> null
    CoverKind.Own -> look.picture?.let(parts.pictures::file)
    else -> null
} ?: coverUrl?.takeIf { look?.cover != CoverKind.Cloth }?.let { SourceImage(sourceId, it) }

/** The three colours a wall is printed in. */
internal class WallColours(val base: Int, val dark: Int, val light: Int) {
    companion object {
        /** From a hue and how strong it is. Caught-up books are ink, so their wall is grey. */
        fun of(hsl: FloatArray, night: Boolean, ink: Boolean): WallColours {
            val hue = if (ink) 210f else hsl[0]
            val strength = if (ink) .05f else (hsl[1] * 1.6f).coerceIn(.34f, .62f)
            fun tone(more: Float, light: Float) = ColorUtils.HSLToColor(floatArrayOf(hue, (strength + if (ink) 0f else more).coerceAtMost(1f), light))
            return if (night) WallColours(tone(0f, .40f), tone(.04f, .20f), tone(.04f, .56f)) else WallColours(tone(.14f, .72f), tone(.04f, .50f), tone(.20f, .88f))
        }
    }
}

/** The colour for the wall: that of the spine, or if that's grey, the hue there's most of on the cover. */
internal fun wallHue(pixels: IntArray): FloatArray {
    val hsl = FloatArray(3)
    spineOf(pixels)?.toArgb()?.let { c ->
        ColorUtils.colorToHSL(c, hsl)
        val rgb = intArrayOf(c shr 16 and 255, c shr 8 and 255, c and 255)
        if (rgb.max() - rgb.min() >= 5) return hsl
    }
    val hues = Array(12) { FloatArray(4) }
    for (p in pixels) {
        val r = p shr 16 and 255
        val g = p shr 8 and 255
        val b = p and 255
        val much = (maxOf(r, g, b) - minOf(r, g, b)) / 255f
        ColorUtils.RGBToHSL(r, g, b, hsl)
        hues[(hsl[0] / 30).toInt() % 12].let { it[0] += much; it[1] += r * much; it[2] += g * much; it[3] += b * much }
    }
    val top = hues.maxBy { it[0] }
    if (top[0] <= 0f) return floatArrayOf(205f, .2f, .4f)
    ColorUtils.RGBToHSL((top[1] / top[0]).roundToInt(), (top[2] / top[0]).roundToInt(), (top[3] / top[0]).roundToInt(), hsl)
    return hsl
}

/** The space between two dots in a row, in dp. */
private const val DOT = 9.5f

/** Prints a cover huge, in dots. Without a [cover] it's a slope from light to dark. */
internal fun paintWall(cover: Bitmap?, colours: WallColours, width: Int, height: Int, density: Float): Bitmap {
    // How light it is at each spot. The cover is made tiny first, so that small print on it melts away.
    val n = 128
    val m = (n.toFloat() * height / width).roundToInt().coerceAtLeast(1)
    val tones = Bitmap.createBitmap(n, m, Bitmap.Config.ARGB_8888)
    val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
    Canvas(tones).run {
        if (cover != null) {
            val tiny = Bitmap.createScaledBitmap(cover, 48, (48f * cover.height / cover.width).roundToInt().coerceAtLeast(1), true)
            val w = n * 1.45f
            val h = w * cover.height / cover.width
            translate((n - w) / 2, -(h - m) * .9f)
            scale(w / tiny.width, h / tiny.height)
            drawBitmap(tiny, 0f, 0f, smooth)
        } else {
            smooth.shader = LinearGradient(0f, 0f, n * .3f, m.toFloat(), -1, 0xFF000000.toInt(), Shader.TileMode.CLAMP)
            drawRect(0f, 0f, n.toFloat(), m.toFloat(), smooth)
        }
    }
    val pixels = IntArray(n * m).also { tones.getPixels(it, 0, n, 0, 0, n, m) }
    val light = FloatArray(n * m) { i -> pixels[i].let { ((it shr 16 and 255) * .3f + (it shr 8 and 255) * .59f + (it and 255) * .11f) / 255f } }
    val sorted = light.sortedArray()
    val low = sorted[(sorted.size * .04f).toInt()]
    val high = maxOf(low + .1f, sorted[(sorted.size * .96f).toInt()])

    val wall = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(wall)
    canvas.drawColor(colours.base)
    val step = DOT * density
    val dark = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colours.dark }
    val bright = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colours.light }
    var row = 0
    while (row * step / 2 < height + step) {
        val y = row * step / 2
        var x = if (row % 2 == 0) 0f else step / 2
        while (x < width + step) {
            val at = (y / height * m).roundToInt().coerceIn(0, m - 1) * n + (x / width * n).roundToInt().coerceIn(0, n - 1)
            val v = ((light[at] - low) / (high - low)).coerceIn(0f, 1f)
            val size = sqrt((if (v < .62f) (.62f - v) / .62f else (v - .66f) / .34f).coerceIn(0f, 1f)) * step * .56f
            if (size > .7f * density) canvas.drawCircle(x, y, size, if (v < .62f) dark else bright)
            x += step
        }
        row++
    }
    return wall
}

private data class WallKey(val picture: Any?, val cloth: Int, val ink: Boolean, val night: Boolean, val width: Int, val height: Int)

/** Walls that were painted already. They stay, so that coming back to the shelf shows them at once. */
private object Walls {
    private const val KEEP = 6
    val ready = mutableStateMapOf<WallKey, ImageBitmap>()
    private val order = ArrayDeque<WallKey>()

    /** A second colour from each cover, by series, for the spine colours to choose from. */
    val accents = mutableStateMapOf<Long, Int>()

    fun used(key: WallKey) { order.remove(key); order.addLast(key) }
    fun put(key: WallKey, wall: ImageBitmap) {
        ready[key] = wall
        used(key)
        while (order.size > KEEP) ready.remove(order.removeFirst())
    }
}

internal fun accentOf(seriesId: Long): Color? = Walls.accents[seriesId]?.let(::Color)

/** Behind the books: the cover of the one in front, from the clock down to the plank. It changes along with them. */
@Composable
internal fun Wall(cards: List<SeriesCard>, at: () -> Float, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val parts = context.lumi
    val density = LocalDensity.current.density
    val night = Lumi.colors.night
    val now by rememberUpdatedState(cards)
    val size = remember { androidx.compose.runtime.mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    // What a book had before, until its new wall is painted.
    val last = remember { HashMap<Long, WallKey>() }

    fun key(card: SeriesCard) = WallKey(card.series.coverPicture(parts), card.series.coverCloth.toArgb(), card.caughtUp, night, size.value.width, size.value.height)

    LaunchedEffect(night, density) {
        snapshotFlow {
            val front = at().roundToInt()
            val room = size.value
            listOf(front, front + 1, front - 1, front + 2).mapNotNull { now.getOrNull(it) }.takeIf { room.width > 0 }.orEmpty().map { it to key(it) }
        }.distinctUntilChanged { a, b -> a.map { it.second } == b.map { it.second } }.collectLatest { wanted ->
            for ((card, key) in wanted) {
                if (key !in Walls.ready) {
                    val (wall, accent) = context.paint(card.series, key, density)
                    Walls.put(key, wall)
                    if (accent != null) Walls.accents[card.series.id] = accent
                } else Walls.used(key)
                last[card.series.id] = key
            }
        }
    }

    Canvas(modifier) {
        val room = androidx.compose.ui.unit.IntSize(this.size.width.roundToInt(), this.size.height.roundToInt())
        if (size.value != room) size.value = room
        if (cards.isEmpty()) return@Canvas
        val place = at().coerceIn(0f, cards.lastIndex.toFloat())
        val first = floor(place).toInt()
        fun wall(i: Int, alpha: Float) {
            val card = cards[i]
            val picture = Walls.ready[key(card)] ?: last[card.series.id]?.let { Walls.ready[it] }
            val hsl = FloatArray(3).also { ColorUtils.colorToHSL(card.series.cloth.toArgb(), it) }
            val flat = Color(WallColours.of(hsl, night, card.caughtUp).base)
            // A bit further to the left as well: it shows there while the novels slide in.
            drawRect(flat, Offset(-SIDE_ROOM.toPx(), 0f), Size(this.size.width + SIDE_ROOM.toPx(), this.size.height), alpha)
            if (picture != null) drawImage(picture, alpha = alpha)
        }
        wall(first, 1f)
        if (first < cards.lastIndex && place > first) wall(first + 1, place - first)
    }
}

private val SIDE_ROOM = 80.dp

private suspend fun Context.paint(s: Series, key: WallKey, density: Float): Pair<ImageBitmap, Int?> = withContext(Dispatchers.Default) {
    val cover = key.picture?.let { picture ->
        val request = ImageRequest.Builder(this@paint).data(picture).size(256).allowHardware(false).build()
        (SingletonImageLoader.get(this@paint).execute(request) as? SuccessResult)?.image?.toBitmap()?.copy(Bitmap.Config.ARGB_8888, false)
    }
    val hsl = if (cover != null) wallHue(sample(cover)) else FloatArray(3).also { ColorUtils.colorToHSL(key.cloth, it) }
    val accent = if (cover == null) null else ColorUtils.HSLToColor(floatArrayOf(hsl[0], (hsl[1] * 1.4f).coerceIn(.3f, .6f), .4f))
    val wall = paintWall(cover, WallColours.of(hsl, key.night, key.ink), key.width, key.height, density)
    wall.prepareToDraw()
    wall.asImageBitmap() to accent
}
