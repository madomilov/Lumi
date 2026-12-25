package app.lumi.engine

import androidx.datastore.core.DataStoreFactory
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.lumi.data.AniList
import app.lumi.data.Chapter
import app.lumi.data.LumiDatabase
import app.lumi.data.LumiSettings
import app.lumi.data.LumiSettingsSerializer
import app.lumi.data.Series
import app.lumi.library.Ideas
import app.lumi.library.IdeasNow
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.util.Collections

/** Suggestions from start to end, with a pretend AniList and pretend sources. */
@RunWith(AndroidJUnit4::class)
class IdeasTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val root = File(app.cacheDir, "ideas-test-${System.nanoTime()}").apply { mkdirs() }
    private val db = Room.inMemoryDatabaseBuilder(app, LumiDatabase::class.java).build()
    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val settings = DataStoreFactory.create(LumiSettingsSerializer, scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)) { File(root, "settings.json") }

    private val shop = Shop(1, "One", "Second", "Third", "Fourth", "Fifth", "Sixth", "A Novel", "Grown Up", "Owned")
    private val asked = Collections.synchronizedList(mutableListOf<String>())
    private val online = MutableStateFlow(true)
    private val sources = MutableStateFlow<List<Source>>(listOf(shop))

    /** Everyone who liked Rust likes these, the first one most. */
    private val liked = listOf("Nowhere To Be Found", "Second", "Owned", "Third", "A Novel", "Grown Up", "Fourth", "Fifth", "Sixth")
    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val body = Buffer().also { chain.request().body!!.writeTo(it) }.readUtf8()
        val titles = Json.parseToJsonElement(body).jsonObject.getValue("variables").jsonObject.values.map { it.jsonPrimitive.content }
        asked += titles
        val parts = titles.mapIndexed { i, t ->
            val nodes = if (t != "Rust") "" else liked.withIndex().joinToString { (n, name) ->
                """{"rating": ${900 - n * 50}, "mediaRecommendation": {"id": ${n + 1}, "type": "MANGA", "format": "${if (name == "A Novel") "NOVEL" else "MANGA"}", "isAdult": ${name == "Grown Up"},
                    "title": {"english": ${if (name == "Third") "null" else "\"$name\""}, "romaji": "${if (name == "Third") "Third" else "Romaji $n"}"}, "synonyms": [], "bannerImage": "https://art.invalid/$n.jpg"}}"""
            }
            """"a$i": {"media": [{"title": {"english": "$t: Side Story", "romaji": null}, "synonyms": ["$t"], "recommendations": {"nodes": []}},
                {"title": {"english": "$t", "romaji": null}, "synonyms": [], "recommendations": {"nodes": [$nodes]}}]}"""
        }
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body("""{"data": {${parts.joinToString()}}}""".toResponseBody("application/json".toMediaType())).build()
    }.build()

    private fun start() = Ideas(db, settings, AniList(client, "https://anilist.invalid", pause = 0), Turns(), File(root, "ideas.json"), sources, online).also { it.start(scope) }

    /** What's on the page once nothing more is coming. */
    private suspend fun Ideas.settled(ok: (IdeasNow) -> Boolean = { true }): List<String> =
        withTimeout(10_000) { now.filterNotNull().first { !it.looking && ok(it) } }.ideas.map { it.series.title }

    private suspend fun add(title: String, chapters: Int = 40, unread: Int = 0): Long {
        val now = System.currentTimeMillis()
        val id = db.series().insert(Series(sourceId = 1, url = "/$title", title = title, inLibrary = true, addedAt = now, lastReadAt = now))
        db.chapters().insert(List(chapters) { Chapter(seriesId = id, url = "$it", name = "Chapter $it", number = it.toFloat(), position = it, read = it < chapters - unread) })
        return id
    }

    @After fun tidy() {
        // Closing the database under a question that's still being answered would end the whole run.
        runBlocking { scope.coroutineContext.job.cancelAndJoin() }
        db.close()
        root.deleteRecursively()
    }

    @Test fun novelsDontCount() = runBlocking<Unit> {
        add("Rust")
        // Hundreds of chapters to read, and AniList must never hear of it.
        val novel = add("A Long Novel", chapters = 900, unread = 800)
        db.series().update(db.series().get(novel)!!.copy(novel = true))
        assertTrue(start().settled { it.ideas.isNotEmpty() }.isNotEmpty())
        assertEquals(listOf("Rust"), asked.toList())
    }

    @Test fun onlyWhatASourceHasTheBestFirst() = runBlocking<Unit> {
        add("Rust"); add("Owned")
        val ideas = start()
        val sizes = Collections.synchronizedSet(mutableSetOf<Int>())
        scope.launch { ideas.now.collect { sizes += it?.ideas?.size ?: 0 } }
        assertEquals(listOf("Second", "Third", "Fourth", "Fifth", "Sixth"), ideas.settled { it.ideas.size == 5 })
        assertTrue("the page fills at once, not one by one: $sizes", 1 !in sizes && 2 !in sizes)
        val first = ideas.now.value!!.ideas.first()
        assertEquals("Rust", first.because)
        assertEquals("https://art.invalid/1.jpg", first.series.bannerUrl)
        assertEquals("/Second", first.series.url)
        assertFalse("nothing that's known gets looked up", shop.asked.any { it in listOf("Owned", "A Novel", "Grown Up") })
    }

    @Test fun theNextOneIsThereAtOnce() = runBlocking<Unit> {
        add("Rust")
        val ideas = start()
        ideas.settled { it.ideas.size == 5 }
        settings.updateData { it.copy(notForMe = setOf(2)) }
        assertEquals(listOf("Owned", "Third", "Fourth"), ideas.settled { it.ideas.firstOrNull()?.id != 2L }.take(3))
        settings.updateData { it.copy(notForMe = emptySet()) }
        assertEquals("Second", ideas.settled { it.ideas.firstOrNull()?.id == 2L }.first())
    }

    @Test fun addingOneTakesItOff() = runBlocking<Unit> {
        add("Rust")
        val ideas = start()
        ideas.settled { it.ideas.size == 5 }
        add("Second", unread = 0)
        assertEquals("Owned", ideas.settled { it.ideas.none { i -> i.series.title == "Second" } }.first())
    }

    @Test fun switchedOffItAsksNobody() = runBlocking<Unit> {
        settings.updateData { it.copy(suggest = false) }
        add("Rust")
        val ideas = start()
        delay(700)
        assertEquals(emptyList<String>(), ideas.settled())
        assertEquals(emptyList<String>(), asked + shop.asked)
        settings.updateData { it.copy(suggest = true) }
        assertEquals("Second", ideas.settled { it.ideas.isNotEmpty() }.first())
        settings.updateData { it.copy(suggest = false) }
        assertEquals(emptyList<String>(), ideas.settled { it.ideas.isEmpty() })
    }

    @Test fun itWaitsUntilFewChaptersAreLeft() = runBlocking<Unit> {
        val id = add("Rust", unread = 9)
        val ideas = start()
        delay(700)
        assertEquals(emptyList<String>(), asked + shop.asked)
        db.chapters().markRead(db.chapters().of(id).filter { !it.read }.take(6).map { it.id })
        assertEquals("Second", ideas.settled { it.ideas.isNotEmpty() }.first())
    }

    @Test fun theyAreStillThereWithoutInternetAndNotAskedAgain() = runBlocking<Unit> {
        add("Rust")
        val before = start().settled { it.ideas.size == 5 }
        scope.cancel()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        online.value = false
        assertEquals(before, start().settled { it.ideas.isNotEmpty() })
        scope.cancel()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        online.value = true
        val times = asked.size to shop.asked.size
        val ideas = start()
        delay(700)
        assertEquals(before, ideas.settled())
        assertEquals(times, asked.size to shop.asked.size)
    }

    @Test fun aSourceThatIsDownIsAskedOnceAndNotTakenAsANo() = runBlocking<Unit> {
        shop.down = true
        add("Rust")
        val ideas = start()
        delay(700)
        assertEquals(emptyList<String>(), ideas.settled())
        assertEquals(1, shop.asked.size)
        shop.down = false
        // Coming back online starts it again.
        online.value = false
        delay(100)
        online.value = true
        assertEquals("Second", ideas.settled { it.ideas.isNotEmpty() }.first())
    }

    @Test fun onlyInALanguageTheUserReads() = runBlocking<Unit> {
        val other = Shop(2, "Uno", *liked.toTypedArray(), lang = "es")
        sources.value = listOf(other, shop)
        add("Rust")
        val ideas = start()
        ideas.settled { it.ideas.isNotEmpty() }
        assertTrue(ideas.now.value!!.ideas.all { it.series.sourceId == 1L })
        assertEquals(emptyList<String>(), other.asked)
    }

    /** Finds a title only when asked for exactly that, and other things that aren't it. */
    private class Shop(override val id: Long, override val name: String, vararg val has: String, override val lang: String = "en") : CatalogueSource {
        val asked: MutableList<String> = Collections.synchronizedList(mutableListOf())
        @Volatile var down = false
        override val supportsLatest = false
        override fun getFilterList() = FilterList()
        override suspend fun getPopularManga(page: Int) = MangasPage(emptyList(), false)
        override suspend fun getLatestUpdates(page: Int) = MangasPage(emptyList(), false)
        override suspend fun getSearchManga(page: Int, query: String, filters: FilterList): MangasPage {
            asked += query
            delay(30)
            if (down) throw IOException("Down")
            val titles = listOf("$query 2") + has.filter { it == query }
            return MangasPage(titles.map { t -> SManga.create().apply { url = "/$t"; title = t } }, false)
        }
        override suspend fun getMangaUpdate(manga: SManga, chapters: List<SChapter>, fetchDetails: Boolean, fetchChapters: Boolean) = SMangaUpdate(manga, chapters)
        override suspend fun getPageList(chapter: SChapter) = emptyList<Page>()
    }
}
