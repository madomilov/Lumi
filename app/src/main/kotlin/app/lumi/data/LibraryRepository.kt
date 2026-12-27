package app.lumi.data

import kotlinx.coroutines.flow.map
import androidx.room.withTransaction
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import app.lumi.engine.Turns
import kotlin.math.abs
import app.lumi.novels.isNovels
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap

/** The source of a series was removed or switched off. */
class SourceMissing : Exception("Its source isn't on this phone, or it's switched off.")

/** Series and chapters: what's saved, and bringing in changes from sources. */
class LibraryRepository(
    private val db: LumiDatabase,
    private val sourceOf: suspend (Long) -> Source?,
    /** Gives the downloaded pages of one chapter to another. False if that didn't work. */
    private val moveDownload: (from: Chapter, to: Chapter) -> Boolean,
    private val turns: Turns,
) {
    private val seriesDao = db.series()
    private val chapterDao = db.chapters()

    /** Series that are loading from their source right now. */
    private val loading = ConcurrentHashMap<Long, Deferred<List<Chapter>>>()
    private val movedTo = ConcurrentHashMap<Long, Long>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun library(): Flow<List<SeriesCard>> = seriesDao.library()
    /** How many library series load from each source. */
    fun countBySource(): Flow<Map<Long, Int>> = seriesDao.countBySource().map { all -> all.associate { it.sourceId to it.count } }
    fun series(id: Long): Flow<Series?> = seriesDao.watch(id)
    fun chapters(seriesId: Long): Flow<List<Chapter>> = chapterDao.watch(seriesId)
    suspend fun chaptersOnce(seriesId: Long): List<Chapter> = chapterDao.of(seriesId)

    /** Saves a search result so its page can open. Returns its id. Keeps what's already known about it. */
    suspend fun open(source: Source, found: SManga): Long = open(source.toSeries(found))

    /** The same for a series that isn't saved yet, such as a suggestion. */
    suspend fun open(found: Series): Long = db.withTransaction {
        val known = seriesDao.get(found.sourceId, found.url)
        if (known != null) return@withTransaction known.id
        val id = seriesDao.insert(found.copy(id = 0))
        // The ones from today stay, so going back to one shows its chapters at once.
        seriesDao.deleteLeftovers(loading.keys.toList() + id, before = System.currentTimeMillis() - 24 * 3_600_000L)
        id
    }

    /**
     * Asks the source for the latest details and chapters. When it's already loading, this waits for the
     * same answer: many sources refuse to load a series twice at the same time.
     *
     * @param quiet nobody is waiting for it, so it lets everything else go first
     * @return the chapters that weren't known before. Empty the first time a series is loaded.
     */
    suspend fun refresh(seriesId: Long, quiet: Boolean = false): List<Chapter> {
        val source = seriesDao.get(seriesId)?.sourceId ?: return emptyList()
        // It goes on when the user leaves, so the chapters are there when they come back.
        val answer = suspend { loading.computeIfAbsent(seriesId, ::startLoading).await() }
        return if (quiet) turns.later(source, answer) else turns.now(source, answer)
    }

    /** Like [refresh], but does nothing when that was just done. For one that was put away since, it's done again, so that [checkedBefore] can tell what's new. */
    suspend fun refreshIfOld(seriesId: Long) {
        val series = seriesDao.get(seriesId) ?: return
        if (series.later && series.checkedAt <= series.addedAt || System.currentTimeMillis() - series.checkedAt !in 0..JUST_NOW) refresh(seriesId)
    }

    /** The number an entry has since its source gave it another address. An open chapter still has the old one. */
    fun idNow(id: Long): Long = generateSequence(id) { movedTo[it] }.last()

    /** After a restore, the numbers belong to other entries. */
    fun replaced() = movedTo.clear()

    /** The entry of a chapter that was open while its source gave it another address, or any other that may stand in for it. */
    private fun List<Chapter>.nowOf(chapter: Chapter): Chapter? = idNow(chapter.id).let { id -> find { it.id == id && it.number == chapter.number } } ?: standIn(chapter)

    private fun startLoading(seriesId: Long): Deferred<List<Chapter>> {
        val job = scope.async(start = CoroutineStart.LAZY) {
            try {
                // The chapters of a long novel are on many pages, and a site only answers a few requests a second.
                withTimeout(if (seriesDao.get(seriesId)?.novel == true) 15 * 60_000L else 60_000L) { load(seriesId) }
            } catch (e: TimeoutCancellationException) {
                throw SocketTimeoutException()
            }
        }
        job.invokeOnCompletion { loading.remove(seriesId, job) }
        return job
    }

    private suspend fun load(seriesId: Long): List<Chapter> {
        val series = seriesDao.get(seriesId) ?: return emptyList()
        val source = sourceOf(series.sourceId) ?: throw SourceMissing()
        val known = chapterDao.of(seriesId)
        if (known.isNotEmpty()) {
            val update = source.getMangaUpdate(series.toSource(), known.map { it.toSource() }, fetchDetails = true, fetchChapters = true)
            return merge(series, update.manga, update.chapters)
        }
        // The first time, the user waits for the chapters. On many sites the rest is another request, so it comes after them.
        val first = source.getMangaUpdate(series.toSource(), emptyList(), fetchDetails = false, fetchChapters = true)
        val complete = first.manga.saysMoreThan(series)
        merge(series, first.manga, first.chapters, complete)
        if (complete) return emptyList()
        try {
            val now = stillThere(series) ?: return emptyList()
            val details = source.getMangaUpdate(now.toSource(), first.chapters, fetchDetails = true, fetchChapters = false).manga
            db.withTransaction {
                stillThere(series)?.let { seriesDao.update(it.withDetails(details, first = false).copy(checkedAt = System.currentTimeMillis())) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // The chapters are what matters. The details come with the next refresh.
            if (first.chapters.isEmpty()) throw e
        }
        return emptyList()
    }

    /**
     * The series that was [asked] about as it is now, or null when its number belongs to another one by now. That happens
     * when a backup is restored, or another source chosen, while the source is still answering.
     */
    private suspend fun stillThere(asked: Series): Series? = seriesDao.get(asked.id)?.takeIf { it.sourceId == asked.sourceId && it.url == asked.url }

    /** [complete] is false when the details of the series are still to come. */
    private suspend fun merge(asked: Series, details: SManga, found: List<SChapter>, complete: Boolean = true, sameSource: Boolean = true): List<Chapter> =
        db.withTransaction { join(asked, details, found, complete, sameSource).also { if (stillThere(asked) != null) settle(asked.id) } }

    private suspend fun join(asked: Series, details: SManga, found: List<SChapter>, complete: Boolean, sameSource: Boolean): List<Chapter> = db.withTransaction {
        // Read again inside the transaction: the user may have read something while the source was answering.
        val series = stillThere(asked) ?: return@withTransaction emptyList()
        val seriesId = series.id
        val now = System.currentTimeMillis()
        val old = chapterDao.of(seriesId)
        seriesDao.update(series.withDetails(details, first = false).copy(checkedAt = if (complete) now else series.checkedAt))
        // A source that answers with nothing is far more often broken than empty, so nothing gets deleted.
        if (found.isEmpty()) return@withTransaction emptyList()

        // Another source can use the same address for another chapter.
        val same = if (sameSource) null else found.associateBy { it.url }
        val byUrl = old.filter { o -> same == null || same[o.url]?.let { it.chapter_number == o.number && it.name.trim() == o.name } == true }.associateBy { it.url }
        val firstTime = old.isEmpty()
        var latest = found.distinctBy { it.url }.asReversed().mapIndexed { i, c ->
            val before = byUrl[c.url]
            (before ?: Chapter(seriesId = seriesId, url = c.url, name = "", foundAt = now, fresh = !firstTime && series.inLibrary && !series.later && series.checkedAt > 0)).copy(
                name = c.name.trim().ifEmpty { before?.name.orEmpty() },
                number = c.chapter_number,
                scanlator = c.scanlator,
                uploadedAt = c.date_upload.takeIf { it > 0 } ?: before?.uploadedAt ?: 0,
                position = i,
                memo = c.memo.toString(),
            )
        }
        val urls = latest.mapTo(HashSet()) { it.url }
        // Some sites change a chapter's address. The new one takes over what was read and where. Seasons that count from 1 again keep their order.
        val gone = old.filter { it.url !in urls || it.url !in byUrl }
        val goneByNumber = gone.filter { it.number >= 0 }.groupBy { it.number }
        val was = old.nth()
        val place = latest.nth()
        val origins = latest.filter { it.id == 0L }.let { new ->
            val nth = new.nth()
            // Its own translator's, one after the other.
            val own = new.associate { c -> c.url to goneByNumber[c.number].orEmpty().filter { it.scanlator == c.scanlator }.let { same -> same.at(c) { same.getOrNull(nth.getValue(c.url)) } } }
            val claimed = own.values.flatMapTo(HashSet()) { all -> all.map { it.id } }
            // Or what's left of the others, the same one of all with its number.
            new.associate { c ->
                c.url to own.getValue(c.url).ifEmpty { goneByNumber[c.number].orEmpty().filter { it.scanlator != c.scanlator && it.id !in claimed }.groupBy { it.scanlator }.values.flatMap { by -> by.at(c) { by.find { was[it.url] == place[c.url] } } } }
            }
        }
        // Downloaded chapters stay when the source drops them. Reading them still works. They keep their place in the list.
        val takenOver = origins.values.flatMapTo(HashSet()) { all -> all.map { it.id } }
        val orphans = gone.filter { it.download == DownloadState.Done && it.id !in takenOver }.map { if (sameSource) it else it.copy(url = "old:${it.id}") }
        if (orphans.isNotEmpty()) {
            val all = latest.toMutableList()
            orphans.sortedBy { it.position }.forEach { o ->
                val at = if (o.number >= 0) all.indexOfFirst { it.number > o.number } else o.position.coerceAtMost(all.size)
                all.add(if (at < 0) all.size else at, o)
            }
            latest = all.mapIndexed { i, c -> c.copy(position = i) }
        }
        val (known, new) = latest.partition { it.id != 0L }
        val nth = latest.nth()
        val here = latest.mapNotNull { c -> if (c.id != 0L) c else origins.getValue(c.url).takeIf { it.isNotEmpty() }?.let { c.takeOver(it) } }.groupBy { it.number }
        val moved = new.map { c -> here[c.number]?.find { it.url == c.url } ?: c.asCopyOf(here[c.number].orEmpty(), nth) }
            // Translations of one chapter that came together are told once.
            .let { all -> all.mapIndexed { i, c -> if (c.fresh && all.take(i).any { it.fresh && it.number >= 0 && it.number == c.number && it.scanlator != c.scanlator && nth[it.url] == nth[c.url] }) c.copy(fresh = false) else c } }
        chapterDao.update(known.filter { it != byUrl[it.url] })
        val kept = orphans.mapTo(HashSet()) { it.id }
        chapterDao.delete(gone.filter { it.id !in kept }.map { it.id })
        val ids = chapterDao.insert(moved)
        val added = moved.zip(ids) { c, id -> c.copy(id = id) }
        for (c in added.asReversed().filter { it.id > 0 }) for (o in origins.getValue(c.url)) movedTo[o.id] = c.id
        val away = HashSet<Long>()
        for (c in added.filter { it.id > 0 }) {
            val old = origins.getValue(c.url).find { it.download == DownloadState.Done && it.id !in away } ?: continue
            if (!moveDownload(old, c)) continue
            away += old.id
            chapterDao.setDownloads(listOf(c.id), DownloadState.Done, asked = old.asked)
            chapterDao.setDownload(c.id, DownloadState.Done, old.bytes)
        }
        if (firstTime) return@withTransaction emptyList()
        // One that only got another address was told about before, or will be.
        added.filter { it.id > 0 && it.fresh && origins.getValue(it.url).isEmpty() }
    }

    /** Without a translator, the same number twice is the same chapter twice, so then any will do. */
    private fun List<Chapter>.at(new: Chapter, find: () -> Chapter?): List<Chapter> =
        listOfNotNull(find() ?: lastOrNull()?.takeIf { new.scanlator == null || it.scanlator == null })

    /** Moves a marinating series to where it belongs, after its chapters changed. */
    private suspend fun settle(seriesId: Long) {
        val series = seriesDao.get(seriesId)?.takeIf { it.pace == Pace.Marinating } ?: return
        val now = series.settled(chapterDao.unread(seriesId))
        if (now != series) seriesDao.update(now)
    }

    /**
     * A chapter that's [here] already from another translator isn't new, and it's read if that one is. Some sites count from 1
     * again in every season, so it has to be the same one of those with its number, by [nth]. One that its own translator put
     * before the others isn't compared, because then the order says nothing.
     */
    private fun Chapter.asCopyOf(here: List<Chapter>, nth: Map<String, Int>): Chapter {
        if (number < 0 || here.any { it.scanlator == scanlator && it.position > position }) return this
        val others = here.filter { it.scanlator != scanlator && nth[it.url] == nth[url] }
        return if (others.isEmpty()) this else copy(read = others.any { it.read }, fresh = false)
    }

    /** Reading one translation counts for the others, and the place is the one where someone was last. */
    private fun Chapter.takeOver(old: List<Chapter>): Chapter {
        val at = old.maxWith(compareBy({ it.started }, { it.readAt }))
        return copy(
            read = old.any { it.read }, fresh = old.all { it.fresh }, page = at.page, pageOffset = at.pageOffset,
            progress = at.progress, readAt = at.readAt, foundAt = old.minOf { it.foundAt },
        )
    }

    /**
     * Adds a series to the library. [startAt] is the chapter the user is on: everything before it
     * counts as read, and downloads start from there. Null means from the beginning. With [caughtUp],
     * every chapter counts as read.
     */
    suspend fun add(seriesId: Long, startAt: Chapter? = null, caughtUp: Boolean = false) = db.withTransaction {
        val series = seriesDao.get(seriesId) ?: return@withTransaction
        val now = System.currentTimeMillis()
        seriesDao.update(
            series.copy(
                inLibrary = true, addedAt = now, lastReadAt = maxOf(series.lastReadAt, now), pace = Pace.Following, goal = 0, ready = false, droppedAt = 0,
                // As in [begin].
                checkedAt = series.checkedBefore(now),
            ),
        )
        if (startAt != null || caughtUp) {
            markRead(chapterDao.of(seriesId).filter { !it.read && (caughtUp || it.position < startAt!!.position) })
        }
    }

    /** Remembers a series and its chapters as they are now. Call the result to put them back. */
    suspend fun remember(seriesId: Long): suspend () -> Unit {
        val series = seriesDao.get(seriesId)
        val chapters = chapterDao.of(seriesId)
        return {
            db.withTransaction {
                if (series != null) seriesDao.update(series)
                // Only what the user did. Downloads may have moved on since.
                chapters.forEach { chapterDao.setReading(it.id, it.read, it.fresh, it.page, it.pageOffset, it.progress, it.readAt) }
            }
        }
    }

    /**
     * Loads a library series from another source from now on. Chapters are matched by their number, so
     * what was read stays read.
     *
     * @throws IllegalStateException if that source's copy is already in the library
     */
    suspend fun move(seriesId: Long, source: Source, found: SManga) = withContext(Dispatchers.IO) {
        val before = seriesDao.get(seriesId) ?: return@withContext
        // Everything that can fail comes first, so nothing changes when it does.
        val update = source.getMangaUpdate(found, emptyList(), fetchDetails = true, fetchChapters = true)
        if (update.chapters.isEmpty()) throw java.io.IOException("It has no chapters there.")
        db.withTransaction {
            val series = stillThere(before) ?: return@withTransaction
            val copy = seriesDao.get(source.id, found.url)?.takeIf { it.id != seriesId }
            val tried = copy?.let { chapterDao.of(it.id) }.orEmpty().filter { it.read || it.started }
            if (copy != null) {
                check(!copy.inLibrary) { "The copy from ${source.name} is already in your library." }
                seriesDao.delete(copy.id)
            }
            val moved = series.copy(sourceId = source.id, url = found.url)
            seriesDao.update(moved)
            merge(moved, update.manga, update.chapters, sameSource = false)
            // Someone may have read on there before, without adding it.
            val now = chapterDao.of(seriesId)
            for (t in tried) {
                val c = now.find { it.url == t.url } ?: now.standIn(t) ?: continue
                if (c.read) continue
                if (t.read) chapterDao.markRead(listOf(c.id))
                else if (!c.started || t.readAt > c.readAt) chapterDao.setPlace(c.id, t.page, t.pageOffset, t.progress, t.readAt)
            }
            settle(seriesId)
        }
    }

    /** Takes it out of the library. What was read stays saved, so adding it again picks up where it was. */
    suspend fun remove(seriesId: Long) = db.withTransaction {
        val series = seriesDao.get(seriesId) ?: return@withTransaction
        seriesDao.update(series.copy(inLibrary = false, pinned = false, addedAt = 0, pace = Pace.Following, goal = 0, ready = false))
    }

    /** Keeps it in the library for one day, and off the page until then. */
    suspend fun saveForLater(seriesId: Long) = db.withTransaction {
        val series = seriesDao.get(seriesId) ?: return@withTransaction
        seriesDao.update(series.copy(inLibrary = true, pinned = false, addedAt = System.currentTimeMillis(), pace = Pace.Later, goal = 0, ready = false, droppedAt = 0))
    }

    /** The day has come: something of it was read. What came out while it waited isn't news, so that isn't told as such. */
    private suspend fun begin(seriesId: Long) {
        val series = seriesDao.get(seriesId)?.takeIf { it.later } ?: return
        val now = System.currentTimeMillis()
        seriesDao.update(series.copy(pace = Pace.Following, lastReadAt = now, checkedAt = series.checkedBefore(now)))
    }

    /** 0 for one that waited, so that nothing the next check finds is new. Unless someone just looked: after that there's nothing old left to find. */
    private fun Series.checkedBefore(now: Long) = if (later && (checkedAt <= addedAt || now - checkedAt !in 0..AN_HOUR)) 0 else checkedAt

    /** Lets its chapters pile up until [goal] of them aren't read. */
    suspend fun marinate(seriesId: Long, goal: Int) = db.withTransaction {
        val series = seriesDao.get(seriesId) ?: return@withTransaction
        seriesDao.update(series.copy(pace = Pace.Marinating, goal = goal, ready = false, droppedAt = 0))
        settle(seriesId)
    }

    /** The user stopped reading it. What was read stays, and where. */
    suspend fun drop(seriesId: Long) = db.withTransaction {
        val series = seriesDao.get(seriesId) ?: return@withTransaction
        seriesDao.update(series.copy(pace = Pace.Dropped, goal = 0, ready = false, droppedAt = System.currentTimeMillis()))
    }

    /** Puts a series from one of the places at the end of the library on the page. */
    suspend fun follow(seriesId: Long) = db.withTransaction {
        val series = seriesDao.get(seriesId) ?: return@withTransaction
        seriesDao.update(series.copy(pace = Pace.Following, goal = 0, ready = false, droppedAt = 0))
    }

    suspend fun setPinned(id: Long, on: Boolean) = seriesDao.setPinned(id, on)
    suspend fun setAlerts(id: Long, on: Boolean) = seriesDao.setAlerts(id, on)
    suspend fun setCrop(id: Long, x: Float?, y: Float?) = seriesDao.setCrop(id, x, y)
    suspend fun setBannerCrop(id: Long, x: Float?) = seriesDao.setBannerCrop(id, x)
    suspend fun setLook(id: Long, look: OwnLook?) = seriesDao.setLook(id, look?.takeUnless { it.untouched })

    /** The user's own pictures that are in use. */
    suspend fun ownPictures(): Set<String> = seriesDao.withLook().flatMapTo(HashSet()) { it.look?.pictures.orEmpty() }

    suspend fun savePlace(chapter: Chapter, page: Int, offset: Float, progress: Float) = db.withTransaction {
        val now = System.currentTimeMillis()
        // While it was open, its source may have given it another address. Then a new entry has taken over from this one.
        val id = if (chapterDao.get(chapter.id) != null) chapter.id
        else chapterDao.of(chapter.seriesId).nowOf(chapter)?.takeIf { !it.read }?.id ?: return@withTransaction
        chapterDao.setPlace(id, page, offset, progress, now)
        seriesDao.setLastRead(chapter.seriesId, now)
    }

    /** Also marks what other translators made of the same chapter, which some sources list one after the other. */
    suspend fun markRead(chapters: List<Chapter>) = chapters.groupBy { it.seriesId }.forEach { (series, some) ->
        val ids = some.mapTo(HashSet()) { it.id }
        val all = chapterDao.of(series)
        // As in [savePlace], one that was open can have another address by now.
        val there = all.mapTo(HashSet()) { it.id }
        some.filter { it.id !in there }.mapNotNullTo(ids) { all.nowOf(it)?.id }
        // Some sites count from 1 again in every season. Then the number alone says nothing, and only translators who have it as often go together.
        val same = all.filter { it.number >= 0 }.groupBy { it.number }.values.flatMap { by ->
            val each = by.groupBy { it.scanlator }
            if (each.none { (who, their) -> who != null && their.size > 1 }) listOf(by)
            else each.values.filter { it.size > 1 }.groupBy { it.size }.values.flatMap { alike -> alike.first().indices.map { i -> alike.map { it[i] } } }
        }
        same.filter { s -> s.any { it.id in ids } }.forEach { s -> s.mapTo(ids) { it.id } }
        all.map { it.id }.filter { it in ids }.chunked(SQL_LIMIT).forEach { chapterDao.markRead(it) }
        // One that isn't in the library is only kept, and only in backups, once something of it was read.
        if (seriesDao.get(series)?.let { !it.inLibrary && it.lastReadAt == 0L } == true) seriesDao.setLastRead(series, System.currentTimeMillis())
        begin(series)
        settle(series)
    }

    /** Moves a series to the front, because it was just opened. */
    suspend fun touch(seriesId: Long) = seriesDao.setLastRead(seriesId, System.currentTimeMillis())

    suspend fun markUnread(chapters: List<Chapter>) {
        chapters.chunked(SQL_LIMIT).forEach { part -> chapterDao.markUnread(part.map { it.id }) }
        chapters.map { it.seriesId }.distinct().forEach { settle(it) }
    }

    private companion object {
        /** SQLite on Android 10 takes at most 999 values in one statement. */
        const val SQL_LIMIT = 900
        const val JUST_NOW = 2 * 60_000L
        const val AN_HOUR = 60 * 60_000L
    }
}

/** The chapter that Continue opens: the first unread one. Null when caught up. */
fun List<Chapter>.nextUp(): Chapter? {
    // Someone who skipped ahead continues from there, not from the gap they left.
    val last = indexOfLast { it.read || it.started }
    val started = getOrNull(last)?.takeIf { it.started }
    return started ?: drop(last + 1).firstOrNull { !it.read } ?: firstOrNull { !it.read }
}

/** What's ready to read next in a series: the chapter that's halfway, if there is one, and the few after it. */
class Ahead(val current: Chapter?, val next: List<Chapter>) {
    val all: List<Chapter> get() = listOfNotNull(current) + next
}

/** How many chapters aren't read. Two translations of one count once, as everywhere. The same rule as in the database. */
fun List<Chapter>.unread(): Int = filter { !it.read }.groupBy { if (it.number >= 0) it.number else it.id }.values
    .sumOf { same -> same.groupingBy { it.scanlator }.eachCount().maxOf { (by, n) -> if (by == null) 1 else n } }

/** Without the copies that other translators made of a chapter that's in it already. */
fun List<Chapter>.once(): List<Chapter> {
    val nth = nth()
    val seen = HashSet<Pair<Float, Int>>()
    return filter { it.number < 0 || seen.add(it.number to if (it.scanlator == null) 0 else nth.getValue(it.url)) }
}

/** By address: how many with the same number and translator come before it. Seasons that count from 1 again have the same number twice. */
private fun List<Chapter>.nth(): Map<String, Int> {
    val count = HashMap<Pair<Float, String?>, Int>()
    return associate { c -> c.url to (count.merge(c.number to c.scanlator, 1, Int::plus)!! - 1) }
}

/** [unread] are the unread chapters of one series in reading order, and [place] is where the user is. The same rule as [nextUp]. */
fun ahead(unread: List<Chapter>, place: Int?, n: Int): Ahead {
    val from = if (place == null) 0 else unread.indexOfFirst { it.position >= place }.coerceAtLeast(0)
    val rest = unread.drop(from).once()
    val current = rest.firstOrNull()?.takeIf { it.started }
    return Ahead(current, (if (current != null) rest.drop(1) else rest).take(n))
}

/** The next chapter to read. Skips other versions of the same one. */
fun List<Chapter>.after(chapter: Chapter): Chapter? {
    val at = placeOf(chapter)
    return (if (at < 0) dropWhile { it.position < chapter.position } else drop(at + 1)).firstOrNull { !it.sameAs(chapter) }
}
fun List<Chapter>.before(chapter: Chapter): Chapter? {
    val at = placeOf(chapter)
    return (if (at < 0) takeWhile { it.position < chapter.position } else take(at)).lastOrNull { !it.sameAs(chapter) }
}

/** Where it is in the list. A chapter that's open in the reader can get another address meanwhile, and another id with it. -1 if it's gone. */
private fun List<Chapter>.placeOf(chapter: Chapter): Int {
    val at = indexOfFirst { it.id == chapter.id }
    return if (at >= 0) at else indexOf(standIn(chapter))
}

/** The same chapter as it is now, also when it got another address. Null if it's gone. */
fun List<Chapter>.now(chapter: Chapter): Chapter? = getOrNull(placeOf(chapter))

/** The chapter that took the place of one that's gone: from the same translator if there is one, and the nearest if a number is there twice. */
private fun List<Chapter>.standIn(gone: Chapter): Chapter? = filter { it.number >= 0 && it.number == gone.number }
    .minWithOrNull(compareBy({ it.scanlator != gone.scanlator }, { abs(it.position - gone.position) }))

/** The same chapter from another translator, or from who knows whom. */
private fun Chapter.sameAs(other: Chapter) = number >= 0 && number == other.number && (id == other.id || scanlator == null || scanlator != other.scanlator)

/** "Chapter 12" as a short number, or null when the source doesn't give one. */
val Chapter.numberText: String?
    get() = when {
        number < 0 -> null
        number % 1f == 0f -> number.toInt().toString()
        else -> number.toString()
    }

private fun parseMemo(text: String): JsonObject =
    runCatching { Json.parseToJsonElement(text) as JsonObject }.getOrElse { JsonObject(emptyMap()) }

fun Series.toSource(): SManga = SManga.create().also {
    it.url = url
    it.title = title
    it.author = author
    it.artist = artist
    it.description = description
    it.genre = genres
    it.status = status
    it.thumbnail_url = coverUrl
    it.memo = parseMemo(memo)
    it.initialized = checkedAt > 0
}

fun Chapter.toSource(): SChapter = SChapter.create().also {
    it.url = url
    it.name = name
    it.chapter_number = number
    it.scanlator = scanlator
    it.date_upload = uploadedAt
    it.memo = parseMemo(memo)
}

/** Some sources send the details along with the chapters, also when they're only asked for those. */
private fun SManga.saysMoreThan(known: Series) =
    listOf(author to known.author, artist to known.artist, description to known.description, genre to known.genres)
        .any { (new, old) -> !new.isNullOrBlank() && new.trim() != old } || status != 0 && status != known.status

/** Sources often leave fields out, and even crash on reading a title that was never set. Keep what we had. */
/** What a search found, as a series that isn't saved yet. */
fun Source.toSeries(found: SManga) = Series(sourceId = id, url = found.url, title = "", novel = isNovels).withDetails(found, first = true)

private fun Series.withDetails(m: SManga, first: Boolean): Series {
    val name = runCatching { m.title }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
    return copy(
        title = if (first) name ?: "Untitled" else name ?: title,
        author = m.author?.trim()?.ifEmpty { null } ?: author,
        artist = m.artist?.trim()?.ifEmpty { null } ?: artist,
        description = m.description?.trim()?.ifEmpty { null } ?: description,
        genres = m.genre?.trim()?.ifEmpty { null } ?: genres,
        status = if (m.status != 0) m.status else status,
        coverUrl = m.thumbnail_url?.trim()?.ifEmpty { null } ?: coverUrl,
        memo = m.memo.toString(),
    )
}
