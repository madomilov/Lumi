package app.lumi.reader

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.lumi.AppParts
import app.lumi.data.Chapter
import app.lumi.data.DownloadState
import app.lumi.data.Series
import app.lumi.lumi
import app.lumi.ui.LocalShell
import app.lumi.ui.Shell
import app.lumi.ui.theme.LumiTheme
import app.lumi.ui.theme.ThemeChoice
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Android closes Lumi while someone is reading, and they come back to it. */
@RunWith(AndroidJUnit4::class)
class ComingBackTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val parts: AppParts get() = InstrumentationRegistry.getInstrumentation().targetContext.lumi
    private var series = 0L

    @After fun tidy() {
        runBlocking {
            parts.database.chapters().of(series).forEach { parts.pages.downloadFolder(it).deleteRecursively() }
            parts.database.series().delete(series)
        }
    }

    /** Two chapters of two pages each, on the phone. */
    private fun chapters(): List<Chapter> = runBlocking {
        val db = parts.database
        series = db.series().insert(Series(sourceId = 998, url = "/back-${System.nanoTime()}", title = "Coming Back", inLibrary = true))
        db.chapters().insert((1..2).map { Chapter(seriesId = series, url = "/$it", name = "Chapter $it", number = it.toFloat(), position = it) })
        db.chapters().of(series).onEach { c ->
            val folder = parts.pages.downloadFolder(c).apply { mkdirs() }
            repeat(2) { i -> File(folder, "%04d".format(i)).outputStream().use { Bitmap.createBitmap(400, 3000, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) } }
            db.chapters().setDownload(c.id, DownloadState.Done, folder.listFiles()!!.sumOf { it.length() })
        }
    }

    private fun waitFor(text: String) = rule.waitUntil(10_000) { rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    /** Opens the first one and goes on to the second. */
    private fun open(tester: StateRestorationTester, one: Chapter) {
        tester.setContent {
            val nav = rememberNavController()
            // Gone with the process, unlike what's saved.
            val models = remember { object : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() } }
            CompositionLocalProvider(LocalShell provides remember { Shell(nav) }, LocalViewModelStoreOwner provides models) {
                LumiTheme(ThemeChoice.Day) { ReaderScreen(one.id) }
            }
        }
        waitFor("1 of 2")
        rule.onNodeWithContentDescription("Next:", substring = true).performClick()
        waitFor("2 of 2")
        rule.waitForIdle()
    }

    @Test fun theChapterOnScreenIsTheOneThatComesBack() {
        val tester = StateRestorationTester(rule)
        open(tester, chapters().first())
        tester.emulateSavedInstanceStateRestore()
        waitFor("2 of 2")
    }

    @Test fun aChapterThatGotAnotherAddressComesBackToo() {
        val (one, two) = chapters()
        val tester = StateRestorationTester(rule)
        open(tester, one)
        // As a refresh does it: a new entry takes the place of the old one.
        val new = runBlocking {
            val db = parts.database.chapters()
            db.delete(listOf(two.id))
            db.insert(listOf(two.copy(id = 0, url = "/new2"))).single().also { parts.pages.downloadFolder(two).copyRecursively(parts.pages.downloadFolder(two.copy(id = it))) }
        }
        check(new != two.id)
        rule.waitForIdle()
        tester.emulateSavedInstanceStateRestore()
        waitFor("2 of 2")
        parts.pages.downloadFolder(two).deleteRecursively()
    }
}
