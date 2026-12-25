package app.lumi.updates

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import app.lumi.BuildConfig
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.HttpException
import eu.kanade.tachiyomi.network.awaitSuccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.CacheControl
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException

/** A version of Lumi that's newer than this one. */
data class NewVersion(val name: String, val notes: String, val link: String, val bytes: Long)

/** New versions of Lumi itself, from the releases of its GitHub repo. Nothing about the user is sent. */
class LumiUpdates(
    private val context: Context,
    private val client: OkHttpClient,
    private val address: String = BuildConfig.UPDATES,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val folder = File(context.cacheDir, "update")
    private val lock = Mutex()
    private var checkedAt = 0L

    private val _new = MutableStateFlow<NewVersion?>(null)
    val new: StateFlow<NewVersion?> = _new.asStateFlow()

    /** How much of it is here, from 0 to 1. Null when nothing is loading. */
    private val _loading = MutableStateFlow<Float?>(null)
    val loading: StateFlow<Float?> = _loading.asStateFlow()

    /** The newer version, or null if there is none. Asks when Lumi starts, then once a day at most, unless the user wants to know. */
    @Throws(IOException::class)
    suspend fun check(force: Boolean = false): NewVersion? = lock.withLock {
        if (!force && clock() - checkedAt < DAY) return _new.value
        val release = try {
            withContext(Dispatchers.IO) { client.newCall(GET(address, cache = CacheControl.FORCE_NETWORK)).awaitSuccess().use { json.decodeFromString<Release>(it.body.string()) } }
        } catch (e: HttpException) {
            // There's no release yet.
            if (e.code == 404) null else throw IOException("GitHub answered with an error (${e.code}).", e)
        } catch (e: SerializationException) {
            throw IOException("GitHub gave an answer Lumi doesn't understand.")
        }
        checkedAt = clock()
        val file = release?.assets?.find { it.name.endsWith(".apk") }
        _new.value = if (file != null && isNewer(release.tag, BuildConfig.VERSION_NAME)) NewVersion(release.tag.removePrefix("v"), release.notes.orEmpty().trim(), file.link, file.size) else null
        // What's left of an update that's installed by now.
        if (_new.value == null) withContext(Dispatchers.IO) { folder.deleteRecursively() }
        _new.value
    }

    /** Loads [version], or uses the file if it's here already. Android makes sure that it's signed with the same key. */
    @Throws(IOException::class)
    suspend fun load(version: NewVersion): File = lock.withLock {
        withContext(Dispatchers.IO) {
            val file = File(folder, "Lumi-${version.name}.apk")
            if (file.isNewerLumi()) return@withContext file
            folder.deleteRecursively()
            folder.mkdirs()
            val part = File(folder, "part")
            try {
                _loading.value = 0f
                client.newCall(GET(version.link, cache = CacheControl.FORCE_NETWORK)).awaitSuccess().use { r ->
                    val all = r.body.contentLength().takeIf { it > 0 } ?: version.bytes
                    r.body.byteStream().use { from ->
                        part.outputStream().use { to ->
                            val piece = ByteArray(64 * 1024)
                            var have = 0L
                            while (true) {
                                val n = from.read(piece)
                                if (n < 0) break
                                to.write(piece, 0, n)
                                have += n
                                if (all > 0) _loading.value = (have.toFloat() / all).coerceAtMost(1f)
                            }
                        }
                    }
                }
                if (!part.isNewerLumi() || !part.renameTo(file)) throw IOException("The file didn't arrive in one piece. Try again.")
                file
            } catch (e: HttpException) {
                throw IOException("GitHub answered with an error (${e.code}).", e)
            } finally {
                part.delete()
                _loading.value = null
            }
        }
    }

    /** Android's own installer, which asks the user. Start it from the activity, so that it's on top of Lumi and not a task of its own. */
    fun installer(file: File): Intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(FileProvider.getUriForFile(context, "${context.packageName}.files", file), "application/vnd.android.package-archive")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

    private fun File.isNewerLumi(): Boolean {
        val info = (if (exists()) context.packageManager.getPackageArchiveInfo(path, 0) else null) ?: return false
        return info.packageName == context.packageName && PackageInfoCompat.getLongVersionCode(info) > BuildConfig.VERSION_CODE
    }

    @Serializable private class Release(@SerialName("tag_name") val tag: String, @SerialName("body") val notes: String? = null, val assets: List<Asset> = emptyList())
    @Serializable private class Asset(val name: String, @SerialName("browser_download_url") val link: String, val size: Long = 0)

    companion object {
        private const val DAY = 24 * 3_600_000L

        /** Whether "v1.10.0" is newer than "1.9.2". Anything that isn't a version is not. */
        fun isNewer(tag: String, than: String): Boolean {
            val a = numbers(tag) ?: return false
            val b = numbers(than) ?: return false
            val at = a.indices.firstOrNull { a[it] != b[it] } ?: return false
            return a[at] > b[at]
        }

        private fun numbers(version: String): List<Int>? = Regex("""v?(\d{1,4})\.(\d{1,2})\.(\d{1,2})""").matchEntire(version)?.groupValues?.drop(1)?.map(String::toInt)
    }
}
