package app.lumi.search

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lumi.AppParts
import app.lumi.data.PastSearch
import app.lumi.data.friendlyMessage
import app.lumi.engine.SourceEntry
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

data class Found(val source: Source, val series: SManga) {
    val title: String = runCatching { series.title }.getOrDefault("Untitled")
    val key get() = "${source.id} ${series.url}"
}

/** One source's part of a search. */
data class SourceSearch(val source: Source, val busy: Boolean = true, val found: List<Found> = emptyList(), val problem: String? = null)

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

    private var job: Job? = null
    private var on: List<Source> = emptyList()

    init {
        viewModelScope.launch {
            sources.collect { entries ->
                val now = entries.orEmpty().filter(SourceEntry::on).map { it.source }
                if (now.map { it.id } != on.map { it.id }) {
                    on = now
                    if (only !in now.map { it.id }) only = null
                    run(wait = 0)
                }
            }
        }
    }

    fun type(text: String) {
        val same = text.trim() == query.trim()
        query = text
        if (!same) run(wait = 350)
    }

    fun search(text: String = query) {
        query = text
        remember()
        run(wait = 0)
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

    private fun run(wait: Long) {
        job?.cancel()
        val text = query.trim()
        job = viewModelScope.launch {
            delay(wait)
            results = on.map { SourceSearch(it) }
            on.forEach { launch { ask(it, text) } }
        }
    }

    private suspend fun ask(source: Source, text: String) {
        val answer = try {
            val page = withContext(Dispatchers.IO) {
                withTimeout(45_000) {
                    when {
                        text.isNotEmpty() -> source.getSearchManga(1, text, source.getFilterList())
                        source.supportsLatest -> source.getLatestUpdates(1)
                        else -> source.getPopularManga(1)
                    }
                }
            }
            SourceSearch(source, busy = false, found = page.mangas.map { Found(source, it) }.distinctBy { it.key })
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            SourceSearch(source, busy = false, problem = "It took too long to answer.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            SourceSearch(source, busy = false, problem = friendlyMessage(e))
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
