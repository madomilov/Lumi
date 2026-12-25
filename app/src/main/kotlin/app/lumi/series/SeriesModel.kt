package app.lumi.series

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lumi.AppParts
import app.lumi.data.friendlyMessage
import app.lumi.data.wantsPerson
import app.lumi.novels.NovelList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SeriesModel(private val parts: AppParts, private val id: Long) : ViewModel() {
    val series = parts.library.series(id).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val chapters = parts.library.chapters(id).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    var loading by mutableStateOf(false)
        private set
    var problem by mutableStateOf<String?>(null)
        private set
    /** Opening the source's site may solve [problem]. */
    var asksPerson by mutableStateOf(false)
        private set
    var oldestFirst by mutableStateOf(false)
    val novelList = NovelList()

    init {
        viewModelScope.launch { parts.visited.collect { if (it == series.value?.sourceId) refresh() } }
        load { parts.library.refreshIfOld(id) }
    }

    fun refresh() = load { parts.library.refresh(id) }

    private fun load(ask: suspend () -> Unit) {
        if (loading) return
        loading = true
        problem = null
        viewModelScope.launch {
            try {
                ask()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                problem = friendlyMessage(e)
                asksPerson = e.wantsPerson
            } finally {
                loading = false
            }
        }
    }
}
