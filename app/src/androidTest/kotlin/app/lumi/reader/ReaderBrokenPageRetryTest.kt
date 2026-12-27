package app.lumi.reader

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.lumi.data.PageState
import app.lumi.engine.Plugin
import app.lumi.lumi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** A page that can't be shown is loaded again when the user asks, and then it's really there. */
@RunWith(AndroidJUnit4::class)
class ReaderBrokenPageRetryTest {
    private val here = InstrumentationRegistry.getInstrumentation()
    private val parts get() = here.targetContext.lumi
    private var seriesId: Long? = null
    private var chapterId: Long? = null

    @After fun tidy() {
        runBlocking {
            seriesId?.let { parts.database.series().delete(it) }
            chapterId?.let { File(here.targetContext.cacheDir, "pages/$it").deleteRecursively() }
        }
    }

    @Test fun retryingABrokenOnlinePagePopulatesSectionImage() = runBlocking {
        parts.sources.plugins.filterNotNull().first()
        val plugin = parts.sources.add(parts.sources.inspect(here.context.assets.open("lib14-debug.apk"))) as Plugin.Ready
        val source = plugin.sources.first()
        val manga = source.getPopularManga(1).mangas.first()

        val sId = parts.library.open(source, manga)
        seriesId = sId
        parts.library.refresh(sId)
        val ch = parts.library.chaptersOnce(sId).first()
        chapterId = ch.id

        // Plant a non-image file in the page cache (exact state left by PageStore.fetch() on an HTML 200 error).
        val cached = File(here.targetContext.cacheDir, "pages/${ch.id}/0000").apply {
            parentFile!!.mkdirs()
            writeText("<html><body>Access denied</body></html>")
        }
        assertTrue(cached.length() > 0)

        val model = withContext(Dispatchers.Main) { ReaderModel(parts, ch.id) }
        try {
            // Wait for ReaderModel.fill() to open the chapter and hit PageImage.read failure -> PageState.Failed.
            val deadline1 = System.currentTimeMillis() + 10_000
            while (System.currentTimeMillis() < deadline1) {
                val p0 = withContext(Dispatchers.Main) { model.sections.firstOrNull()?.pages?.pages?.firstOrNull() }
                if (p0?.state?.value is PageState.Failed) break
                delay(50)
            }
            val section = withContext(Dispatchers.Main) { model.sections.first() }
            val page0 = section.pages!!.pages.first()
            assertTrue("sanity: page 0 should enter Failed state on corrupt cached file", page0.state.value is PageState.Failed)

            // User taps "Try again" -> fetches the real valid page from lib14.
            withContext(Dispatchers.Main) { model.retry(section, 0) }
            val deadline2 = System.currentTimeMillis() + 10_000
            while (System.currentTimeMillis() < deadline2 && page0.state.value !is PageState.Ready) delay(50)
            assertTrue("sanity: retry should download a valid page and reach Ready", page0.state.value is PageState.Ready)

            // Give any image-reading coroutine time to populate section.images[0].
            delay(500)
            val image = withContext(Dispatchers.Main) { section.images[0] }
            assertNotNull("after retry reaches Ready, section.images[0] must be populated instead of staying null", image)
        } finally {
            withContext(Dispatchers.Main) {
                model.sections.toList().forEach { it.close() }
            }
        }
    }
}
