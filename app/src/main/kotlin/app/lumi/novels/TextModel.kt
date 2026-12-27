package app.lumi.novels

import android.graphics.BitmapFactory
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.IntSize
import app.lumi.AppParts
import app.lumi.data.Chapter
import app.lumi.data.ChapterText
import app.lumi.data.PageStore
import app.lumi.reader.OpenChapter
import app.lumi.reader.Place
import app.lumi.reader.Reading
import app.lumi.reader.Spot
import app.lumi.reader.StripState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.math.roundToInt

/** One chapter of text. Heights and places inside it are in pixels. */
@Stable
class TextSection(chapter: Chapter, scope: CoroutineScope, internal val first: Boolean) : OpenChapter(chapter, scope) {
    var text by mutableStateOf<ChapterText?>(null)
        internal set
    internal var blocks: List<Block> = emptyList()

    /** The title and then the blocks, once it's known where their lines go. */
    var laid by mutableStateOf<List<Laid>?>(null)
        internal set
    internal var look by mutableStateOf<Look?>(null)

    /** The real sizes of pictures, by the index of their piece. */
    val pictures = mutableStateMapOf<Int, IntSize>()

    /** Where each piece starts, and where the last one ends. */
    val tops: FloatArray by derivedStateOf {
        val all = laid.orEmpty()
        FloatArray(all.size + 1).also { t -> all.forEachIndexed { i, piece -> t[i + 1] = t[i] + piece.height + if (piece.block is Block.Picture) picture(i).height else 0 } }
    }

    /** The size a picture is shown at. */
    fun picture(i: Int): IntSize {
        val look = look ?: return IntSize.Zero
        val wide = look.column().first
        val real = pictures[i]?.takeIf { it.width > 0 } ?: return IntSize(wide.roundToInt(), (wide * .66f).roundToInt())
        // Small ones aren't blown up to the width of the page.
        val w = minOf(wide, real.width * look.density)
        return IntSize(w.roundToInt(), (w * real.height / real.width).roundToInt().coerceAtLeast(1))
    }

    override val height: Float get() = tops.last()
    override val ready: Boolean get() = laid != null
    override val complete: Boolean get() = ready
    override val onPhone: Boolean get() = text?.onPhone == true

    fun pieceAt(y: Float): Int = tops.asList().subList(0, (tops.size - 1).coerceAtLeast(1)).indexOfLast { it <= y }.coerceAtLeast(0)

    override fun placeAt(y: Float): Place {
        val i = pieceAt(y)
        return Place(i, ((y - tops[i]) / (tops[i + 1] - tops[i]).coerceAtLeast(1f)).coerceIn(0f, 1f))
    }

    /** The other way around from [placeAt]. */
    fun yOf(place: Place): Float {
        val i = place.page.coerceIn(0, tops.size - 2)
        return tops[i] + place.offset * (tops[i + 1] - tops[i])
    }
}

/** Chapters of text. */
class TextModel(parts: AppParts, chapterId: Long, private val fonts: FontFamily.Resolver) : Reading<TextSection>(parts, chapterId) {
    /** How text looks on this screen. Null until that's known. */
    var look by mutableStateOf<Look?>(null)
        private set
    /** The look being laid out right now, so chapters that load meanwhile don't settle on the old one. */
    private var wanted by mutableStateOf<Look?>(null)

    init {
        start()
    }

    override fun make(chapter: Chapter, scope: CoroutineScope) = TextSection(chapter, scope, first = sections.isEmpty())

    override suspend fun CoroutineScope.fill(section: TextSection, resume: Boolean) {
        val text = parts.pages.text(section.chapter.id)
        withContext(Dispatchers.Default) {
            section.blocks = blocksOf(text.html, text.chapter.name, text.site)
            section.blocks.forEachIndexed { i, block -> if (block is Block.Picture) runCatching { savedSize(text.folder, block) }.getOrNull()?.let { section.pictures[i + 1] = it } }
        }
        if (section.blocks.isEmpty()) throw IOException("There's no text in this chapter.")
        section.text = text
        while (true) {
            val target = snapshotFlow { wanted ?: look }.filterNotNull().first()
            val laid = lay(section, target)
            // The size of the text can change while this one is laid out.
            if (target != (wanted ?: look)) continue
            val c = text.chapter
            if (resume && c.started) section.startAt = Place(c.page.coerceIn(laid.indices), c.pageOffset)
            section.look = target
            section.laid = laid
            break
        }
    }

    private suspend fun lay(section: TextSection, look: Look) = withContext(Dispatchers.Default) { lay(section.chapter, section.blocks, look, section.first, fonts) }

    private fun savedSize(folder: File?, picture: Block.Picture): IntSize? {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        when {
            picture.address.startsWith(BOOK) -> parts.books.picture(picture.address).let { BitmapFactory.decodeByteArray(it, 0, it.size, size) }
            picture.address.startsWith(PageStore.SAVED) -> BitmapFactory.decodeFile(File(folder ?: return null, picture.address.removePrefix(PageStore.SAVED)).path, size)
        }
        return if (size.outWidth > 0) IntSize(size.outWidth, size.outHeight) else null
    }

    /** Changes how the text looks. [swap] runs once every line has its new place, and has to call what it's given. */
    suspend fun restyle(new: Look, swap: (change: () -> Unit) -> Unit) {
        if (look == new && wanted == new) return
        wanted = new
        val laid = LinkedHashMap<TextSection, List<Laid>>()
        while (true) {
            // A chapter can finish loading while the others are being laid out again.
            val missing = sections.filter { it.ready && it.look != new && it !in laid }
            if (missing.isEmpty()) break
            missing.forEach { laid[it] = lay(it, new) }
            if (wanted != new) return
        }
        swap {
            if (wanted != new) return@swap
            look = new
            laid.forEach { (section, lines) ->
                section.look = new
                section.laid = lines
            }
        }
    }
}

/** A line of the list: a piece of a chapter's text, or what comes after it. */
class TextItem(val section: TextSection, val index: Int, val end: Boolean = false) {
    /** What stands in for a text that's still loading holds the place of its title. */
    val key = if (end && section.ready) "${section.chapter.id}/end" else "${section.chapter.id}/$index"
}

/** Where all the text is, and moving it. */
@Stable
class TextStrip(list: LazyListState, private val model: TextModel) : StripState<TextSection>(list) {
    override val screen: Float get() = view.height.toFloat().coerceAtLeast(1f)

    val items: List<TextItem> by derivedStateOf {
        model.sections.flatMap { s -> List(s.laid?.size ?: 0) { TextItem(s, it) } + TextItem(s, 0, end = true) }
    }
    override val places: Map<Any, Int> by derivedStateOf { items.withIndex().associate { (i, item) -> item.key to i } }

    private fun top(item: TextItem) = if (item.end) item.section.height else item.section.tops[item.index]

    /** The chapter at [at] pixels from the top of the screen, and how far down that chapter [from] is. */
    fun spot(at: Float, from: Float = 0f): Spot<TextSection>? {
        val seen = list.layoutInfo.visibleItemsInfo
        val item = seen.find { at < it.offset + it.size } ?: seen.lastOrNull() ?: return null
        val mine = places[item.key]?.let(items::get) ?: return null
        return Spot(mine.section, top(mine) + from - item.offset)
    }

    override val now: Spot<TextSection>? by derivedStateOf { spot(view.height * .5f) }
    override val topSection: TextSection? by derivedStateOf { spot(0f)?.section }

    override fun goTo(section: TextSection, y: Float, at: Float) {
        val items = items
        val piece = if (section.ready && y < section.height) section.pieceAt(y) else -1
        val index = items.indexOfFirst { it.section === section && if (piece < 0) it.end else !it.end && it.index == piece }
        if (index >= 0) sendTo(index, (y - top(items[index]) - at).roundToInt())
    }

    /** The end of the chapter before goes behind the top bar, so that the title isn't there. */
    override fun start(section: TextSection) = goTo(section, 0f, if (section.first) 0f else model.look?.top?.toFloat() ?: 0f)

    /** Changes how the text looks, and keeps the paragraph that's being read where it is. */
    suspend fun restyle(look: Look) = model.restyle(look) { change ->
        val at = look.top + EDGE * look.density
        val spot = spot(at, at)?.takeIf { it.section.ready && it.y < it.section.height && it.section.startAt == null }
        val place = spot?.section?.placeAt(spot.y)
        change()
        if (spot != null && place != null) goTo(spot.section, spot.section.yOf(place), at)
    }

    private companion object {
        /** Reading happens a bit below the top bar. */
        const val EDGE = 28
    }
}
