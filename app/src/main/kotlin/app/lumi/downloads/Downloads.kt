package app.lumi.downloads

import kotlinx.coroutines.Dispatchers
import androidx.work.WorkInfo
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.room.withTransaction
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.lumi.data.Chapter
import app.lumi.data.DownloadState
import app.lumi.data.LumiDatabase
import app.lumi.data.LumiSettings
import app.lumi.data.PageStore
import app.lumi.data.ahead
import app.lumi.data.friendlyMessage
import app.lumi.data.passes
import app.lumi.data.real
import app.lumi.engine.SourceManager
import app.lumi.lumi
import app.lumi.novels.TextSource
import eu.kanade.tachiyomi.network.HttpException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * Keeps the next few chapters of every library series on the phone, and deletes them once they're
 * read. What to load is written down in the database, so it goes on after the app or the phone restarts.
 */
class Downloads(
    private val context: Context,
    private val db: LumiDatabase,
    private val pages: PageStore,
    private val sources: SourceManager,
    private val settings: DataStore<LumiSettings>,
    private val scope: CoroutineScope,
) {
    private val chapters = db.chapters()
    private val planning = Mutex()
    /** Held while the queue loads. */
    private val loading = Mutex()
    /** Deletes what [setAside] put away. */
    private var leaving: Job? = null

    private val _progress = MutableStateFlow<Map<Long, Float>>(emptyMap())
    /** How far the chapters are that load right now, by id. */
    val progress: StateFlow<Map<Long, Float>> = _progress.asStateFlow()

    private val _problems = MutableStateFlow<Map<Long, String>>(emptyMap())
    /** What went wrong last, by series. */
    val problems: StateFlow<Map<Long, String>> = _problems.asStateFlow()

    /** Chapters that are open in the reader. They're deleted once the reader lets go of them. */
    private val open = MutableStateFlow<Set<Long>>(emptySet())

    fun opened(chapterId: Long) = open.update { it + chapterId }
    fun closed(chapterId: Long) = open.update { it - chapterId }
    fun isOpen(chapterId: Long) = chapterId in open.value

    @OptIn(FlowPreview::class)
    fun start() {
        val changes: Flow<Unit> = merge(
            db.invalidationTracker.createFlow("series", "chapters").map { },
            sources.entries.map { },
            open.map { },
        )
        // Before anything loads, so that no chapter finds pages in its folder that another one left there.
        val swept = scope.launch { pages.sweep() }
        scope.launch { swept.join(); changes.debounce(1_500).collect { plan() } }
        scope.launch {
            swept.join()
            // Longer than the "Undo" message stays, so an undo always finds its chapters.
            changes.debounce(7_000).collect { clean() }
        }
        scope.launch {
            settings.data.map { it.downloadsPaused to it.wifiOnly }.distinctUntilChanged().drop(1).collect { (paused, _) ->
                if (paused) WorkManager.getInstance(context).cancelUniqueWork(WORK) else go(ExistingWorkPolicy.REPLACE)
            }
        }
    }

    /** Queues what should be on the phone and isn't, and starts loading. */
    suspend fun plan() = planning.withLock {
        val now = settings.data.first()
        // Marinating ones load once they're ready, the ones for later once they're started, and dropped ones never.
        val (following, others) = db.series().libraryOnce().partition { it.onPage }
        val library = following.associateBy { it.id }
        val resting = others.filter { it.resting }.mapTo(HashSet()) { it.id }
        val usable = library.values.map { it.sourceId }.distinct().filter { id -> sources.get(id).let { it != null && (it as? TextSource)?.onPhone != true } }.toSet()
        val places = chapters.watchPlaces().first().associate { it.seriesId to it.position }
        val wanted = chapters.watchUnread().first().groupBy { it.seriesId }
            .filterKeys { library[it]?.sourceId in usable }
            .flatMap { (series, unread) -> ahead(unread, places[series], now.aheadOf(library.getValue(series))).all }
        val ids = wanted.mapTo(HashSet()) { it.id }
        val whole = library.values.filter { it.novel && it.pinned && it.sourceId in usable }.mapTo(HashSet()) { it.id }

        val waiting = chapters.withDownload(DownloadState.Queued) + chapters.withDownload(DownloadState.Failed)
        chapters.setDownloads(waiting.filter { (!it.asked || it.seriesId in resting) && it.id !in ids && it.seriesId !in whole }.map { it.id }, DownloadState.None)
        chapters.setDownloads(wanted.filter { it.download == DownloadState.None }.map { it.id }, DownloadState.Queued)
        whole.forEach { chapters.queueWhole(it) }
        if (!now.downloadsPaused && chapters.queue().any { c -> (library[c.seriesId] ?: db.series().get(c.seriesId))?.sourceId?.let { sources.get(it) } != null }) {
            go(ExistingWorkPolicy.KEEP)
        }
    }

    /** Deletes what was read, unless its series is pinned or a novel, and what was dropped, saved for later or left the library. */
    private suspend fun clean() {
        chapters.done().filter { it.id !in open.value }.forEach { pages.deleteDownload(it) }
    }

    /** The user wants this chapter, whatever else there is to load. */
    suspend fun ask(chapter: Chapter) {
        chapters.setDownloads(listOf(chapter.id), DownloadState.Queued, asked = true)
        go(if (holdingOff()) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP)
    }

    /** Deletes a chapter, and doesn't load it again by itself. */
    suspend fun delete(chapter: Chapter) = pages.deleteDownload(chapter, DownloadState.Skipped)

    /** Deletes everything of a series. The next few load again. Returns how many bytes that freed. */
    suspend fun deleteAll(seriesId: Long): Long {
        val all = chapters.of(seriesId).filter { it.download != DownloadState.None }
        all.filter { it.id !in open.value }.forEach { pages.deleteDownload(it) }
        return all.sumOf { it.bytes }
    }

    /** Gives chapters that failed another chance, of one series or of all. */
    suspend fun retry(seriesId: Long? = null) {
        val failed = chapters.withDownload(DownloadState.Failed).filter { seriesId == null || it.seriesId == seriesId }
        if (failed.isEmpty() && !holdingOff()) return
        failed.groupBy { it.asked }.forEach { (asked, some) -> chapters.setDownloads(some.map { it.id }, DownloadState.Queued, asked) }
        _problems.update { p -> if (seriesId == null) emptyMap() else p - seriesId }
        if (!settings.data.first().downloadsPaused) go(ExistingWorkPolicy.REPLACE)
    }

    /** After a failure Android waits longer and longer before it tries again. Someone who opens Lumi shouldn't have to. */
    suspend fun hurry() {
        if (!settings.data.first().downloadsPaused && holdingOff()) go(ExistingWorkPolicy.REPLACE)
    }

    private suspend fun holdingOff() = withContext(Dispatchers.IO) {
        WorkManager.getInstance(context).getWorkInfosForUniqueWork(WORK).get().any { it.state == WorkInfo.State.ENQUEUED && it.runAttemptCount > 0 }
    }

    private suspend fun go(policy: ExistingWorkPolicy) {
        val needs = Constraints(requiredNetworkType = if (settings.data.first().wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
        val work = OneTimeWorkRequestBuilder<DownloadWorker>().setConstraints(needs).setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, policy, work)
    }

    /**
     * Loads the queue, one chapter at a time. A source that fails twice is left alone, and the others go on.
     *
     * @param lastTry chapters that still don't load are marked as failed instead of waiting for another try
     * @return false if something is worth trying again soon
     */
    internal suspend fun run(lastTry: Boolean): Boolean = loading.withLock { loadQueue(lastTry) }

    private suspend fun loadQueue(lastTry: Boolean): Boolean {
        chapters.moveDownloads(DownloadState.Running, DownloadState.Queued)
        val strikes = mutableMapOf<Long, Int>()
        val tried = mutableSetOf<Long>()
        var later = false
        while (pages.roomLeft() > SPARE) {
            // During a pause, only what the user asks for one by one.
            val paused = settings.data.first().downloadsPaused
            val next = chapters.queue().firstOrNull { c ->
                if (c.id in tried || paused && !c.asked) return@firstOrNull false
                val source = db.series().get(c.seriesId)?.sourceId ?: return@firstOrNull false
                (strikes[source] ?: 0) < 2 && sources.get(source) != null
            } ?: break
            tried += next.id
            val source = db.series().get(next.seriesId)?.sourceId ?: continue
            try {
                if (!load(next)) {
                    // Deleted meanwhile. It can be wanted again already.
                    tried -= next.id
                    continue
                }
                strikes.remove(source)
                _problems.update { it - next.seriesId }
                // Text is small, so nothing else slows this down. Fifty chapters in a row would look like an attack.
                if (db.series().get(next.seriesId)?.novel == true) delay(NOVEL_PAUSE)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _problems.update { it + (next.seriesId to friendlyMessage(e)) }
                val again = e.passes && !lastTry
                chapters.setDownload(next.id, if (again) DownloadState.Queued else DownloadState.Failed)
                later = later || again
                // A site that wants to see a person, or asks to slow down, will say the same about every chapter.
                val refused = (e.real as? HttpException)?.code in setOf(403, 429, 503)
                strikes[source] = (strikes[source] ?: 0) + if (refused) 2 else 1
            }
        }
        // What's left belongs to sources that don't work now. The next check for new chapters tries them again.
        if (!later) {
            val down = strikes.filterValues { it >= 2 }.keys
            chapters.queue().filter { db.series().get(it.seriesId)?.sourceId in down }.groupBy { it.asked }
                .forEach { (asked, some) -> chapters.setDownloads(some.map { it.id }, DownloadState.Failed, asked) }
        }
        return !later
    }

    /** @return false if the chapter was deleted while it was loading */
    private suspend fun load(chapter: Chapter): Boolean {
        chapters.setDownload(chapter.id, DownloadState.Running)
        // Whoever deletes it changes that, and then what's left of it can't count as the whole chapter.
        suspend fun wanted() = chapters.get(chapter.id)?.download == DownloadState.Running
        _progress.update { it + (chapter.id to 0f) }
        try {
            val bytes = pages.download(chapter) { done -> _progress.update { it + (chapter.id to done) } }
            return db.withTransaction { wanted().also { if (it) chapters.setDownload(chapter.id, DownloadState.Done, bytes) } }.also { if (!it) pages.forget(chapter) }
        } catch (e: CancellationException) {
            withContext(NonCancellable) { db.withTransaction { if (wanted()) chapters.setDownload(chapter.id, DownloadState.Queued) } }
            throw e
        } catch (e: Throwable) {
            if (wanted()) throw e
            pages.forget(chapter)
            return false
        } finally {
            _progress.update { it - chapter.id }
        }
    }

    /** Stops what's loading, waits until it has really stopped, and keeps it that way during [block]. */
    suspend fun <T> whileStill(block: suspend () -> T): T {
        WorkManager.getInstance(context).cancelUniqueWork(WORK)
        // Nothing may be planned for the old chapters either. That would queue the new ones that have their numbers.
        return planning.withLock { loading.withLock { block() } }
    }

    /** Puts everything on the phone aside, once a restored library has taken its place. A minute later it's gone for good, unless [putBack] comes first. */
    suspend fun setAside() {
        leaving?.cancelAndJoin()
        pages.setAside()
        _problems.value = emptyMap()
        leaving = scope.launch { delay(ASIDE); pages.dropAside() }
    }

    /** Brings back what was set aside, now that its library is back. [had] is how its chapters were then. */
    suspend fun putBack(had: List<Chapter>) {
        leaving?.cancelAndJoin()
        val there = pages.putBack()
        _problems.value = emptyMap()
        // What was loading goes on where it stopped.
        val states = had.groupBy { c -> (if (c.download == DownloadState.Running || c.download == DownloadState.Done && !there) DownloadState.Queued else c.download) to c.asked }
        db.withTransaction {
            states.forEach { (to, some) -> chapters.setDownloads(some.map { it.id }, to.first, to.second) }
            if (there) had.filter { it.download == DownloadState.Done }.forEach { chapters.setDownload(it.id, DownloadState.Done, it.bytes) }
        }
    }

    val full: Boolean get() = pages.roomLeft() <= SPARE

    companion object {
        private const val WORK = "downloads"
        private const val NOVEL_PAUSE = 700L
        /** Longer than the "Undo" message stays. */
        private const val ASIDE = 60_000L
        /** Downloads stop before the phone is really full, so nothing else on it gets into trouble. */
        private const val SPARE = 500L * 1024 * 1024
    }
}

/** Android runs this when there's Wi-Fi, also while Lumi is closed. After ten minutes it stops, and carries on a bit later. */
class DownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result =
        if (applicationContext.lumi.downloads.run(lastTry = runAttemptCount >= 4)) Result.success() else Result.retry()
}
