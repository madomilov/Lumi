package app.lumi.reader

import org.junit.Assert.assertEquals
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.lumi.AppParts
import app.lumi.data.Chapter
import app.lumi.data.ReaderSettings
import app.lumi.data.Series
import app.lumi.lumi
import app.lumi.ui.theme.LumiTheme
import app.lumi.ui.theme.ThemeChoice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.roundToInt

/** Picking a chapter from the list jumps cleanly without marking unread chapters as read, while Next still marks read. */
@RunWith(AndroidJUnit4::class)
class ChapterListJumpTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val parts: AppParts get() = InstrumentationRegistry.getInstrumentation().targetContext.lumi
    private val createdSeries = mutableListOf<Long>()

    @After fun tidy() {
        runBlocking { createdSeries.forEach { parts.database.series().delete(it) } }
    }

    private class FakeSection(chapter: Chapter, scope: CoroutineScope, val count: Int = 40, val itemPx: Float = 180f) : OpenChapter(chapter, scope) {
        override var ready by mutableStateOf(false)
        override val complete: Boolean get() = ready
        override val onPhone = true
        override val height: Float get() = count * itemPx
        override fun placeAt(y: Float): Place {
            val i = (y / itemPx).toInt().coerceIn(0, count - 1)
            return Place(i, ((y - i * itemPx) / itemPx).coerceIn(0f, 1f))
        }
    }

    private class FakeReading(parts: AppParts, first: Long, private val counts: Map<Long, Int> = emptyMap()) : Reading<FakeSection>(parts, first) {
        init { start() }
        override fun make(chapter: Chapter, scope: CoroutineScope) = FakeSection(chapter, scope, counts[chapter.id] ?: 40)
        override suspend fun CoroutineScope.fill(section: FakeSection, resume: Boolean) {
            val c = parts.database.chapters().get(section.chapter.id) ?: section.chapter
            if (resume && c.started) section.startAt = Place(c.page.coerceIn(0, section.count - 1), c.pageOffset)
            section.ready = true
        }
    }

    private class FakeStrip(list: LazyListState, private val model: FakeReading) : StripState<FakeSection>(list) {
        data class Item(val section: FakeSection, val index: Int) {
            val key = "${section.chapter.id}/$index"
        }

        override val screen: Float get() = view.height.toFloat().coerceAtLeast(1f)
        val items: List<Item> by derivedStateOf { model.sections.flatMap { s -> List(s.count) { Item(s, it) } } }
        override val places: Map<Any, Int> by derivedStateOf { items.withIndex().associate { (i, it) -> it.key to i } }

        override val now: Spot<FakeSection>? by derivedStateOf {
            val seen = list.layoutInfo.visibleItemsInfo
            val at = view.height * .5f
            val item = seen.find { at < it.offset + it.size } ?: seen.lastOrNull() ?: return@derivedStateOf null
            val mine = places[item.key]?.let(items::get) ?: return@derivedStateOf null
            Spot(mine.section, mine.index * mine.section.itemPx - item.offset)
        }

        override fun goTo(section: FakeSection, y: Float, at: Float) {
            val piece = (y / section.itemPx).toInt().coerceIn(0, section.count - 1)
            val index = items.indexOfFirst { it.section === section && it.index == piece }
            if (index >= 0) sendTo(index, (y - piece * section.itemPx - at).roundToInt())
        }
    }

    private suspend fun seedChapters(vararg chapters: Chapter): List<Chapter> {
        val seriesId = parts.database.series().insert(
            Series(sourceId = 999L, url = "/jump-test-${System.nanoTime()}", title = "Test Novel", inLibrary = true, novel = true),
        )
        createdSeries += seriesId
        val ids = parts.database.chapters().insert(chapters.mapIndexed { i, c -> c.copy(seriesId = seriesId, position = i) })
        return ids.map { parts.database.chapters().get(it)!! }
    }

    @Test fun pickingNextChapterFromListLeavesCurrentUnreadAndResumesPlace() {
        val (ch1, ch2, _) = runBlocking {
            seedChapters(
                Chapter(seriesId = 0, url = "/1", name = "Chapter 1", number = 1f),
                Chapter(seriesId = 0, url = "/2", name = "Chapter 2", number = 2f, page = 12, pageOffset = .5f, progress = .3f),
                Chapter(seriesId = 0, url = "/3", name = "Chapter 3", number = 3f),
            )
        }
        lateinit var model: FakeReading
        lateinit var strip: FakeStrip

        rule.setContent {
            val list = rememberLazyListState()
            val density = LocalDensity.current
            model = remember { FakeReading(parts, ch1.id) }
            strip = remember { FakeStrip(list, model) }
            LumiTheme(ThemeChoice.Day) {
                Box(Modifier.fillMaxSize()) {
                    Scrolling(model, strip, ReaderSettings(flowIntoNext = false), speed = 0f)
                    LazyColumn(Modifier.fillMaxSize().onSizeChanged { strip.view = it }.keepsPlace(strip), list) {
                        items(strip.items, key = { it.key }) { item ->
                            Spacer(Modifier.fillMaxWidth().height(with(density) { item.section.itemPx.toDp() }))
                        }
                    }
                    Column {
                        ChapterList(model.chapters, strip.section?.chapter?.id) {
                            if (it.id != strip.section?.chapter?.id) model.jump(it)
                        }
                    }
                }
            }
        }

        rule.waitUntil(5_000) { model.sections.firstOrNull()?.ready == true && model.chapters.size == 3 }
        val firstSection = model.sections.first()
        assertFalse(firstSection.read)

        rule.onNodeWithText("Chapter 2").performClick()
        rule.waitUntil(5_000) { model.sections.any { it.chapter.id == ch2.id && it.ready } }
        rule.waitForIdle()
        runBlocking { delay(300) }

        assertFalse("picking Chapter 2 from the list must not mark Chapter 1 read", firstSection.read)
        assertFalse("database must keep Chapter 1 unread", runBlocking { parts.database.chapters().get(ch1.id)!! }.read)
        val ch2Section = model.sections.find { it.chapter.id == ch2.id }
        assertNotNull(ch2Section)
        assertNotNull("picking Chapter 2 from the list should resume its saved place", ch2Section?.startAt)
    }

    @Test fun nextButtonStillMarksCurrentChapterRead() {
        val (ch1, ch2) = runBlocking {
            seedChapters(
                Chapter(seriesId = 0, url = "/1", name = "Chapter 1", number = 1f),
                Chapter(seriesId = 0, url = "/2", name = "Chapter 2", number = 2f),
            )
        }
        lateinit var model: FakeReading
        lateinit var strip: FakeStrip

        rule.setContent {
            val list = rememberLazyListState()
            val density = LocalDensity.current
            model = remember { FakeReading(parts, ch1.id) }
            strip = remember { FakeStrip(list, model) }
            LumiTheme(ThemeChoice.Day) {
                Box(Modifier.fillMaxSize()) {
                    Scrolling(model, strip, ReaderSettings(flowIntoNext = false), speed = 0f)
                    LazyColumn(Modifier.fillMaxSize().onSizeChanged { strip.view = it }.keepsPlace(strip), list) {
                        items(strip.items, key = { it.key }) { item ->
                            Spacer(Modifier.fillMaxWidth().height(with(density) { item.section.itemPx.toDp() }))
                        }
                    }
                    Box(Modifier.align(Alignment.BottomCenter)) {
                        BottomBar(model, strip.section ?: model.sections.firstOrNull()) {}
                    }
                }
            }
        }

        rule.waitUntil(5_000) { model.sections.firstOrNull()?.ready == true && model.chapters.size == 2 }
        rule.onNodeWithContentDescription("Next:", substring = true).performClick()
        rule.waitUntil(5_000) { model.sections.any { it.chapter.id == ch2.id && it.ready } }
        rule.waitForIdle()
        runBlocking { delay(300) }

        assertTrue("tapping Next should still mark Chapter 1 as read", runBlocking { parts.database.chapters().get(ch1.id)!! }.read)
    }

    /** One that is there at once leaves no moment for the list to start again by itself. */
    @Test fun aChapterPickedFromTheListOpensAtItsTop() {
        val (ch1, ch2) = runBlocking {
            seedChapters(
                Chapter(seriesId = 0, url = "/1", name = "Chapter 1", number = 1f),
                Chapter(seriesId = 0, url = "/2", name = "Chapter 2", number = 2f),
            )
        }
        lateinit var model: FakeReading
        lateinit var strip: FakeStrip
        lateinit var listState: LazyListState

        rule.setContent {
            listState = rememberLazyListState()
            val density = LocalDensity.current
            model = remember { FakeReading(parts, ch1.id, mapOf(ch1.id to 80, ch2.id to 30)) }
            strip = remember { FakeStrip(listState, model) }
            LumiTheme(ThemeChoice.Day) {
                Box(Modifier.fillMaxSize()) {
                    Scrolling(model, strip, ReaderSettings(flowIntoNext = false), speed = 0f)
                    LazyColumn(Modifier.fillMaxSize().onSizeChanged { strip.view = it }.keepsPlace(strip), listState) {
                        items(strip.items, key = { it.key }) { item ->
                            Spacer(Modifier.fillMaxWidth().height(with(density) { item.section.itemPx.toDp() }))
                        }
                    }
                }
            }
        }

        rule.waitUntil(5_000) { model.sections.firstOrNull()?.ready == true && model.chapters.size == 2 }
        // Scroll halfway down Chapter 1 (item 40 of 80).
        rule.runOnUiThread { listState.requestScrollToItem(40, 0) }
        rule.waitForIdle()
        assertEquals(40, listState.firstVisibleItemIndex)

        // Pick unread Chapter 2 (30 items) from the chapter list!
        rule.runOnUiThread { model.jump(ch2) }
        rule.waitUntil(5_000) { model.sections.singleOrNull()?.chapter?.id == ch2.id && model.sections.single().ready }
        rule.waitForIdle()
        runBlocking { delay(300) }

        val landed = listState.firstVisibleItemIndex
        val ch2Db = runBlocking { parts.database.chapters().get(ch2.id)!! }
        assertEquals("jumping to unread Chapter 2 must open at index 0, not index $landed", 0, landed)
        assertFalse("jumping to unread Chapter 2 must NOT mark it read immediately!", ch2Db.read)
    }
}
