package lumi.testsite

import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

class TestSeries(val id: Int, val title: String, val author: String, val about: String, val chapters: Int, val finished: Boolean = false)

/** A pretend site. Every request to [HOST] is answered here, after a short wait like a real one. */
class TestSite(private val prefix: String, private val series: List<TestSeries>, private val waitMs: Long = 250) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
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
