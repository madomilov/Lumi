package app.lumi.reader

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.os.Build
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * A page on disk, read in slices from top to bottom. Pages of long-strip comics can be over 10,000
 * pixels tall, which is more than a phone can draw at once.
 */
class PageImage private constructor(val page: Int, private val file: File, val width: Int, val height: Int) {
    private val lock = Mutex()
    private var decoder: BitmapRegionDecoder? = null

    /** Some formats can't be read in parts. Then the whole page is read once and cut up. */
    private var inParts = true

    val slices: Int = (height + SLICE - 1) / SLICE

    fun top(slice: Int): Int = (slice * SLICE).coerceAtMost(height)

    private fun area(slice: Int) = Rect(0, top(slice), width, top(slice + 1))

    /**
     * Reads one slice, or more when that costs nothing extra. Empty if the file is damaged. The
     * pictures go straight to graphics memory, so drawing one for the first time doesn't hold up a frame.
     */
    suspend fun decode(slice: Int): Map<Int, ImageBitmap> = withContext(Dispatchers.IO) {
        lock.withLock {
            if (inParts) {
                val part = runCatching {
                    val d = decoder ?: open(file).also { decoder = it }
                    d.decodeRegion(area(slice), graphics()) ?: d.decodeRegion(area(slice), BitmapFactory.Options())
                }.getOrNull()
                if (part != null) return@withLock mapOf(slice to part.asImageBitmap())
                inParts = false
            }
            val whole = BitmapFactory.decodeFile(file.path) ?: return@withLock emptyMap()
            (0 until slices).associateWith { i ->
                val a = area(i)
                val piece = Bitmap.createBitmap(whole, 0, a.top, a.width(), a.height())
                (piece.copy(Bitmap.Config.HARDWARE, false) ?: piece).asImageBitmap()
            }
        }
    }

    /** A small copy of the whole page, about [width] pixels wide. */
    suspend fun thumb(width: Int): ImageBitmap? = withContext(small) {
        val options = graphics().apply { while (this@PageImage.width / (inSampleSize * 2) >= width) inSampleSize *= 2 }
        BitmapFactory.decodeFile(file.path, options)?.asImageBitmap()
    }

    suspend fun close() = lock.withLock {
        decoder?.recycle()
        decoder = null
    }

    companion object {
        const val SLICE = 1024
        private val small = Dispatchers.IO.limitedParallelism(1)

        private fun graphics() = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.HARDWARE
            inSampleSize = 1
        }

        /** @throws IOException if the file isn't an image Android can read. */
        suspend fun read(page: Int, file: File): PageImage = withContext(Dispatchers.IO) {
            val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, size)
            if (size.outWidth <= 0 || size.outHeight <= 0) throw IOException("It isn't an image that Lumi can open.")
            PageImage(page, file, size.outWidth, size.outHeight)
        }

        private fun open(file: File): BitmapRegionDecoder = if (Build.VERSION.SDK_INT >= 31) {
            BitmapRegionDecoder.newInstance(file.path)
        } else {
            @Suppress("DEPRECATION")
            BitmapRegionDecoder.newInstance(file.path, false) ?: throw IOException("This page can't be opened.")
        }
    }
}

/** The slices near the screen. The ones used longest ago make room for new ones. */
class SliceCache(maxBytes: Int) {
    private val slices = object : LruCache<String, ImageBitmap>(maxBytes) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }

    fun get(image: PageImage, slice: Int): ImageBitmap? = slices.get(key(image, slice))

    suspend fun load(image: PageImage, slice: Int): ImageBitmap? {
        get(image, slice)?.let { return it }
        val read = image.decode(slice)
        read.forEach { (i, bitmap) -> slices.put(key(image, i), bitmap) }
        return read[slice]
    }

    fun clear() = slices.evictAll()

    private fun key(image: PageImage, slice: Int) = "${System.identityHashCode(image)}/$slice"
}
