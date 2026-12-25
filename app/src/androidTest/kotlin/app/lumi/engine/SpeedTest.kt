package app.lumi.engine

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.lumi.data.LibraryRepository
import app.lumi.data.LumiDatabase
import app.lumi.data.PageStore
import app.lumi.lumi
import coil3.ImageLoader
import coil3.request.ImageRequest
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.network.interceptor.rateLimit
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.seconds

/**
 * How long the user waits for the chapters of a series, on a source like most real ones: it allows two
 * requests a second, counts covers and pages too, and refuses to load one series twice at the same time.
 */
@RunWith(AndroidJUnit4::class)
class SpeedTest {
    private val app: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val root = File(app.cacheDir, "speed-test").apply { deleteRecursively() }
    private val context = object : ContextWrapper(app) {
        override fun getFilesDir() = File(root, "files").apply { mkdirs() }
        override fun getCacheDir() = File(root, "cache").apply { mkdirs() }
        override fun getApplicationContext(): Context = this
    }
    private val db = Room.inMemoryDatabaseBuilder(app, LumiDatabase::class.java).build()
    private val source = StrictSource()
    private val turns = Turns()
    private val library = LibraryRepository(db, { source }, { _, _ -> false }, turns)
    private val pages = PageStore(context, db, { source }, turns) { _, url -> app.lumi.network.picture(source, url) }
    private val covers = ImageLoader.Builder(app).components { add(SourceImage.Factory(app.lumi.network, { source }, turns)) }.diskCache(null).memoryCache(null).build()

    @After fun tidy() {
        db.close()
        root.deleteRecursively()
    }

    private fun loadCovers(n: Int, from: Int = 0) = repeat(n) { i ->
        covers.enqueue(ImageRequest.Builder(app).data(SourceImage(source.id, "${source.baseUrl}/cover/${from + i}.png")).build())
    }

    /** From the tap on Add until the chapters are there. Times differ per phone, so what's checked is how many requests went ahead. */
    private suspend fun chaptersOf(n: Int, mostAhead: Int = 0): Long {
        val start = SystemClock.elapsedRealtime()
        val before = source.asked.size
        val id = library.open(source, source.series(n))
        coroutineScope {
            val load = launch { library.refresh(id) }
            library.chapters(id).first { it.isNotEmpty() }
            val time = SystemClock.elapsedRealtime() - start
            val ahead = source.asked.indexOf("/series/$n/chapters") - before
            assertTrue("$ahead requests went ahead of the chapters", ahead <= mostAhead)
            load.join()
            return@coroutineScope time
        }.let { return it }
    }

    private fun report(what: String, ms: Long) = Log.i(TAG, "$what: $ms ms")

    @Test fun nothingElseGoingOn() = runBlocking<Unit> { report("nothing else going on", chaptersOf(1)) }

    @Test fun whileTheCoversOfASearchLoad() = runBlocking<Unit> {
        source.getSearchManga(1, "a", FilterList())
        loadCovers(12)
        delay(300)
        report("while 12 covers load", chaptersOf(2, mostAhead = 3))
    }

    @Test fun whileAnotherSeriesDownloads() = runBlocking<Unit> {
        val other = library.open(source, source.series(3))
        library.refresh(other)
        library.add(other)
        val chapter = library.chaptersOnce(other).first()
        val download = launch(Dispatchers.IO) { pages.download(chapter) {} }
        delay(3_000)
        report("while a chapter downloads", chaptersOf(4, mostAhead = 2))
        download.cancel()
    }

    @Test fun whenThePageIsStillLoading() = runBlocking<Unit> {
        val id = library.open(source, source.series(5))
        val start = SystemClock.elapsedRealtime()
        val page = async { runCatching { library.refresh(id) } }
        delay(100)
        val sheet = async { runCatching { library.refresh(id) } }
        val problem = page.await().exceptionOrNull() ?: sheet.await().exceptionOrNull()
        report("page and sheet together", SystemClock.elapsedRealtime() - start)
        assertNull(problem)
        assertEquals("one request for both", 1, source.asked.count { it == "/series/5/chapters" })
        assertTrue(library.chaptersOnce(id).isNotEmpty())
    }

    @Test fun theDetailsComeAfterTheChapters() = runBlocking<Unit> {
        val id = library.open(source, source.series(6))
        library.refresh(id)
        val series = library.series(id).first()!!
        assertEquals("Someone", series.author)
        assertEquals("About 6", series.description)
        assertTrue(series.checkedAt > 0)
        library.refreshIfOld(id)
        assertEquals("it was just loaded, so it isn't asked again", 1, source.asked.count { it == "/series/6/chapters" })
    }

    @Test fun whatWasLookedAtTodayStays() = runBlocking<Unit> {
        val first = library.open(source, source.series(7))
        library.refresh(first)
        library.open(source, source.series(8))
        assertEquals(first, library.open(source, source.series(7)))
        assertTrue(library.chaptersOnce(first).isNotEmpty())
    }

    @Test fun aVeryLongSeries() = runBlocking<Unit> { report("2,000 chapters", chaptersOf(2_000)) }

    private companion object {
        const val TAG = "LumiSpeed"
    }
}

/** Details and chapters are two requests, like on many sites. Series n has n chapters, but at least 40. */
private class StrictSource : HttpSource() {
    override val name = "Strict"
    override val lang = "en"
    override val baseUrl = "https://strict.test"
    override val supportsLatest = true
    val asked: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val updating = AtomicBoolean()

    private val image = ByteArrayOutputStream().also { Bitmap.createBitmap(80, 120, Bitmap.Config.RGB_565).compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()

    override val client: OkHttpClient = network.client.newBuilder().rateLimit(2, 1.seconds).addInterceptor(
        Interceptor { chain ->
            val path = chain.request().url.encodedPath
            asked += path
            Thread.sleep(250)
            val isImage = path.startsWith("/cover") || path.startsWith("/page")
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .networkResponse(Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK").build())
                .body(if (isImage) image.toResponseBody("image/png".toMediaType()) else "ok".toResponseBody("text/html".toMediaType())).build()
        },
    ).build()

    private suspend fun ask(path: String) = client.newCall(GET(baseUrl + path, headers)).awaitSuccess().close()

    fun series(n: Int) = SManga.create().apply { url = "/series/$n"; title = "Series $n"; thumbnail_url = "$baseUrl/cover/$n.png" }

    override suspend fun getPopularManga(page: Int) = getSearchManga(page, "", FilterList())
    override suspend fun getLatestUpdates(page: Int) = getSearchManga(page, "", FilterList())
    override suspend fun getSearchManga(page: Int, query: String, filters: FilterList): MangasPage {
        ask("/search")
        return MangasPage((1..12).map(::series), false)
    }

    override suspend fun getMangaUpdate(manga: SManga, chapters: List<SChapter>, fetchDetails: Boolean, fetchChapters: Boolean): SMangaUpdate {
        check(updating.compareAndSet(false, true)) { "getMangaUpdate must not be called concurrently for same manga" }
        try {
            val n = manga.url.substringAfterLast('/').toInt()
            if (fetchDetails) {
                ask("${manga.url}/details")
                manga.author = "Someone"
                manga.description = "About $n"
            }
            if (fetchChapters) ask("${manga.url}/chapters")
            val found = if (!fetchChapters) chapters else (maxOf(n, 40) downTo 1).map { c ->
                SChapter.create().apply { url = "/read/$n/$c"; name = "Chapter $c"; chapter_number = c.toFloat(); date_upload = 1_700_000_000_000 + c * 86_400_000L }
            }
            return SMangaUpdate(manga, found)
        } finally {
            updating.set(false)
        }
    }

    override suspend fun getPageList(chapter: SChapter): List<Page> {
        ask(chapter.url)
        return (0 until 40).map { Page(it, imageUrl = "$baseUrl/page${chapter.url}/$it.png") }
    }
}
