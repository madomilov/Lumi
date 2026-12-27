package app.lumi.reader

import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import app.lumi.AppParts
import app.lumi.data.Chapter
import app.lumi.data.ChapterPages
import app.lumi.data.PageState
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineScope

/** One chapter of pages. Heights and places inside it are measured in strip widths, so they don't change with the zoom. */
@Stable
class Section(chapter: Chapter, scope: CoroutineScope) : OpenChapter(chapter, scope) {
    var pages by mutableStateOf<ChapterPages?>(null)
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
    override val height: Float get() = tops.last()
    override val ready: Boolean get() = pages != null
    override val complete: Boolean get() = images.containsKey(pages?.pages?.lastIndex)
    override val onPhone: Boolean get() = pages?.onPhone == true

    fun pageAt(y: Float): Int = tops.asList().subList(0, (tops.size - 1).coerceAtLeast(1)).indexOfLast { it <= y }.coerceAtLeast(0)

    override fun placeAt(y: Float): Place {
        val page = pageAt(y)
        return Place(page, ((y - tops[page]) / (tops[page + 1] - tops[page])).coerceIn(0f, 1f))
    }

    override suspend fun close() = images.values.toList().forEach { it.close() }

    companion object {
        /** The shape of a page that hasn't loaded. */
        const val FRAME = 560f / 412f
    }
}

/** Chapters of pages. */
class ReaderModel(parts: AppParts, chapterId: Long) : Reading<Section>(parts, chapterId) {
    val slices = SliceCache((Runtime.getRuntime().maxMemory() / 3).coerceAtMost(192L * 1024 * 1024).toInt())

    init {
        start()
    }

    override fun make(chapter: Chapter, scope: CoroutineScope) = Section(chapter, scope)
    override fun startingOver() = slices.clear()

    override suspend fun CoroutineScope.fill(section: Section, resume: Boolean) {
        val chapter = parts.pages.open(section.chapter.id)
        val c = chapter.chapter
        if (resume && c.started) section.startAt = Place(c.page.coerceIn(chapter.pages.indices), c.pageOffset)
        section.pages = chapter
        chapter.pages.forEach { page ->
            launch {
                // Again and again, because one that can't be shown is loaded once more when the user asks.
                page.state.filterIsInstance<PageState.Ready>().first { ready ->
                    try {
                        section.images[page.index] = PageImage.read(page.index, ready.file)
                        true
                    } catch (e: java.io.IOException) {
                        page.broken(e)
                        false
                    }
                }
            }
        }
        want(section, section.startAt?.page ?: 0)
    }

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
    }

    /** Makes the tiny copies that the map still lacks. */
    suspend fun makeThumbs(section: Section) {
        section.images.entries.sortedBy { it.key }.forEach { (i, image) ->
            if (i !in section.thumbs) image.thumb(THUMB)?.let { section.thumbs[i] = it }
        }
    }

    private companion object {
        const val AHEAD = 4
        const val THUMB = 160
    }
}
