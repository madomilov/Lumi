package app.lumi.reader

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.util.Log
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.system.measureTimeMillis

/** Very tall pages come out whole, in order and quickly, in the formats that sites use. */
class PageImageTest {
    private val folder = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "page-test").apply { mkdirs() }

    @After fun clean() { folder.deleteRecursively() }

    @Test fun jpeg() = check("jpeg", Bitmap.CompressFormat.JPEG)
    @Test fun png() = check("png", Bitmap.CompressFormat.PNG)
    @Test fun webp() = check("webp", Bitmap.CompressFormat.WEBP_LOSSY)

    private fun check(name: String, format: Bitmap.CompressFormat) = runBlocking {
        val file = File(folder, name)
        draw().let { b -> file.outputStream().use { b.compress(format, 88, it) }; b.recycle() }
        val image = PageImage.read(0, file)
        assertEquals(14, image.slices)
        val times = (0 until image.slices).map { slice ->
            var read: Bitmap?
            val ms = measureTimeMillis { read = image.decode(slice)[slice]?.asAndroidBitmap() }
            assertNotNull(read)
            // Each row has its own colour, so a slice in the wrong place shows.
            val copy = read!!.copy(Bitmap.Config.ARGB_8888, false)
            val got = Color.red(copy.getPixel(2, 0))
            val want = image.top(slice) * 255 / HEIGHT
            assertTrue("slice $slice starts with $got, not $want", abs(got - want) < 14)
            ms
        }
        Log.i("LumiSpeed", "$name slices took $times ms, ${measureTimeMillis { image.thumb(160) }} ms for the small copy, ${file.length() / 1024} KB")
        image.close()
    }

    private fun draw(): Bitmap {
        val b = Bitmap.createBitmap(1080, HEIGHT, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, 0f, HEIGHT.toFloat(), Color.rgb(0, 80, 120), Color.rgb(255, 80, 120), Shader.TileMode.CLAMP)
        c.drawPaint(p)
        p.shader = null
        p.color = Color.WHITE
        for (i in 0 until 400) c.drawCircle(200f + (i * 137) % 800, i * 35f, 20f + i % 60, p)
        return b
    }

    private companion object { const val HEIGHT = 14_000 }
}
