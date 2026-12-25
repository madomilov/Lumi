package app.lumi.updates

import app.lumi.data.LumiSettings
import androidx.datastore.core.DataStore
import app.lumi.data.Chapter
import app.lumi.data.LibraryRepository
import app.lumi.data.LumiDatabase
import app.lumi.data.Series
import app.lumi.data.count
import app.lumi.data.short
import app.lumi.engine.SourceManager
import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

/** Asks every source for new chapters of the series in the library. */
class UpdateChecker(
    private val db: LumiDatabase,
    private val library: LibraryRepository,
    private val sources: SourceManager,
    private val settings: DataStore<LumiSettings>,
) {
    class Found(val series: Series, val chapters: List<Chapter>)

    /** [silent] are the names of sources that didn't answer. */
    class Result(val found: List<Found>, val silent: Set<String>, val asked: Int)

    private val lock = Mutex()
    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    /** Different sources are asked at the same time, and one source one series at a time. A broken source doesn't stop the others. */
    suspend fun check(): Result = lock.withLock {
        _running.value = true
        try {
            val series = db.series().libraryOnce().filter { it.status != SManga.COMPLETED && it.status != SManga.CANCELLED && it.status != SManga.PUBLISHING_FINISHED }
            coroutineScope {
                val answers = series.groupBy { it.sourceId }.map { (id, some) -> async { ask(id, some) } }.awaitAll()
                settings.updateData { it.copy(lastCheckAt = System.currentTimeMillis()) }
                Result(answers.flatMap { it.found }, answers.flatMapTo(sortedSetOf()) { it.silent }, answers.sumOf { it.asked })
            }
        } finally {
            _running.value = false
        }
    }

    private suspend fun ask(sourceId: Long, series: List<Series>): Result {
        val source = sources.get(sourceId) ?: return Result(emptyList(), emptySet(), 0)
        val found = mutableListOf<Found>()
        var failures = 0
        for (s in series) {
            try {
                val new = withTimeout(60_000) { library.refresh(s.id) }
                if (new.isNotEmpty()) found += Found(s, new)
                failures = 0
            } catch (e: TimeoutCancellationException) {
                failures++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                failures++
            }
            // The site is down or blocks us. Asking for the rest would only make it worse.
            if (failures >= 3 || failures > 0 && series.size == failures) return Result(found, setOf(source.name), series.size)
        }
        return Result(found, emptySet(), series.size)
    }
}

/** What a check found, in one line. */
fun UpdateChecker.Result.words(): String {
    val missing = if (silent.isEmpty()) "" else " ${silent.joinToString(" and ")} didn't answer."
    val one = found.singleOrNull()
    return when {
        asked == 0 -> "Nothing to check. Finished series and sources that are off are left out."
        one != null && one.chapters.size == 1 -> "${one.series.title}: ${one.chapters.first().short} is out."
        one != null -> "${one.series.title}: ${one.chapters.size} new chapters."
        found.isNotEmpty() -> "${count(found.sumOf { it.chapters.size }, "new chapter")} in ${found.size} series."
        silent.isNotEmpty() -> ""
        else -> "No new chapters."
    }.plus(missing).trim()
}
