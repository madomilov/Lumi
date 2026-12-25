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
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Headers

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
            val disk = loader.diskCache
            disk?.openSnapshot(image.url)?.let { saved ->
                return SourceFetchResult(ImageSource(saved.data, disk.fileSystem, image.url, saved), null, DataSource.DISK)
            }
            return turns.soon(image.sourceId) { load(image, options, disk) }
        }

        private suspend fun load(image: SourceImage, options: Options, disk: DiskCache?): FetchResult {
            val source = sourceOf(image.sourceId) as? HttpSource
            val request = GET(image.url, source?.headers ?: Headers.headersOf("User-Agent", network.defaultUserAgentProvider()))
            return (source?.client ?: network.client).newCall(request).awaitSuccess().use { response ->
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
