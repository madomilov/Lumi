package app.lumi.reader

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.lumi.data.*
import app.lumi.lumi
import app.lumi.ui.theme.LumiTheme
import app.lumi.ui.theme.ThemeChoice
import kotlinx.coroutines.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File

/** The exact place in a comic with tall pages, and with a page that got lost on the phone. */
@RunWith(AndroidJUnit4::class)
class ExactPlaceTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val parts = InstrumentationRegistry.getInstrumentation().targetContext.lumi
    private val db = parts.database
    private var sid = 0L
    private lateinit var strip: PageStrip
    private lateinit var model: ReaderModel

    private fun png(h: Int): ByteArray = ByteArrayOutputStream().also { out ->
        val b = Bitmap.createBitmap(256, h, Bitmap.Config.ARGB_8888)
        b.eraseColor(0xff447799.toInt())
        check(b.compress(Bitmap.CompressFormat.PNG, 100, out))
        b.recycle()
    }.toByteArray()

    private var cid = 0L
    private fun start(missing: Boolean, atEnd: Boolean = false) {
        val bytes = png(if (missing) 640 else 4096)
        val count = if (atEnd) 6 else if (missing) 14 else 80
        runBlocking {
            sid = db.series().insert(Series(sourceId=789123L,url="/reader"+System.nanoTime(),title="Tall comic",
                inLibrary=true,pinned=true,bannerCheckedAt=System.currentTimeMillis()))
            cid = db.chapters().insert(listOf(Chapter(seriesId=sid,url="/1",name="Chapter 1",number=1f,
                download=DownloadState.Done,bytes=count*bytes.size.toLong()))).single()
            val c = db.chapters().get(cid)!!
            val dir = parts.pages.downloadFolder(c).apply { mkdirs() }
            repeat(count) { i -> File(dir,"%04d".format(i)).writeBytes(if (atEnd && i == count - 1) png(72) else bytes) }
            db.chapters().setDownload(cid, DownloadState.Done, dir.listFiles()!!.sumOf { it.length() })
            if (missing) {
                parts.library.savePlace(c, 4, .67f, .35f)
                check(File(dir,"0004").delete())
            }
        }
        val prefs = ReaderSettings(flowIntoNext=false)
        rule.setContent {
            model = viewModel { ReaderModel(parts, cid) }
            val list = rememberLazyListState()
            strip = remember { PageStrip(list, model) }
            LumiTheme(ThemeChoice.Day) {
                Strip(model, strip, prefs) { s -> EndOfChapter(model,s,prefs) {} }
            }
        }
        rule.waitUntil(15000) {
            strip.width > 0 && model.sections.firstOrNull()?.let { it.images.size == count - (if (missing) 1 else 0) && it.startAt == null } == true
        }
        rule.waitForIdle()
    }

    private fun saved() = runBlocking { db.chapters().get(cid)!! }

    @After fun tidy() = runBlocking<Unit> {
        if (sid != 0L) {
            db.series().delete(sid)
            File(parts.app.filesDir,"chapters/$sid").deleteRecursively()
        }
    }

    @Test fun severalScreensOfOneTallPageAreAPlace() {
        start(false)
        rule.runOnIdle { strip.goTo(model.sections.first(), strip.screen * 2f) }
        rule.waitForIdle()
        rule.runOnIdle {
            val p = strip.now!!
            check(p.section.placeAt(p.y).page == 0 && strip.progress(p) > 0 && strip.progress(p) < .01f)
        }
        rule.waitUntil(5000) { saved().pageOffset > .05f }
        val c = saved()
        assertTrue("after scrolling two screens page=${c.page} offset=${c.pageOffset} progress=${c.progress}", c.started)
    }

    @Test fun aLostPageKeepsTheExactPlaceUntilSomeoneScrolls() {
        start(true)
        rule.runOnIdle {
            check(model.sections.first().pages!!.pages[4].state.value is PageState.Failed)
        }
        // No gestures. Wait out the 400ms idle save, checking the DB even if no layout changes arrive.
        rule.mainClock.advanceTimeBy(1500)
        runBlocking { delay(800) }
        val c = saved()
        assertTrue("untouched failed resume became page=${c.page} offset=${c.pageOffset}, read=${c.read}",
            !c.read && c.page == 4 && kotlin.math.abs(c.pageOffset-.67f) < .01f)
        // Someone who scrolls from there has a new place.
        rule.runOnIdle { runBlocking { strip.list.scroll { scrollBy(strip.view.height * 2f) } } }
        rule.waitUntil(5000) { saved().page > 4 }
    }

    /** After the lost page there's only a short one, so all that's left is on the screen from the start. */
    @Test fun aLostPageNearTheEndIsNotTheEnd() {
        start(missing = true, atEnd = true)
        rule.runOnIdle {
            val s = model.sections.first()
            check(s.pages!!.pages[4].state.value is PageState.Failed && s.complete)
            check(strip.screen > 560f / 412f + 72f / 256f) { "Use portrait" }
        }
        rule.mainClock.advanceTimeBy(1500)
        runBlocking { delay(800) }
        val c = saved()
        assertTrue("page=${c.page} offset=${c.pageOffset}, read=${c.read}", !c.read && c.page == 4 && kotlin.math.abs(c.pageOffset - .67f) < .01f)
        // Someone who moves it has seen the end.
        rule.runOnIdle { runBlocking { strip.list.scroll { scrollBy(-20f) }; strip.list.scroll { scrollBy(60f) } } }
        rule.waitUntil(5000) { saved().read }
    }

    @Test fun aPageThatCameAfterAllShowsTheExactPlace() {
        start(true)
        val file = File(parts.app.cacheDir, "page-${System.nanoTime()}.png").apply { writeBytes(png(640)) }
        try {
            // As "Try again" does it once the page is there.
            rule.runOnIdle { runBlocking { model.sections.first().images[4] = PageImage.read(4, file) } }
            rule.waitForIdle()
            rule.runOnIdle {
                val at = model.sections.first().placeAt(strip.now!!.y)
                assertTrue("page=${at.page} offset=${at.offset}", at.page == 4 && kotlin.math.abs(at.offset - .67f) < .02f)
            }
            rule.mainClock.advanceTimeBy(1500)
            runBlocking { delay(800) }
            val c = saved()
            assertTrue("saved page=${c.page} offset=${c.pageOffset}", c.page == 4 && kotlin.math.abs(c.pageOffset - .67f) < .02f)
        } finally { file.delete() }
    }
}
