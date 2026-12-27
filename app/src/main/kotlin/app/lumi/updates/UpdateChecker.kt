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

    /** [silent] are the names of sources that didn't answer. New chapters of marinating series aren't in [found]. */
    class Result(val found: List<Found>, val silent: Set<String>, val asked: Int, val ready: List<Ready> = emptyList())

    private val lock = Mutex()
    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    /** Different sources are asked at the same time, and one source one series at a time. A broken source doesn't stop the others. */
    suspend fun check(): Result = lock.withLock {
        _running.value = true
        try {
            val series = db.series().libraryOnce().filter { !it.ended && !it.resting }
            coroutineScope {
                val answers = series.groupBy { it.sourceId }.map { (id, some) -> async { ask(id, some) } }.awaitAll()
                settings.updateData { it.copy(lastCheckAt = System.currentTimeMillis()) }
                Result(answers.flatMap { it.found }, answers.flatMapTo(sortedSetOf()) { it.silent }, answers.sumOf { it.asked }, answers.flatMap { it.ready })
            }
        } finally {
            _running.value = false
        }
    }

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
