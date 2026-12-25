package app.lumi.reader

import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lumi.AppParts
import app.lumi.data.Chapter
import app.lumi.data.ChapterPages
import app.lumi.data.PageState
import app.lumi.data.Series
import app.lumi.data.after
import app.lumi.data.before
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.plus

/** A place in a chapter: the page, and how far down it from 0 to 1. */
data class Place(val page: Int, val offset: Float)

/** One chapter in the strip. Heights and places inside it are measured in strip widths, so they don't change with the zoom. */
@Stable
class Section(val chapter: Chapter, internal val scope: CoroutineScope) {
    var pages by mutableStateOf<ChapterPages?>(null)
        internal set
    var problem by mutableStateOf<Throwable?>(null)
        internal set

    /** Where to go once that page is ready. Null when the reader is already there. */
    var startAt by mutableStateOf<Place?>(null)
        internal set
    var read by mutableStateOf(chapter.read)
        internal set

    /** Pages that are ready to draw, by index. */
    val images = mutableStateMapOf<Int, PageImage>()

    /** Tiny copies for the chapter map. */
    val thumbs = mutableStateMapOf<Int, ImageBitmap>()

    /** Where each page starts, and where the last one ends. */
    val tops: FloatArray by derivedStateOf {
        val n = pages?.pages?.size ?: 0
        FloatArray(n + 1).also { t -> for (i in 0 until n) t[i + 1] = t[i] + (images[i]?.let { it.height.toFloat() / it.width } ?: FRAME) }
    }
    val height: Float get() = tops.last()

    fun pageAt(y: Float): Int = tops.asList().subList(0, (tops.size - 1).coerceAtLeast(1)).indexOfLast { it <= y }.coerceAtLeast(0)

    companion object {
        /** The shape of a page that hasn't loaded. */
        const val FRAME = 560f / 412f
    }
}

class ReaderModel(private val parts: AppParts, chapterId: Long) : ViewModel() {
    var series by mutableStateOf<Series?>(null)
        private set

    /** All chapters in reading order. */
    var chapters by mutableStateOf<List<Chapter>>(emptyList())
        private set

    /** The chapters in the strip, one after the other. */
    val sections = mutableStateListOf<Section>()

    /** Set when the chapter can't even be found. */
    var problem by mutableStateOf<Throwable?>(null)
        private set
    var controls by mutableStateOf(true)
    var auto by mutableStateOf(false)
    val slices = SliceCache((Runtime.getRuntime().maxMemory() / 3).coerceAtMost(192L * 1024 * 1024).toInt())

    /** When something asks for a chapter that's already in the strip, the strip scrolls to it. */
    var goTo by mutableStateOf<Section?>(null)

    private val first = chapterId

    init {
        viewModelScope.launch {
            parts.visited.collect { id -> if (id == series?.sourceId) sections.filter { it.problem != null }.forEach(::retry) }
        }
        start()
    }

    fun start() {
        problem = null
        viewModelScope.launch {
            try {
                val chapter = parts.database.chapters().get(first) ?: throw java.io.IOException("This chapter is gone.")
                launch { parts.library.series(chapter.seriesId).collect { series = it } }
                chapters = parts.library.chaptersOnce(chapter.seriesId)
                launch { parts.library.chapters(chapter.seriesId).collect { chapters = it } }
                if (sections.isEmpty()) show(chapter)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                problem = e
            }
        }
    }

    fun after(section: Section): Chapter? = chapters.after(section.chapter)
    fun before(section: Section): Chapter? = chapters.before(section.chapter)

    /** Opens a chapter: scrolls to it if it's in the strip, adds it if it comes right after, or starts the strip again. */
    fun show(chapter: Chapter) {
        auto = false
        controls = true
        sections.find { it.chapter.id == chapter.id }?.let { goTo = it; return }
        val last = sections.lastOrNull()
        if (last?.pages != null && after(last)?.id == chapter.id) {
            goTo = add(chapter, resume = false)
            return
        }
        sections.toList().forEach(::drop)
        slices.clear()
        add(chapter, resume = true)
    }

    /** Adds the next chapter below the last one. */
    fun flow() {
        val last = sections.lastOrNull()?.takeIf { it.pages != null } ?: return
        after(last)?.let { add(it, resume = false) }
    }

    private fun add(chapter: Chapter, resume: Boolean): Section {
        val section = Section(chapter, viewModelScope + SupervisorJob(viewModelScope.coroutineContext[Job]))
        sections += section
        parts.downloads.opened(chapter.id)
        load(section, resume)
        parts.scope.launch { parts.library.touch(chapter.seriesId) }
        return section
    }

    private fun load(section: Section, resume: Boolean) {
        section.problem = null
        section.scope.launch {
            try {
                val chapter = parts.pages.open(section.chapter.id)
                val c = chapter.chapter
                if (resume && c.started) section.startAt = Place(c.page.coerceIn(chapter.pages.indices), c.pageOffset)
                section.pages = chapter
                chapter.pages.forEach { page ->
                    launch {
                        val file = page.state.filterIsInstance<PageState.Ready>().first().file
                        try {
                            section.images[page.index] = PageImage.read(page.index, file)
                        } catch (e: java.io.IOException) {
                            page.broken(e)
                        }
                    }
                }
                want(section, section.startAt?.page ?: 0)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                section.problem = e
            }
        }
    }

    fun retry(section: Section) = load(section, resume = sections.size == 1)

    fun retry(section: Section, page: Int) {
        section.scope.launch { section.pages?.pages?.get(page)?.load() }
    }

    /** Loads the page on screen, the next few, and the one before. */
    fun want(section: Section, page: Int) {
        val pages = section.pages?.pages ?: return
        for (i in (page..page + AHEAD) + (page - 1)) {
            val p = pages.getOrNull(i) ?: continue
            if (p.state.value == PageState.Waiting) section.scope.launch { p.load() }
        }
        // Scrolled far enough that the first chapter can go. The strip stays where it is.
        if (sections.size > KEEP && sections.indexOf(section) >= KEEP - 1) drop(sections.first())
    }

    /** Makes the tiny copies that the map still lacks. */
    suspend fun makeThumbs(section: Section) {
        section.images.entries.sortedBy { it.key }.forEach { (i, image) ->
            if (i !in section.thumbs) image.thumb(THUMB)?.let { section.thumbs[i] = it }
        }
    }

    private fun drop(section: Section) {
        section.scope.cancel()
        sections.remove(section)
        parts.downloads.closed(section.chapter.id)
        val left = section.images.values.toList()
        parts.scope.launch { left.forEach { it.close() } }
    }

    /** Goes on after the reader closes, so the last bit is never lost. */
    fun save(section: Section, place: Place, progress: Float) {
        if (section.startAt != null || section.read) return
        parts.scope.launch { parts.library.savePlace(section.chapter, place.page, place.offset, if (progress < .01f) 0f else progress) }
    }

    fun finished(section: Section) {
        if (section.read) return
        section.read = true
        parts.scope.launch { parts.library.markRead(listOf(section.chapter)) }
    }

    fun setAlerts(on: Boolean) {
        val s = series ?: return
        parts.scope.launch {
            parts.library.setAlerts(s.id, on)
            if (on) parts.settings.updateData { it.copy(alerts = true) }
        }
    }

    override fun onCleared() {
        sections.toList().forEach(::drop)
        slices.clear()
    }

    private companion object {
        const val AHEAD = 4
        const val KEEP = 3
        const val THUMB = 160
    }
}
