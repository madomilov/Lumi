package lumi.testsite

import android.app.Application
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File

class TestSeries(val id: Int, val title: String, val author: String, val about: String, val chapters: Int, val finished: Boolean = false)

/**
 * A pretend site. Every request to [HOST] is answered here, after a short wait like a real one.
 *
 * To make it publish new chapters, put a file called test-releases in the app's own folder, with lines
 * such as "6 2": two more chapters for series 6. A file called test-extra has titles of more series, one per line.
 */
class TestSite(private val prefix: String, private val listed: List<TestSeries>, private val waitMs: Long = 250) : Interceptor {

    private val series: List<TestSeries>
        get() {
            val file = File(Injekt.get<Application>().filesDir, "test-releases")
            val more = if (file.exists()) file.readLines().map { it.trim().split(' ') }.filter { it.size == 2 }.associate { (id, n) -> id.toInt() to n.toInt() } else emptyMap()
            val extra = File(Injekt.get<Application>().filesDir, "test-extra").takeIf { it.exists() }?.readLines().orEmpty()
                .mapIndexed { i, title -> TestSeries(100 + i, title, "Nobody", "Only here to be found.", 12 + i) }
            return (listed + extra).map { s -> TestSeries(s.id, s.title, s.author, s.about, s.chapters + (more[s.id] ?: 0), s.finished) }
        }

    override fun intercept(chain: Interceptor.Chain): Response {
        // A file called test-offline makes the site unreachable, as if the phone had no internet.
        if (File(Injekt.get<Application>().filesDir, "test-offline").exists()) throw java.net.UnknownHostException(HOST)
        val url = chain.request().url
        if (url.host != HOST) return chain.proceed(chain.request())
        Thread.sleep(waitMs)
        val (type, body) = answer(url) ?: return chain.reply(404, "text/plain", "Not here".toByteArray())
        return chain.reply(200, type, body)
    }

    private fun Interceptor.Chain.reply(code: Int, type: String, body: ByteArray) = Response.Builder()
        .request(request()).protocol(Protocol.HTTP_1_1).code(code).message(if (code == 200) "OK" else "Error")
        .body(body.toResponseBody(type.toMediaType())).build()

    private fun answer(url: HttpUrl): Pair<String, ByteArray>? {
        val path = url.pathSegments.filter { it.isNotEmpty() }
        val one = path.getOrNull(1)?.substringBefore('.')?.toIntOrNull()?.let { id -> series.find { it.id == id } }
        return when (path.firstOrNull()) {
            "list" -> {
                val query = url.queryParameter("q").orEmpty()
                val page = url.queryParameter("page")?.toInt() ?: 1
                val all = series.filter { it.title.contains(query, ignoreCase = true) }
                    .let { if (url.queryParameter("sort") == "new") it.reversed() else it }
                val part = all.drop((page - 1) * PAGE).take(PAGE)
                html(
                    part.joinToString("") { """<a class="s" href="/series/${it.id}"><img src="${cover(it)}"><b>${it.title}</b></a>""" } +
                        if (all.size > page * PAGE) """<a class="next">More</a>""" else "",
                )
            }
            "series" -> one?.let { s ->
                html(
                    """<h1>${s.title}</h1><img class="cover" src="${cover(s)}"><p class="by">${s.author}</p>""" +
                        """<p class="about">${s.about}</p><p class="state">${if (s.finished) "Finished" else "Ongoing"}</p>""" +
                        numbers(s).reversed().joinToString("") { n ->
                            """<a class="c" href="/read/${s.id}/$n" data-n="$n" data-day="${s.chapters - n.toFloat().toInt()}">Chapter $n${name(s, n)}</a>"""
                        },
                )
            }
            "read" -> one?.let { s ->
                val n = path[2]
                html((0 until pages(s, n)).joinToString("") { """<img class="p" src="https://$HOST/page/${s.id}/$n/$it.jpg">""" })
            }
            "cover" -> one?.let { "image/png" to Drawing.cover(it, prefix) }
            "page" -> one?.let { s ->
                val p = path[3].substringBefore('.').toInt()
                "image/jpeg" to Drawing.page(s, path[2], p, pages(s, path[2]), tall = s.title == "Rust" && path[2] == "3" && p == 1)
            }
            else -> null
        }
    }

    private fun html(body: String) = "text/html; charset=utf-8" to "<html><body>$body</body></html>".toByteArray()
    private fun cover(s: TestSeries) = "https://$HOST/cover/${s.id}.png"
    /** Chapter 5 of Rust is as long as the longest real ones. Chapter 3 has one very tall page. */
    private fun pages(s: TestSeries, n: String) = if (s.title == "Rust" && n == "5") 80 else 5 + (s.id * 7 + n.hashCode()).mod(5)

    /** Every tenth chapter has an extra one after it, like 10.5. */
    private fun numbers(s: TestSeries) = (1..s.chapters).flatMap { if (it % 10 == 0) listOf("$it", "$it.5") else listOf("$it") }

    private fun name(s: TestSeries, n: String) = when ((s.id + n.hashCode()).mod(4)) {
        0 -> ": The gate"
        1 -> ": A promise at the old bridge, part ${1 + n.hashCode().mod(3)}"
        2 -> ""
        else -> ": Rain"
    }

    companion object {
        const val HOST = "site.lumi.invalid"
        const val PAGE = 6
    }
}
