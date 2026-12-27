package app.lumi.novels

import android.util.Log
import androidx.javascriptengine.JavaScriptIsolate
import app.lumi.BuildConfig
import eu.kanade.tachiyomi.network.HttpException
import eu.kanade.tachiyomi.network.await
import eu.kanade.tachiyomi.network.interceptor.rateLimit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.SocketTimeoutException
import java.nio.charset.Charset
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.seconds

/** The source stumbled over what the site sent. Usually the site changed. */
class ScriptConfused(val details: String) : IOException("This source couldn't read what the site sent. It may need an update.")

/** The file isn't a novel source. */
class NotANovelSource(val details: String) : IOException("This file isn't a source.")

/** What a source keeps on the phone for itself. The values are JSON. */
interface Kept {
    fun all(): Map<String, String>
    fun put(key: String, item: String?)
}

/**
 * One novel source, running. The script can't do anything by itself: it says what it wants, and this gets it from the
 * web or doesn't. Starts when it's first needed and stops when it's left alone for a while.
 */
class NovelScript(
    private val room: ScriptRoom,
    private val web: OkHttpClient,
    private val code: String,
    private val kept: Kept,
    /** What `localStorage` and `sessionStorage` had when the user was last on the site. */
    private val fromSite: () -> String? = { null },
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private var running: Running? = null
    private var idle: Job? = null

    /** What the script says about itself. */
    suspend fun about(): About = use { it.about }

    /**
     * Runs one of the jobs in core.js. [Answer.problem] is what went wrong with the last request, because many
     * sources say nothing about that and answer with nothing.
     */
    suspend fun call(job: String, vararg args: Any): Answer {
        val list = JsonArray(args.map { if (it is Number) JsonPrimitive(it) else if (it is Boolean) JsonPrimitive(it) else JsonPrimitive(it.toString()) })
        return use { it.call(job, list) }
    }

    class Answer(val result: JsonElement, val problem: Throwable?)

    /** Stops it. The next use starts it again, with new settings if they changed. */
    suspend fun stop() = lock.withLock { end() }

    private fun end() {
        idle?.cancel()
        running?.close()
        running = null
    }

    private suspend fun <T> use(block: suspend (Running) -> T): T = withContext(Dispatchers.IO) {
        val now = lock.withLock {
            idle?.cancel()
            (running?.takeIf { it.alive } ?: start().also { running = it }).also { if (++it.users > 1) it.crowded = true }
        }
        try {
            withTimeout(PATIENCE) { block(now) }
        } catch (e: TimeoutCancellationException) {
            // It may be going round in circles, and nothing else can end that.
            now.close()
            throw SocketTimeoutException()
        } finally {
            // Under the lock, so that it never stops what someone who comes in right now asks for. Also when this one was cancelled.
            withContext(NonCancellable) {
                lock.withLock {
                    if (--now.users == 0) {
                        now.rest()
                        now.crowded = false
                        if (running === now) idle = scope.launch {
                            delay(IDLE)
                            lock.withLock { if (now.users == 0 && running === now) end() }
                        }
                    }
                }
            }
        }
    }

    private suspend fun start(): Running {
        val isolate = room.enter(needsMore = MORE.containsMatchIn(code))
        try {
            val setup = buildJsonObject {
                put("kept", JsonObject(kept.all().mapNotNull { (k, v) -> runCatching { k to json.parseToJsonElement(v) }.getOrNull() }.toMap()))
                fromSite()?.let { put("web", json.parseToJsonElement(it)) }
            }
            val about = try {
                json.decodeFromString<About>(isolate.run("lumi.open(${JsonPrimitive(code)}, $setup)"))
            } catch (e: androidx.javascriptengine.JavaScriptException) {
                throw NotANovelSource(e.message.orEmpty())
            }
            return Running(isolate, about)
        } catch (e: Throwable) {
            isolate.close()
            throw e
        }
    }

    private inner class Running(private val isolate: JavaScriptIsolate, val about: About) {
        /** Only touched under [lock]. */
        var users = 0
        /** Whether several were here at once since it last had nothing to do. What one of them asked for can still be on its way after it left. */
        @Volatile var crowded = false
        @Volatile var alive = true
            private set
        private val life = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        /** Whatever a script makes go wrong here, the app goes on. When it matters, the loop below or the caller notices. */
        private val errands = CoroutineScope(SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, e -> Log.w("LumiNovels", "${about.name}: $e") })
        private val nextCall = AtomicInteger()
        private val waiting = ConcurrentHashMap<Int, Call>()
        private val bodies = ConcurrentHashMap<Int, ByteArray>()
        private val client = web.newBuilder().cookieJar(SiteCookies(about.site, web.cookieJar)).cache(null).rateLimit(PER_SECOND, 1.seconds).build()
        private val clientStaying by lazy { client.newBuilder().followRedirects(false).followSslRedirects(false).build() }

        init {
            life.launch {
                try {
                    while (true) json.decodeFromString<List<Event>>(isolate.run("lumi.wait()")).forEach { e -> errands.launch { handle(e) } }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    // The process is gone, or the source used up all the memory it may have.
                    alive = false
                    waiting.values.forEach { it.answer.completeExceptionally(IOException("The source stopped in the middle. Try again.", e)) }
                }
            }
        }

        suspend fun call(job: String, args: JsonArray): Answer {
            val id = nextCall.incrementAndGet()
            val call = Call()
            waiting[id] = call
            try {
                isolate.run("lumi.call($id, ${JsonPrimitive(job)}, $args)")
                return Answer(call.answer.await(), call.problem)
            } finally {
                waiting.remove(id)
            }
        }

        /** Nobody waits for anything any more, so what's still on its way isn't needed. */
        fun rest() {
            errands.coroutineContext[Job]?.cancelChildren()
            bodies.clear()
        }

        /**
         * How the last request of a call went. The script doesn't say which one it belongs to, so after there were several, none
         * of them gets the blame. A search that finds nothing would otherwise show what went wrong with a chapter.
         */
        private suspend fun went(problem: Throwable?) {
            // Asked for by someone who left. The answer can come in just after that.
            currentCoroutineContext().ensureActive()
            waiting.values.forEach { it.problem = problem.takeIf { !crowded } }
        }

        fun close() {
            alive = false
            life.cancel()
            errands.cancel()
            waiting.values.forEach { it.answer.completeExceptionally(IOException("The source stopped in the middle. Try again.")) }
            isolate.close()
        }

        private suspend fun handle(e: Event) {
            when (e.kind) {
                "done" -> waiting[e.id]?.let { if (e.result != null) it.answer.complete(json.parseToJsonElement(e.result)) else it.answer.completeExceptionally(explain(e, it.problem)) }
                "keep" -> kept.put(e.key!!, e.item)
                "timer" -> { delay(e.ms.toLong().coerceAtMost(PATIENCE)); isolate.run("lumi.tick(${e.id})") }
                "text" -> {
                    val charset = runCatching { Charset.forName(e.encoding ?: "utf-8") }.getOrDefault(Charsets.UTF_8)
                    answer(e.id, JsonPrimitive(String(bodies[e.of] ?: ByteArray(0), charset).removePrefix("\uFEFF")))
                }
                "bytes" -> answer(e.id, JsonPrimitive(Base64.getEncoder().encodeToString(bodies[e.of] ?: ByteArray(0))))
                "fetch" -> try {
                    val got = fetch(e)
                    went(if (got.ok) null else got.problem)
                    answer(e.id, got.json)
                } catch (x: CancellationException) {
                    throw x
                } catch (x: Exception) {
                    went(x)
                    isolate.run("lumi.refuse(${e.id}, ${JsonPrimitive(x.message ?: "Network request failed")})")
                }
                "log" -> if (BuildConfig.DEBUG) Log.d("LumiNovels", "${about.name}: ${e.text}")
            }
        }

        private suspend fun answer(id: Int, value: JsonElement) {
            isolate.run("lumi.answer($id, $value)")
        }

        private suspend fun fetch(e: Event): Got {
            val url = e.url?.toHttpUrlOrNull() ?: throw IOException("This source asked for an address that isn't one.")
            val headers = Headers.Builder().apply {
                // Compression and connections are the web client's business. With its own values it can't unpack the answer.
                e.headers.orEmpty().forEach { (name, value) -> if (name.lowercase() !in OWN) runCatching { addUnsafeNonAscii(name, value) } }
            }.build()
            val type = headers["content-type"]
            val body: RequestBody? = when {
                e.form != null && type?.contains("urlencoded") == true -> FormBody.Builder().apply { e.form.forEach { (k, v) -> add(k, v) } }.build()
                e.form != null -> MultipartBody.Builder().setType(MultipartBody.FORM).apply { e.form.forEach { (k, v) -> addFormDataPart(k, v) } }.build()
                e.base64 != null -> Base64.getDecoder().decode(e.base64).toRequestBody(type?.toMediaTypeOrNull())
                e.text != null -> e.text.toByteArray().toRequestBody(type?.toMediaTypeOrNull())
                e.method in setOf("POST", "PUT", "PATCH") -> ByteArray(0).toRequestBody()
                else -> null
            }
            val request = Request.Builder().url(url).headers(headers).method(e.method ?: "GET", body.takeIf { e.method != "GET" && e.method != "HEAD" }).build()
            return (if (e.follow) client else clientStaying).newCall(request).await().use { r ->
                val source = r.body.source()
                runInterruptible { source.request(TOO_BIG) }
                if (source.buffer.size >= TOO_BIG) throw IOException("The site sent far too much.")
                bodies[e.id] = source.buffer.readByteArray()
                val answer = buildJsonObject {
                    put("status", r.code)
                    put("statusText", r.message)
                    put("url", r.request.url.toString())
                    put("redirected", r.priorResponse?.isRedirect == true)
                    put("headers", JsonArray(r.headers.map { (k, v) -> JsonArray(listOf(JsonPrimitive(k), JsonPrimitive(v))) }))
                    put("body", e.id)
                }
                Got(answer, r.isSuccessful, HttpException(r.code))
            }
        }

        private fun explain(e: Event, problem: Throwable?): Throwable {
            val said = e.error.orEmpty()
            if (BuildConfig.DEBUG) Log.d("LumiNovels", "${about.name} failed: ${e.type} $said (${e.status})")
            val status = e.status.takeIf { it in 400..599 } ?: STATUS.find(said)?.value?.toInt()
            return problem ?: when {
                status != null -> HttpException(status)
                CHECK.containsMatchIn(said) -> HttpException(403)
                e.type in setOf("TypeError", "SyntaxError", "ReferenceError", "RangeError") -> ScriptConfused(said)
                else -> IOException(said)
            }
        }
    }

    /** Someone waiting for the script. [problem] is what went wrong with the last request, if it's surely one of its own. */
    private class Call {
        val answer = CompletableDeferred<JsonElement>()
        @Volatile var problem: Throwable? = null
    }

    private class Got(val json: JsonObject, val ok: Boolean, val problem: Throwable)

    /** Everything the script can ask for or tell. Which fields are there depends on [kind], see line.js. */
    @Serializable
    private class Event(
        val kind: String, val id: Int = 0,
        val result: String? = null, val error: String? = null, val type: String? = null, val status: Int = 0,
        val key: String? = null, val item: String? = null,
        val ms: Double = 0.0, val of: Int = 0, val encoding: String? = null, val level: String? = null,
        val url: String? = null, val method: String? = null, val headers: List<List<String>>? = null, val follow: Boolean = true,
        val text: String? = null, val base64: String? = null, val form: List<List<String>>? = null,
    )

    @Serializable
    data class About(
        val id: String, val name: String, val version: String, val site: String, val lang: String = "",
        val settings: List<Setting> = emptyList(), val webStorage: Boolean = false, val imageHeaders: Map<String, String> = emptyMap(),
    )

    /** One of the source's own settings. [value] is its default, as JSON. */
    @Serializable
    data class Setting(val key: String, val label: String, val type: String, val value: String, val options: List<Option> = emptyList()) {
        @Serializable data class Option(val label: String, val value: String)
    }

    companion object {
        internal val json = Json { ignoreUnknownKeys = true }
        private const val PATIENCE = 90_000L
        private const val IDLE = 120_000L
        private const val PER_SECOND = 3
        private const val TOO_BIG = 24L * 1024 * 1024
        private val OWN = setOf("accept-encoding", "connection", "content-length", "host", "transfer-encoding")
        private val MORE = Regex("urlencode|@libs/aes|fetchProto")
        private val STATUS = Regex("""(?<=\()[45]\d\d(?=\))""")
        private val CHECK = Regex("captcha|cloudflare", RegexOption.IGNORE_CASE)
    }
}

/**
 * Lumi shares its cookies with the browser it opens sites in. A source only gets the ones of its own site, so it
 * can't ask another site for something in the user's name. What others set lasts until the source stops.
 */
private class SiteCookies(site: String, private val shared: CookieJar) : CookieJar {
    private val home = site.toHttpUrlOrNull()?.owner()
    private val others = ConcurrentHashMap<String, Map<String, Cookie>>()

    override fun loadForRequest(url: HttpUrl): List<Cookie> =
        if (url.owner() == home) shared.loadForRequest(url) else others[url.host]?.values.orEmpty().filter { it.matches(url) }

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (url.owner() == home) shared.saveFromResponse(url, cookies)
        else others.merge(url.host, cookies.associateBy { it.name }) { old, new -> old + new }
    }

    private fun HttpUrl.owner() = topPrivateDomain() ?: host
}
