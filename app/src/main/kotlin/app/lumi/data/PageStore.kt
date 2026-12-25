package app.lumi.data

import android.content.Context
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

sealed interface PageState {
    data object Waiting : PageState
    /** [progress] is from 0 to 1, or null when the source doesn't say how big the page is. */
    data class Loading(val progress: Float?) : PageState
    data class Ready(val file: File) : PageState
    data class Failed(val message: String) : PageState
}

/** One page image of a chapter. Several places can ask to [load] it, and it's only fetched once. */
class ChapterPage internal constructor(
    val index: Int,
    initial: PageState,
    private val fetch: (suspend (onProgress: (Float?) -> Unit) -> File)?,
) {
    private val lock = Mutex()
    private val _state = MutableStateFlow(initial)
    val state: StateFlow<PageState> = _state.asStateFlow()

    suspend fun load() {
        if (_state.value is PageState.Ready || fetch == null) return
        lock.withLock {
            if (_state.value is PageState.Ready) return
            _state.value = PageState.Loading(null)
            _state.value = try {
                PageState.Ready(fetch.invoke { _state.value = PageState.Loading(it) })
            } catch (e: CancellationException) {
                _state.value = PageState.Waiting
                throw e
            } catch (e: Throwable) {
                PageState.Failed(friendlyMessage(e))
            }
        }
    }

    /** The file is there, but it can't be shown. The next [load] fetches it again. */
    fun broken(e: IOException) {
        _state.value = PageState.Failed(friendlyMessage(e))
    }
}

class ChapterPages(val chapter: Chapter, val pages: List<ChapterPage>, val onPhone: Boolean)

/**
 * Page images as files. Downloaded chapters live in the app's own folder until they're deleted.
 * Everything else goes through a cache that Android may empty.
 */
class PageStore(
    private val context: Context,
    private val db: LumiDatabase,
    private val sourceOf: suspend (Long) -> Source?,
) {
    private val downloads = File(context.filesDir, "chapters")
    private val cache = File(context.cacheDir, "pages")

    fun downloadFolder(chapter: Chapter) = File(downloads, "${chapter.seriesId}/${chapter.id}")

    /** Files of a downloaded chapter in page order. Empty if it isn't complete. */
    fun downloaded(chapter: Chapter): List<File> {
        if (chapter.download != DownloadState.Done) return emptyList()
        return downloadFolder(chapter).listFiles { f -> !f.name.endsWith(PART) }.orEmpty().sortedBy { it.name }
    }

    /** Finds the pages of a chapter. It doesn't load the images: call [ChapterPage.load] on each. */
    suspend fun open(chapterId: Long): ChapterPages = withContext(Dispatchers.IO) {
        val chapter = db.chapters().get(chapterId) ?: throw IOException("This chapter is gone.")
        val files = downloaded(chapter)
        if (files.isNotEmpty()) {
            val pages = files.mapIndexed { i, f -> ChapterPage(i, PageState.Ready(f), null) }
            return@withContext ChapterPages(chapter, pages, onPhone = true)
        }
        ChapterPages(chapter, fetchable(chapter, File(cache, "${chapter.id}")), onPhone = false)
    }

    /** The pages of a chapter as they come from the source, saved into [folder]. */
    suspend fun fetchable(chapter: Chapter, folder: File): List<ChapterPage> {
        val series = db.series().get(chapter.seriesId) ?: throw IOException("This series is gone.")
        val source = sourceOf(series.sourceId) ?: throw SourceMissing()
        val list = source.getPageList(chapter.toSource())
        if (list.isEmpty()) throw IOException("The source has no pages for this chapter.")
        return list.mapIndexed { i, page ->
            val file = File(folder, "%04d".format(i))
            ChapterPage(i, if (file.length() > 0) PageState.Ready(file) else PageState.Waiting) { report ->
                fetch(source as? HttpSource, page, file, report)
                file
            }
        }
    }

    private suspend fun fetch(source: HttpSource?, page: Page, file: File, report: (Float?) -> Unit) = withContext(Dispatchers.IO) {
        if (source == null) throw IOException("This source can't give images.")
        if (page.imageUrl.isNullOrEmpty()) page.imageUrl = source.getImageUrl(page)
        file.parentFile?.mkdirs()
        val part = File(file.path + PART)
        source.getImage(page).use { response ->
            val total = response.body.contentLength()
            part.outputStream().use { out ->
                response.body.byteStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        done += n
                        kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]?.let { if (!it.isActive) throw CancellationException() }
                        report(if (total > 0) (done.toFloat() / total).coerceAtMost(1f) else null)
                    }
                    if (done == 0L) throw IOException("The page came back empty.")
                    if (total > 0 && done < total) throw IOException("The connection dropped.")
                }
            }
        }
        if (!part.renameTo(file)) throw IOException("There's no room to save the page.")
    }

    suspend fun deleteDownload(chapter: Chapter) = withContext(Dispatchers.IO) {
        downloadFolder(chapter).deleteRecursively()
        db.chapters().setDownload(chapter.id, DownloadState.None)
    }

    /** Keeps the cache from growing forever: drops the chapters opened longest ago. */
    suspend fun trimCache(maxBytes: Long = 400L * 1024 * 1024) = withContext(Dispatchers.IO) {
        val folders = cache.listFiles().orEmpty().sortedByDescending { it.lastModified() }
        var total = 0L
        folders.forEach { folder ->
            total += folder.walk().filter { it.isFile }.sumOf { it.length() }
            if (total > maxBytes) folder.deleteRecursively()
        }
    }

    companion object {
        const val PART = ".part"
    }
}

/** Turns an error into words that say what happened. */
/** The site refuses apps until a person has opened it and passed its check. */
val Throwable.wantsPerson: Boolean get() = this is eu.kanade.tachiyomi.network.HttpException && (code == 403 || code == 503)

fun friendlyMessage(e: Throwable): String = when (e) {
    is SourceMissing -> e.message!!
    is java.net.UnknownHostException, is java.net.ConnectException -> "Couldn't connect. Check your internet."
    is java.net.SocketTimeoutException, is java.io.InterruptedIOException -> "The source took too long to answer."
    is eu.kanade.tachiyomi.network.HttpException -> when (e.code) {
        403, 503 -> "The site wants to check that you're a person."
        404 -> "It isn't there any more."
        429 -> "The site says you're going too fast. Wait a minute."
        else -> "The site answered with an error (${e.code})."
    }
    is IOException -> e.message ?: "Something went wrong with the connection."
    is LinkageError, is UnsupportedOperationException -> "This source doesn't work with this version of Lumi."
    else -> e.message ?: "Something went wrong (${e::class.simpleName})."
}
