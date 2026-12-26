package app.lumi.data

import android.content.Context
import android.content.ContextWrapper
import androidx.datastore.core.DataStoreFactory
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.lumi.backup.Backups
import app.lumi.downloads.Downloads
import app.lumi.engine.SourceManager
import app.lumi.engine.Turns
import app.lumi.lumi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File

/** A backup brings back the user's own covers and what was read. It has a library of its own, so the app's isn't touched. */
@RunWith(AndroidJUnit4::class)
class BackupTest {
    private val app: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val root = File(app.cacheDir, "backup-test-${System.nanoTime()}")
    private val context = object : ContextWrapper(app) {
        override fun getFilesDir() = File(root, "files").apply { mkdirs() }
        override fun getCacheDir() = File(root, "cache").apply { mkdirs() }
        override fun getExternalFilesDir(type: String?) = File(root, "outside").apply { mkdirs() }
        override fun getApplicationContext(): Context = this
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val db = Room.inMemoryDatabaseBuilder(app, LumiDatabase::class.java).build()
    private val settings = DataStoreFactory.create(LumiSettingsSerializer, scope = scope) { File(root, "settings.json") }
    private val sources = SourceManager(context, settings, scope, app.lumi.novels)
    private val pages = PageStore(context, db, sources::get, Turns()) { _, _ -> error("Nothing is loaded here") }
    private val pictures = OwnPictures(context)
    private val backups = Backups(context, db, settings, sources, Downloads(context, db, pages, sources, settings, scope), pictures)

    @After fun tidy() {
        scope.cancel()
        db.close()
        root.deleteRecursively()
    }

    @Test fun ownLooksAndNotesComeBack() = runBlocking {
        val look = OwnLook(cover = CoverKind.Own, picture = "cover.jpg", x = .2f, spine = SpineKind.Own, spinePicture = "spine.jpg", spineZoom = 2f, named = false)
        val note = ReadingNote(1, 7, "A Book", true, "Chapter 1", 1f, 1_000, 60, true, 1.5f)
        val picture = ByteArray(5_000) { it.toByte() }
        for (name in look.pictures) pictures.file(name).apply { parentFile!!.mkdirs() }.writeBytes(picture)
        db.series().insertAll(listOf(Series(id = 7, sourceId = 99, url = "/b", title = "A Book", inLibrary = true, novel = true, look = look, pace = Pace.Dropped, droppedAt = 5)))
        db.notes().insertAll(listOf(note))
        val saved = ByteArrayOutputStream().also { backups.write(it) }.toByteArray()

        db.series().setLook(7, null)
        db.notes().clear()
        look.pictures.forEach { pictures.file(it).delete() }

        val undo = backups.restore(saved.inputStream())
        assertEquals(look, db.series().known().single().look)
        assertEquals(Pace.Dropped to 5L, db.series().known().single().let { it.pace to it.droppedAt })
        assertEquals(listOf(note), db.notes().all())
        for (name in look.pictures) assertArrayEquals(picture, pictures.file(name).readBytes())

        undo()
        assertEquals(null, db.series().known().single().look)
        assertEquals(emptyList<ReadingNote>(), db.notes().all())
    }
}
