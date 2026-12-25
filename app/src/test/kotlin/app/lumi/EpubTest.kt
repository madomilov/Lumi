package app.lumi

import app.lumi.novels.BadBook
import app.lumi.novels.Block
import app.lumi.novels.Books
import app.lumi.novels.Epub
import app.lumi.novels.PickedBook
import app.lumi.novels.blocksOf
import app.lumi.novels.together
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class EpubTest {
    @get:Rule val folder = TemporaryFolder()

    private val container = """<?xml version="1.0"?><container xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/book.opf" media-type="application/oebps-package+xml"/></rootfiles></container>"""

    private fun file(vararg entries: Pair<String, String>, name: String = "a.epub"): File = File(folder.root, name).also { f ->
        ZipOutputStream(f.outputStream()).use { zip -> entries.forEach { (path, text) -> zip.putNextEntry(ZipEntry(path)); zip.write(text.toByteArray()); zip.closeEntry() } }
    }

    private fun page(body: String) = """<?xml version="1.0" encoding="utf-8"?><html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><head><title>x</title></head><body>$body</body></html>"""

    private fun opf(meta: String, manifest: String, spine: String, toc: String = "") =
        """<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/">$meta</metadata><manifest>$manifest</manifest><spine $toc>$spine</spine></package>"""

    private fun item(id: String, href: String, type: String = "application/xhtml+xml", more: String = "") = """<item id="$id" href="$href" media-type="$type" $more/>"""

    /** Version 3, with a cover, a contents page and two chapters in one file. */
    private fun modern() = file(
        "META-INF/container.xml" to container,
        "OEBPS/book.opf" to opf(
            """<dc:title>The Salt &amp; the Road</dc:title><dc:creator>Ada Wren</dc:creator><dc:description>&lt;p&gt;Two &lt;b&gt;roads&lt;/b&gt;.&lt;/p&gt;</dc:description><meta property="belongs-to-collection">Salt</meta><meta property="group-position">2</meta>""",
            item("nav", "nav.xhtml", more = "properties=\"nav\"") + item("cov", "img/c%20over.png", "image/png", "properties=\"cover-image\"") + item("t", "text/title.xhtml") + item("a", "text/a.xhtml") + item("b", "text/b.xhtml"),
            """<itemref idref="t"/><itemref idref="a"/><itemref idref="b"/>""",
        ),
        "OEBPS/nav.xhtml" to page("""<nav epub:type="toc"><ol><li><a href="text/a.xhtml">One: Leaving</a></li><li><a href="text/a.xhtml#two">Two: Salt</a></li><li><a href="text/b.xhtml">Three</a></li></ol></nav>"""),
        "OEBPS/img/c over.png" to "not really a picture",
        "OEBPS/img/map.png" to "a map",
        "OEBPS/text/title.xhtml" to page("<h1>The Salt</h1>"),
        "OEBPS/text/a.xhtml" to page("""<section><h2>One</h2><p>She left at dawn.<a epub:type="noteref" href="#n">1</a></p><p><img src="../img/map.png" alt="A map"/></p></section><section id="two"><h2>Two</h2><p>The salt was <em>white</em>.</p></section>"""),
        "OEBPS/text/b.xhtml" to page("<h2>Three</h2><p>The end.</p>"),
    )

    @Test fun readsAModernBook() = Epub(modern()).use { epub ->
        val book = epub.info()
        assertEquals("The Salt & the Road", book.title)
        assertEquals("Ada Wren", book.author)
        assertEquals("Two roads.", book.about)
        assertEquals("Salt" to 2f, book.series to book.number)
        assertEquals("OEBPS/img/c over.png", book.cover)
        assertEquals(listOf("One: Leaving", "Two: Salt", "Three"), book.chapters.map { it.name })

        val one = blocksOf(epub.text(book.chapters[0], "book:k/1/"), "One: Leaving", "")
        assertTrue(one.any { it is Block.Picture && it.address == "book:k/1/OEBPS/img/map.png" })
        assertEquals("the footnote's number is gone", "She left at dawn.", one.filterIsInstance<Block.Words>().last { it.text.text.startsWith("She") }.text.text)
        assertTrue("the next chapter isn't in it", one.none { it is Block.Words && "salt was" in it.text.text })
        val two = blocksOf(epub.text(book.chapters[1], ""), "Two: Salt", "").filterIsInstance<Block.Words>().map { it.text.text }
        assertTrue(two.any { it == "The salt was white." } && two.none { "dawn" in it })
    }

    @Test fun readsAnOldBook() {
        val f = file(
            "META-INF/container.xml" to container,
            "OEBPS/book.opf" to opf(
                """<dc:title>Old</dc:title><meta name="cover" content="c"/><meta name="calibre:series" content="Olds"/><meta name="calibre:series_index" content="1.0"/>""",
                item("ncx", "toc.ncx", "application/x-dtbncx+xml") + item("c", "cover.jpg", "image/jpeg") + item("a", "a.html") + item("a2", "a2.html") + item("b", "b.html"),
                """<itemref idref="a"/><itemref idref="a2"/><itemref idref="b"/>""", "toc=\"ncx\"",
            ),
            "OEBPS/toc.ncx" to """<ncx xmlns="http://www.daisy.org/z3986/2005/ncx/"><navMap><navPoint id="1"><navLabel><text>Book One</text></navLabel><content src="a.html"/><navPoint id="2"><navLabel><text>Chapter 1</text></navLabel><content src="a.html"/></navPoint></navPoint><navPoint id="3"><navLabel><text>Chapter 2</text></navLabel><content src="b.html"/></navPoint></navMap></ncx>""",
            "OEBPS/cover.jpg" to "x", "OEBPS/a.html" to page("<p>First half.</p>"), "OEBPS/a2.html" to page("<p>Second half.</p>"), "OEBPS/b.html" to page("<p>Second.</p>"),
        )
        Epub(f).use { epub ->
            val book = epub.info()
            assertEquals("OEBPS/cover.jpg", book.cover)
            assertNull(book.author)
            assertEquals("Olds" to 1f, book.series to book.number)
            assertEquals(2, book.chapters.size)
            assertTrue("a chapter over two files is whole", epub.text(book.chapters[0], "").let { "First half." in it && "Second half." in it })
        }
    }

    @Test fun aBookWithoutContentsGetsAChapterForEachFile() {
        val long = "Words and more words. ".repeat(10)
        val f = file(
            "META-INF/container.xml" to container,
            "OEBPS/book.opf" to opf("<dc:title>Bare</dc:title>", item("a", "a.html") + item("b", "b.html") + item("e", "e.html"), """<itemref idref="a"/><itemref idref="e"/><itemref idref="b"/>"""),
            "OEBPS/a.html" to page("<h1>The Start</h1><p>$long</p>"), "OEBPS/e.html" to page("<p> </p>"), "OEBPS/b.html" to page("<p>$long</p>"),
        )
        assertEquals(listOf("The Start", "Part 2"), Epub(f).use { it.info() }.chapters.map { it.name })
    }

    @Test fun otherFilesAndLockedBooksSayWhy() {
        val notZip = File(folder.root, "x.epub").apply { writeText("hello") }
        assertThrows(BadBook::class.java) { Epub(notZip).use { it.info() } }
        assertThrows(BadBook::class.java) { Epub(file("a.txt" to "x")).use { it.info() } }
        fun with(algorithm: String, name: String) = file(
            "META-INF/container.xml" to container,
            "META-INF/encryption.xml" to """<encryption xmlns="urn:oasis:names:tc:opendocument:xmlns:container" xmlns:enc="http://www.w3.org/2001/04/xmlenc#"><enc:EncryptedData><enc:EncryptionMethod Algorithm="$algorithm"/></enc:EncryptedData></encryption>""",
            "OEBPS/book.opf" to opf("<dc:title>L</dc:title>", item("a", "a.html"), """<itemref idref="a"/>"""), "OEBPS/a.html" to page("<p>${"text ".repeat(30)}</p>"), name = name,
        )
        val locked = assertThrows(BadBook::class.java) { Epub(with("http://www.w3.org/2001/04/xmlenc#aes256-cbc", "l.epub")).use { it.info() } }
        assertTrue("locked" in locked.message!!)
        assertEquals("scrambled fonts are fine", "L", Epub(with("http://www.idpf.org/2008/embedding", "f.epub")).use { it.info() }.title)
    }

    @Test fun linksStayInsideTheBook() {
        assertEquals("OEBPS/img/a b.png", Epub.resolve("OEBPS/text/one.xhtml", "../img/a%20b.png#x"))
        assertEquals("etc/passwd", Epub.resolve("a/b.html", "../../../etc/passwd"))
        assertEquals("img/a+b.png", Epub.resolve("b.html", "./img/a+b.png"))
    }

    private fun picked(name: String, title: String, author: String? = "A", series: String? = null, number: Float? = null) =
        PickedBook(File(folder.root, name), name, app.lumi.novels.BookInfo(title, author, null, series, number, null, emptyList()))

    @Test fun seesWhichFilesBelongTogether() {
        val volumes = together(listOf(picked("c.epub", "Harbour, Vol. 10"), picked("a.epub", "Harbour, Vol. 2"), picked("b.epub", "Harbour, Vol. 1")))
        assertEquals("Harbour", volumes.story)
        assertEquals(listOf("b.epub", "a.epub", "c.epub"), volumes.books.map { it.name })
        assertEquals("Harbour", together(listOf(picked("Harbour 2.epub", "Harbour 2"), picked("Harbour 1.epub", "Harbour 1"))).story)
        assertEquals("Salt", together(listOf(picked("x.epub", "The Road", series = "Salt", number = 2f), picked("y.epub", "The Sea", series = "Salt", number = 1f))).story)
        assertNull(together(listOf(picked("x.epub", "The Road"), picked("y.epub", "The Sea"))).story)
        assertNull("other writers", together(listOf(picked("x.epub", "Dawn 1", "A"), picked("y.epub", "Dawn 2", "B"))).story)
        assertNull("one file isn't a series", together(listOf(picked("x.epub", "Dawn 1"))).story)
    }

    @Test fun aBookKeepsItsNameOnEveryPhone() {
        assertEquals(Books.keyOf("The Salt & the Road", "Ada Wren"), Books.keyOf("the salt  & the road", "ADA WREN"))
        assertNotEquals(Books.keyOf("The Salt", "Ada Wren"), Books.keyOf("The Salt", null))
        assertFalse('/' in Books.keyOf("a/b", "c/../d"))
    }
}
