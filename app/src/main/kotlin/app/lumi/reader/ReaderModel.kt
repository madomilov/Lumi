package app.lumi.reader

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lumi.AppParts
import app.lumi.data.Chapter
import app.lumi.data.ChapterPages
import app.lumi.data.PageState
import app.lumi.data.Series
import app.lumi.data.friendlyMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** A place in a chapter: the page, and how far down it from 0 to 1. */
data class Place(val page: Int, val offset: Float)

class ReaderModel(private val parts: AppParts, chapterId: Long) : ViewModel() {
    var series by mutableStateOf<Series?>(null)
        private set
    var open by mutableStateOf<ChapterPages?>(null)
        private set
    var problem by mutableStateOf<String?>(null)
        private set
    var next by mutableStateOf<Chapter?>(null)
        private set
    var controls by mutableStateOf(true)

    /** Pages that are ready to draw, by index. */
    val images = mutableStateMapOf<Int, PageImage>()
    val slices = SliceCache((Runtime.getRuntime().maxMemory() / 3).coerceAtMost(192L * 1024 * 1024).toInt())

    /** Where to start. Null once the reader is there. */
    var startAt: Place? = null
        private set

    private var id = chapterId
    private var job: Job? = null

    init {
        load()
    }

    fun show(chapter: Chapter) {
        id = chapter.id
        load()
    }

    fun load() {
        job?.cancel()
        images.clear()
        slices.clear()
        open = null
        problem = null
        controls = true
        job = viewModelScope.launch {
            try {
                val chapter = parts.pages.open(id)
                val all = parts.library.chaptersOnce(chapter.chapter.seriesId)
                series = parts.database.series().get(chapter.chapter.seriesId)
                next = all.getOrNull(all.indexOfFirst { it.id == id } + 1)
                val c = chapter.chapter
                startAt = if (c.started) Place(c.page.coerceIn(chapter.pages.indices), c.pageOffset) else null
                open = chapter
                chapter.pages.forEach { page ->
                    launch {
                        val file = page.state.filterIsInstance<PageState.Ready>().first().file
                        images[page.index] = PageImage.read(page.index, file)
                    }
                }
                want(startAt?.page ?: 0)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                problem = friendlyMessage(e)
            }
        }
    }

    /** Loads the page on screen and the next few. */
    fun want(page: Int) {
        val pages = open?.pages ?: return
        val scope = job ?: return
        for (i in page..(page + AHEAD).coerceAtMost(pages.lastIndex)) {
            if (pages[i].state.value == PageState.Waiting) viewModelScope.launch(scope) { pages[i].load() }
        }
    }

    fun retry(page: Int) {
        val pages = open?.pages ?: return
        viewModelScope.launch { pages[page].load() }
    }

    fun arrived() {
        startAt = null
    }

    /** Goes on after the reader closes, so the last bit is never lost. */
    fun save(place: Place) {
        val o = open ?: return
        if (startAt != null) return
        val progress = ((place.page + place.offset) / o.pages.size).coerceIn(0f, 1f)
        parts.scope.launch { parts.library.savePlace(o.chapter, place.page, place.offset, progress) }
    }

    fun finished() {
        val o = open ?: return
        parts.scope.launch { parts.library.markRead(listOf(o.chapter)) }
    }

    override fun onCleared() {
        val left = images.values.toList()
        slices.clear()
        parts.scope.launch { left.forEach { it.close() } }
    }

    private companion object {
        const val AHEAD = 4
    }
}
