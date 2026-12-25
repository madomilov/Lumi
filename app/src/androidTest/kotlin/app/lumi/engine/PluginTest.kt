package app.lumi.engine

import android.content.Context
import android.content.ContextWrapper
import android.graphics.BitmapFactory
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.lumi.data.LibraryRepository
import app.lumi.data.LumiDatabase
import app.lumi.data.PageState
import app.lumi.data.PageStore
import app.lumi.data.nextUp
import app.lumi.lumi
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.File

/**
 * Loads real plugin files on a real Android, one for each plugin version. Everything is kept in a
 * folder of its own, so running this never touches the library of the person using the phone.
 */
@RunWith(AndroidJUnit4::class)
class PluginTest {
    private val app: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val assets = InstrumentationRegistry.getInstrumentation().context.assets
    private val root = File(app.cacheDir, "plugin-test")
    private val context = object : ContextWrapper(app) {
        override fun getFilesDir() = File(root, "files").apply { mkdirs() }
        override fun getCacheDir() = File(root, "cache").apply { mkdirs() }
        override fun getApplicationContext(): Context = this
    }
    private val novels = app.lumi.novels
    private val loader = PluginLoader(context, novels)

    @Before fun clean() { root.deleteRecursively() }
    @After fun tidy() { root.deleteRecursively() }

    private suspend fun add(name: String) = loader.add(loader.inspect(assets.open(name))) as Plugin.Ready

    @Test fun version14_opensAChapter() = runBlocking {
        val plugin = add("lib14-debug.apk")
        assertEquals(1.4, plugin.info.libVersion!!, 0.0)
        assertEquals("Inkwell Press", plugin.name)
        readsAChapter(plugin.sources.single(), firstTitle = "Rust", search = "crane")
    }

    @Test fun version16_opensAChapter() = runBlocking {
        val plugin = add("lib16-debug.apk")
        assertEquals(1.6, plugin.info.libVersion!!, 0.0)
        assertEquals(listOf("en", "es"), plugin.sources.map { it.lang })
        assertEquals("two sources can't share an id", 2, plugin.sources.map { it.id }.toSet().size)
        readsAChapter(plugin.sources.first(), firstTitle = "Second Moon Rising", search = "tea")
    }

    /** The whole way: browse, search, save, load chapters, load every page of one, and look at the images. */
    private suspend fun readsAChapter(source: Source, firstTitle: String, search: String) {
        val popular = source.getPopularManga(1)
        assertEquals(firstTitle, popular.mangas.first().title)
        assertEquals(1, source.getSearchManga(1, search, FilterList()).mangas.size)

        val db = Room.inMemoryDatabaseBuilder(app, LumiDatabase::class.java).build()
        val turns = Turns()
        val library = LibraryRepository(db, { source }, { _, _ -> false }, turns)
        val pages = PageStore(context, db, { source }, turns) { _, url -> app.lumi.network.picture(source, url) }

        val id = library.open(source, popular.mangas.first())
        assertEquals("nothing is new the first time", 0, library.refresh(id).size)
        val series = library.series(id).first()!!
        assertEquals("a source that leaves the title out doesn't erase it", firstTitle, series.title)
        val cover = (source as HttpSource).client.newCall(GET(series.coverUrl!!, source.headers)).awaitSuccess()
        assertEquals("image/png", cover.use { it.body.contentType().toString() })
        val chapters = library.chapters(id).first()
        assertEquals("Chapter 1", chapters.first().name.substringBefore(":"))
        assertEquals("oldest first", chapters.map { it.number }.sorted(), chapters.map { it.number })
        assertEquals(chapters.first(), chapters.nextUp())

        val open = pages.open(chapters.first().id)
        assertTrue(open.pages.size >= 5)
        open.pages.forEach { page ->
            page.load()
            val state = page.state.value
            assertTrue("page ${page.index}: $state", state is PageState.Ready)
            val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile((state as PageState.Ready).file.path, size)
            assertEquals(800, size.outWidth)
        }
        db.close()
    }

    @Test fun pluginsAreThereAfterARestart() = runBlocking {
        add("lib14-debug.apk")
        add("lib16-debug.apk")
        val again = PluginLoader(context, novels).loadAll()
        assertEquals(listOf("Inkwell Press", "Second Moon"), again.map { it.name })
        assertTrue(again.all { it is Plugin.Ready })
    }

    @Test fun pluginFilesCantBeChanged() = runBlocking {
        add("lib14-debug.apk")
        val file = File(context.filesDir, "plugins/lumi.test14.apk")
        assertTrue(file.exists())
        assertFalse(file.canWrite())
        add("lib14-debug.apk") // replacing it with the same version still works
        assertEquals(1, loader.loadAll().size)
    }

    @Test fun aRemovedPluginIsGone() = runBlocking {
        add("lib14-debug.apk")
        loader.remove("lumi.test14")
        assertEquals(0, loader.loadAll().size)
    }

    @Test fun otherFilesAreRefused() {
        assertThrows(PluginProblem.NotAPlugin::class.java) {
            runBlocking { loader.inspect(ByteArrayInputStream("not an app".toByteArray())) }
        }
        // Lumi itself is a proper app, but not a plugin.
        assertThrows(PluginProblem.NotAPlugin::class.java) {
            runBlocking { loader.inspect(File(app.packageCodePath).inputStream()) }
        }
        assertEquals("nothing is left behind", 0, context.cacheDir.listFiles().orEmpty().size)
    }

    @Test fun aDamagedPluginDoesntStopTheOthers() = runBlocking {
        add("lib14-debug.apk")
        File(context.filesDir, "plugins/broken.one.apk").writeText("damaged")
        val all = loader.loadAll()
        assertEquals(1, all.count { it is Plugin.Ready })
        assertEquals("broken.one", all.filterIsInstance<Plugin.Broken>().single().packageName)
    }
}
