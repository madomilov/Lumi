package app.lumi.reader

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.lumi.AppParts
import app.lumi.data.Chapter
import app.lumi.data.ReaderSettings
import app.lumi.data.Series
import app.lumi.lumi
import app.lumi.ui.theme.LumiTheme
import app.lumi.ui.theme.ThemeChoice
import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Cancelled series are ended and must not promise future chapter alerts at the end of their last chapter. */
@RunWith(AndroidJUnit4::class)
class CancelledSeriesEndTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val parts: AppParts get() = InstrumentationRegistry.getInstrumentation().targetContext.lumi
    private var seriesId: Long? = null

    @After fun tidy() {
        runBlocking { seriesId?.let { parts.database.series().delete(it) } }
    }

    private class ReadySection(chapter: Chapter, scope: CoroutineScope) : OpenChapter(chapter, scope) {
        override var ready by mutableStateOf(true)
        override val complete = true
        override val onPhone = true
        override val height = 100f
        override fun placeAt(y: Float) = Place(0, 0f)
    }

    private class StubReading(parts: AppParts, first: Long) : Reading<ReadySection>(parts, first) {
        init { start() }
        override fun make(chapter: Chapter, scope: CoroutineScope) = ReadySection(chapter, scope)
        override suspend fun CoroutineScope.fill(section: ReadySection, resume: Boolean) { section.ready = true }
    }

    @Test fun cancelledSeriesEndOfChapterDoesNotPromiseFutureAlerts() {
        val chId = runBlocking {
            val sId = parts.database.series().insert(
                Series(
                    sourceId = 997L, url = "/cancelled-${System.nanoTime()}", title = "Cut Short",
                    status = SManga.CANCELLED, inLibrary = true, alerts = false, novel = true,
                ),
            )
            seriesId = sId
            parts.database.chapters().insert(
                listOf(Chapter(seriesId = sId, url = "/1", name = "Chapter 1", number = 1f, read = true)),
            ).single()
        }

        lateinit var model: StubReading
        rule.setContent {
            model = remember { StubReading(parts, chId) }
            LumiTheme(ThemeChoice.Day) {
                model.sections.firstOrNull()?.let { section ->
                    EndOfChapter(model, section, ReaderSettings()) {}
                }
            }
        }

        rule.waitUntil(5_000) { model.series != null && model.sections.isNotEmpty() }
        rule.waitForIdle()

        rule.onNodeWithText("You're caught up").assertDoesNotExist()
        rule.onNodeWithText("Tell me about new chapters").assertDoesNotExist()
        rule.onNodeWithText("You finished it").assertExists()
    }
}
