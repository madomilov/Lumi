package eu.kanade.tachiyomi.network.interceptor

import eu.kanade.tachiyomi.network.HttpException
import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException

/**
 * Notices when Cloudflare wants to see a person before it lets a request through.
 *
 * Many sources only start when the client has a part with this name, because they leave these checks to the app.
 * Mihon's passes them by itself in a hidden browser. This one doesn't: it ends the request with an error that
 * Lumi's screens know, and they offer to open the site, where the user passes the check.
 */
class CloudflareInterceptor : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val response = chain.proceed(chain.request())
        // The official sign of a check: https://developers.cloudflare.com/cloudflare-challenges/challenge-types/challenge-pages/detect-response/
        if (response.header("cf-mitigated") != "challenge") return response
        response.close()
        // Whatever code the check came with, Lumi treats 403 as "open the site first".
        throw IOException("The site wants to check that you're a person.", HttpException(403))
    }
}
