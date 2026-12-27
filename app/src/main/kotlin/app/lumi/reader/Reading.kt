package app.lumi.reader

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import kotlin.math.abs
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lumi.AppParts
import app.lumi.data.Chapter
import app.lumi.data.Series
import app.lumi.data.after
import app.lumi.data.before
import app.lumi.data.now
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus

/** A place in a chapter: the page or the paragraph, and how far down it from 0 to 1. */
data class Place(val page: Int, val offset: Float)

/** One chapter in the strip, whether it's pages or text. */
@Stable
abstract class OpenChapter(val chapter: Chapter, internal val scope: CoroutineScope) {
    var problem by mutableStateOf<Throwable?>(null)
        internal set

    /** Where to go once that part is ready. Null when the reader is already there. */
    var startAt by mutableStateOf<Place?>(null)
        internal set
    var read by mutableStateOf(chapter.read)
        internal set

    /** The page to go on from can't be shown, and nothing was scrolled since. The exact place on it stays as it was saved. */
    internal var untouched by mutableStateOf<Place?>(null)

    /** Whether it's known what's in it. Until then something else stands in for it. */
    abstract val ready: Boolean

    /** Whether the last bit of it is really there, so that reaching it counts as having read it. */
    abstract val complete: Boolean
    abstract val onPhone: Boolean

    /** In whatever the strip measures in. */
    abstract val height: Float
    abstract fun placeAt(y: Float): Place

    /** What has to be closed once it's out of the strip. */
    internal open suspend fun close() {}
}

/** What's on screen: the chapter in the middle of it, and where the top of the screen is in that chapter. */
data class Spot<S : OpenChapter>(val section: S, val y: Float)

/** Where everything in the strip is, and moving it. */
@Stable
abstract class StripState<S : OpenChapter>(val list: LazyListState) {
    var view by mutableStateOf(IntSize.Zero)

    /** True while the map is being dragged. */
    var dragging by mutableStateOf(false)

    /** The height of the screen, measured like [OpenChapter.height]. */
    abstract val screen: Float
    abstract val now: Spot<S>?

    /** The chapter on screen. It changes far less often than [now]. */
    val section: S? by derivedStateOf { now?.section }

    /** The chapter at the top of the screen, so nothing still visible is dropped. */
    open val topSection: S? get() = section

    /** Puts [y] of a chapter at [at] pixels from the top of the screen. */
    abstract fun goTo(section: S, y: Float, at: Float = 0f)

    /** Where each part of the strip is in the list, by its key. */
    abstract val places: Map<Any, Int>

    /** True until the list has gone where it was sent, so that [keepPlace] doesn't send it back. */
    private var sent = false

    protected fun sendTo(index: Int, offset: Int) {
        sent = true
        list.requestScrollToItem(index, offset)
    }

    /**
     * Has to run right before the list is measured. When parts above the screen come or go, the list finds its place again
     * by itself, but it only looks about 100 parts around. Once a longer chapter was dropped, it stayed at the same number
     * and so jumped almost a whole chapter ahead.
     */
    internal fun keepPlace() {
        val places = places
        Snapshot.withoutReadObservation {
            if (sent) { sent = false; return@withoutReadObservation }
            val before = list.firstVisibleItemIndex
            val items = list.layoutInfo.visibleItemsInfo
            val seen = items.firstOrNull { it.index == before } ?: return@withoutReadObservation
            val now = places[seen.key]
            if (now != null) {
                // Asking for a place stops a scroll, so the list does the small changes itself.
                if (abs(now - before) > FAR) list.requestScrollToItem(now, list.firstVisibleItemScrollOffset)
            } else {
                // The item at the top left the list. Hold onto the next one that's still on screen.
                val kept = items.firstOrNull { it.key in places } ?: return@withoutReadObservation
                list.requestScrollToItem(places.getValue(kept.key), (-kept.offset).coerceAtLeast(0))
            }
        }
    }

    /** Goes to the beginning of a chapter. */
    open fun start(section: S) = goTo(section, 0f)

    /** How far through the chapter, from 0 to 1. */
    fun progress(spot: Spot<S>): Float = (spot.y / (spot.section.height - screen).coerceAtLeast(.001f)).coerceIn(0f, 1f)

    private companion object {
        const val FAR = 80
    }
}

/** For the list of a strip: what's on screen stays there while chapters above it come and go. */
fun Modifier.keepsPlace(strip: StripState<*>) = layout { measurable, limits ->
    strip.keepPlace()
    val list = measurable.measure(limits)
    layout(list.width, list.height) { list.place(0, 0) }
}

/** The chapters that are open, one after the other, and everything the bars around them need. */
abstract class Reading<S : OpenChapter>(protected val parts: AppParts, private val first: Long) : ViewModel() {
    var series by mutableStateOf<Series?>(null)
        private set

    /** All chapters in reading order. */
    var chapters by mutableStateOf<List<Chapter>>(emptyList())
        private set

    /** The chapters in the strip, one after the other. */
    val sections = mutableStateListOf<S>()

    /** Set when the chapter can't even be found. */
    var problem by mutableStateOf<Throwable?>(null)
        private set
    var controls by mutableStateOf(true)
    var auto by mutableStateOf(false)

    /** When something asks for a chapter that's already in the strip, the strip scrolls to it. */
    var goTo by mutableStateOf<S?>(null)

    protected abstract fun make(chapter: Chapter, scope: CoroutineScope): S

    /** Finds out what's in it. What it starts in this scope ends when the chapter leaves the strip. */
    protected abstract suspend fun CoroutineScope.fill(section: S, resume: Boolean)

    /** Every chapter is about to leave the strip at once. */
    protected open fun startingOver() {}

    /** Subclasses call this once they're ready for it. */
    fun start() {
        problem = null
        viewModelScope.launch {
            try {
                val chapter = parts.database.chapters().get(first) ?: throw java.io.IOException("This chapter is gone.")
                launch { parts.library.series(chapter.seriesId).collect { series = it } }
                chapters = parts.library.chaptersOnce(chapter.seriesId)
                launch { parts.library.chapters(chapter.seriesId).collect { chapters = it } }
                launch { parts.visited.collect { id -> if (id == series?.sourceId) sections.filter { it.problem != null }.forEach(::retry) } }
                if (sections.isEmpty()) show(chapter)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                problem = e
            }
        }
    }

    fun after(chapter: Chapter): Chapter? = chapters.after(here(chapter))
    fun before(chapter: Chapter): Chapter? = chapters.before(here(chapter))

    /** The number an open chapter has by now. It changes when its source gives the chapter another address. */
    fun idOf(chapter: Chapter): Long = chapters.now(here(chapter))?.id ?: chapter.id

    private fun here(chapter: Chapter): Chapter = chapters.find { it.id == chapter.id } ?: parts.library.idNow(chapter.id).let { id -> chapters.find { it.id == id } } ?: chapter

    /** Opens a chapter: scrolls to it if it's in the strip, adds it if it comes right after, or starts the strip again. */
    fun show(chapter: Chapter) {
        auto = false
        controls = true
        sections.find { it.chapter.id == chapter.id }?.let { goTo = it; return }
        val last = sections.lastOrNull()
        if (last?.ready == true && after(last.chapter)?.id == chapter.id) {
            goTo = add(chapter, resume = false)
            return
        }
        startAgain(chapter)
    }

    /** Jumps to a chapter from the list: nothing left behind is marked as read, and its saved place is kept. */
    fun jump(chapter: Chapter) {
        auto = false
        controls = true
        startAgain(chapter)
    }

    private fun startAgain(chapter: Chapter) {
        sections.toList().forEach(::drop)
        startingOver()
        // To its top, unless it has a place of its own. A chapter that's there at once would otherwise begin as far down as the last one was.
        goTo = add(chapter, resume = true)
    }

    /** Adds the next chapter below the last one. */
    fun flow() {
        val last = sections.lastOrNull()?.takeIf { it.ready } ?: return
        after(last.chapter)?.let { add(it, resume = false) }
    }

    private fun add(chapter: Chapter, resume: Boolean): S {
        val section = make(chapter, viewModelScope + SupervisorJob(viewModelScope.coroutineContext[Job]))
        sections += section
        parts.downloads.opened(chapter.id)
        load(section, resume)
        parts.scope.launch { parts.library.touch(chapter.seriesId) }
        return section
    }

    private fun load(section: S, resume: Boolean) {
        section.problem = null
        section.scope.launch {
            try {
                fill(section, resume)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                section.problem = e
            }
        }
    }

    fun retry(section: S) = load(section, resume = sections.size == 1)

    /** Scrolled far enough that the first chapters can go. The strip stays where it is. */
    fun arrived(section: S) {
        while (sections.size > KEEP && sections.indexOf(section) >= KEEP - 1) drop(sections.first())
    }

    private fun drop(section: S) {
        section.scope.cancel()
        sections.remove(section)
        parts.downloads.closed(section.chapter.id)
        parts.scope.launch { section.close() }
    }

    /** Goes on after the reader closes, so the last bit is never lost. */
    fun save(section: S, place: Place, progress: Float, scrolled: Boolean) {
        if (section.startAt != null || section.read || section.untouched != null) return
        // Opening a chapter isn't starting it. But in a very long one, several screens can be less than a hundredth, and all on one page.
        val begun = place.page > 0 || progress >= .01f || scrolled
        parts.scope.launch { parts.library.savePlace(section.chapter, place.page, place.offset, if (begun) progress else 0f) }
    }

    /** For the reading notes: something moved while this chapter was on screen. Null when none is there yet. */
    fun seen(section: S?) {
        val s = series ?: return
        if (section != null && section.ready && section.startAt == null) parts.notes.seen(s, section.chapter)
    }

    /** For the same notes: the chapter moved by this much, on this phone's glass. */
    fun moved(section: S, metres: Float) = parts.notes.moved(section.chapter, metres)

    /** Nobody is reading any more. */
    fun rest() = parts.notes.rest()

    fun finished(section: S) {
        parts.notes.finished(section.chapter)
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
        startingOver()
    }

    private companion object {
        const val KEEP = 3
    }
}
