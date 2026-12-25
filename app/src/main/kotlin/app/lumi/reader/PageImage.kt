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

    val slices: Int = (height + SLICE - 1) / SLICE

    fun top(slice: Int): Int = (slice * SLICE).coerceAtMost(height)

    /** Decodes one slice. Null if that part of the file is damaged. */
    suspend fun decode(slice: Int): ImageBitmap? = withContext(Dispatchers.IO) {
        lock.withLock {
            val d = decoder ?: open(file).also { decoder = it }
            val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
            d.decodeRegion(Rect(0, top(slice), width, top(slice + 1)), options)?.asImageBitmap()
        }
    }

    suspend fun close() = lock.withLock {
        decoder?.recycle()
        decoder = null
    }

    companion object {
        const val SLICE = 1024

        /** @throws IOException if the file isn't an image Android can read. */
        suspend fun read(page: Int, file: File): PageImage = withContext(Dispatchers.IO) {
            val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, size)
            if (size.outWidth <= 0 || size.outHeight <= 0) throw IOException("This page isn't an image Lumi can open.")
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

    suspend fun load(image: PageImage, slice: Int): ImageBitmap? =
        get(image, slice) ?: image.decode(slice)?.also { slices.put(key(image, slice), it) }

    fun clear() = slices.evictAll()

    private fun key(image: PageImage, slice: Int) = "${System.identityHashCode(image)}/$slice"
}
