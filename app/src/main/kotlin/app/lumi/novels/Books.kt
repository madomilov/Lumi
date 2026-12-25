package app.lumi.novels

import android.content.Context
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/** The file of a book was never on this phone, or it's gone. */
class BookMissing : IOException("Its file isn't on this phone. Add it again on the novel's page.")

/** Files the user picked, before anything is added. */
class PickedBook internal constructor(internal val file: File, val name: String, val info: BookInfo) {
    fun discard() {
        file.delete()
    }
}

/**
 * Novels from the user's own EPUB files. Lumi keeps a copy, because the original can move or be deleted. For everything
 * else in the app it's a source like any other, only one that never needs the internet.
 */
class Books(private val context: Context) : TextSource {
    override val id = ID
    override val name = "Your files"
    override val lang = "all"
    override val supportsLatest = false
    override val site = ""
    override val onPhone = true

    private val folder = File(context.filesDir, "books")
    private val changes = Mutex()

    private val _version = MutableStateFlow(0)

    /** Goes up whenever files come or go. */
    val version: StateFlow<Int> = _version.asStateFlow()

    /** What Lumi knows about a novel that's made of files. Kept beside them. */
    @Serializable
    private data class Novel(val title: String, val author: String? = null, val about: String? = null, val books: List<Book> = emptyList())

    /** One of its files. */
    @Serializable
    private data class Book(val file: String, val title: String, val cover: String? = null, val chapters: List<BookChapter>)

    private fun novel(key: String): Novel {
        val file = File(folder, "$key/$ABOUT")
        if (!NAME.matches(key) || !file.exists()) throw BookMissing()
        return json.decodeFromString(file.readText())
    }

    /** Copies a file the user picked and reads what's in it. */
    suspend fun open(input: InputStream, name: String): PickedBook = withContext(Dispatchers.IO) {
        val file = File.createTempFile("book", ".epub", context.cacheDir)
        try {
            input.use { from -> file.outputStream().use { from.copyTo(it) } }
            PickedBook(file, name, Epub(file).use { it.info() })
        } catch (e: Throwable) {
            file.delete()
            throw e
        }
    }

    /** Makes one novel out of [picked], in this order. Returns its address in this source. */
    suspend fun keep(picked: List<PickedBook>, title: String): String = keyOf(title, picked.first().info.author).also { putBack(it, picked, title) }

    /** Gives a novel its files again under the address it had, whatever they say about themselves. */
    suspend fun putBack(key: String, picked: List<PickedBook>, title: String) = changes.withLock {
        withContext(Dispatchers.IO) {
            val home = File(folder, key)
            home.deleteRecursively()
            append(home, Novel(title, picked.first().info.author, picked.first().info.about), picked)
        }
    }

    /** Adds more files at the end of a novel. */
    suspend fun keepNext(key: String, picked: List<PickedBook>) = changes.withLock {
        withContext(Dispatchers.IO) { append(File(folder, key), novel(key), picked) }
    }

    private fun append(home: File, novel: Novel, picked: List<PickedBook>) {
        home.mkdirs()
        val from = novel.books.size
        val books = picked.mapIndexed { i, p ->
            val name = "${from + i + 1}.epub"
            p.file.copyTo(File(home, name), overwrite = true)
            p.discard()
            Book(name, p.info.title, p.info.cover, p.info.chapters)
        }
        // Written last, so a copy that was cut off isn't taken for a novel.
        val part = File(home, "$ABOUT.part")
        part.writeText(json.encodeToString(Novel.serializer(), novel.copy(books = novel.books + books)))
        if (!part.renameTo(File(home, ABOUT))) throw IOException("There's no room to save the book.")
        _version.update { it + 1 }
    }

    fun has(key: String) = File(folder, "$key/$ABOUT").exists()

    /** How many files a novel is made of. */
    suspend fun count(key: String): Int = withContext(Dispatchers.IO) { runCatching { novel(key).books.size }.getOrDefault(0) }

    /** Deletes the copies that no novel in the library uses, except brand-new ones. The user's own files are never touched. */
    suspend fun clean(used: suspend () -> Set<String>) = changes.withLock {
        withContext(Dispatchers.IO) {
            val there = folder.listFiles().orEmpty()
            if (there.isEmpty()) return@withContext
            val keep = used()
            there.filter { it.name !in keep && System.currentTimeMillis() - it.lastModified() > JUST_MADE }.forEach { it.deleteRecursively() }
            _version.update { it + 1 }
        }
    }

    /** What's at an address such as "book:key/1/images/map.png". */
    fun picture(address: String): ByteArray {
        val (key, book, path) = address.removePrefix(BOOK).split('/', limit = 3).takeIf { it.size == 3 } ?: throw BookMissing()
        if (!NAME.matches(key)) throw BookMissing()
        val file = File(folder, "$key/${book.toInt()}.epub")
        if (!file.exists()) throw BookMissing()
        return Epub(file).use { it.read(path) }
    }

    override suspend fun getMangaUpdate(manga: SManga, chapters: List<SChapter>, fetchDetails: Boolean, fetchChapters: Boolean): SMangaUpdate = withContext(Dispatchers.IO) {
        val key = manga.url
        val novel = novel(key)
        val details = SManga.create().apply {
            url = key
            title = novel.title
            author = novel.author
            description = novel.about
            thumbnail_url = novel.books.withIndex().firstOrNull { it.value.cover != null }?.let { (i, b) -> "$BOOK$key/${i + 1}/${b.cover}" }
            status = SManga.UNKNOWN
        }
        val all = novel.books.flatMapIndexed { b, book -> book.chapters.mapIndexed { c, chapter -> Triple(b + 1, c, chapter) } }
        val numbers = chapterNumbers(all.map { it.third.name to null }, unique = true)
        val found = all.mapIndexed { i, (book, c, chapter) ->
            SChapter.create().apply {
                url = "$key/$book/$c"
                name = chapter.name
                chapter_number = numbers[i]
                memo = if (novel.books.size > 1) JsonObject(mapOf("book" to JsonPrimitive(book))) else JsonObject(emptyMap())
            }
        }
        SMangaUpdate(details, found.asReversed())
    }

    override suspend fun chapterText(chapter: SChapter): String = withContext(Dispatchers.IO) {
        val (key, book, c) = chapter.url.split('/').takeIf { it.size == 3 } ?: throw BookMissing()
        val which = novel(key).books.getOrNull(book.toInt() - 1) ?: throw BookMissing()
        val file = File(folder, "$key/${which.file}")
        if (!file.exists()) throw BookMissing()
        Epub(file).use { it.text(which.chapters.getOrNull(c.toInt()) ?: throw BookMissing(), "$BOOK$key/$book/") }
    }

    override suspend fun getPopularManga(page: Int) = MangasPage(emptyList(), false)
    override suspend fun getLatestUpdates(page: Int) = MangasPage(emptyList(), false)
    override suspend fun getSearchManga(page: Int, query: String, filters: FilterList) = MangasPage(emptyList(), false)

    companion object {
        /** Never changes, because the library remembers it. */
        const val ID = 1L
        private const val ABOUT = "novel.json"
        private const val JUST_MADE = 60_000L
        private val NAME = Regex("[0-9a-f]{20}")
        private val json = Json { ignoreUnknownKeys = true }

        /** The same book gets the same name on every phone, so after a backup its place is found again. */
        fun keyOf(title: String, author: String?): String {
            fun plain(text: String?) = text.orEmpty().lowercase().filter { it.isLetterOrDigit() }
            return MessageDigest.getInstance("SHA-256").digest("${plain(title)}/${plain(author)}".toByteArray()).take(10).joinToString("") { "%02x".format(it) }
        }
    }
}

/** Whether it comes from the user's own files. */
val app.lumi.data.Series.fromFiles: Boolean get() = sourceId == Books.ID

/** What several files look like together. */
class Shelfful(val books: List<PickedBook>, /** The name of the story they all belong to, or null if they look like different ones. */ val story: String?)

/** Puts files in order and says whether they look like the parts of one story. */
fun together(picked: List<PickedBook>): Shelfful {
    fun PickedBook.part(): Pair<String, Float?> {
        info.series?.let { return it to info.number }
        val m = PART.find(info.title) ?: PART.find(name.removeSuffix(".epub")) ?: return info.title to null
        return (if (m.range.first == 0) info.title else info.title.take(m.range.first).ifEmpty { info.title }).trim(' ', ',', ':', '-', '–', '(', '#') to m.groupValues[1].toFloatOrNull()
    }
    val parts = picked.associateWith { it.part() }
    val sorted = picked.sortedWith(compareBy<PickedBook> { parts.getValue(it).second ?: Float.MAX_VALUE }.thenBy { it.name.lowercase() })
    val stories = parts.values.map { it.first.lowercase().filter(Char::isLetterOrDigit) }.toSet()
    val authors = picked.map { it.info.author.orEmpty().lowercase() }.toSet()
    val one = picked.size > 1 && stories.size == 1 && authors.size == 1 && parts.values.map { it.second }.let { n -> n.count { it == null } <= 1 && n.toSet().size == n.size }
    return Shelfful(sorted, if (one) parts.getValue(sorted.first()).first else null)
}

private val PART = Regex("""[\s,:(\-–#]*(?:\b(?:vol(?:ume)?|book|part|bk)\b\.?\s*)?#?\s*(\d+(?:\.\d+)?)\)?\s*(?:[:\-–].*)?$""", RegexOption.IGNORE_CASE)
