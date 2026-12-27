package app.lumi.novels

import androidx.activity.ComponentActivity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.font.FontFamily
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.lumi.data.Chapter
import app.lumi.data.DownloadState
import app.lumi.data.Series
import app.lumi.data.TextSettings
import app.lumi.lumi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Changing novel text settings while another chapter is laying out must restyle every chapter in the strip. */
@RunWith(AndroidJUnit4::class)
class TextRestyleRaceTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val parts get() = context.lumi
    private var seriesId: Long? = null

    @After fun tidy() {
        runBlocking {
            seriesId?.let { id ->
                parts.database.series().delete(id)
                File(context.filesDir, "chapters/$id").deleteRecursively()
            }
        }
    }

    @Test fun restyleDuringFlowUpdatesEveryChapter() {
        lateinit var fonts: FontFamily.Resolver
        rule.setContent { fonts = LocalFontFamilyResolver.current }
        rule.waitForIdle()

        runBlocking {
            val sId = parts.database.series().insert(
                Series(sourceId = 998L, url = "/restyle-${System.nanoTime()}", title = "Restyle Novel", inLibrary = true, novel = true),
            )
            seriesId = sId
            val ids = parts.database.chapters().insert(
                listOf(
                    Chapter(seriesId = sId, url = "/1", name = "Chapter 1", number = 1f, position = 0, download = DownloadState.Done),
                    Chapter(seriesId = sId, url = "/2", name = "Chapter 2", number = 2f, position = 1, download = DownloadState.Done),
                ),
            )
            val longHtml = buildString {
                repeat(450) { append("<p>Paragraph $it of a long chapter with enough words to make layout take noticeable time across several lines.</p>") }
            }
            val shortHtml = "<p>A short chapter that lays out almost instantly.</p>"
            File(context.filesDir, "chapters/$sId/${ids[0]}/text.html").apply { parentFile!!.mkdirs(); writeText(longHtml) }
            File(context.filesDir, "chapters/$sId/${ids[1]}/text.html").apply { parentFile!!.mkdirs(); writeText(shortHtml) }

            val look1 = Look(TextSettings(size = 16f), width = 1080, top = 120, density = 2.75f, fontScale = 1f)
            val look2 = Look(TextSettings(size = 26f), width = 1080, top = 120, density = 2.75f, fontScale = 1f)

            val model = withContext(Dispatchers.Main) { TextModel(parts, ids[0], fonts) }
            withContext(Dispatchers.Main) { model.restyle(look1) { it() } }
            val deadline1 = System.currentTimeMillis() + 10_000
            while (System.currentTimeMillis() < deadline1 && withContext(Dispatchers.Main) { model.sections.firstOrNull()?.ready != true }) delay(20)
            assertTrue("Chapter 1 should be ready", withContext(Dispatchers.Main) { model.sections.first().ready })

            val restyling = async(Dispatchers.Main) { model.restyle(look2) { it() } }
            withContext(Dispatchers.Main) { model.flow() }

            restyling.await()
            val deadline2 = System.currentTimeMillis() + 10_000
            while (System.currentTimeMillis() < deadline2 && withContext(Dispatchers.Main) { model.sections.getOrNull(1)?.ready != true }) delay(20)

            val (ch1Look, ch2Look) = withContext(Dispatchers.Main) { model.sections[0].look to model.sections[1].look }
            assertEquals("Chapter 1 should have new look", look2, ch1Look)
            assertEquals("Chapter 2 must also have new look", look2, ch2Look)
        }
    }
}
