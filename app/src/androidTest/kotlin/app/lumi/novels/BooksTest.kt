package app.lumi.novels

import android.content.Context
import android.content.ContextWrapper
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.lumi.data.LibraryRepository
import app.lumi.data.LumiDatabase
import app.lumi.data.PageStore
import app.lumi.data.Series
import app.lumi.engine.Turns
import app.lumi.lumi
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Novels from files, from picking them to reading them. */
@RunWith(AndroidJUnit4::class)
class BooksTest {
    private val app: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val root = File(app.cacheDir, "books-test-${System.nanoTime()}")
    private val context = object : ContextWrapper(app) {
        override fun getFilesDir() = File(root, "files").apply { mkdirs() }
        override fun getCacheDir() = File(root, "cache").apply { mkdirs() }
    }
    private val db = Room.inMemoryDatabaseBuilder(app, LumiDatabase::class.java).build()
    private val books = Books(context)
    private val turns = Turns()
    private val library = LibraryRepository(db, { books }, { _, _ -> false }, turns)
    private val pages = PageStore(context, db, { books }, turns) { _, _ -> error("a file never needs the internet") }

    @After fun tidy() {
        db.close()
        root.deleteRecursively()
    }

    private fun epub(title: String, chapters: Int): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip ->
            fun put(path: String, text: String) { zip.putNextEntry(ZipEntry(path)); zip.write(text.toByteArray()); zip.closeEntry() }
            put("META-INF/container.xml", """<container><rootfiles><rootfile full-path="b.opf"/></rootfiles></container>""")
            val n = 1..chapters
            put("b.opf", """<package><metadata><dc:title>$title</dc:title><dc:creator>Ada Wren</dc:creator></metadata><manifest><item id="n" href="n.xhtml" properties="nav"/><item id="c" href="c.png" properties="cover-image" media-type="image/png"/>${n.joinToString("") { """<item id="p$it" href="p$it.xhtml"/>""" }}</manifest><spine>${n.joinToString("") { """<itemref idref="p$it"/>""" }}</spine></package>""")
            put("n.xhtml", """<html><body><nav epub:type="toc">${n.joinToString("") { """<a href="p$it.xhtml">Chapter $it</a>""" }}</nav></body></html>""")
            put("c.png", "picture of $title")
            n.forEach { put("p$it.xhtml", """<html><body><p>$title, page $it.</p><img src="c.png"/></body></html>""") }
        }
    }.toByteArray()

    private suspend fun pick(title: String, chapters: Int) = books.open(epub(title, chapters).inputStream(), "$title.epub")

    private suspend fun add(vararg picked: PickedBook, title: String): Long {
        val key = books.keep(picked.toList(), title)
        val id = library.open(Series(sourceId = Books.ID, url = key, title = title, novel = true))
        library.refresh(id)
        library.add(id)
        return id
    }

    @Test fun severalFilesAreOneNovel() = runBlocking {
        val id = add(pick("Salt 1", 3), pick("Salt 2", 2), title = "Salt")
        val chapters = library.chaptersOnce(id)
        assertEquals("numbers go on in the second file", listOf(1f, 2f, 3f, 4f, 5f), chapters.map { it.number })
        assertEquals(listOf(1, 1, 1, 2, 2), chapters.map { it.book })
        val text = pages.text(chapters[3].id)
        assertTrue(text.onPhone && "Salt 2, page 1." in text.html)
        val picture = blocksOf(text.html, chapters[3].name, "").filterIsInstance<Block.Picture>().single()
        assertArrayEquals("picture of Salt 2".toByteArray(), books.picture(picture.address))
        assertEquals("nothing is left of the picked files", 0, context.cacheDir.listFiles().orEmpty().count { it.name.startsWith("book") && it.isFile })
    }

    @Test fun theNextBookGoesAtTheEnd() = runBlocking {
        val id = add(pick("Salt 1", 3), title = "Salt")
        library.markRead(library.chaptersOnce(id))
        val key = db.series().get(id)!!.url
        books.keepNext(key, listOf(pick("Salt 2", 2)))
        val new = library.refresh(id)
        assertEquals(2, new.size)
        val all = library.chaptersOnce(id)
        assertEquals("what was read stays read", listOf(true, true, true, false, false), all.map { it.read })
        assertEquals(2, books.count(key))
        assertTrue("Salt 2, page 2." in pages.text(all.last().id).html)
    }

    @Test fun aBookThatIsAddedAgainKeepsItsPlace() = runBlocking<Unit> {
        val id = add(pick("Salt", 4), title = "Salt")
        val chapters = library.chaptersOnce(id)
        library.markRead(chapters.take(2))
        library.savePlace(chapters[2], 1, .5f, .6f)
        // Like on a new phone, where a backup brought the library and not the file.
        File(context.filesDir, "books").deleteRecursively()
        assertThrows(BookMissing::class.java) { runBlocking { pages.text(chapters[2].id) } }
        assertEquals(id, add(pick("Salt", 4), title = "Salt"))
        val again = library.chaptersOnce(id)
        assertEquals(listOf(true, true, false, false), again.map { it.read })
        assertEquals(.6f, again[2].progress)
        assertTrue("page 3." in pages.text(again[2].id).html)
    }

    /** After a restore a novel is there without its file. This one goes through the whole app, because the sheet for adding does. */
    @Test fun aShorterFileDoesNotTakeWhatWasRead() = runBlocking {
        val parts = app.lumi
        val title = "Tide ${System.nanoTime()}"
        suspend fun pick(chapters: Int) = listOf(parts.books.open(epub(title, chapters).inputStream(), "$title.epub"))
        val id = parts.addNovel(pick(4), title)!!
        try {
            parts.library.savePlace(parts.library.chaptersOnce(id).last(), 1, .3f, .6f)
            assertTrue(File(app.filesDir, "books/${parts.database.series().get(id)!!.url}").deleteRecursively())
            val refused = runCatching { parts.addNovel(pick(2), title) }.exceptionOrNull()
            assertEquals("$title has 4 chapters and this file only 2. Pick all its files together.", refused?.message)
            assertEquals(listOf(0f, 0f, 0f, .6f), parts.library.chaptersOnce(id).map { it.progress })
            // The right one brings it back.
            assertEquals(id, parts.addNovel(pick(4), title))
            assertEquals(.6f, parts.library.chaptersOnce(id).last().progress)
        } finally {
            parts.database.series().get(id)?.let { File(app.filesDir, "books/${it.url}").deleteRecursively() }
            parts.database.series().delete(id)
        }
    }

    @Test fun filesFindTheirNovelWhateverTheySay() = runBlocking {
        val id = add(pick("Salt", 3), title = "Salt")
        library.markRead(library.chaptersOnce(id).take(2))
        val key = db.series().get(id)!!.url
        File(context.filesDir, "books").deleteRecursively()
        books.putBack(key, listOf(pick("Salt, the new edition", 3)), "Salt")
        library.refresh(id)
        assertEquals(listOf(true, true, false), library.chaptersOnce(id).map { it.read })
        assertEquals("Salt", db.series().get(id)!!.title)
    }

    @Test fun onlyBooksOutsideTheLibraryAreDeleted() = runBlocking {
        val stays = books.keep(listOf(pick("Stays", 2)), "Stays")
        val goes = books.keep(listOf(pick("Goes", 2)), "Goes")
        books.clean { setOf(stays) }
        assertTrue("one that was just made may not be in the library yet", books.has(goes))
        File(context.filesDir, "books").listFiles()!!.forEach { it.setLastModified(System.currentTimeMillis() - 120_000) }
        books.clean { setOf(stays) }
        assertTrue(books.has(stays))
        assertFalse(books.has(goes))
    }

    @Test fun nothingOutsideTheBooksCanBeRead() {
        File(context.filesDir, "secret.epub").writeBytes(epub("Secret", 2))
        for (bad in listOf("book:../1/c.png", "book:..%2F/1/c.png", "book:/1/c.png", "book:x")) assertThrows(bad, BookMissing::class.java) { books.picture(bad) }
    }

    @Test fun aShorterFileKeepsWhatWasReadOfARemovedNovel() = runBlocking {
        val parts = app.lumi
        val title = "Tide ${System.nanoTime()}"
        suspend fun pick(chapters: Int) = listOf(parts.books.open(epub(title, chapters).inputStream(), "$title.epub"))
        val id = parts.addNovel(pick(4), title)!!
        try {
            val chapters = parts.library.chaptersOnce(id)
            parts.library.savePlace(chapters[2], 1, .3f, .6f)
            parts.library.remove(id)
            assertEquals("$title has 3 chapters and this file only 2. Pick all its files together.", runCatching { parts.addNovel(pick(2), title) }.exceptionOrNull()?.message)
            assertEquals(listOf(0f, 0f, .6f, 0f), parts.library.chaptersOnce(id).map { it.progress })
            // Nothing that was read is lost with this one.
            assertEquals(id, parts.addNovel(pick(3), title))
            assertEquals(listOf(0f, 0f, .6f), parts.library.chaptersOnce(id).map { it.progress })
        } finally {
            parts.database.series().get(id)?.let { File(app.filesDir, "books/${it.url}").deleteRecursively() }
            parts.database.series().delete(id)
        }
    }
}
