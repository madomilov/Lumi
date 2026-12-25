package lumi.test16

import androidx.preference.PreferenceScreen
import androidx.preference.SwitchPreferenceCompat
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.source.ConfigurableSource
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.SourceFactory
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import lumi.testsite.TestSeries
import lumi.testsite.TestSite
import okhttp3.OkHttpClient
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import uy.kohesive.injekt.injectLazy

/** One plugin with two sources, like those that offer several languages. */
class SecondMoonFactory : SourceFactory {
    override fun createSources(): List<Source> = listOf(SecondMoon("en"), SecondMoon("es"))
}

/** Written the way sources for plugin version 1.6 are: one method per thing, all of them suspending. */
class SecondMoon(override val lang: String) : HttpSource(), ConfigurableSource {
    override val name = "Second Moon"
    override val baseUrl = "https://${TestSite.HOST}"
    override val supportsLatest = true
    override val client: OkHttpClient = network.client.newBuilder().addInterceptor(TestSite("moon", series, waitMs = 120)).build()
    private val json: Json by injectLazy()

    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        SwitchPreferenceCompat(screen.context).apply {
            key = "extras"
            title = "Hide extra chapters"
            setDefaultValue(true)
        }.let(screen::addPreference)
    }

    override suspend fun getPopularManga(page: Int) = list("page=$page")
    override suspend fun getLatestUpdates(page: Int) = list("sort=new&page=$page")
    override suspend fun getSearchManga(page: Int, query: String, filters: FilterList) = list("q=$query&page=$page")

    private suspend fun list(query: String): MangasPage {
        val page = read("/list?$query")
        val found = page.select("a.s").map {
            SManga.create().apply {
                url = it.attr("href")
                title = it.select("b").text()
                thumbnail_url = it.select("img").attr("abs:src")
            }
        }
        return MangasPage(found, page.select("a.next").isNotEmpty())
    }

    override suspend fun getMangaUpdate(manga: SManga, chapters: List<SChapter>, fetchDetails: Boolean, fetchChapters: Boolean): SMangaUpdate {
        val page = read(manga.url)
        val details = SManga.create().apply {
            url = manga.url
            thumbnail_url = page.select(".cover").attr("abs:src")
            title = page.select("h1").text()
            author = page.select(".by").text()
            description = page.select(".about").text()
            genre = "Fantasy, Mystery"
            status = SManga.ONGOING
        }
        val found = page.select("a.c").map {
            SChapter.create().apply {
                url = it.attr("href")
                name = it.text()
                chapter_number = it.attr("data-n").toFloat()
                date_upload = System.currentTimeMillis() - it.attr("data-day").toLong() * 7 * 24 * 3_600_000
                // Version 1.6 lets a source keep notes with a chapter. Pages only load if Lumi gives them back.
                memo = buildJsonObject { put("path", it.attr("href")) }
            }
        }
        return SMangaUpdate(details, found)
    }

    override suspend fun getPageList(chapter: SChapter): List<Page> {
        // Goes through the app's own Json, which also checks that Lumi hands that over.
        val memo = json.parseToJsonElement(chapter.memo.toString()).jsonObject
        val path = memo.getValue("path").jsonPrimitive.content
        return read(path).select("img.p").mapIndexed { i, img -> Page(i, imageUrl = img.attr("abs:src")) }
    }

    private suspend fun read(path: String): Document =
        client.newCall(GET(baseUrl + path, headers)).awaitSuccess().use { Jsoup.parse(it.body.string(), baseUrl) }

    private companion object {
        val series = listOf(
            TestSeries(21, "Second Moon Rising", "Kwon Haneul", "One night the sky had two of them.", 74),
            TestSeries(22, "Tea for the Executioner", "Shen Yao", "He retires tomorrow. He has one guest left.", 18),
            TestSeries(23, "Rust Belt Exorcist", "Jang Doyun", "The factory closed. The night shift didn't.", 88),
            // Inkwell Press has this one too, with other chapters.
            TestSeries(25, "Midnight Dispatch", "Oh Taerin", "Letters for people who don't exist yet.", 33),
            TestSeries(24, "Paper Tigers", "Fang Lin", "Their school lost every match for a hundred years.", 52),
        )
    }
}
