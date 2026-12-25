package lumi.testsite

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import java.io.ByteArrayOutputStream
import kotlin.random.Random

/** Draws covers and comic pages. The same series always comes out the same. */
object Drawing {
    private const val W = 800
    private val ink = Color.rgb(21, 19, 28)

    private class Palette(val top: Int, val low: Int, val sun: Int, val dark: Int, val coat: Int)

    private val palettes = listOf(
        Palette(0xFFF7B267.toInt(), 0xFFF25C54.toInt(), 0xFFFFF3C4.toInt(), 0xFF3B1C32.toInt(), 0xFF2D6A8E.toInt()),
        Palette(0xFF7FD1D9.toInt(), 0xFF2B5F8A.toInt(), 0xFFF9F4DA.toInt(), 0xFF12263A.toInt(), 0xFFE4572E.toInt()),
        Palette(0xFFCDB4F0.toInt(), 0xFF6A4C93.toInt(), 0xFFFFD9E8.toInt(), 0xFF22143A.toInt(), 0xFFF2C14E.toInt()),
        Palette(0xFFB7E4A8.toInt(), 0xFF3A7D55.toInt(), 0xFFFFFBD6.toInt(), 0xFF10291F.toInt(), 0xFFC8443F.toInt()),
        Palette(0xFFFFC2C7.toInt(), 0xFFC9184A.toInt(), 0xFFFFF0F3.toInt(), 0xFF350D1E.toInt(), 0xFF2F3E9E.toInt()),
        Palette(0xFFD9DEE4.toInt(), 0xFF4F6D7A.toInt(), 0xFFFFFFFF.toInt(), 0xFF1B2830.toInt(), 0xFFDD6E42.toInt()),
    )

    fun cover(s: TestSeries, prefix: String): ByteArray {
        val bitmap = Bitmap.createBitmap(W, 1200, Bitmap.Config.ARGB_8888)
        val c = Canvas(bitmap)
        val p = palettes[(s.id + prefix.length).mod(palettes.size)]
        scene(c, RectF(0f, 0f, 800f, 1200f), p, Random(s.id * 31), people = 1 + s.id % 2, scale = 1.5f)
        // Real covers have the title printed on them too.
        text(c, s.title, 400f, 1000f, 700f, 62f, Color.WHITE, p.dark, 14f)
        return bitmap.save(Bitmap.CompressFormat.PNG)
    }

    fun page(s: TestSeries, chapter: String, page: Int, count: Int, tall: Boolean): ByteArray {
        val r = Random(s.id * 1009 + chapter.hashCode() * 31 + page)
        val height = if (tall) 14_000 else 1100 + r.nextInt(5) * 320
        val bitmap = Bitmap.createBitmap(W, height, Bitmap.Config.RGB_565)
        val c = Canvas(bitmap)
        c.drawColor(Color.WHITE)
        val p = palettes[s.id.mod(palettes.size)]
        var y = 40f
        if (page == 0) {
            text(c, "Chapter $chapter", 400f, 110f, 700f, 52f, ink, 0, 0f)
            y = 190f
        }
        while (y < height - 260) {
            val h = minOf(420f + r.nextInt(300), height - y - 60)
            val lean = (r.nextFloat() - .5f) * 70
            val shape = Path().apply { moveTo(0f, y); lineTo(800f, y + lean); lineTo(800f, y + h); lineTo(0f, y + h - lean); close() }
            c.save()
            c.clipPath(shape)
            scene(c, RectF(0f, y - 40, 800f, y + h + 40), p, r, 1 + r.nextInt(2), 1f)
            c.restore()
            c.drawPath(shape, line(7f))
            bubble(c, lines[r.nextInt(lines.size)], if (r.nextBoolean()) 230f else 570f, y + 70 + r.nextInt(60))
            y += h + 60 + r.nextInt(120)
        }
        // Makes it easy to see that nothing is missing, doubled or out of order.
        text(c, "${page + 1} of $count", 400f, height - 22f, 700f, 26f, Color.GRAY, 0, 0f)
        return bitmap.save(Bitmap.CompressFormat.JPEG)
    }

    private val lines = listOf(
        "You came back.", "Not tonight.", "Who sent you?", "It was never locked.", "Count again.", "I kept the receipt.",
        "Run!", "That's not my name.", "Then we wait.", "Did you hear that?", "One more floor.", "Give it here.",
    )

    private fun scene(c: Canvas, box: RectF, p: Palette, r: Random, people: Int, scale: Float) {
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        fill.shader = LinearGradient(0f, box.top, 0f, box.bottom, p.top, p.low, Shader.TileMode.CLAMP)
        c.drawRect(box, fill)
        fill.shader = null
        fill.color = p.sun
        c.drawCircle(box.left + box.width() * (.2f + r.nextFloat() * .6f), box.top + box.height() * .3f, 90f * scale, fill)
        fill.color = p.dark
        fill.alpha = 90
        val hills = Path().apply {
            moveTo(box.left, box.bottom)
            var x = box.left
            while (x <= box.right + 100) { lineTo(x, box.top + box.height() * (.5f + r.nextFloat() * .2f)); x += 100 }
            lineTo(box.right, box.bottom); close()
        }
        c.drawPath(hills, fill)
        repeat(people) { i -> person(c, box.left + box.width() * (if (people == 1) .5f else .3f + i * .42f), box.bottom - 60f, p, scale, r) }
        fill.color = p.dark
        fill.alpha = 255
        c.drawRect(box.left, box.bottom - 70, box.right, box.bottom, fill)
    }

    private fun person(c: Canvas, x: Float, ground: Float, p: Palette, s: Float, r: Random) {
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        val top = ground - 330 * s
        val coat = Path().apply {
            moveTo(x - 55 * s, top + 105 * s); lineTo(x + 55 * s, top + 105 * s)
            lineTo(x + 105 * s, ground + 40); lineTo(x - 105 * s, ground + 40); close()
        }
        fill.color = p.coat
        c.drawPath(coat, fill)
        c.drawPath(coat, line(6f * s))
        fill.color = Color.rgb(247, 219, 196)
        c.drawCircle(x, top + 55 * s, 58 * s, fill)
        c.drawCircle(x, top + 55 * s, 58 * s, line(6f * s))
        fill.color = p.dark
        val hair = Path().apply { addArc(x - 62 * s, top - 12 * s, x + 62 * s, top + 112 * s, 170f, 200f); lineTo(x + 20 * s, top + 40 * s); lineTo(x - 15 * s, top + 22 * s); close() }
        c.drawPath(hair, fill)
        val look = (r.nextFloat() - .5f) * 22 * s
        c.drawCircle(x - 20 * s + look, top + 66 * s, 6 * s, fill)
        c.drawCircle(x + 20 * s + look, top + 66 * s, 6 * s, fill)
    }

    private fun bubble(c: Canvas, words: String, x: Float, y: Float) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 34f; typeface = Typeface.DEFAULT_BOLD }
        val w = paint.measureText(words) / 2 + 48
        val cx = x.coerceIn(w + 10, W - w - 10)
        val box = RectF(cx - w, y - 48, cx + w, y + 48)
        c.drawOval(box, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
        c.drawOval(box, line(5f))
        paint.color = ink
        c.drawText(words, cx - paint.measureText(words) / 2, y + 12, paint)
    }

    private fun line(w: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = w; color = ink; strokeJoin = Paint.Join.MITER }

    private fun text(c: Canvas, words: String, x: Float, y: Float, max: Float, size: Float, color: Int, edge: Int, edgeWidth: Float) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER; strokeJoin = Paint.Join.ROUND }
        val rows = mutableListOf("")
        words.split(' ').forEach { w ->
            val next = "${rows.last()} $w".trim()
            if (paint.measureText(next) > max && rows.last().isNotEmpty()) rows += w else rows[rows.lastIndex] = next
        }
        rows.forEachIndexed { i, row ->
            val at = y + (i - rows.lastIndex) * size * 1.15f + if (edgeWidth > 0) 120f else 0f
            if (edgeWidth > 0) { paint.style = Paint.Style.STROKE; paint.strokeWidth = edgeWidth; paint.color = edge; c.drawText(row, x, at, paint) }
            paint.style = Paint.Style.FILL
            paint.color = color
            c.drawText(row, x, at, paint)
        }
    }

    private fun Bitmap.save(format: Bitmap.CompressFormat): ByteArray =
        ByteArrayOutputStream().also { compress(format, 88, it) }.toByteArray().also { recycle() }
}
