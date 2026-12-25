package app.lumi.engine

import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.disk.DiskCache
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.key.Keyer
import coil3.request.Options
import app.lumi.novels.BOOK
import app.lumi.novels.BookMissing
import app.lumi.novels.Books
import app.lumi.novels.NovelSource
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Headers
import okhttp3.Response

/** Asks for a picture the way [source] does. */
suspend fun NetworkHelper.picture(source: Source?, url: String): Response {
    if (source is HttpSource) return source.client.newCall(GET(url, source.headers)).awaitSuccess()
    val headers = Headers.Builder().set("User-Agent", defaultUserAgentProvider())
    (source as? NovelSource)?.about?.imageHeaders?.forEach { (name, value) -> runCatching { headers[name] = value } }
    return client.newCall(GET(url, headers.build())).awaitSuccess()
}

/** A cover. It's loaded the way its source wants, because many sites refuse images to anyone else. */
data class SourceImage(val sourceId: Long, val url: String) {

    class Key : Keyer<SourceImage> {
        override fun key(data: SourceImage, options: Options) = data.url
    }

    class Factory(
        private val network: NetworkHelper,
        private val sourceOf: suspend (Long) -> Source?,
        private val turns: Turns,
    ) : Fetcher.Factory<SourceImage> {
        override fun create(data: SourceImage, options: Options, imageLoader: ImageLoader) = Fetcher {
            withContext(Dispatchers.IO) { fetch(data, options, imageLoader) }
        }

        private suspend fun fetch(image: SourceImage, options: Options, loader: ImageLoader): FetchResult {
            if (image.url.startsWith(BOOK)) {
                val books = sourceOf(image.sourceId) as? Books ?: throw BookMissing()
                return SourceFetchResult(ImageSource(okio.Buffer().write(books.picture(image.url)), options.fileSystem), null, DataSource.DISK)
            }
            val disk = loader.diskCache
            disk?.openSnapshot(image.url)?.let { saved ->
                return SourceFetchResult(ImageSource(saved.data, disk.fileSystem, image.url, saved), null, DataSource.DISK)
            }
            return turns.soon(image.sourceId) { load(image, options, disk) }
        }

        private suspend fun load(image: SourceImage, options: Options, disk: DiskCache?): FetchResult {
            return network.picture(sourceOf(image.sourceId), image.url).use { response ->
                val type = response.body.contentType()?.toString()
                val editor = disk?.openEditor(image.url)
                if (editor == null) {
                    val bytes = okio.Buffer().apply { writeAll(response.body.source()) }
                    return@use SourceFetchResult(ImageSource(bytes, options.fileSystem), type, DataSource.NETWORK)
                }
                try {
                    disk.fileSystem.write(editor.data) { writeAll(response.body.source()) }
                } catch (e: Throwable) {
                    editor.abort()
                    throw e
                }
                val saved = editor.commitAndOpenSnapshot() ?: error("Couldn't save the cover")
                SourceFetchResult(ImageSource(saved.data, disk.fileSystem, image.url, saved), type, DataSource.NETWORK)
            }
        }
    }
}
