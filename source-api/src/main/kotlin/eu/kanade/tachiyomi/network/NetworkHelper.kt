package eu.kanade.tachiyomi.network

import android.content.Context
import android.webkit.WebSettings
import eu.kanade.tachiyomi.network.interceptor.CloudflareInterceptor
import eu.kanade.tachiyomi.network.interceptor.UncaughtExceptionInterceptor
import eu.kanade.tachiyomi.network.interceptor.UserAgentInterceptor
import okhttp3.Cache
import okhttp3.OkHttpClient
import java.io.File
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * The web client that every source uses. Sources look this class up by name, so its name, package and
 * public members have to match Mihon's.
 *
 * Unlike Mihon's, it doesn't solve Cloudflare checks by itself in a hidden browser, see [CloudflareInterceptor]. The cookie jar is
 * shared with Android's WebView, so a check that the user passes by hand counts here too.
 */
class NetworkHelper(private val context: Context) {

    val cookieJar = AndroidCookieJar()

    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .cookieJar(cookieJar)
            .connectTimeout(30.seconds)
            .readTimeout(30.seconds)
            .callTimeout(2.minutes)
            .cache(Cache(File(context.cacheDir, "network"), 5L * 1024 * 1024))
            .addInterceptor(UncaughtExceptionInterceptor())
            .addInterceptor(UserAgentInterceptor(::defaultUserAgentProvider))
            .addInterceptor(CloudflareInterceptor())
            .build()
    }

    /** Sources built for 1.4 still ask for this one. */
    @Deprecated("The regular client is the same", ReplaceWith("client"))
    @Suppress("UNUSED")
    val cloudflareClient: OkHttpClient get() = client

    private val userAgent: String by lazy {
        // Same as the phone's WebView, so cookies set there stay valid here.
        runCatching { WebSettings.getDefaultUserAgent(context) }.getOrNull()?.trim()
            ?: "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Mobile Safari/537.36"
    }

    fun defaultUserAgentProvider(): String = userAgent
}
