package app.lumi.updates

import app.lumi.data.LumiSettings
import androidx.datastore.core.DataStore
import app.lumi.data.Chapter
import app.lumi.data.LibraryRepository
import app.lumi.data.LumiDatabase
import app.lumi.data.Pace
import app.lumi.data.Series
import app.lumi.data.count
import app.lumi.data.short
import app.lumi.novels.TextSource
import eu.kanade.tachiyomi.source.Source
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Asks every source for new chapters of the series in the library. */
class UpdateChecker(
    private val db: LumiDatabase,
    private val library: LibraryRepository,
    private val sourceOf: suspend (Long) -> Source?,
    private val settings: DataStore<LumiSettings>,
) {
    class Found(val series: Series, val chapters: List<Chapter>)

    /** A marinating series with enough chapters now, or whose story is over. */
    class Ready(val series: Series, val unread: Int)

    /** [library] is for [Alert]. [silent] are the names of sources that didn't answer. New chapters of marinating series aren't in [found]. */
    class Result(val found: List<Found>, val silent: Set<String>, val asked: Int, val ready: List<Ready> = emptyList(), val library: Int = Alerts.libraries)

    private val lock = Mutex()
    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    /**
     * Different sources are asked at the same time, and one source one series at a time. A broken source doesn't stop the others.
     * When Android stops it before [tell] is done, the next check that tells something says what this one found. A check
     * without [tell] is one the user is looking at, and leaves that to the others.
     */
    suspend fun check(tell: (suspend (Result) -> Unit)? = null): Result = lock.withLock {
        _running.value = true
        try {
            val library = db.series().libraryOnce()
            val series = library.filter { !it.ended && !it.resting }
            val stopped = settings.data.first().takeIf { tell != null && it.checkingSince > 0 }
            if (tell != null && stopped == null) settings.updateData { s -> s.copy(checkingSince = System.currentTimeMillis(), readyBefore = library.filter { it.ready }.mapTo(HashSet()) { it.id }) }
            coroutineScope {
                val answers = series.groupBy { it.sourceId }.map { (id, some) -> async { ask(id, some) } }.awaitAll()
                val found = answers.flatMap { it.found }.associateTo(LinkedHashMap()) { it.series to it.chapters }
                val ready = answers.flatMapTo(LinkedHashSet()) { a -> a.ready.map { it.series } }
                if (stopped != null) {
                    val late = db.chapters().foundSince(stopped.checkingSince).groupBy { it.seriesId }
                    for (s in library) {
                        val known = found.keys.find { it.id == s.id }
                        late[s.id]?.let { found[known ?: s] = (known?.let(found::getValue).orEmpty() + it).distinctBy { c -> c.id } }
                        if (s.id !in stopped.readyBefore && ready.none { it.id == s.id }) ready += s
                    }
                }
                // Before looking once more, so that a backup that's restored from here on can't get alerts of the old library.
                val asOf = Alerts.libraries
                val result = Result(
                    // A slow source can take minutes. Meanwhile the user may have read it, dropped it or wanted no more alerts.
                    found.mapNotNull { (s, some) ->
                        val now = s.now()?.takeIf { !it.resting && it.pace != Pace.Marinating } ?: return@mapNotNull null
                        some.mapNotNull { c -> db.chapters().get(c.id)?.takeIf { it.url == c.url && !it.read } }.takeIf { it.isNotEmpty() }?.let { Found(now, it) }
                    },
                    answers.flatMapTo(sortedSetOf()) { it.silent }, answers.sumOf { it.asked },
                    ready.mapNotNull { s -> s.now()?.takeIf { it.pace == Pace.Marinating && it.ready }?.let { Ready(it, db.chapters().unread(it.id)) } }, asOf,
                )
                if (tell != null) tell(result) else result.found.flatMap { it.chapters }.map { it.id }.chunked(900).forEach { db.chapters().told(it) }
                settings.updateData { it.copy(lastCheckAt = System.currentTimeMillis()).let { s -> if (tell != null) s.copy(checkingSince = 0, readyBefore = emptySet()) else s } }
                result
            }
        } finally {
            _running.value = false
        }
    }

    /** As it is now. Null when it left the library, or when a restored backup gave its number to another one. */
    private suspend fun Series.now(): Series? = db.series().get(id)?.takeIf { it.inLibrary && it.sourceId == sourceId && it.url == url }

    private suspend fun ask(sourceId: Long, series: List<Series>): Result {
        val source = sourceOf(sourceId)?.takeIf { (it as? TextSource)?.onPhone != true } ?: return Result(emptyList(), emptySet(), 0)
        val found = mutableListOf<Found>()
        val ready = mutableListOf<Ready>()
        var failures = 0
        for (s in series) {
            try {
                val new = library.refresh(s.id, quiet = true)
                // Read again, because the user may have moved it while the source was answering.
                val now = db.series().get(s.id)
                if (now?.pace == Pace.Marinating) {
                    if (now.ready && !s.ready) ready += Ready(now, db.chapters().unread(s.id))
                } else if (new.isNotEmpty() && now?.resting == false) found += Found(now, new)
                failures = 0
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                failures++
            }
            // The site is down or blocks us. Asking for the rest would only make it worse.
            if (failures >= 3 || failures > 0 && series.size == failures) return Result(found, setOf(source.name), series.size, ready)
        }
        return Result(found, emptySet(), series.size, ready)
    }
}

/** What a check found, in one line. */
fun UpdateChecker.Result.words(): String {
    val missing = if (silent.isEmpty()) "" else " ${silent.joinToString(" and ")} didn't answer."
    val one = found.singleOrNull()
    val done = when (ready.size) {
        0 -> ""
        1 -> "${ready.first().series.title} is ready, with ${count(ready.first().unread, "chapter")}."
        else -> "${ready.size} series are done marinating."
    }
    return when {
        asked == 0 -> "Nothing to check. Series that are finished, dropped or saved for later are left out, and sources that are off."
        one != null && one.chapters.size == 1 -> "${one.series.title}: ${one.chapters.first().short} is out."
        one != null -> "${one.series.title}: ${one.chapters.size} new chapters."
        found.isNotEmpty() -> "${count(found.sumOf { it.chapters.size }, "new chapter")} in ${found.size} series."
        silent.isNotEmpty() || ready.isNotEmpty() -> ""
        else -> "No new chapters."
    }.let { listOf(done, it, missing) }.map(String::trim).filter { it.isNotEmpty() }.joinToString(" ")
}
