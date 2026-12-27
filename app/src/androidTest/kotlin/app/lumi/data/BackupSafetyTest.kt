package app.lumi.data

import eu.kanade.tachiyomi.source.model.SMangaUpdate
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.Source
import app.lumi.updates.alertFor
import app.lumi.updates.UpdateChecker
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assume.assumeTrue
import kotlinx.coroutines.flow.first
import java.io.IOException
import app.lumi.updates.Alert
import app.lumi.ui.Screen
import androidx.datastore.core.DataStore
import android.app.NotificationManager
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.net.Uri
import androidx.datastore.core.DataStoreFactory
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.lumi.backup.Backups
import app.lumi.downloads.Downloads
import app.lumi.engine.SourceManager
import app.lumi.engine.Turns
import app.lumi.lumi
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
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
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** What must survive a backup or a restore that goes wrong, or that comes at a bad moment. */
@RunWith(AndroidJUnit4::class)
class BackupSafetyTest {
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
    private val pictures = OwnPictures(context)
    private val createdUris = mutableSetOf<Uri>()

    private val validPng: ByteArray = ByteArrayOutputStream().also { out ->
        Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, out)
    }.toByteArray()

    private class LatchedSource(
        private val png: ByteArray,
        val started: CompletableDeferred<Unit> = CompletableDeferred(),
        val proceed: CompletableDeferred<Unit> = CompletableDeferred(),
    ) : HttpSource() {
        override val id = 99L
        override val name = "Latched"
        override val lang = "en"
        override val supportsLatest = false
        override val baseUrl = "https://latched.example"
        override fun headersBuilder() = Headers.Builder()
        override val client: OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_2).code(200).message("OK")
                .body(png.toResponseBody("image/png".toMediaType())).build()
        }.build()

        override suspend fun getPageList(chapter: SChapter): List<Page> {
            started.complete(Unit)
            proceed.await()
            return listOf(Page(0, imageUrl = "$baseUrl/0.png"))
        }
    }

    @After fun tidy() {
        createdUris.forEach { runCatching { app.contentResolver.delete(it, null, null) } }
        scope.cancel()
        db.close()
        root.deleteRecursively()
    }

    @Test fun anEmptyLibraryNeverReplacesTodaysBackup() = runBlocking {
        val sources = SourceManager(context, settings, scope, app.lumi.novels)
        val pages = PageStore(context, db, sources::get, Turns()) { _, _ -> error("unused") }
        val downloads = Downloads(context, db, pages, sources, settings, scope)
        val backups = Backups(context, db, settings, sources, downloads, pictures)

        val beforeUris = backups.saved().mapTo(HashSet()) { it.uri }
        try {
            db.series().insert(Series(id = 7, sourceId = 99, url = "/s", title = "Keep Me", inLibrary = true))
            assertTrue("initial save should succeed", backups.save())
            // File names go by the second.
            delay(1_100)

            db.series().deleteAll()
            val savedEmpty = backups.save()

            val after = backups.saved().filter { it.uri !in beforeUris }
            assertFalse("saving an empty library should be refused", savedEmpty)
            assertTrue("today's valid 1-series backup must not be pruned by an empty backup", after.any { it.info.series == 1 })
        } finally {
            backups.saved().map { it.uri }.filter { it !in beforeUris }.let(createdUris::addAll)
        }
    }

    /** A series with one downloaded chapter. */
    private suspend fun downloaded(pages: PageStore): Pair<Chapter, File> {
        db.series().insert(Series(id = 1, sourceId = 99, url = "/s", title = "Here", inLibrary = true))
        db.chapters().insert(listOf(Chapter(id = 1, seriesId = 1, url = "/1", name = "Chapter 1", number = 1f, page = 3, progress = .5f)))
        val chapter = db.chapters().get(1)!!
        val file = File(pages.downloadFolder(chapter).apply { mkdirs() }, "0000").apply { writeBytes(validPng) }
        db.chapters().setDownload(1, DownloadState.Done, file.length())
        return db.chapters().get(1)!! to file
    }

    @Test fun aRestoreThatFailsKeepsLibraryAndDownloads() = runBlocking {
        val sources = SourceManager(context, settings, scope, app.lumi.novels)
        val pages = PageStore(context, db, sources::get, Turns()) { _, _ -> error("unused") }
        val backups = Backups(context, db, settings, sources, Downloads(context, db, pages, sources, settings, scope), pictures)
        val (chapter, file) = downloaded(pages)
        val good = ByteArrayOutputStream().also { backups.write(it) }.toByteArray()

        val error = runCatching { backups.restore(seriesTwice(good).inputStream()) }.exceptionOrNull()
        assertEquals("That backup is damaged.", error?.message)
        assertEquals(chapter, db.chapters().get(1))
        assertTrue("its pages", file.exists())
    }

    /** A backup that opens, but whose rows can't all be saved. */
    private fun seriesTwice(good: ByteArray): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { to ->
            ZipInputStream(good.inputStream()).use { from ->
                generateSequence { from.nextEntry }.forEach { entry ->
                    to.putNextEntry(ZipEntry(entry.name))
                    if (entry.name == "lumi.json") {
                        val data = Json.parseToJsonElement(from.readBytes().decodeToString()).jsonObject
                        val series = data.getValue("series").jsonArray
                        to.write(JsonObject(data + ("series" to JsonArray(series + series))).toString().toByteArray())
                    } else {
                        from.copyTo(to)
                    }
                }
            }
        }
    }.toByteArray()

    @Test fun aRestoreReplacesDownloads() = runBlocking {
        val sources = SourceManager(context, settings, scope, app.lumi.novels)
        val pages = PageStore(context, db, sources::get, Turns()) { _, _ -> error("unused") }
        val backups = Backups(context, db, settings, sources, Downloads(context, db, pages, sources, settings, scope), pictures)
        val (chapter, file) = downloaded(pages)
        backups.restore(ByteArrayOutputStream().also { backups.write(it) }.toByteArray().inputStream())

        assertEquals(chapter.copy(download = DownloadState.None, bytes = 0), db.chapters().get(1))
        assertFalse("pages of the old numbers have to go", file.exists())
    }

    @Test fun undoBringsTheDownloadsBack() = runBlocking {
        val sources = SourceManager(context, settings, scope, app.lumi.novels)
        val pages = PageStore(context, db, sources::get, Turns()) { _, _ -> error("unused") }
        val backups = Backups(context, db, settings, sources, Downloads(context, db, pages, sources, settings, scope), pictures)
        // A backup of another library, in which the same numbers are other chapters.
        db.series().insert(Series(id = 1, sourceId = 99, url = "/other", title = "Other", inLibrary = true))
        db.chapters().insert(listOf(Chapter(id = 1, seriesId = 1, url = "/other/9", name = "Chapter 9", number = 9f)))
        val other = ByteArrayOutputStream().also { backups.write(it) }.toByteArray()
        db.series().deleteAll()
        downloaded(pages)
        db.chapters().insert((2L..4L).map { Chapter(id = it, seriesId = 1, url = "/$it", name = "Chapter $it", number = it.toFloat()) })
        db.chapters().setDownloads(listOf(2), DownloadState.Queued, asked = true)
        db.chapters().setDownloads(listOf(3), DownloadState.Skipped)
        val before = db.chapters().of(1)
        val file = File(pages.downloadFolder(before.first()), "0000")

        val undo = backups.restore(other.inputStream())
        assertEquals("/other/9", db.chapters().get(1)!!.url)
        assertFalse(file.exists())
        // Something of the restored library loads before the user changes their mind.
        file.apply { parentFile!!.mkdirs() }.writeText("page of another chapter")

        undo()
        assertEquals(before, db.chapters().of(1))
        assertTrue(file.readBytes().contentEquals(validPng))
    }

    @Test fun aChapterThatLoadsDuringARestoreDoesNotCountForTheRestoredOne() = runBlocking {
        val fake = LatchedSource(validPng)
        val sources = SourceManager(context, settings, scope, app.lumi.novels, files = fake)
        val pages = PageStore(context, db, sources::get, Turns()) { _, _ -> error("unused") }
        val downloads = Downloads(context, db, pages, sources, settings, scope)
        val backups = Backups(context, db, settings, sources, downloads, pictures)

        db.series().insert(Series(id = 1, sourceId = fake.id, url = "/s", title = "Old", inLibrary = true, pace = Pace.Dropped))
        db.chapters().insert(listOf(Chapter(id = 1, seriesId = 1, url = "/1", name = "Chapter 1", number = 1f)))
        val backup = ByteArrayOutputStream().also { backups.write(it) }.toByteArray()

        db.series().update(db.series().get(1)!!.copy(pace = Pace.Following))
        db.chapters().setDownload(1, DownloadState.Queued)
        val loading = async(Dispatchers.IO) { downloads.run(lastTry = false) }
        fake.started.await()
        val restoring = async(Dispatchers.IO) { backups.restore(backup.inputStream()) }
        // Either the restore waits for the chapter, or it's over by now.
        withTimeoutOrNull(2_000) { restoring.join() }
        fake.proceed.complete(Unit)
        withTimeout(20_000) { loading.await(); restoring.await() }

        val restored = db.chapters().get(1)!!
        assertEquals(DownloadState.None, restored.download)
        assertFalse(pages.downloadFolder(restored).exists())
    }

    /** A backup of a series B, with other settings. Its place is taken by a series A with a downloaded chapter afterwards. */
    private suspend fun backupOfB(backups: Backups, pages: PageStore): Pair<ByteArray, File> {
        db.series().insert(Series(id = 1, sourceId = 99, url = "/b", title = "B", inLibrary = true))
        settings.updateData { it.copy(downloadsPaused = true) }
        val saved = ByteArrayOutputStream().also { backups.write(it) }.toByteArray()
        settings.updateData { it.copy(downloadsPaused = false) }
        db.series().deleteAll()
        return saved to downloaded(pages).second
    }

    @Test fun settingsThatCannotBeSavedKeepEverythingAsItWas() = runBlocking {
        val full = object : DataStore<LumiSettings> by settings {
            override suspend fun updateData(transform: suspend (LumiSettings) -> LumiSettings): LumiSettings {
                if (transform(settings.data.first()).downloadsPaused) throw IOException("No room")
                return settings.updateData(transform)
            }
        }
        val sources = SourceManager(context, settings, scope, app.lumi.novels)
        val pages = PageStore(context, db, sources::get, Turns()) { _, _ -> error("unused") }
        val downloads = Downloads(context, db, pages, sources, settings, scope)
        val choices = context.getSharedPreferences("source_99", Context.MODE_PRIVATE)
        settings.updateData { it.copy(sourceSettings = mapOf(99L to mapOf("mirror" to JsonPrimitive("b")))) }
        val (saved, file) = backupOfB(Backups(context, db, settings, sources, downloads, pictures), pages)
        choices.edit().putString("mirror", "a").commit()

        val error = runCatching { Backups(context, db, full, sources, downloads, pictures).restore(saved.inputStream()) }.exceptionOrNull()
        val mirror = choices.getString("mirror", null)
        choices.edit().clear().commit()
        assertEquals("No room", error?.message)
        assertEquals("the choices of a source stay too", "a", mirror)
        assertEquals("Here", db.series().get(1)!!.title)
        assertEquals(DownloadState.Done, db.chapters().get(1)!!.download)
        assertTrue(file.exists())
    }

    @Test fun aBackupThatEndsBeforeItsSourcesIsDamaged() = runBlocking {
        val sources = SourceManager(context, settings, scope, app.lumi.novels)
        sources.add(sources.inspect(InstrumentationRegistry.getInstrumentation().context.assets.open("lib14-debug.apk")))
        val pages = PageStore(context, db, sources::get, Turns()) { _, _ -> error("unused") }
        val backups = Backups(context, db, settings, sources, Downloads(context, db, pages, sources, settings, scope), pictures)
        val (saved, file) = backupOfB(backups, pages)
        // Right where the entry of the source begins, 30 bytes before its name.
        val cut = saved.copyOf(saved.toString(Charsets.ISO_8859_1).indexOf("sources/") - 30)

        assertEquals("That backup is damaged.", runCatching { backups.restore(cut.inputStream()) }.exceptionOrNull()?.message)
        assertEquals("Here", db.series().get(1)!!.title)
        assertEquals("the source stays", 1, sources.files().size)
        assertTrue(file.exists())
    }

    @Test fun oldAlertsGoWithARestore() = runBlocking {
        val alerts = app.lumi.alerts
        assumeTrue("Notifications are blocked on this device", alerts.allowed)
        val sources = SourceManager(context, settings, scope, app.lumi.novels)
        val pages = PageStore(context, db, sources::get, Turns()) { _, _ -> error("unused") }
        val backups = Backups(context, db, settings, sources, Downloads(context, db, pages, sources, settings, scope), pictures) { alerts.clear() }
        val (saved, _) = backupOfB(backups, pages)
        fun shown() = app.getSystemService(NotificationManager::class.java).activeNotifications.any { it.id == 9031 }
        alerts.show(listOf(Alert(Series(id = 9031, sourceId = 99, url = "/a", title = "A"), "Chapter 1 is out", Screen.Reader(1))))
        withTimeout(5_000) { while (!shown()) delay(50) }
        backups.restore(saved.inputStream())
        withTimeout(5_000) { while (shown()) delay(50) }
    }

    @Test fun anAlertThatIsLateDoesNotSurviveARestore() = runBlocking {
        val alerts = app.lumi.alerts
        assumeTrue("Notifications are blocked on this device", alerts.allowed)
        fun shown() = app.getSystemService(NotificationManager::class.java).activeNotifications.any { it.id == 9032 }
        val a = Series(id = 9032, sourceId = 99, url = "/a", title = "A")
        val late = Alert(a, "Chapter 1 is out", Screen.Reader(1))
        alerts.clear()
        alerts.show(listOf(late))
        delay(1_000)
        assertFalse(shown())
        // The next one shows as always.
        alerts.show(listOf(Alert(a, "Chapter 1 is out", Screen.Reader(1))))
        withTimeout(5_000) { while (!shown()) delay(50) }
        alerts.clear()
        withTimeout(5_000) { while (shown()) delay(50) }
    }

    /** As when the phone is almost full: the backup is read, but there's no room to look into a source once more. */
    @Test fun aSourceThatCannotBeReadJustNowStays() = runBlocking {
        var full = false
        val noRoom = object : ContextWrapper(context) {
            override fun getCacheDir(): File = if (full) File(root, "unavailable").apply { writeText("not a folder") } else context.cacheDir
        }
        val sources = SourceManager(noRoom, settings, scope, app.lumi.novels)
        sources.add(sources.inspect(InstrumentationRegistry.getInstrumentation().context.assets.open("lib14-debug.apk")))
        val pages = PageStore(context, db, sources::get, Turns()) { _, _ -> error("unused") }
        val backups = Backups(context, db, settings, sources, Downloads(context, db, pages, sources, settings, scope), pictures)
        val (saved, _) = backupOfB(backups, pages)
        full = true
        backups.restore(saved.inputStream())
        assertEquals("B", db.series().get(1)!!.title)
        assertEquals("the source stays", 1, sources.files().size)
    }

    /** The library is replaced after a check looked, and before its alert is made. */
    @Test fun whatACheckFoundInTheOldLibraryIsNotToldAfterARestore() = runBlocking {
        val alerts = app.lumi.alerts
        assumeTrue("Notifications are blocked on this device", alerts.allowed)
        val site = object : Source {
            override val id = 99L
            override val name = "Fake"
            override val supportsLatest = false
            override suspend fun getPopularManga(page: Int) = MangasPage(emptyList(), false)
            override suspend fun getLatestUpdates(page: Int) = getPopularManga(page)
            override suspend fun getSearchManga(page: Int, query: String, filters: FilterList) = getPopularManga(page)
            override suspend fun getPageList(chapter: SChapter) = emptyList<Page>()
            override suspend fun getMangaUpdate(manga: SManga, chapters: List<SChapter>, fetchDetails: Boolean, fetchChapters: Boolean) =
                SMangaUpdate(manga, listOf(2, 1).map { n -> SChapter.create().apply { url = "/$n"; name = "Chapter $n"; chapter_number = n.toFloat() } })
        }
        db.series().insert(Series(id = 9033, sourceId = 99, url = "/a", title = "A", inLibrary = true, checkedAt = 1))
        db.chapters().insert(listOf(Chapter(id = 1, seriesId = 9033, url = "/1", name = "Chapter 1", number = 1f, read = true)))
        val checker = UpdateChecker(db, LibraryRepository(db, { site }, { _, _ -> false }, Turns()), { site }, settings)
        checker.check { result ->
            val found = result.found.single()
            alerts.clear()
            alerts.show(listOf(alertFor(found.series, found.chapters, 1, result.library)))
        }
        delay(1_000)
        assertFalse(app.getSystemService(NotificationManager::class.java).activeNotifications.any { it.id == 9033 })
    }
}
