package app.lumi.novels

import kotlinx.serialization.Serializable
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Entities
import org.jsoup.parser.Parser
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile

/** Says in one line why a file can't be added as a book. */
class BadBook(message: String) : IOException(message)

/** Part of a book's inside: a file in it, from one place in it to another. Null means from its start, or to its end. */
@Serializable
data class BookPart(val path: String, val from: String? = null, val to: String? = null)

@Serializable
data class BookChapter(val name: String, val parts: List<BookPart>)

/** What a book file says about itself. */
data class BookInfo(
    val title: String,
    val author: String?,
    val about: String?,
    /** The story it's a part of, and which part, when the file says so. */
    val series: String?,
    val number: Float?,
    /** Where its cover is inside the file. */
    val cover: String?,
    val chapters: List<BookChapter>,
)

/**
 * Reads EPUB files, versions 2 and 3. Nothing is unpacked: a file inside is only read when it's asked for. A book that's
 * locked to another shop's app can't be opened, and Lumi doesn't try to.
 */
class Epub(file: File) : AutoCloseable {
    private val zip = try {
        ZipFile(file)
    } catch (e: ZipException) {
        throw BadBook("That isn't an EPUB file.")
    }

    override fun close() = zip.close()

    /** A file inside the book. Some books write a name differently in the list than on the file. */
    fun entry(path: String): ZipEntry? = zip.getEntry(path) ?: zip.entries().asSequence().find { it.name.equals(path, ignoreCase = true) }

    fun read(path: String): ByteArray {
        val entry = entry(path) ?: throw BadBook("A part of this book is missing.")
        return zip.getInputStream(entry).use { it.readUpTo(TOO_BIG) }
    }

    private fun xml(path: String): Document = Jsoup.parse(read(path).inputStream(), null, "", Parser.xmlParser())

    private fun page(path: String): Document = Jsoup.parse(read(path).inputStream(), null, "", Parser.htmlParser())

    fun info(): BookInfo {
        if (entry("META-INF/container.xml") == null) throw BadBook("That isn't an EPUB file.")
        refuseLocked()
        val root = xml("META-INF/container.xml").select("rootfile").firstOrNull { it.attr("full-path").isNotEmpty() }?.attr("full-path") ?: throw BadBook("That isn't an EPUB file.")
        val opf = xml(root)
        fun all(name: String) = opf.getAllElements().filter { it.tagName().substringAfter(':') == name }
        fun meta(name: String) = all("meta").firstOrNull { it.attr("name") == name }?.attr("content")?.ifBlank { null }
        fun property(name: String) = all("meta").firstOrNull { it.attr("property") == name }?.text()?.ifBlank { null }

        val files = all("item").associateBy { it.attr("id") }
        fun Element.path() = resolve(root, attr("href"))
        val spine = all("itemref").filter { it.attr("linear") != "no" }.mapNotNull { files[it.attr("idref")] }.map { it.path() }.filter { entry(it) != null }.distinct()
        if (spine.isEmpty()) throw BadBook("There's no text in this book.")

        val cover = files.values.firstOrNull { "cover-image" in it.attr("properties").split(' ') }
            ?: meta("cover")?.let { files[it] ?: files.values.find { f -> f.attr("href") == it } }?.takeIf { it.attr("media-type").startsWith("image/") }
            ?: files.values.firstOrNull { it.attr("media-type").startsWith("image/") && "cover" in (it.attr("id") + it.attr("href")).lowercase() }
        val contents = files.values.firstOrNull { "nav" in it.attr("properties").split(' ') }?.let { runCatching { contentsOf(it.path()) }.getOrNull() }.orEmpty()
            .ifEmpty { (files[all("spine").firstOrNull()?.attr("toc").orEmpty()] ?: files.values.find { it.attr("media-type") == "application/x-dtbncx+xml" })?.let { runCatching { oldContentsOf(it.path()) }.getOrNull() }.orEmpty() }

        return BookInfo(
            title = all("title").firstOrNull { it.text().isNotBlank() }?.text()?.trim() ?: "Untitled",
            author = all("creator").filter { c -> c.attributes().none { it.key.endsWith("role") && it.value != "aut" } }.map { it.text().trim() }.filter { it.isNotEmpty() }.distinct().joinToString(", ").ifEmpty { null },
            about = all("description").firstOrNull()?.text()?.let { Jsoup.parse(it).text().trim() }?.ifEmpty { null },
            series = meta("calibre:series") ?: property("belongs-to-collection"),
            number = (meta("calibre:series_index") ?: property("group-position"))?.toFloatOrNull(),
            cover = cover?.path()?.takeIf { entry(it) != null } ?: firstPicture(spine.first()),
            chapters = chaptersOf(spine, contents),
        )
    }

    /** Fonts may be scrambled, which is fine because Lumi uses its own. Anything else that's scrambled is a lock. */
    private fun refuseLocked() {
        val locked = entry("META-INF/rights.xml") != null || entry("META-INF/sinf.xml") != null ||
            entry("META-INF/encryption.xml") != null && xml("META-INF/encryption.xml").getAllElements()
                .any { it.tagName().substringAfter(':') == "EncryptionMethod" && it.attr("Algorithm").let { a -> a.isNotEmpty() && a !in FONTS } && it.parent()?.tagName()?.substringAfter(':') == "EncryptedData" }
        if (locked) throw BadBook("This book is locked to the app it was bought for, so Lumi can't open it.")
    }

    private fun firstPicture(path: String): String? {
        val page = runCatching { page(path) }.getOrNull() ?: return null
        val picture = page.selectFirst("img[src], svg image") ?: return null
        return resolve(path, picture.attr("src").ifEmpty { picture.attr("xlink:href") }.ifEmpty { picture.attr("href") }).takeIf { entry(it) != null }
    }

    /** A line in the list of contents. */
    private class Line(val name: String, val path: String, val place: String?)

    private fun line(name: String, base: String, link: String): Line? {
        if (link.isBlank() || "://" in link) return null
        return Line(name.replace(Regex("\\s+"), " ").trim(), resolve(base, link.substringBefore('#')), link.substringAfter('#', "").ifEmpty { null })
    }

    private fun contentsOf(path: String): List<Line> {
        val page = page(path)
        val nav = page.select("nav").let { all -> all.find { "toc" in it.attr("epub:type").split(' ') || it.attr("role") == "doc-toc" } ?: all.firstOrNull() } ?: return emptyList()
        return nav.select("a[href]").mapNotNull { line(it.text(), path, it.attr("href")) }
    }

    private fun oldContentsOf(path: String): List<Line> = xml(path).select("navPoint").mapNotNull { p ->
        val label = p.children().find { it.normalName() == "navlabel" }?.text().orEmpty()
        val to = p.children().find { it.normalName() == "content" }?.attr("src").orEmpty()
        line(label, path, to)
    }

    /**
     * The chapters are what the list of contents says, and everything up to the next line belongs to a chapter. A book
     * without a useful one gets a chapter for each of its files.
     */
    private fun chaptersOf(spine: List<String>, contents: List<Line>): List<BookChapter> {
        val order = spine.withIndex().associate { (i, path) -> path to i }
        val lines = contents.filter { it.path in order }.distinctBy { it.path to it.place }
        // Only pointing at the start, or at a few parts of a long book, says nothing about chapters.
        val useful = lines.size > 1 && (lines.size >= spine.size / 4 || lines.size >= 5)
        if (!useful) return spine.mapNotNull { path ->
            val page = page(path)
            if (page.body().text().length < 40) return@mapNotNull null
            BookChapter(nameOf(page), listOf(BookPart(path)))
        }.ifEmpty { throw BadBook("There's no text in this book.") }.mapIndexed { i, c -> if (c.name.isEmpty()) c.copy(name = "Part ${i + 1}") else c }

        val sorted = lines.withIndex().sortedWith(compareBy({ order.getValue(it.value.path) }, { it.index })).map { it.value }
        val chapters = mutableListOf<BookChapter>()
        // What comes before the first line is usually a cover and some small print. It's only kept when there's something to read.
        val before = spine.take(order.getValue(sorted.first().path)).filter { page(it).body().text().length > 1500 }
        if (before.isNotEmpty()) chapters += BookChapter(nameOf(page(before.first())).ifEmpty { "Before the first chapter" }, before.map { BookPart(it) })
        sorted.forEachIndexed { i, line ->
            val next = sorted.getOrNull(i + 1)
            val at = order.getValue(line.path)
            val end = next?.let { order.getValue(it.path) } ?: spine.size
            val parts = buildList {
                if (end == at) add(BookPart(line.path, line.place, next!!.place)) else {
                    add(BookPart(line.path, line.place))
                    for (k in at + 1 until end) add(BookPart(spine[k]))
                    if (next?.place != null) add(BookPart(next.path, null, next.place))
                }
            }
            // A line for a whole volume and one for its first chapter point to the same place.
            if (end != at || next!!.place != line.place) chapters += BookChapter(line.name.ifEmpty { "Part ${i + 1}" }, parts)
        }
        return chapters
    }

    private fun nameOf(page: Document): String =
        page.selectFirst("h1, h2, h3")?.text()?.trim()?.takeIf { it.length in 1..120 } ?: ""

    /** The text of a chapter as HTML. Pictures get [prefix] and their place in the file as their address. */
    fun text(chapter: BookChapter, prefix: String): String = buildString {
        for (part in chapter.parts) {
            val body = page(part.path).body()
            if (part.from != null || part.to != null) cut(body, part.from, part.to)
            body.select("svg").forEach { svg -> svg.selectFirst("image")?.let { i -> svg.replaceWith(Element("img").attr("src", i.attr("xlink:href").ifEmpty { i.attr("href") })) } }
            body.select("img[src]").forEach { it.attr("src", prefix + resolve(part.path, it.attr("src"))) }
            // The small numbers of footnotes only make sense where they can be tapped.
            body.select("a[epub:type=noteref], aside[epub:type=footnote], aside[epub:type=endnote]").remove()
            body.ownerDocument()?.outputSettings()?.prettyPrint(false)?.escapeMode(Entities.EscapeMode.xhtml)
            append(body.html())
        }
    }

    /** Leaves only what's between two places. Whatever is around them stays, so that a quote is still a quote. */
    private fun cut(body: Element, from: String?, to: String?) {
        fun find(id: String?) = id?.let { body.getElementById(it) ?: body.selectFirst("[name=\"${it.replace("\"", "")}\"]") }
        fun removeBefore(start: Element) = generateSequence(start) { it.parent() }.takeWhile { it !== body }.toList().forEach { e -> generateSequence(e.previousSibling()) { it.previousSibling() }.toList().forEach { it.remove() } }
        val end = find(to)
        if (end != null) {
            generateSequence(end) { it.parent() }.takeWhile { it !== body }.toList().forEach { e -> generateSequence(e.nextSibling()) { it.nextSibling() }.toList().forEach { it.remove() } }
            end.remove()
        }
        find(from)?.let(::removeBefore)
    }

    private fun java.io.InputStream.readUpTo(most: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val some = ByteArray(1 shl 16)
        while (true) {
            val n = read(some)
            if (n < 0) return out.toByteArray()
            out.write(some, 0, n)
            if (out.size() > most) throw BadBook("A part of this book is far too large.")
        }
    }

    companion object {
        private const val TOO_BIG = 32 shl 20
        private val FONTS = setOf("http://www.idpf.org/2008/embedding", "http://ns.adobe.com/pdf/enc#RC")

        /** Where [link] leads from the file [base], both inside the book. */
        fun resolve(base: String, link: String): String {
            val plain = link.substringBefore('#').substringBefore('?')
            val clean = runCatching { java.net.URLDecoder.decode(plain.replace("+", "%2B"), "UTF-8") }.getOrDefault(plain)
            val parts = ArrayDeque(if (clean.startsWith("/")) emptyList() else base.split('/').dropLast(1))
            for (p in clean.split('/')) when (p) {
                "", "." -> Unit
                ".." -> parts.removeLastOrNull()
                else -> parts.addLast(p)
            }
            return parts.joinToString("/")
        }
    }
}
