package app.lumi.novels

import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.MultiSelectListPreference
import androidx.preference.PreferenceScreen
import androidx.preference.SwitchPreferenceCompat
import eu.kanade.tachiyomi.source.ConfigurableSource
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.IOException
import java.security.MessageDigest

/** A source of novels. Its chapters are text instead of pages. */
interface TextSource : Source {
    /** The text of a chapter, as HTML. */
    suspend fun chapterText(chapter: SChapter): String

    /** Where its novels come from. Pictures without a full address are from there. */
    val site: String

    /** Everything it has is on this phone already. */
    val onPhone: Boolean get() = false

    override suspend fun getPageList(chapter: SChapter): List<Page> = throw UnsupportedOperationException("Novels have no pages")
}

val Source.isNovels: Boolean get() = this is TextSource

/** A novel source in LNReader's format. */
open class NovelSource(val about: NovelScript.About, val script: NovelScript) : TextSource {
    override val id = idOf(about.id)
    override val name = about.name
    override val lang = about.lang

    /** The format has no way to say no, and a source that can't do it answers with what's popular. */
    override val supportsLatest = true
    override val site: String get() = about.site

    override suspend fun getPopularManga(page: Int) = list("popular", page, false)
    override suspend fun getLatestUpdates(page: Int) = list("popular", page, true)
    override suspend fun getSearchManga(page: Int, query: String, filters: FilterList) = list("search", query, page)

    private suspend fun list(job: String, vararg args: Any): MangasPage {
        val answer = script.call(job, *args)
        val found = NovelScript.json.decodeFromJsonElement<List<Listed>>(answer.result)
        if (found.isEmpty()) answer.problem?.let { throw it }
        return MangasPage(found.distinctBy { it.path }.map { n -> SManga.create().apply { url = n.path; title = n.name; thumbnail_url = n.cover } }, found.isNotEmpty())
    }

    /** Lumi gives [chapters] in reading order. Like every source, this answers with the newest first. */
    override suspend fun getMangaUpdate(manga: SManga, chapters: List<SChapter>, fetchDetails: Boolean, fetchChapters: Boolean): SMangaUpdate {
        val answer = script.call("novel", manga.url)
        val novel = NovelScript.json.decodeFromJsonElement<Novel>(answer.result)
        if (novel.name.isEmpty() && novel.chapters.isEmpty()) throw answer.problem ?: ScriptConfused("It has no name and no chapters.")
        val details = SManga.create().apply {
            url = manga.url
            memo = manga.memo
            title = novel.name.ifEmpty { runCatching { manga.title }.getOrDefault("") }
            author = novel.author
            artist = novel.artist
            description = novel.summary
            genre = novel.genres
            status = STATUS[novel.status] ?: SManga.UNKNOWN
            thumbnail_url = novel.cover ?: manga.thumbnail_url
        }
        if (!fetchChapters) return SMangaUpdate(details, chapters)
        val all = if (novel.pages > 1) pages(manga.url, novel, chapters.map(::known)) else novel.chapters
        if (all.isEmpty()) answer.problem?.let { throw it }
        return SMangaUpdate(details, chaptersOf(all).asReversed())
    }

    /**
     * Long novels list their chapters on many pages. New ones come at the end, so after the first time only the last
     * known page and what comes after it are asked for.
     */
    private suspend fun pages(path: String, novel: Novel, known: List<Listing>): List<Listing> {
        val first = novel.chapters.map { it.copy(page = "1") }
        val had = known.groupBy { it.page.toIntOrNull() ?: 0 }
        if (first.isEmpty() && 1 in had) throw IOException(LEFT_OUT)
        val last = had.keys.maxOrNull() ?: 0
        val same = last in 2..novel.pages && (1..last).all { it in had } && had.getValue(1).map { it.path } == first.map { it.path }
        val from = if (same) last else 2
        return first + (2 until from).flatMap { had.getValue(it) } + (from..novel.pages).flatMap { n ->
            // Scripts don't always say what went wrong, and its chapters would go, with everything that was read.
            page(path, n).ifEmpty { if (n in had) throw IOException(LEFT_OUT) else emptyList() }
        }
    }

    private suspend fun page(path: String, n: Int): List<Listing> {
        for (wait in listOf(1_500L, 4_000L, 0L)) {
            val problem = try {
                val answer = script.call("page", path, n)
                val found = NovelScript.json.decodeFromJsonElement<List<Listing>>(answer.result).map { it.copy(page = "$n") }
                if (found.isNotEmpty()) return found
                // A page that's empty without a reason is just empty. That happens at the end of a list.
                answer.problem ?: return emptyList()
            } catch (e: IOException) {
                e
            }
            // One page missing in the middle would look like chapters that are gone.
            if (wait == 0L || problem is ScriptConfused) throw problem
            delay(wait)
        }
        return emptyList()
    }

    override suspend fun chapterText(chapter: SChapter): String {
        val answer = script.call("chapter", chapter.url)
        return answer.result.jsonPrimitive.content.ifBlank { throw answer.problem ?: IOException("The source has no text for this chapter.") }
    }

    private fun known(c: SChapter) = Listing(c.name, c.url, c.memo["number"]?.jsonPrimitive?.doubleOrNull, c.date_upload, c.scanlator.orEmpty(), c.memo["page"]?.jsonPrimitive?.contentOrNull.orEmpty())

    @Serializable private class Listed(val name: String, val path: String, val cover: String? = null)

    @Serializable
    private class Novel(
        val name: String = "", val cover: String? = null, val author: String = "", val artist: String = "", val genres: String = "",
        val summary: String = "", val status: String = "", val chapters: List<Listing> = emptyList(), val pages: Int = 1,
    )

    @Serializable
    private data class Listing(val name: String, val path: String, val number: Double? = null, val time: Long = 0, val by: String = "", val page: String = "")

    private fun chaptersOf(all: List<Listing>): List<SChapter> {
        val own = all.distinctBy { it.path }
        val numbers = chapterNumbers(own.map { it.name to it.number?.toFloat() })
        return own.mapIndexed { i, c ->
            SChapter.create().apply {
                url = c.path
                name = c.name
                chapter_number = numbers[i]
                date_upload = c.time
                scanlator = c.by.ifEmpty { null }
                // What the source said itself. The number above can be Lumi's own count.
                memo = JsonObject(listOfNotNull(c.page.ifEmpty { null }?.let { "page" to JsonPrimitive(it) }, c.number?.let { "number" to JsonPrimitive(it) }).toMap())
            }
        }
    }

    companion object {
        private const val LEFT_OUT = "The source left out some of its chapters."
        private val STATUS = mapOf(
            "Ongoing" to SManga.ONGOING, "Completed" to SManga.COMPLETED, "Licensed" to SManga.LICENSED, "Publishing Finished" to SManga.PUBLISHING_FINISHED,
            "Cancelled" to SManga.CANCELLED, "On Hiatus" to SManga.ON_HIATUS, "Inactive" to SManga.ON_HIATUS,
        )

        /** A number that stays the same on every phone, so a backup finds its source again. */
        fun idOf(id: String): Long = MessageDigest.getInstance("SHA-256").digest("lnreader/$id".toByteArray()).take(8)
            .fold(0L) { all, byte -> all shl 8 or (byte.toLong() and 0xff) } and Long.MAX_VALUE
    }
}

/** A novel source with settings of its own. Lumi draws them like those of any other source. */
class NovelSourceWithSettings(about: NovelScript.About, script: NovelScript) : NovelSource(about, script), ConfigurableSource {
    override fun setupPreferenceScreen(screen: PreferenceScreen) = about.settings.forEach { s ->
        val usual = runCatching { NovelScript.json.parseToJsonElement(s.value) }.getOrNull()
        val names = s.options.map { it.label }.toTypedArray()
        val values = s.options.map { it.value }.toTypedArray()
        val made = when (s.type) {
            "Switch" -> SwitchPreferenceCompat(screen.context).apply { setDefaultValue((usual as? JsonPrimitive)?.booleanOrNull ?: false) }
            "Select" -> ListPreference(screen.context).apply { entries = names; entryValues = values; setDefaultValue((usual as? JsonPrimitive)?.contentOrNull); setSummary("%s") }
            "CheckboxGroup" -> MultiSelectListPreference(screen.context).apply {
                entries = names; entryValues = values
                setDefaultValue((usual as? JsonArray).orEmpty().mapTo(HashSet()) { it.jsonPrimitive.content })
            }
            else -> EditTextPreference(screen.context).apply { setDefaultValue((usual as? JsonPrimitive)?.contentOrNull.orEmpty()) }
        }
        made.key = s.key
        made.title = s.label
        screen.addPreference(made)
    }
}

/**
 * Reading numbers for chapters in reading order, or -1 for the ones without. Lumi treats two chapters with the same
 * number as two versions of one, so a number is only given once.
 *
 * @param unique there are no two versions of anything here, so a number that comes back means that counting started again
 */
fun chapterNumbers(chapters: List<Pair<String, Float?>>, unique: Boolean = false): List<Float> {
    val said = chapters.map { (name, number) -> number?.takeIf { it >= 0 } ?: numberIn(name) }
    val seen = HashSet<Float>()
    val once = said.map { n -> if (n != null && seen.add(n)) n else null }
    val given = once.count { it != null }
    val repeated = said.count { it != null } - given
    // Books that start again at 1 for every volume, and names without numbers: counting says more.
    if (unique && repeated > 0 || repeated > 3 && repeated > chapters.size / 50 || given < chapters.size / 2) return chapters.indices.map { it + 1f }
    return once.map { it ?: -1f }
}

private val AFTER_WORD = Regex("""(?:\bchapter|\bchap|\bch|\bepisode|\bep|\bcapítulo|\bcapitulo|\bchapitre|\bkapitel|\bglava|\bглава|\bbölüm|\bchương|\bbab)\s*[-.:#№]*\s*(\d+(?:\.\d+)?)""", RegexOption.IGNORE_CASE)
private val CHINESE = Regex("""第\s*(\d+(?:\.\d+)?)\s*[章話话回화]""")
private val AT_START = Regex("""^\s*[#№]?\s*(\d+(?:\.\d+)?)(?=\s*(?:[-–—:.)\]]|화|$)|\s+\D)""")

private fun numberIn(name: String): Float? = (AFTER_WORD.find(name) ?: CHINESE.find(name) ?: AT_START.find(name))?.groupValues?.get(1)?.toFloatOrNull()
