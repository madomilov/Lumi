package app.lumi.test

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.lumi.data.Chapter
import app.lumi.data.Series
import app.lumi.lumi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Not a test: fills the app's own library, to look at it. Only runs when asked to with
 * "-e fill yes", because it changes what's in the app.
 */
@RunWith(AndroidJUnit4::class)
class Fill {
    private val parts = InstrumentationRegistry.getInstrumentation().targetContext.lumi
    private val db = parts.database

    @Before fun onlyWhenAsked() = assumeTrue(InstrumentationRegistry.getArguments().getString("fill") == "yes")

    /** Series from the test sources, in every state the library can show. */
    @Test fun made() = runBlocking {
        val sources = parts.sources.entries.first { !it.isNullOrEmpty() }!!.map { it.source }.distinctBy { it.name }
        var n = 0
        for (source in sources) for (found in source.getPopularManga(1).mangas) {
            val id = parts.library.open(source, found)
            parts.library.refresh(id)
            val chapters = parts.library.chaptersOnce(id)
            val at = chapters.size - 1
            when (n % 4) {
                0 -> parts.library.add(id, chapters[at / 2])
                1 -> { parts.library.add(id, chapters[at]); db.chapters().update(listOf(chapters[at].copy(fresh = true))) }
                2 -> parts.library.add(id, chapters[maxOf(0, at - 2)])
                else -> parts.library.add(id, caughtUp = true)
            }
            n++
        }
    }

    /** Novels from the made-up site in testsource/novels, in every state the shelf can show. */
    @Test fun novels() = runBlocking<Unit> {
        val code = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { parts.network.client.newCall(Request.Builder().url("http://localhost:8766/lumi-test.js").build()).execute().use { it.body.string() } }
        val plugin = parts.sources.add(parts.sources.inspect(code.byteInputStream())) as app.lumi.engine.Plugin.Ready
        val source = plugin.sources.single()
        source.getPopularManga(1).mangas.forEachIndexed { n, found ->
            val id = parts.library.open(source, found)
            parts.library.refresh(id)
            val chapters = parts.library.chaptersOnce(id)
            when (n % 4) {
                0 -> { parts.library.add(id, chapters[chapters.size * 2 / 3]); parts.library.savePlace(chapters[chapters.size * 2 / 3], 6, .4f, .42f) }
                1 -> { parts.library.add(id, chapters[chapters.size - 3]); db.chapters().update(chapters.takeLast(3).map { it.copy(fresh = true) }) }
                2 -> parts.library.add(id, caughtUp = true)
                else -> parts.library.add(id)
            }
        }
        parts.settings.updateData { it.copy(novels = true) }
    }

    /** The covers of popular series, from AniList's public list, to judge how real covers are cropped. */
    @Test fun real() = runBlocking {
        val source = parts.sources.entries.first { !it.isNullOrEmpty() }!!.first().source
        fun part(country: String) = "$country: Page(perPage: 10) { media(type: MANGA, countryOfOrigin: $country, format_not: NOVEL, isAdult: false, sort: POPULARITY_DESC) { title { english romaji } coverImage { extraLarge } } }"
        val query = kotlinx.serialization.json.JsonObject(mapOf("query" to kotlinx.serialization.json.JsonPrimitive("query { ${part("KR")} ${part("CN")} }")))
        val request = Request.Builder().url("https://graphql.anilist.co").post(query.toString().toRequestBody("application/json".toMediaType())).build()
        val data = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            parts.network.client.newCall(request).execute().use { Json.parseToJsonElement(it.body.string()) }
        }.jsonObject.getValue("data").jsonObject
        val media = data.getValue("KR").jsonObject.getValue("media").jsonArray.zip(data.getValue("CN").jsonObject.getValue("media").jsonArray).flatMap { it.toList() }
        media.forEachIndexed { i, m ->
            val title = m.jsonObject.getValue("title").jsonObject.let { t -> (t["english"].takeIf { it !is JsonNull } ?: t["romaji"])!!.jsonPrimitive.content }
            val cover = m.jsonObject.getValue("coverImage").jsonObject.getValue("extraLarge").jsonPrimitive.content
            val now = System.currentTimeMillis() - i * 60_000
            val id = db.series().insert(Series(sourceId = source.id, url = "cover-check-$i", title = title, coverUrl = cover, inLibrary = true, addedAt = now, lastReadAt = now))
            val fresh = i % 3 == 1
            db.chapters().insert(List(8) { c ->
                Chapter(seriesId = id, url = "$i-$c", name = "Chapter ${c + 1}", number = c + 1f, position = c, uploadedAt = now - (8 - c) * 7 * 86_400_000L, read = c < 7 || i > 12, fresh = fresh && c == 7 && i <= 12)
            })
        }
    }

    /** Popular series, all read. The pretend site has some others, so that there's something to suggest. */
    @Test fun finished() = runBlocking<Unit> {
        val source = parts.sources.entries.first { !it.isNullOrEmpty() }!!.first().source
        val query = "query { Page(perPage: 40) { media(type: MANGA, countryOfOrigin: KR, format_not: NOVEL, isAdult: false, sort: POPULARITY_DESC) { title { english romaji } coverImage { extraLarge } } } }"
        val request = Request.Builder().url("https://graphql.anilist.co")
            .post(kotlinx.serialization.json.JsonObject(mapOf("query" to kotlinx.serialization.json.JsonPrimitive(query))).toString().toRequestBody("application/json".toMediaType())).build()
        val media = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            parts.network.client.newCall(request).execute().use { Json.parseToJsonElement(it.body.string()) }
        }.jsonObject.getValue("data").jsonObject.getValue("Page").jsonObject.getValue("media").jsonArray.map { it.jsonObject }
        fun title(m: kotlinx.serialization.json.JsonObject) = m.getValue("title").jsonObject.let { t -> (t["english"].takeIf { it !is JsonNull } ?: t["romaji"])!!.jsonPrimitive.content }
        val (mine, others) = media.withIndex().partition { it.index < 16 && it.index % 2 == 0 }
        java.io.File(parts.app.filesDir, "test-extra").writeText(others.joinToString("\n") { title(it.value) })
        for ((i, m) in mine) {
            val now = System.currentTimeMillis() - i * 60_000
            val cover = m.getValue("coverImage").jsonObject.getValue("extraLarge").jsonPrimitive.content
            val id = db.series().insert(Series(sourceId = source.id, url = "finished-$i", title = title(m), coverUrl = cover, inLibrary = true, addedAt = now, lastReadAt = now, checkedAt = now, status = 2))
            db.chapters().insert(List(40) { c -> Chapter(seriesId = id, url = "$i-$c", name = "Chapter ${c + 1}", number = c + 1f, position = c, uploadedAt = now - (40 - c) * 7 * 86_400_000L, read = true) })
        }
    }
}
