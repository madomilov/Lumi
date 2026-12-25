package app.lumi.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.room.TypeConverter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.util.UUID

/** How the user wants a book or a comic to look. What they didn't touch is what Lumi picks by itself. */
@Serializable
data class OwnLook(
    val cover: CoverKind = CoverKind.Original,
    /** The user's picture for the cover: its name in [OwnPictures]. It's kept when they try another kind. */
    val picture: String? = null,
    /** The colour there's most of in that picture, for the spine. */
    val pictureColour: Int? = null,
    val cloth: Int? = null,
    /** Where the cover was moved to, from 0 to 1. Comics keep that in [Series.cropX], because their panels start somewhere else. */
    val x: Float = .5f,
    val y: Float = .5f,
    val spine: SpineKind = SpineKind.Automatic,
    val colour: Int? = null,
    val spinePicture: String? = null,
    val spineX: Float = .5f,
    val spineY: Float = .5f,
    val spineZoom: Float = 1f,
    /** A shorter name for the spine. */
    val name: String? = null,
    /** False leaves the name off the spine, for pictures of real books that already have it. */
    val named: Boolean = true,
) {
    /** Colours and pictures that were tried but aren't in use don't count. */
    val untouched: Boolean
        get() = cover == CoverKind.Original && x == .5f && y == .5f && spine == SpineKind.Automatic && name.isNullOrBlank() && named

    val pictures: List<String> get() = listOfNotNull(picture, spinePicture)
}

enum class CoverKind { Original, Own, Cloth }

enum class SpineKind {
    Automatic, Colour,
    /** A close-up of the cover. */
    Strip,
    Own,
}

/** A look is one text in the database, because nothing ever searches in it. */
class LookText {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    @TypeConverter fun write(look: OwnLook?): String? = look?.let { json.encodeToString(it) }
    @TypeConverter fun read(text: String?): OwnLook? = text?.let { runCatching { json.decodeFromString<OwnLook>(it) }.getOrNull() }
}

/** That file isn't a picture. */
class BadPicture : IOException("Lumi can't open that picture. Try another one.")

/** The user's own pictures for covers and spines. Lumi keeps a copy, so the original can move or go. */
class OwnPictures(private val context: Context) {
    private val folder = File(context.filesDir, "looks")

    fun file(name: String) = File(folder, File(name).name)

    /** Copies a picture, and returns its name and the copy. */
    suspend fun keep(uri: Uri): Pair<String, Bitmap> = withContext(Dispatchers.IO) {
        val picture = try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val scale = MOST / maxOf(info.size.width, info.size.height).toFloat()
                if (scale < 1) decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
            }
        } catch (e: IOException) {
            throw BadPicture()
        } catch (e: SecurityException) {
            throw BadPicture()
        }
        // A see-through picture would turn black.
        val copy = Bitmap.createBitmap(picture.width, picture.height, Bitmap.Config.ARGB_8888)
        Canvas(copy).apply { drawColor(Color.WHITE); drawBitmap(picture, 0f, 0f, null) }
        val name = "${UUID.randomUUID()}.jpg"
        folder.mkdirs()
        file(name).outputStream().use { copy.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        name to copy
    }

    /** Puts a picture from a backup back. */
    fun putBack(from: File) {
        folder.mkdirs()
        from.copyTo(file(from.name), overwrite = true)
    }

    /** Deletes what no book uses any more. New ones stay for a while, because the one being changed isn't saved yet. */
    suspend fun clean(used: suspend () -> Set<String>) = withContext(Dispatchers.IO) {
        val old = System.currentTimeMillis() - 3_600_000L
        val files = folder.listFiles().orEmpty().filter { it.lastModified() < old }
        if (files.isEmpty()) return@withContext
        val keep = used()
        files.filter { it.name !in keep }.forEach { it.delete() }
    }

    private companion object {
        /** The longest side. A bit more than a phone is wide. */
        const val MOST = 1600f
    }
}
