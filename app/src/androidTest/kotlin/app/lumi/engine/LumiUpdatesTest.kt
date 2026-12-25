package app.lumi.engine

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.lumi.updates.LumiUpdates
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException

/** Looking for a new Lumi and loading it, with a pretend GitHub. */
@RunWith(AndroidJUnit4::class)
class LumiUpdatesTest {
    private val app: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val root = File(app.cacheDir, "updates-test-${System.nanoTime()}")
    private val context = object : ContextWrapper(app) { override fun getCacheDir() = root.apply { mkdirs() } }
    private var answer = 200 to ""
    private var file = ByteArray(0)
    private var fileCode = 200
    private var asked = 0
    private var now = 1_000_000_000_000L
    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val url = chain.request().url.toString()
        val (code, body) = if (url.endsWith(".apk")) fileCode to file else answer.first to answer.second.toByteArray().also { asked++ }
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("-").body(body.toResponseBody("application/octet-stream".toMediaType())).build()
    }.build()
    private val updates = LumiUpdates(context, client, "https://github.invalid/latest") { now }

    @After fun tidy() { root.deleteRecursively() }

    private fun release(tag: String, vararg files: String) = 200 to
        """{"tag_name": "$tag", "body": "News", "draft": false, "assets": [${files.joinToString { """{"name": "$it", "browser_download_url": "https://github.invalid/$it", "size": 5}""" }}]}"""

    @Test fun findsTheNewestAndAsksOnceADay() = runBlocking {
        answer = release("v99.0.0", "notes.txt", "Lumi-99.0.0.apk")
        val new = updates.check()!!
        assertEquals(listOf("99.0.0", "News", "https://github.invalid/Lumi-99.0.0.apk"), listOf(new.name, new.notes, new.link))
        updates.check()
        assertEquals(1, asked)
        updates.check(force = true)
        assertEquals(2, asked)
        now += 25 * 3_600_000L
        updates.check()
        assertEquals(3, asked)
    }

    @Test fun nothingNewIsNotAProblem() = runBlocking {
        answer = 404 to "{}"
        assertNull(updates.check())
        answer = release("v0.0.1", "Lumi-0.0.1.apk")
        assertNull(updates.check(force = true))
        answer = release("v99.0.0")
        assertNull("a release without a file", updates.check(force = true))
    }

    @Test fun aBadAnswerIsNotTakenAsUpToDate() {
        answer = 500 to ""
        assertThrows(IOException::class.java) { runBlocking { updates.check() } }
        answer = 200 to "<html>"
        assertThrows(IOException::class.java) { runBlocking { updates.check() } }
        assertEquals(2, asked)
    }

    @Test fun onlyANewerLumiGetsThrough() = runBlocking {
        answer = release("v99.0.0", "Lumi-99.0.0.apk")
        val new = updates.check()!!
        // Half a file, another app, and this same version.
        val here = InstrumentationRegistry.getInstrumentation().context.assets.open("lib14-debug.apk").readBytes()
        for (bad in listOf("PK half".toByteArray(), here, File(app.packageCodePath).readBytes())) {
            file = bad
            assertThrows(IOException::class.java) { runBlocking { updates.load(new) } }
            assertTrue(File(root, "update").listFiles().orEmpty().isEmpty())
        }
        fileCode = 404
        assertThrows(IOException::class.java) { runBlocking { updates.load(new) } }
        assertNull(updates.loading.value)
        assertFalse(File(root, "update/Lumi-99.0.0.apk").exists())
    }
}
