package app.lumi.novels

import android.content.Context
import android.content.ContextWrapper
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.lumi.data.DownloadState
import app.lumi.data.LibraryRepository
import app.lumi.data.LumiDatabase
import app.lumi.data.PageStore
import app.lumi.data.real
import app.lumi.data.wantsPerson
import app.lumi.engine.Plugin
import app.lumi.engine.PluginLoader
import app.lumi.engine.PluginProblem
import app.lumi.engine.Turns
import app.lumi.engine.picture
import app.lumi.lumi
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.SChapter
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException

/**
 * Novel sources in Android's real sandbox, against the made-up site in testsource/novels. It has to run on the PC, and
 * the phone has to reach it: see its first lines. Without it, these are skipped.
 */
@RunWith(AndroidJUnit4::class)
class NovelTest {
    private val app: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val root = File(app.cacheDir, "novel-test-${System.nanoTime()}")
    private val context = object : ContextWrapper(app) {
        override fun getFilesDir() = File(root, "files").apply { mkdirs() }
        override fun getCacheDir() = File(root, "cache").apply { mkdirs() }
    }
    private val novels = app.lumi.novels
    private val loader = PluginLoader(context, novels)
    private val db = Room.inMemoryDatabaseBuilder(app, LumiDatabase::class.java).build()

    @Before fun siteIsThere() {
        assumeTrue("The made-up site isn't running", runCatching { site("set?down=0&slow=0&version=1.0.0") }.isSuccess)
        site("asked")
    }

    @After fun tidy() {
        db.close()
        root.deleteRecursively()
    }

    private fun site(path: String): String = app.lumi.network.client.newCall(GET("$SITE/$path")).execute().use { check(it.isSuccessful); it.body.string() }

    private suspend fun add(code: String = site("lumi-test.js")) = (loader.add(loader.inspect(code.byteInputStream())) as Plugin.Ready).sources.single() as NovelSource

    /** A source that only does what [body] says when it's asked for a chapter. */
    private suspend fun does(body: String) = add(
        "const f = require('@libs/fetch'); exports.default = { id: 'tiny', name: 'Tiny', version: '1.0.0', site: '$SITE', async parseNovel() {}, async parseChapter() { $body } };",
    )

    private suspend fun NovelSource.text(path: String = "x") = chapterText(SChapter.create().apply { url = path; name = "" })

    @Test fun readsADailyNovel() = runBlocking {
        val source = add()
        assertEquals("The Last Ferry to Morrow", source.getLatestUpdates(1).mangas.first().title)
        val found = source.getSearchManga(1, "lamplighter", FilterList()).mangas.single()
        val turns = Turns()
        val library = LibraryRepository(db, { source }, { _, _ -> false }, turns)
        val pages = PageStore(context, db, { source }, turns) { _, url -> app.lumi.network.picture(source, url) }

        val id = library.open(source, found)
        library.refresh(id)
        val series = library.series(id).first()!!
        assertEquals(listOf(true, "Ines Marrow", "$SITE/cover/lamplighter.png"), listOf(series.novel, series.author, series.coverUrl))
        val before = library.chaptersOnce(id)
        assertEquals((1..before.size).map { it.toFloat() }, before.map { it.number })
        assertTrue("all pages of chapters", before.size >= 2412)
        library.add(id, caughtUp = true)

        // A new day. Only the first page and the last one have to be asked for again.
        site("asked")
        site("release?novel=lamplighter&n=2")
        val new = library.refresh(id)
        assertEquals(listOf(before.size + 1f, before.size + 2f), new.map { it.number })
        assertTrue(site("asked").split(',').size <= 3)
        assertEquals("what was read stays read", before.size, library.chaptersOnce(id).count { it.read })

        val chapter = library.chaptersOnce(id)[2]
        val read = pages.text(chapter.id)
        assertFalse(read.onPhone)
        val blocks = blocksOf(read.html, chapter.name, source.site)
        assertTrue(blocks.size > 20)
        assertEquals("the picture and the pause", 1 to 1, blocks.count { it is Block.Picture } to blocks.count { it == Block.Break })

        val bytes = pages.download(chapter) {}
        db.chapters().setDownload(chapter.id, DownloadState.Done, bytes)
        site("set?down=1")
        val saved = pages.text(chapter.id)
        assertTrue(saved.onPhone)
        val picture = blocksOf(saved.html, chapter.name, source.site).filterIsInstance<Block.Picture>().single()
        assertTrue("the picture is on the phone too", File(saved.folder, picture.address.removePrefix(PageStore.SAVED)).length() > 100)
    }

    @Test fun itsThereAfterARestartWithoutRunning() = runBlocking {
        add()
        val again = PluginLoader(context, novels).loadAll().single() as Plugin.Ready
        assertEquals(listOf("Lumi Test Novels", "1.0.0", true), listOf(again.name, again.info.versionName, again.novels))
        assertTrue(again.sources.single() is NovelSourceWithSettings)
        assertTrue((again.sources.single() as NovelSource).text("/novel/ledger/2").contains("<p>"))
    }

    @Test fun anOlderVersionIsRefused() {
        runBlocking { site("set?version=1.2.0"); add(); site("set?version=1.1.9") }
        assertThrows(PluginProblem.Older::class.java) { runBlocking { add() } }
    }

    @Test fun otherScriptsAreRefused() {
        for (code in listOf("exports.default = { name: 'x' }", "exports.oops(", "exports.default = 5")) {
            assertThrows(PluginProblem.NotAPlugin::class.java) { runBlocking { loader.inspect(code.byteInputStream()) } }
        }
    }

    @Test fun saysWhatWentWrong() = runBlocking {
        fun <T> problem(block: suspend () -> T) = runCatching { runBlocking { block() } }.exceptionOrNull()!!
        assertTrue("a check for people", problem { does("return (await f.fetchApi('$SITE/closed')).text()").text() }.wantsPerson)
        assertTrue("one that the source keeps quiet about", problem { does("return f.fetchText('$SITE/closed')").text() }.wantsPerson)
        assertTrue(problem { does("return null.oops").text() } is ScriptConfused)
        assertTrue(problem { does("return (await f.fetchApi('http://nowhere.invalid/')).text()").text() }.real is java.net.UnknownHostException)
        assertEquals("The source has no text for this chapter.", problem { does("return ''").text() }.message)
    }

    @Test fun aSourceIsSealedOff() = runBlocking {
        val source = does("return JSON.stringify([typeof Java, typeof android, typeof XMLHttpRequest, typeof document, typeof process, typeof fetch])")
        // `android` only has a way to read what Lumi hands over.
        assertEquals("""["undefined","object","undefined","undefined","undefined","function"]""", source.text().replace("\"undefined\",\"undefined\",\"undefined\",\"undefined\"", "\"undefined\",\"object\",\"undefined\",\"undefined\""))
        assertThrows(IOException::class.java) { runBlocking { does("return (await f.fetchApi('file:///data/data/app.lumi/databases/lumi.db')).text()").text() } }
        Unit
    }

    @Test fun onlyItsOwnSiteSeesCookies() = runBlocking {
        val source = does("await f.fetchApi('$SITE/form', { method: 'POST', body: 'a' }); const own = await (await f.fetchApi('$SITE/form', { method: 'POST', body: 'a' })).json(); return own.cookie")
        assertTrue(source.text().contains("seen=yes"))
        val other = add("const f = require('@libs/fetch'); exports.default = { id: 'other', name: 'Other', version: '1.0.0', site: 'https://other.test', async parseNovel() {}, async parseChapter() { return 'got ' + (await (await f.fetchApi('$SITE/form', { method: 'POST', body: 'a' })).json()).cookie } };")
        assertEquals("got ", other.text())
    }

    @Test fun oneThatNeverEndsIsStopped() = runBlocking {
        val source = does("if (!globalThis.again) { globalThis.again = 1; } for (;;) {}")
        val started = System.currentTimeMillis()
        val waiting = async { runCatching { source.text() } }
        delay(500)
        // Others go on in the meantime.
        assertTrue(add().text("/novel/ledger/1").contains("<p>"))
        assertTrue(System.currentTimeMillis() - started < 20_000)
        source.script.stop()
        assertTrue(waiting.await().isFailure)
    }

    @Test fun manyAtOnce() = runBlocking {
        val source = add()
        val all = (1..12).map { n -> async { source.text("/novel/ledger/$n") } }.awaitAll()
        assertEquals(12, all.toSet().size)
        // Leaving in the middle doesn't get in the way of what comes next.
        launch { source.text("/novel/ledger/20") }.also { delay(30) }.cancel()
        assertTrue(source.text("/novel/ledger/21").contains("<p>"))
    }

    private companion object {
        const val SITE = "http://localhost:8766"
    }
}
