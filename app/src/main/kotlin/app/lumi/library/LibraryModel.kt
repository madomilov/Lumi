package app.lumi.library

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
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryModel(parts: AppParts) : ViewModel() {
    /** Null until the first answer. */
    val cards: StateFlow<List<SeriesCard>?> = parts.library.library().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val hero = MutableStateFlow<Long?>(null)

    /** The chapter that the button on the top panel opens. */
    val next: StateFlow<Chapter?> = hero
        .flatMapLatest { id -> if (id == null) flowOf(null) else parts.library.chapters(id).map { it.nextUp() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    fun showOnTop(seriesId: Long?) {
        hero.value = seriesId
    }
}
