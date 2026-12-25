package app.lumi

import app.lumi.data.NotAnImage
import app.lumi.data.friendlyMessage
import app.lumi.data.passes
import app.lumi.data.wantsPerson
import eu.kanade.tachiyomi.network.HttpException
import eu.kanade.tachiyomi.network.interceptor.CloudflareInterceptor
import eu.kanade.tachiyomi.network.interceptor.UncaughtExceptionInterceptor
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class ErrorsTest {
    private val offline = UnknownHostException("site.example")

    @Test fun wrappedErrorsSayTheSameAsBareOnes() {
        val words = "Couldn't connect. Check your internet."
        assertEquals(words, friendlyMessage(offline))
        assertEquals("newer sources", words, friendlyMessage(IOException(offline.message, offline)))
        assertEquals("older sources", words, friendlyMessage(RuntimeException(IOException(offline.message, offline))))
        assertEquals("The source took too long to answer.", friendlyMessage(IOException("timeout", SocketTimeoutException("timeout"))))
        assertEquals("It isn't there any more.", friendlyMessage(RuntimeException(HttpException(404))))
    }

    @Test fun whatASourceSaysItselfStays() {
        assertEquals("Log in to read this", friendlyMessage(Exception("Log in to read this")))
        assertEquals("Log in to read this", friendlyMessage(IOException("Log in to read this")))
    }

    @Test fun onlyConnectionTroublePasses() {
        assertTrue(offline.passes)
        assertTrue(RuntimeException(IOException(offline.message, offline)).passes)
        assertFalse(HttpException(404).passes)
        assertFalse(NotAnImage().passes)
    }

    @Test fun personChecks() {
        assertTrue(HttpException(403).wantsPerson)
        assertTrue(RuntimeException(HttpException(503)).wantsPerson)
        assertFalse(HttpException(404).wantsPerson)
        assertFalse(offline.wantsPerson)
    }

    /** Sends one request through the parts that every source's client has, to a site that answers with [code] and [headers]. */
    private fun ask(code: Int, vararg headers: String) = OkHttpClient.Builder()
        .addInterceptor(UncaughtExceptionInterceptor())
        .addInterceptor(CloudflareInterceptor())
        .addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_2).code(code).message("")
                .headers(Headers.headersOf(*headers)).body("page".toResponseBody()).build()
        }
        .build().newCall(Request.Builder().url("https://site.example/").build()).execute()

    @Test fun cloudflareChecksGoToTheUser() {
        val e = assertThrows(IOException::class.java) { ask(403, "cf-mitigated", "challenge") }
        assertTrue(e.wantsPerson)
        assertFalse("trying again by itself won't help", e.passes)
        assertEquals("The site wants to check that you're a person.", friendlyMessage(e))
        assertTrue("whatever the code", assertThrows(IOException::class.java) { ask(200, "cf-mitigated", "challenge") }.wantsPerson)
    }

    @Test fun otherAnswersAreLeftAlone() {
        assertEquals("page", ask(200, "server", "cloudflare").use { it.body.string() })
        assertEquals("the source decides about its own errors", 403, ask(403, "server", "cloudflare").use { it.code })
    }
}
