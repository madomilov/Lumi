package app.lumi.data

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import androidx.datastore.core.DataStoreFactory
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.lumi.downloads.Downloads
import app.lumi.engine.SourceManager
import app.lumi.engine.Turns
import app.lumi.lumi
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File

/** What loads while downloads are paused, and what happens to a chapter that is deleted while it loads. */
@RunWith(AndroidJUnit4::class)
class PauseTest {
    private val app: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val root = File(app.cacheDir, "backup-safety-${System.nanoTime()}")
    private val context = object : ContextWrapper(app) {
        override fun getFilesDir() = File(root, "files").apply { mkdirs() }
        override fun getCacheDir() = File(root, "cache").apply { mkdirs() }
        override fun getExternalFilesDir(type: String?) = File(root, "outside").apply { mkdirs() }
        override fun getApplicationContext(): Context = this
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val db = Room.inMemoryDatabaseBuilder(app, LumiDatabase::class.java).build()
    private val settings = DataStoreFactory.create(LumiSettingsSerializer, scope = scope) { File(root, "settings.json") }
    private val validPng: ByteArray = ByteArrayOutputStream().also { out ->
        Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, out)
    }.toByteArray()

    private inner class Site(val count: Int = 1) : HttpSource() {
        /** The second page is asked for, and comes once [go] is done. */
        val second = CompletableDeferred<Unit>()
        val go = CompletableDeferred<Unit>()
        override val id = 99L
        override val name = "Site"
        override val lang = "en"
        override val supportsLatest = false
        override val baseUrl = "https://site.example"
        override fun headersBuilder() = Headers.Builder()
        override val client: OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
            if (chain.request().url.encodedPath == "/1.png") { second.complete(Unit); runBlocking { go.await() } }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_2).code(200).message("OK").body(validPng.toResponseBody("image/png".toMediaType())).build()
        }.build()
        override suspend fun getPageList(chapter: SChapter) = List(count) { Page(it, imageUrl = "$baseUrl/$it.png") }
    }

    @After fun tidy() {
        scope.cancel()
        db.close()
        root.deleteRecursively()
    }

    @Test fun onlyWhatTheUserAsksForLoadsDuringAPause() = runBlocking {
        val sources = SourceManager(context, settings, scope, app.lumi.novels, files = Site())
        val pages = PageStore(context, db, sources::get, Turns()) { _, _ -> error("unused") }
        val downloads = Downloads(context, db, pages, sources, settings, scope)
        db.series().insert(Series(id = 1, sourceId = 99, url = "/s", title = "A", inLibrary = true))
        db.chapters().insert((1L..3L).map { Chapter(id = it, seriesId = 1, position = it.toInt(), url = "/$it", name = "Chapter $it", number = it.toFloat()) })
        db.chapters().setDownloads(listOf(1, 2), DownloadState.Queued)
        db.chapters().setDownloads(listOf(3), DownloadState.Queued, asked = true)
        fun states() = runBlocking { db.chapters().of(1).map { it.download } }

        settings.updateData { it.copy(downloadsPaused = true) }
        assertTrue(downloads.run(lastTry = false))
        assertEquals(listOf(DownloadState.Queued, DownloadState.Queued, DownloadState.Done), states())

        settings.updateData { it.copy(downloadsPaused = false) }
        assertTrue(downloads.run(lastTry = false))
        assertEquals(List(3) { DownloadState.Done }, states())
    }

    @Test fun aChapterDeletedWhileItLoadsIsNotThereWithHalfItsPages() = runBlocking {
        val site = Site(count = 2)
        val sources = SourceManager(context, settings, scope, app.lumi.novels, files = site)
        val pages = PageStore(context, db, sources::get, Turns()) { _, _ -> error("unused") }
        val downloads = Downloads(context, db, pages, sources, settings, scope)
        db.series().insert(Series(id = 1, sourceId = 99, url = "/s", title = "A", inLibrary = true))
        db.chapters().insert(listOf(Chapter(id = 1, seriesId = 1, url = "/1", name = "Chapter 1", number = 1f)))
        db.chapters().setDownloads(listOf(1), DownloadState.Queued)
        val folder = pages.downloadFolder(db.chapters().get(1)!!)

        val run = async { downloads.run(lastTry = false) }
        withTimeout(10_000) { site.second.await(); while (File(folder, "0000").length() == 0L) delay(10) }
        downloads.deleteAll(1)
        site.go.complete(Unit)
        assertTrue(run.await())
        assertEquals(DownloadState.None, db.chapters().get(1)!!.download)
        assertTrue("nothing of it is left", folder.listFiles().isNullOrEmpty())

        // Wanted again, it's whole.
        db.chapters().setDownloads(listOf(1), DownloadState.Queued)
        assertTrue(downloads.run(lastTry = false))
        assertEquals(DownloadState.Done, db.chapters().get(1)!!.download)
        assertEquals(listOf("0000", "0001"), folder.list()!!.sorted())
    }
}
