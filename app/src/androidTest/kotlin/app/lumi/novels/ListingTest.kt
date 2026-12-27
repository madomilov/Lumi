package app.lumi.novels

import android.content.Context
import android.content.ContextWrapper
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.lumi.data.Series
import kotlinx.coroutines.withTimeout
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

/** A list of chapters on several pages, one of which goes wrong while something else of the same source works. */
@RunWith(AndroidJUnit4::class)
class ListingTest {
    private val app: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val root = File(app.cacheDir, "novel-test-${System.nanoTime()}")
    private val context = object : ContextWrapper(app) {
        override fun getFilesDir() = File(root, "files").apply { mkdirs() }
        override fun getCacheDir() = File(root, "cache").apply { mkdirs() }
    }
    private val novels = app.lumi.novels
    private val loader = PluginLoader(context, novels)
    private val db = Room.inMemoryDatabaseBuilder(app, LumiDatabase::class.java).build()

    @After fun tidy() {
        db.close()
        root.deleteRecursively()
    }

    @Test fun aPageThatFailsNeverLosesItsChapters() = runBlocking<Unit> {
        assumeTrue("The made-up site isn't running", runCatching { app.lumi.network.client.newCall(GET("http://localhost:8766/set?down=0&slow=0")).execute().close() }.isSuccess)
        val code = """
            const f = require('@libs/fetch');
            let initial = true, signalOpen, signalResponse, signalOther;
            const opened = new Promise(r => { signalOpen = r; });
            const returned = new Promise(r => { signalResponse = r; });
            const otherDone = new Promise(r => { signalOther = r; });
            const bounded = p => Promise.race([p, new Promise((_,reject) => setTimeout(() => reject(new Error("gate timed out")), 4500))]);
            const row = n => ({name:'Chapter '+n, path:'/ch/'+n});
            exports.default = {
                id:'test.pageoverlap', name:'Page Overlap', version:'1.0.0', site:'http://localhost:8766',
                async parseNovel(path) { return {path:path, name:'Test', status:'Ongoing', totalPages:2, chapters:[row(1),row(2)]}; },
                async parsePage(path, page) {
                    if (initial) { initial=false; return {chapters:[row(3), row(4)]}; }
                    if (path !== '/control') await bounded(opened);
                    const html = await f.fetchText('http://localhost:8766/closed');
                    if (path !== '/control') {
                        signalResponse();
                        await bounded(otherDone);
                    }
                    return {chapters: html ? [row(3),row(4)] : []};
                },
                async parseChapter(path) {
                    signalOpen();
                    await bounded(returned);
                    {
                        const text = await f.fetchText('http://localhost:8766/novel/ledger/1');
                        if (!text.includes('<p>')) throw new Error('need successful chapter');
                        signalOther();
                        return text;
                    }
                }
            };
        """.trimIndent()
        val src = (loader.add(loader.inspect(code.byteInputStream())) as Plugin.Ready).sources.single() as NovelSource
        try {
            val library = LibraryRepository(db, { src }, { _, _ -> false }, Turns())
            val id = library.open(Series(sourceId=src.id, url="/book", title="Test", novel=true))
            library.refresh(id)
            library.add(id)
            val target = library.chaptersOnce(id).single { it.url == "/ch/4" }
            library.savePlace(target, 36, .51f, .62f)
            val solo = src.script.call("page", "/control", 2)
            check((solo.problem?.real as? eu.kanade.tachiyomi.network.HttpException)?.code == 403) { "Need HTTP 403 from the test site, got ${solo.problem}" }
            val result = withTimeout(20000) {
                val updating = async { runCatching { library.refresh(id, quiet = true) } }
                val reading = async { src.text("/ch/1") }
                check(reading.await().contains("<p>"))
                updating.await()
            }
            val rows = library.chaptersOnce(id)
            assertTrue("result=$result, retained=${rows.map { it.url to it.page }}",
                rows.any { it.url == target.url && it.page == 36 && it.progress == .62f })
        } finally { src.script.stop() }
    }

    private suspend fun NovelSource.text(path: String) = chapterText(SChapter.create().apply { url = path; name = "" })

    @Test fun anEmptyFirstPageNeverLosesItsChapters() = runBlocking<Unit> {
        val code = """
            let damaged = false;
            const row = n => ({name:'Chapter '+n, path:'/ch/'+n});
            exports.default = {
                id:'test.pageone', name:'Page One', version:'1.0.0', site:'http://localhost:8766',
                async parseNovel(path) { return {path:path, name:'Test', status:'Ongoing', totalPages:2, chapters:damaged ? [] : [row(1),row(2)]}; },
                async parsePage(path, page) { damaged = true; return {chapters:[row(3),row(4)]}; },
                async parseChapter(path) { return '<p>Text.</p>'; }
            };
        """.trimIndent()
        val src = (loader.add(loader.inspect(code.byteInputStream())) as Plugin.Ready).sources.single() as NovelSource
        try {
            val library = LibraryRepository(db, { src }, { _, _ -> false }, Turns())
            val id = library.open(Series(sourceId = src.id, url = "/book", title = "Test", novel = true))
            library.refresh(id)
            library.savePlace(library.chaptersOnce(id).single { it.url == "/ch/2" }, 36, .51f, .62f)
            val result = runCatching { library.refresh(id) }
            assertTrue("result=$result", result.isFailure)
            assertTrue(library.chaptersOnce(id).any { it.url == "/ch/2" && it.page == 36 })
        } finally { src.script.stop() }
    }
}
