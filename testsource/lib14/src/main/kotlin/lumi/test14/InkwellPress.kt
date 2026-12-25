package lumi.test14

import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.ParsedHttpSource
import lumi.testsite.TestSeries
import lumi.testsite.TestSite
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/** Written the way sources for plugin version 1.4 are: one method makes a request, the next reads the page. */
class InkwellPress : ParsedHttpSource() {
    override val name = "Inkwell Press"
    override val baseUrl = "https://${TestSite.HOST}"
    override val lang = "en"
    override val supportsLatest = true
    override val client: OkHttpClient = network.client.newBuilder().addInterceptor(TestSite("inkwell", series)).build()

    override fun popularMangaRequest(page: Int): Request = GET("$baseUrl/list?page=$page", headers)
    override fun popularMangaSelector() = "a.s"
    override fun popularMangaNextPageSelector() = "a.next"
    override fun popularMangaFromElement(element: Element): SManga = SManga.create().apply {
        title = element.select("b").text()
        thumbnail_url = element.select("img").attr("abs:src")
        setUrlWithoutDomain(element.attr("abs:href"))
    }

    override fun latestUpdatesRequest(page: Int): Request = GET("$baseUrl/list?sort=new&page=$page", headers)
    override fun latestUpdatesSelector() = popularMangaSelector()
    override fun latestUpdatesNextPageSelector() = popularMangaNextPageSelector()
    override fun latestUpdatesFromElement(element: Element) = popularMangaFromElement(element)

    override fun searchMangaRequest(page: Int, query: String, filters: FilterList): Request = GET("$baseUrl/list?q=$query&page=$page", headers)
    override fun searchMangaSelector() = popularMangaSelector()
    override fun searchMangaNextPageSelector() = popularMangaNextPageSelector()
    override fun searchMangaFromElement(element: Element) = popularMangaFromElement(element)

    // Leaves the title out on purpose. Many real sources do, and reading it then throws.
    override fun mangaDetailsParse(document: Document): SManga = SManga.create().apply {
        author = document.select(".by").text()
        description = document.select(".about").text()
        thumbnail_url = document.select(".cover").attr("abs:src")
        status = if (document.select(".state").text() == "Finished") SManga.COMPLETED else SManga.ONGOING
    }

    override fun chapterListSelector() = "a.c"
    override fun chapterFromElement(element: Element): SChapter = SChapter.create().apply {
        name = element.text()
        chapter_number = element.attr("data-n").toFloat()
        date_upload = System.currentTimeMillis() - element.attr("data-day").toLong() * 7 * 24 * 3_600_000
        setUrlWithoutDomain(element.attr("abs:href"))
    }

    override fun pageListParse(document: Document): List<Page> =
        document.select("img.p").mapIndexed { i, img -> Page(i, "", img.attr("abs:src")) }

    override fun imageUrlParse(document: Document): String = throw UnsupportedOperationException()

    private companion object {
        val series = listOf(
            TestSeries(1, "Rust", "Ha Seoyeon", "A swordsmith inherits a blade that remembers everyone it has cut.", 48),
            TestSeries(2, "The Last Cartographer of the Drowned Provinces", "Lin Bowen", "The maps are right. The coast is wrong.", 112),
            TestSeries(3, "Lantern Tax", "Mo Rui", "Every light in the city is counted once a year. This year there is one too many.", 23),
            TestSeries(4, "I Was the Villain's Accountant and Now the Kingdom Gets Audited Every Spring", "Yoon Jiwoo", "Someone has to read the receipts.", 67),
            TestSeries(5, "Crane Season", "Bae Minseo", "Two rival inns, one frozen lake, forty days.", 40, finished = true),
            TestSeries(6, "Level One Janitor", "Seo Dahyun", "The dungeon is cleared. Now it needs mopping.", 156),
            TestSeries(7, "Salt Oath", "Gu Yunfei", "He promised the sea a favour. It has come to ask.", 9),
            TestSeries(8, "Midnight Dispatch", "Oh Taerin", "Letters for people who don't exist yet.", 31),
        )
    }
}
