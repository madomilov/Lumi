package app.lumi.reader

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.lumi.AppParts
import app.lumi.data.Chapter
import app.lumi.data.ReaderSettings
import app.lumi.data.Series
import app.lumi.lumi
import app.lumi.ui.theme.Ink
import app.lumi.ui.theme.LumiTheme
import app.lumi.ui.theme.ThemeChoice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.roundToInt

/** What counts as read, and which place is kept, while the strip moves in every way it can. */
@RunWith(AndroidJUnit4::class)
class ReadingPlaceTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val parts: AppParts get() = InstrumentationRegistry.getInstrumentation().targetContext.lumi
    private val createdSeries = mutableListOf<Long>()

    @After fun tidy() = runBlocking {
        createdSeries.forEach { parts.database.series().delete(it) }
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

    private class FakeReading(parts: AppParts, first: Long, val count: Int) : Reading<FakeSection>(parts, first) {
        init { start() }
        override fun make(chapter: Chapter, scope: CoroutineScope) = FakeSection(chapter, scope, count)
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
            Series(sourceId = 999L, url = "/mark-test-${System.nanoTime()}", title = "Test Novel", inLibrary = true, novel = true),
        )
        createdSeries += seriesId
        val ids = parts.database.chapters().insert(chapters.mapIndexed { i, c -> c.copy(seriesId = seriesId, position = i) })
        return ids.map { parts.database.chapters().get(it)!! }
    }

    private lateinit var model: FakeReading
    private lateinit var strip: FakeStrip

    /** Opens the first of [chapters] in a strip without pictures, [count] parts long. */
    private fun read(vararg chapters: Chapter, count: Int = 40, speed: Float = 0f): Chapter {
        val first = runBlocking { seedChapters(*chapters) }.first()
        rule.setContent {
            val list = rememberLazyListState()
            val density = LocalDensity.current
            model = remember { FakeReading(parts, first.id, count) }
            strip = remember { FakeStrip(list, model) }
            LumiTheme(ThemeChoice.Day) {
                Box(Modifier.fillMaxSize()) {
                    Scrolling(model, strip, ReaderSettings(flowIntoNext = false), speed)
                    LazyColumn(Modifier.fillMaxSize().onSizeChanged { strip.view = it }.keepsPlace(strip), list) {
                        items(strip.items, key = { it.key }) { item ->
                            Spacer(Modifier.fillMaxWidth().height(with(density) { item.section.itemPx.toDp() }))
                        }
                    }
                    model.sections.firstOrNull()?.takeIf { it.ready }?.let { section ->
                        ChapterMap(strip, section, Color.White, Ink, shape = { room -> Size(40.dp.toPx(), room) }, modifier = Modifier.align(Alignment.TopEnd)) {}
                    }
                }
            }
        }
        rule.waitUntil(5_000) { model.sections.firstOrNull()?.ready == true && strip.view.height > 0 }
        return first
    }

    private fun saved(chapter: Chapter) = runBlocking { parts.database.chapters().get(chapter.id)!! }
    private val chapter = Chapter(seriesId = 0, url = "/1", name = "Chapter 1", number = 1f)

    @Test fun lookingAtTheEndWithTheMapIsNotReadingIt() {
        val c = read(chapter)
        val section = model.sections.first()
        rule.runOnIdle { strip.goTo(section, section.height * .35f) }
        rule.waitForIdle()
        val map = rule.onNodeWithContentDescription("Position in chapter")
        map.performTouchInput { down(center); moveTo(Offset(centerX, bottom - 2f)) }
        rule.waitForIdle()
        map.performTouchInput { moveTo(center); up() }
        // The place where it was let go is kept.
        rule.waitUntil(5_000) { saved(c).progress in .3f.. .7f }
        rule.waitForIdle()
        assertFalse(section.read)
        assertFalse(saved(c).read)
    }

    @Test fun lettingGoOfTheMapAtTheEndIsReadingIt() {
        val c = read(chapter)
        rule.onNodeWithContentDescription("Position in chapter").performTouchInput { down(center); moveTo(Offset(centerX, bottom - 2f)); up() }
        rule.waitUntil(5_000) { saved(c).read }
    }

    @Test fun theFirstScreensOfAVeryLongChapterAreKept() {
        val c = read(chapter, count = 6_000)
        rule.runOnIdle { strip.goTo(model.sections.first(), 30.5f * 180f) }
        rule.waitUntil(5_000) { saved(c).started }
        assertTrue("less than a hundredth", saved(c).progress < .01f)
        assertEquals(30, saved(c).page)
    }

    @Test fun openingAChapterIsNotStartingIt() {
        val c = read(chapter)
        rule.mainClock.advanceTimeBy(2_000)
        runBlocking { delay(500) }
        assertFalse(saved(c).started)
    }

    @Test fun scrollingByItselfKeepsThePlaceOnTheWay() {
        val c = read(chapter, count = 2_000, speed = 200f)
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { model.auto = true }
        val until = System.currentTimeMillis() + 9_000
        while (!saved(c).started && System.currentTimeMillis() < until) { rule.mainClock.advanceTimeBy(100); Thread.sleep(20) }
        assertTrue("still scrolling", model.auto)
        assertTrue(saved(c).started)
    }
}
