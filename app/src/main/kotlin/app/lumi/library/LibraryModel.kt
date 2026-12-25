package app.lumi.library

import androidx.compose.runtime.mutableStateMapOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lumi.AppParts
import app.lumi.data.Chapter
import app.lumi.data.SeriesCard
import app.lumi.data.nextUp
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryModel(private val parts: AppParts) : ViewModel() {
    private val all = parts.library.library().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /** The comics. Null until the first answer. */
    val cards: StateFlow<List<SeriesCard>?> = all.map { a -> a?.filter { !it.series.novel } }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val books: StateFlow<List<SeriesCard>?> = all.map { a -> a?.filter { it.series.novel } }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /** Which side is open. Null until it's known, so that the wrong one never shows up first. */
    val novels: StateFlow<Boolean?> = parts.settings.data.map { it.novels }.distinctUntilChanged().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /** What's in front on one side. Both sides can be on screen at once, halfway through a swipe. */
    inner class Front {
        private val series = MutableStateFlow<Long?>(null)

        /** The chapter that the button on it opens. */
        val next: StateFlow<Chapter?> = series
            .flatMapLatest { id -> if (id == null) flowOf(null) else parts.library.chapters(id).map { it.nextUp() } }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

        fun show(seriesId: Long?) {
            series.value = seriesId
        }
    }

    /** Keeps the side that a swipe ended on. */
    suspend fun turnTo(page: Int) {
        parts.settings.updateData { it.copy(novels = page == 1) }
    }

    val comicInFront = Front()
    val novelInFront = Front()

    val ideas = parts.ideas.now

    /** The series that were made from suggestions, by the suggestion's id. */
    val opened = mutableStateMapOf<Long, Long>()

    /** Saves a suggestion as a series, so that it can be opened or added. */
    fun open(idea: Idea, then: (seriesId: Long) -> Unit) {
        viewModelScope.launch {
            val id = parts.library.open(idea.series)
            opened[idea.id] = id
            then(id)
        }
    }
}
