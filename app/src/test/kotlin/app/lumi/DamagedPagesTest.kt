package app.lumi

import android.app.Application
import android.graphics.Bitmap
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.lumi.data.Chapter
import app.lumi.data.DownloadState
import app.lumi.data.LumiDatabase
import app.lumi.data.PageState
import app.lumi.data.PageStore
import app.lumi.data.Series
import app.lumi.engine.Turns
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.runBlocking
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

/** Pages that a site sends wrong, or that get lost on the phone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class DamagedPagesTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val db = Room.inMemoryDatabaseBuilder(app, LumiDatabase::class.java).build()

    private fun png(width: Int): ByteArray = ByteArrayOutputStream().also { out ->
        Bitmap.createBitmap(width, 16, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, out)
    }.toByteArray()
    private val validPng = png(16)
    private val otherPng = png(300)

    private class FlakyImageSource(var png: ByteArray) : HttpSource() {
        @Volatile var returnHtml = true
        override val id = 77L
        override val name = "Flaky"
        override val lang = "en"
        override val supportsLatest = false
        override val baseUrl = "https://flaky.example"
        override fun headersBuilder() = Headers.Builder()
        override val client: OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
            val body = if (returnHtml) "<html><body>Access denied</body></html>".toResponseBody("text/html".toMediaType())
            else png.toResponseBody("image/png".toMediaType())
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_2).code(200).message("OK").body(body).build()
        }.build()

        var count = 1
        var offline = false
        var lists = 0
        override suspend fun getPageList(chapter: SChapter): List<Page> {
            lists++
            if (offline) throw IOException("No internet")
            return List(count) { Page(it, imageUrl = "$baseUrl/page$it.png") }
        }
    }

    @After fun tidy() {
        db.close()
        File(app.cacheDir, "pages").deleteRecursively()
        File(app.filesDir, "chapters").deleteRecursively()
    }

    private suspend fun seedChapter(): Chapter {
        val seriesId = db.series().insert(Series(sourceId = 77L, url = "/s", title = "Flaky Series", inLibrary = true))
        val id = db.chapters().insert(listOf(Chapter(seriesId = seriesId, url = "/c1", name = "Chapter 1", number = 1f))).single()
        return db.chapters().get(id)!!
    }

    @Test fun aWrongPageFromReadingDoesNotSpoilTheDownload() = runBlocking {
        val source = FlakyImageSource(validPng)
        val pages = PageStore(app, db, { source }, Turns()) { _, _ -> error("unused") }
        val chapter = seedChapter()

        source.returnHtml = true
        val online = pages.open(chapter.id)
        online.pages.single().load()

        source.returnHtml = false

        val bytes = pages.download(chapter) {}
        assertTrue("downloaded valid page should have bytes > 0", bytes > 0L)
    }

    @Test fun aWebPageIsNotAPage() = runBlocking {
        val source = FlakyImageSource(validPng).apply { returnHtml = true }
        val pages = PageStore(app, db, { source }, Turns()) { _, _ -> error("unused") }
        val chapter = seedChapter()

        val page = pages.open(chapter.id).pages.single()
        page.load()

        assertTrue(
            "HTML 200 response should fail instead of being cached as Ready (was ${page.state.value})",
            page.state.value is PageState.Failed,
        )
    }

    /** A chapter of five pages, on the phone. */
    private class OnPhone(val pages: PageStore, val source: FlakyImageSource, val chapter: Chapter) {
        val folder = pages.downloadFolder(chapter)
        fun file(page: Int) = File(folder, "000$page")
    }

    private suspend fun onPhone(first: ByteArray = validPng): OnPhone {
        val source = FlakyImageSource(first).apply { returnHtml = false; count = 5 }
        val pages = PageStore(app, db, { source }, Turns()) { _, _ -> error("unused") }
        val chapter = seedChapter()
        db.chapters().setDownload(chapter.id, DownloadState.Done, pages.download(chapter) {})
        source.lists = 0
        return OnPhone(pages, source, db.chapters().get(chapter.id)!!)
    }

    @Test fun aWholeChapterNeverAsksItsSource() = runBlocking {
        val it = onPhone()
        val open = it.pages.open(it.chapter.id)
        assertTrue(open.onPhone)
        assertEquals(5, open.pages.count { p -> p.state.value is PageState.Ready })
        assertEquals(0, it.source.lists)
    }

    @Test fun aLostPageIsLoadedAgain() = runBlocking {
        val it = onPhone()
        it.file(2).delete()
        val open = it.pages.open(it.chapter.id)
        assertEquals(5, open.pages.size)
        assertFalse(open.pages[2].state.value is PageState.Ready)
        open.pages[2].load()
        assertTrue(open.pages[2].state.value is PageState.Ready)
        assertTrue(it.pages.open(it.chapter.id).onPhone)
    }

    @Test fun withoutInternetALostPageKeepsItsPlace() = runBlocking {
        val it = onPhone()
        it.source.offline = true
        it.file(2).delete()
        val open = it.pages.open(it.chapter.id)
        assertEquals(listOf(2), open.pages.filter { p -> p.state.value is PageState.Failed }.map { p -> p.index })
        assertEquals("0003", (open.pages[3].state.value as PageState.Ready).file.name)
        // It works once there's internet again.
        it.source.offline = false
        open.pages[2].load()
        assertTrue(open.pages[2].state.value is PageState.Ready)
    }

    @Test fun withoutInternetALostLastPageIsMissed() = runBlocking {
        val it = onPhone()
        it.source.offline = true
        it.file(4).delete()
        val open = it.pages.open(it.chapter.id)
        assertEquals("the chapter isn't over after page 4", 5, open.pages.size)
        assertTrue(open.pages.last().state.value is PageState.Failed)
    }

    @Test fun aDamagedPageIsLoadedAgainAndThenTheChapterIsWhole() = runBlocking {
        val it = onPhone()
        // As long as the real one, so only opening it shows that something is wrong.
        it.file(1).writeBytes(ByteArray(validPng.size))
        val page = it.pages.open(it.chapter.id).pages[1]
        page.broken(IOException("It isn't an image that Lumi can open."))
        it.source.png = otherPng
        page.load()
        assertTrue(page.state.value is PageState.Ready)
        assertEquals(otherPng.size.toLong(), it.file(1).length())
        it.source.lists = 0
        assertTrue(it.pages.open(it.chapter.id).onPhone)
        assertEquals("nothing is missing", 0, it.source.lists)
    }

    private suspend fun OnPhone.withoutInternet(): List<PageState> {
        source.offline = true
        return pages.open(chapter.id).also { assertTrue(it.onPhone) }.pages.map { it.state.value }
    }

    @Test fun aPageThatGotShorterIsLoadedAgainWithoutAnExtraOne() = runBlocking {
        val it = onPhone()
        it.source.offline = true
        it.file(2).writeText("not a page")
        val page = it.pages.open(it.chapter.id).also { open -> assertEquals(5, open.pages.size) }.pages[2]
        page.broken(IOException("It isn't an image that Lumi can open."))
        it.source.offline = false
        page.load()
        assertEquals(5, it.withoutInternet().count { p -> p is PageState.Ready })
    }

    @Test fun aLostPageThatComesBackSmallerLeavesNoExtraOne() = runBlocking {
        for (offline in listOf(true, false)) {
            db.series().deleteAll()
            val it = onPhone(first = otherPng)
            it.source.offline = offline
            it.file(2).delete()
            val page = it.pages.open(it.chapter.id).pages[2]
            it.source.offline = false
            it.source.png = validPng
            page.load()
            val states = it.withoutInternet()
            assertEquals("opened without internet: $offline", listOf(5, 5), listOf(states.size, states.count { p -> p is PageState.Ready }))
        }
    }

    @Test fun aBiggerPageDoesNotHideThatTheLastOneIsLost() = runBlocking {
        val it = onPhone()
        it.source.offline = true
        it.file(2).delete()
        it.file(4).delete()
        val page = it.pages.open(it.chapter.id).pages[2]
        it.source.offline = false
        it.source.png = otherPng + ByteArray(1000)
        page.load()
        val states = it.withoutInternet()
        assertEquals(5, states.size)
        assertTrue(states.last() is PageState.Failed)
    }

    @Test fun aLostPageThatComesBackInAnotherSizeIsFine() = runBlocking {
        val it = onPhone()
        it.file(2).delete()
        it.source.png = otherPng
        it.pages.open(it.chapter.id).pages[2].load()
        it.pages.open(it.chapter.id)
        it.source.offline = true
        val open = it.pages.open(it.chapter.id)
        assertTrue(open.onPhone)
        assertEquals(5, open.pages.count { p -> p.state.value is PageState.Ready })
    }
}
