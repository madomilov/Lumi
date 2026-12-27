package app.lumi.data

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.coroutineScope
import android.graphics.BitmapFactory
import androidx.room.withTransaction
import android.content.Context
import app.lumi.engine.Turns
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.Page
import app.lumi.novels.TextSource
import app.lumi.novels.pictureAddress
import eu.kanade.tachiyomi.source.online.HttpSource
import okhttp3.Response
import org.jsoup.Jsoup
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
 * The text of a novel's chapter, as HTML. Pictures that were saved with it are in [folder] and called "lumi:" and their
 * file's name. Others without a full address are from [site].
 */
class ChapterText(val chapter: Chapter, val html: String, val site: String, val folder: File?, val onPhone: Boolean)

/**
 * Page images as files. Downloaded chapters live in the app's own folder until they're deleted.
 * Everything else goes through a cache that Android may empty.
 */
class PageStore(
    private val context: Context,
    private val db: LumiDatabase,
    private val sourceOf: suspend (Long) -> Source?,
    private val turns: Turns,
    /** Loads a picture the way its source wants. */
    private val picture: suspend (sourceId: Long, url: String) -> Response,
) {
    private val downloads = File(context.filesDir, "chapters")
    /** Where [setAside] keeps them. */
    private val aside = File(context.filesDir, "chapters-old")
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
            // Something got lost on the phone. The source says how many pages there are, and has the missing ones.
            if (!isWhole(chapter, files)) {
                try {
                    val pages = fetchable(chapter, downloadFolder(chapter)) { count -> resized(chapter, count) }
                    // All there after all.
                    if (pages.all { it.state.value is PageState.Ready }) resized(chapter, pages.size)
                    return@withContext ChapterPages(chapter, pages, onPhone = false)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Without it, the pages that are here still show, each in its own place.
                }
            }
            val here = files.filter { it.length() > 0 }.associateBy { it.name.toIntOrNull() ?: -1 }
            val last = here.keys.maxOrNull() ?: -1
            // Nothing says how many pages there were. If none is missing in between, it's at least the last one.
            val cut = here.size == last + 1 && files.sumOf { it.length() } < chapter.bytes && here.values.all(::isImage)
            val pages = List(if (cut) last + 2 else last + 1) { i ->
                val file = here[i] ?: File(downloadFolder(chapter), name(i))
                ChapterPage(i, if (i in here) PageState.Ready(file) else PageState.Failed("It's missing on this phone.")) { report -> file.also { again(chapter, i, it, report) } }
            }
            if (pages.isNotEmpty()) return@withContext ChapterPages(chapter, pages, onPhone = true)
        }
        ChapterPages(chapter, fetchable(chapter, File(cache, "${chapter.id}")), onPhone = false)
    }

    private fun name(page: Int) = "%04d".format(page)

    /** Whether every page of a downloaded chapter is there, as long as it was. */
    private fun isWhole(chapter: Chapter, files: List<File>) =
        files.withIndex().all { (i, f) -> f.name == name(i) && f.length() > 0 } && (chapter.bytes <= 0 || files.sumOf { it.length() } == chapter.bytes)

    /** Loads one page of a downloaded chapter again, because its file is damaged or gone. */
    private suspend fun again(chapter: Chapter, index: Int, file: File, report: (Float?) -> Unit) {
        val source = db.series().get(chapter.seriesId)?.let { sourceOf(it.sourceId) } ?: throw SourceMissing()
        val count = turns.now(source.id) {
            val list = source.getPageList(chapter.toSource())
            fetch(source as? HttpSource, list.getOrNull(index) ?: throw IOException("The source doesn't have this page any more."), file, report)
            list.size
        }
        resized(chapter, count)
    }

    /** Notes how big a downloaded chapter is after a page of it was loaded again, which can have another size than before. [count] is how many pages it has. */
    private suspend fun resized(chapter: Chapter, count: Int) = db.withTransaction {
        val now = db.chapters().get(chapter.id)?.takeIf { it.download == DownloadState.Done } ?: return@withTransaction
        val sizes = List(count) { File(downloadFolder(chapter), name(it)).length() }
        // While some are still missing, it has to stay bigger than what's here. That's how they are missed without internet.
        val bytes = if (sizes.all { it > 0 }) sizes.sum() else maxOf(now.bytes, sizes.sum() + 1)
        if (bytes != now.bytes) db.chapters().setDownload(now.id, DownloadState.Done, bytes)
    }

    /** The text of a novel's chapter: from the phone if it's there, and otherwise from its source. */
    suspend fun text(chapterId: Long): ChapterText = withContext(Dispatchers.IO) {
        val chapter = db.chapters().get(chapterId) ?: throw IOException("This chapter is gone.")
        val folder = downloadFolder(chapter)
        val saved = File(folder, TEXT)
        if (chapter.download == DownloadState.Done && saved.exists()) return@withContext ChapterText(chapter, saved.readText(), "", folder, onPhone = true)
        val source = novelsOf(chapter)
        if (source.onPhone) return@withContext ChapterText(chapter, source.chapterText(chapter.toSource()), source.site, null, onPhone = true)
        val seen = File(cache, "${chapter.id}/$TEXT")
        val html = if (seen.exists()) seen.readText() else turns.now(source.id) { source.chapterText(chapter.toSource()) }.also { save(it, seen) }
        ChapterText(chapter, html, source.site, null, onPhone = false)
    }

    private suspend fun novelsOf(chapter: Chapter): TextSource {
        val series = db.series().get(chapter.seriesId) ?: throw IOException("This novel is gone.")
        return sourceOf(series.sourceId) as? TextSource ?: throw SourceMissing()
    }

    private fun save(text: String, file: File) {
        file.parentFile?.mkdirs()
        val part = File(file.path + PART)
        part.writeText(text)
        if (!part.renameTo(file)) throw IOException("There's no room to save the chapter.")
    }

    /** Saves the text and its pictures. A picture that doesn't load isn't worth losing the chapter for. */
    private suspend fun downloadText(chapter: Chapter): Long {
        val source = novelsOf(chapter)
        val folder = downloadFolder(chapter)
        val seen = File(cache, "${chapter.id}/$TEXT")
        val html = if (seen.exists()) seen.readText() else turns.later(source.id) { source.chapterText(chapter.toSource()) }
        folder.deleteRecursively()
        folder.mkdirs()
        val page = Jsoup.parseBodyFragment(html, source.site)
        page.select("img").take(MOST_PICTURES).forEachIndexed { i, img ->
            val from = pictureAddress(img) ?: return@forEachIndexed
            val file = File(folder, "%04d".format(i))
            try {
                turns.later(source.id) { withContext(Dispatchers.IO) { picture(source.id, from).use { r -> file.outputStream().use { r.body.byteStream().copyTo(it) } } } }
                if (!isImage(file)) throw IOException("Not a picture")
                img.clearAttributes().attr("src", SAVED + file.name)
            } catch (e: IOException) {
                file.delete()
                img.clearAttributes().attr("src", from)
            }
        }
        page.outputSettings().prettyPrint(false)
        save(page.body().html(), File(folder, TEXT))
        return folder.listFiles().orEmpty().sumOf { it.length() }
    }

    /** The pages of a chapter as they come from the source, saved into [folder]. */
    suspend fun fetchable(chapter: Chapter, folder: File, loaded: suspend (count: Int) -> Unit = {}): List<ChapterPage> {
        val series = db.series().get(chapter.seriesId) ?: throw IOException("This series is gone.")
        val source = sourceOf(series.sourceId) ?: throw SourceMissing()
        val list = turns.now(source.id) { source.getPageList(chapter.toSource()) }
        if (list.isEmpty()) throw IOException("The source has no pages for this chapter.")
        return list.mapIndexed { i, page ->
            val file = File(folder, name(i))
            ChapterPage(i, if (file.length() > 0) PageState.Ready(file) else PageState.Waiting) { report ->
                turns.now(source.id) { fetch(source as? HttpSource, page, file, report) }
                loaded(list.size)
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
        // Kept, it would be taken for the page from now on.
        if (!isImage(part)) {
            part.delete()
            throw NotAnImage()
        }
        if (!part.renameTo(file)) throw IOException("There's no room to save the page.")
    }

    /**
     * Saves a whole chapter on the phone. Pages that are there already, from an earlier try or from
     * reading, aren't loaded again. Throws what went wrong. Returns the size in bytes.
     */
    suspend fun download(chapter: Chapter, onProgress: (Float) -> Unit): Long = withContext(Dispatchers.IO) {
        val folder = downloadFolder(chapter)
        val seen = File(cache, "${chapter.id}")
        val series = db.series().get(chapter.seriesId) ?: throw IOException("This series is gone.")
        if (series.novel) return@withContext downloadText(chapter)
        val source = sourceOf(series.sourceId) ?: throw SourceMissing()
        val pages = turns.later(source.id) { source.getPageList(chapter.toSource()) }
        if (pages.isEmpty()) throw IOException("The source has no pages for this chapter.")
        // Pages of an older version of this chapter would end up behind the new ones.
        folder.listFiles().orEmpty().filter { (it.name.toIntOrNull() ?: Int.MAX_VALUE) >= pages.size }.forEach { it.delete() }
        val done = AtomicInteger()
        val turns = Semaphore(3)
        coroutineScope {
            pages.forEachIndexed { i, page ->
                launch {
                    turns.withPermit {
                        val file = File(folder, "%04d".format(i))
                        val had = File(seen, file.name)
                        if (file.length() == 0L && had.length() > 0) {
                            folder.mkdirs()
                            val part = File(file.path + PART)
                            had.copyTo(part, overwrite = true)
                            part.renameTo(file)
                        }
                        // A damaged one, from an earlier try or from reading.
                        if (file.length() > 0 && !isImage(file)) { file.delete(); had.delete() }
                        if (file.length() == 0L) fetchPatiently(source, page, file)
                        if (!isImage(file)) {
                            file.delete()
                            throw NotAnImage()
                        }
                        onProgress(done.incrementAndGet().toFloat() / pages.size)
                    }
                }
            }
        }
        folder.listFiles().orEmpty().sumOf { it.length() }
    }

    /** One dropped connection in a chapter of fifty pages is normal. */
    private suspend fun fetchPatiently(source: Source, page: Page, file: File) {
        suspend fun once() = turns.later(source.id) { fetch(source as? HttpSource, page, file) {} }
        for (wait in listOf(1_000L, 3_000L)) {
            try {
                return once()
            } catch (e: NotAnImage) {
                throw e
            } catch (e: IOException) {
                delay(wait)
            }
        }
        once()
    }

    /** Some sites answer with a web page that says no, as if it were the image. */
    private fun isImage(file: File): Boolean {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        file.inputStream().use { BitmapFactory.decodeStream(it, null, size) }
        return size.outWidth > 0
    }

    /** Hands the pages of a downloaded chapter to another one that takes its place. */
    fun moveDownload(from: Chapter, to: Chapter, inUse: Boolean = false): Boolean {
        val target = downloadFolder(to)
        target.deleteRecursively()
        target.parentFile?.mkdirs()
        // Someone is reading it, and the reader has its files. They stay until the next [sweep].
        if (inUse && downloadFolder(from).copyRecursively(target, onError = { _, _ -> OnErrorAction.TERMINATE })) return true
        target.deleteRecursively()
        return downloadFolder(from).renameTo(target)
    }

    /** Deletes folders that no chapter in the database knows about, such as after a crash. */
    suspend fun sweep() = withContext(Dispatchers.IO) {
        aside.deleteRecursively()
        val there = downloads.listFiles().orEmpty().associateWith { it.listFiles().orEmpty() }
        // Asked after looking, so that a chapter that starts loading in between is on the list.
        val known = db.chapters().kept().toHashSet()
        for ((series, folders) in there) {
            folders.filter { it.name.toLongOrNull() !in known }.forEach { it.deleteRecursively() }
            if (series.list().isNullOrEmpty()) series.delete()
        }
    }

    /** Everything on the phone goes out of the way, because the chapters it belongs to are being replaced. [putBack] or [dropAside] is next. */
    suspend fun setAside() = withContext(Dispatchers.IO) {
        aside.deleteRecursively()
        // At once, because new chapters may never find pages of the old ones.
        if (!downloads.renameTo(aside)) downloads.deleteRecursively()
        cache.deleteRecursively()
    }

    /** What was set aside takes its place again. False if it isn't there any more. */
    suspend fun putBack(): Boolean = withContext(Dispatchers.IO) {
        downloads.deleteRecursively()
        cache.deleteRecursively()
        aside.renameTo(downloads)
    }

    suspend fun dropAside() = withContext(Dispatchers.IO) { aside.deleteRecursively() }

    fun roomLeft(): Long = context.filesDir.usableSpace

    suspend fun deleteDownload(chapter: Chapter, state: DownloadState = DownloadState.None) = withContext(Dispatchers.IO) {
        downloadFolder(chapter).deleteRecursively()
        db.chapters().setDownload(chapter.id, state)
    }

    /** Deletes what was loaded of a chapter that nobody wants any more. */
    suspend fun forget(chapter: Chapter) = withContext(Dispatchers.IO) { downloadFolder(chapter).deleteRecursively() }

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
        private const val TEXT = "text.html"
        /** What the address of a picture starts with that was saved with its chapter. */
        const val SAVED = "lumi:"
        private const val MOST_PICTURES = 60
    }
}

/** The site sent something else in place of a page. */
class NotAnImage : IOException("The site sent something that isn't a page.")

/** The site refuses apps until a person has opened it and passed its check. */
val Throwable.wantsPerson: Boolean get() = (real as? eu.kanade.tachiyomi.network.HttpException)?.code.let { it == 401 || it == 403 || it == 503 }

/** Nothing is wrong with the chapter itself: the internet or the site is down, so it's worth trying again later. */
val Throwable.passes: Boolean get() = real.let { it is IOException && it !is NotAnImage }

/** Mihon's own code puts connection errors inside a plain IOException, and RxJava inside a RuntimeException. This is the one inside. */
val Throwable.real: Throwable
    get() {
        val inner = cause
        return if ((inner is IOException || inner is eu.kanade.tachiyomi.network.HttpException) && (this::class == IOException::class || this::class == RuntimeException::class)) inner.real else this
    }

/** Turns an error into words that say what happened. */
fun friendlyMessage(problem: Throwable): String = when (val e = problem.real) {
    is SourceMissing -> e.message!!
    is java.net.UnknownHostException, is java.net.ConnectException -> "Couldn't connect. Check your internet."
    is java.net.SocketTimeoutException, is java.io.InterruptedIOException -> "The source took too long to answer."
    is eu.kanade.tachiyomi.network.HttpException -> when (e.code) {
        401 -> "The site wants you to sign in."
        403, 503 -> "The site wants to check that you're a person."
        404 -> "It isn't there any more."
        429 -> "The site says you're going too fast. Wait a minute."
        else -> "The site answered with an error (${e.code})."
    }
    is IOException -> e.message ?: "Something went wrong with the connection."
    is LinkageError, is UnsupportedOperationException -> "This source doesn't work with this version of Lumi."
    else -> e.message ?: "Something went wrong (${e::class.simpleName})."
}
