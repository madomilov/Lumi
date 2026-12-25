package lumi.trouble

import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.SourceFactory
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.HttpSource
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

/** Sources that fail, each in its own way. None of them may get in the way of the others. */
class TroubleFactory : SourceFactory {
    override fun createSources(): List<Source> = listOf(
        Trouble("Broken Bridge", 500),
        Trouble("Locked Gate", 403),
        Trouble("Wild Throw", 0),
    )
}

class Trouble(override val name: String, private val code: Int) : HttpSource() {
    // A real address that's reserved for examples, so that opening the site shows something.
    override val baseUrl = "https://example.com"
    override val lang = "en"
    override val supportsLatest = true
    override val client: OkHttpClient = network.client.newBuilder().addInterceptor(Interceptor { chain ->
        // An Error and not an Exception, like a plugin that was built against something Lumi doesn't have.
        if (code == 0) throw NoSuchMethodError("lumi.trouble.Nothing.here()")
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("Trouble")
            .body("Trouble".toResponseBody("text/plain".toMediaType())).build()
    }).build()

    override fun popularMangaRequest(page: Int): Request = GET(baseUrl, headers)
    override fun latestUpdatesRequest(page: Int): Request = GET(baseUrl, headers)
    override fun searchMangaRequest(page: Int, query: String, filters: FilterList): Request = GET(baseUrl, headers)
    override fun popularMangaParse(response: Response): MangasPage = throw UnsupportedOperationException()
    override fun latestUpdatesParse(response: Response): MangasPage = throw UnsupportedOperationException()
    override fun searchMangaParse(response: Response): MangasPage = throw UnsupportedOperationException()
    override fun mangaDetailsParse(response: Response): SManga = throw UnsupportedOperationException()
    override fun chapterListParse(response: Response): List<SChapter> = throw UnsupportedOperationException()
    override fun pageListParse(response: Response): List<Page> = throw UnsupportedOperationException()
    override fun imageUrlParse(response: Response): String = throw UnsupportedOperationException()
}
