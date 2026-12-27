package app.lumi.novels

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.lumi.engine.Plugin
import app.lumi.engine.PluginLoader
import app.lumi.lumi
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.SChapter
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Concurrent calls to the same novel script must not leak errors or cancel each other's fetches. */
@RunWith(AndroidJUnit4::class)
class NovelScriptConcurrencyTest {
    private val app: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val root = File(app.cacheDir, "novel-race-${System.nanoTime()}")
    private val context = object : ContextWrapper(app) {
        override fun getFilesDir() = File(root, "files").apply { mkdirs() }
        override fun getCacheDir() = File(root, "cache").apply { mkdirs() }
    }
    private val loader = PluginLoader(context, app.lumi.novels)

    @Before fun siteIsThere() {
        assumeTrue("The made-up site isn't running", runCatching { site("set?down=0&slow=0") }.isSuccess)
    }

    @After fun tidy() {
        root.deleteRecursively()
    }

    private fun site(path: String): String = app.lumi.network.client.newCall(GET("$SITE/$path")).execute().use { check(it.isSuccessful); it.body.string() }

    private suspend fun add(code: String) = (loader.add(loader.inspect(code.byteInputStream())) as Plugin.Ready).sources.single() as NovelSource

    @Test fun failedCallDoesNotLeakProblemIntoConcurrentEmptySearch() = runBlocking {
        val source = add(
            """
            const f = require('@libs/fetch');
            exports.default = {
                id: 'leak-test', name: 'Leak Test', version: '1.0.0', site: '$SITE',
                async parseNovel() { return { name: 'X', chapters: [] }; },
                async parseChapter() { return f.fetchText('$SITE/closed'); },
                async searchNovels() { await new Promise(r => setTimeout(r, 250)); return []; },
            };
            """.trimIndent(),
        )
        try {
            val emptySearch = async { source.getSearchManga(1, "nothing", FilterList()) }
            val failingChapter = async { runCatching { source.chapterText(SChapter.create().apply { url = "x"; name = "" }) } }

            assertTrue("chapter fetch should fail with 403", failingChapter.await().isFailure)
            val results = emptySearch.await()
            assertTrue("empty search must succeed with empty list", results.mangas.isEmpty())
        } finally {
            source.script.stop()
        }
    }

    @Test fun aCancelledCallLeavesNoProblemForAnEmptySearch() = runBlocking {
        val source = add(
            """
            const f = require('@libs/fetch');
            exports.default = {
                id: 'left-behind', name: 'Left Behind', version: '1.0.0', site: '$SITE',
                async parseNovel() { return { name: 'X', chapters: [] }; },
                async parseChapter() { return f.fetchText('$SITE/closed'); },
                async searchNovels() { await new Promise(r => setTimeout(r, 1500)); return []; },
            };
            """.trimIndent(),
        )
        try {
            site("set?slow=600")
            val emptySearch = async { runCatching { source.getSearchManga(1, "nothing", FilterList()) } }
            val chapter = async { runCatching { source.chapterText(SChapter.create().apply { url = "x"; name = "" }) } }
            delay(300)
            chapter.cancel()
            val found = emptySearch.await()
            assertTrue("the search finds nothing, and nothing went wrong (was ${found.exceptionOrNull()})", found.getOrNull()?.mangas?.isEmpty() == true)
        } finally {
            site("set?slow=0")
            source.script.stop()
        }
    }

    @Test fun overlappingFastAndSlowCallsNeverCancelEachOthersFetches() = runBlocking {
        val source = add(
            """
            const f = require('@libs/fetch');
            exports.default = {
                id: 'rest-race', name: 'Rest Race', version: '1.0.0', site: '$SITE',
                async parseNovel() { return { name: 'X', chapters: [] }; },
                async parseChapter(path) {
                    if (path === 'fast') return '<p>fast</p>';
                    return f.fetchText('$SITE/novel/ledger/1');
                },
            };
            """.trimIndent(),
        )
        try {
            withTimeout(25_000L) {
                repeat(25) {
                    val fast = async { source.chapterText(SChapter.create().apply { url = "fast"; name = "" }) }
                    delay(it % 4L)
                    val slow = async { source.chapterText(SChapter.create().apply { url = "slow"; name = "" }) }
                    val (a, b) = awaitAll(fast, slow)
                    assertTrue(a.contains("fast"))
                    assertTrue(b.contains("<p>"))
                }
            }
        } finally {
            source.script.stop()
        }
    }

    private companion object {
        const val SITE = "http://localhost:8766"
    }
}
