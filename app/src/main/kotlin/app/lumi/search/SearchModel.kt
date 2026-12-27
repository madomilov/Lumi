package app.lumi.search

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lumi.AppParts
import app.lumi.data.Banners
import app.lumi.data.PastSearch
import app.lumi.data.SeriesCard
import app.lumi.data.friendlyMessage
import app.lumi.data.wantsPerson
import app.lumi.engine.SourceEntry
import app.lumi.novels.isNovels
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

data class Found(val source: Source, val series: SManga) {
    val title: String = runCatching { series.title }.getOrDefault("Untitled")
    val key get() = "${source.id} ${series.url}"
}

/** One source's part of a search. */
data class SourceSearch(
    val source: Source,
    val busy: Boolean = true,
    val found: List<Found> = emptyList(),
    val problem: String? = null,
    /** Opening the source's site may solve [problem]. */
    val asksPerson: Boolean = false,
)

/** The same series, from every source that has it. */
class Match(val copies: List<Found>) {
    val first get() = copies.first()
}

/** Puts copies of one series from different sources together. They count as the same when their titles do, but a novel is never the comic that was made from it. */
fun List<Found>.together(): List<Match> = groupBy { f -> f.source.isNovels to Banners.plain(f.title).ifEmpty { f.key } }.values
    // One source can have two different works with the same title.
    .flatMap { same -> if (same.distinctBy { it.source.id }.size == same.size) listOf(Match(same)) else same.map { Match(listOf(it)) } }

private fun String.has(text: String) = Banners.plain(text).let { it.isNotEmpty() && it in Banners.plain(this) }

fun String.sameTitle(other: String) = Banners.plain(this).let { it.isNotEmpty() && it == Banners.plain(other) }

class SearchModel(private val parts: AppParts) : ViewModel() {
    val sources = parts.sources.entries
    val recent = parts.database.searches().recent().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    var query by mutableStateOf("")
        private set

    /** Only this source, or null for all of them. */
    var only by mutableStateOf<Long?>(null)
        private set

    /** What's shown now: search results, or what's new when [query] is empty. */
    var results by mutableStateOf<List<SourceSearch>>(emptyList())
        private set

    var showFailed by mutableStateOf(false)

    private val library = parts.library.library().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** What matches in the user's own library, as a flow so it's right even while it loads. */
    val own: StateFlow<List<SeriesCard>> = combine(library, snapshotFlow { query }) { all, text ->
        val words = Banners.plain(text)
        if (words.isEmpty()) emptyList() else all.filter { c -> listOfNotNull(c.series.title, c.series.author).any { words in Banners.plain(it) } }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** What's in the library, and whether it's there for later. */
    val inLibrary: StateFlow<Map<String, Boolean>> = library.map { all -> all.associate { "${it.series.sourceId} ${it.series.url}" to it.series.later } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    private val answers = Answers()
    private var job: Job? = null
    /** What the sources were asked for last. */
    private var asked: String? = null
    private var on: List<Source> = emptyList()

    init {
        viewModelScope.launch { parts.visited.collect { id -> results.find { it.source.id == id && it.problem != null }?.let { retry(it.source) } } }
        viewModelScope.launch {
            sources.collect { entries ->
                val now = entries.orEmpty().filter(SourceEntry::on).map { it.source }
                // One that was started afresh, with other settings or as an update, may answer differently now.
                on.filter { old -> now.none { it === old } }.forEach { answers.forget(it.id) }
                if (now.size != on.size || now.indices.any { now[it] !== on[it] }) {
                    on = now
                    if (only !in now.map { it.id }) only = null
                    asked = null
                    run(wait = 0)
                }
            }
        }
    }

    fun type(text: String) {
        val before = query.trim()
        query = text
        // One or two letters are rarely all of it. Asking for them only keeps the sources busy.
        if (text.trim() != before) run(wait = if (text.trim().length in 1..2) 700 else 350, before)
    }

    fun search(text: String = query) {
        val before = query.trim()
        query = text
        remember()
        // The keyboard's search button often comes after the search has started already.
        if (asked == text.trim()) results.filter { it.problem != null }.forEach { retry(it.source) } else run(wait = 0, before)
    }

    fun filter(source: Long?) {
        only = source
    }

    fun retry(source: Source) {
        update(source) { SourceSearch(source) }
        viewModelScope.launch { ask(source, query.trim()) }
    }

    fun remember() {
        val text = query.trim()
        if (text.length > 1) viewModelScope.launch { parts.database.searches().save(PastSearch(text, System.currentTimeMillis())) }
    }

    /** [before] is the search that's on the screen. */
    private fun run(wait: Long, before: String = "") {
        job?.cancel()
        asked = null
        showFailed = false
        val text = query.trim()
        val shown = results.associate { it.source.id to it.found }
        results = on.map { source ->
            val known = answers.of(source.id, text)
            // While the source looks, what's there already and still fits stays.
            val fits = if (before.isEmpty() || !text.startsWith(before, ignoreCase = true)) emptyList() else shown[source.id].orEmpty().filter { it.title.has(text) }
            if (known != null) SourceSearch(source, busy = false, found = known) else SourceSearch(source, found = fits)
        }
        val open = results.filter { it.busy }.map { it.source }
        if (open.isEmpty()) {
            asked = text
            return
        }
        job = viewModelScope.launch {
            delay(wait)
            asked = text
            open.forEach { launch { ask(it, text) } }
        }
    }

    private suspend fun ask(source: Source, text: String) {
        val answer = try {
            val page = parts.turns.now(source.id) {
                withContext(Dispatchers.IO) {
                    withTimeout(45_000) {
                        when {
                            text.isNotEmpty() -> source.getSearchManga(1, text, source.getFilterList())
                            source.supportsLatest -> source.getLatestUpdates(1)
                            else -> source.getPopularManga(1)
                        }
                    }
                }
            }
            val found = page.mangas.map { Found(source, it) }.distinctBy { it.key }
            answers.keep(source.id, text, found)
            SourceSearch(source, busy = false, found = found)
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            SourceSearch(source, busy = false, problem = "It took too long to answer.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            SourceSearch(source, busy = false, problem = friendlyMessage(e), asksPerson = e.wantsPerson)
        }
        if (text == query.trim()) update(source) { answer }
    }

    private fun update(source: Source, change: (SourceSearch) -> SourceSearch) {
        results = results.map { if (it.source.id == source.id) change(it) else it }
    }

    fun open(found: Found, then: (Long) -> Unit) {
        viewModelScope.launch { then(parts.library.open(found.source, found.series)) }
    }
}
