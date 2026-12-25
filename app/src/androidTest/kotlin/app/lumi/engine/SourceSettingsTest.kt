package app.lumi.engine

import android.content.Context
import android.content.ContextWrapper
import androidx.datastore.core.DataStoreFactory
import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.MultiSelectListPreference
import androidx.preference.Preference
import androidx.preference.TwoStatePreference
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.lumi.lumi
import app.lumi.data.LumiSettingsSerializer
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.ConfigurableSource
import eu.kanade.tachiyomi.source.sourcePreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** A source's own settings, with the test source that has one of each kind. What the source had saved before is put back at the end. */
@RunWith(AndroidJUnit4::class)
class SourceSettingsTest {
    private val app: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val assets = InstrumentationRegistry.getInstrumentation().context.assets
    private val root = File(app.cacheDir, "settings-test-${System.nanoTime()}")
    private val context = object : ContextWrapper(app) {
        override fun getFilesDir() = File(root, "files").apply { mkdirs() }
        override fun getCacheDir() = File(root, "cache").apply { mkdirs() }
        override fun getApplicationContext(): Context = this
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val manager = SourceManager(context, DataStoreFactory.create(LumiSettingsSerializer, scope = scope) { File(root, "settings.json") }, scope, app.lumi.novels)
    private val chosen = mutableMapOf<String, JsonElement?>()
    private lateinit var source: ConfigurableSource
    private var before: Map<String, Any?> = emptyMap()

    @Before fun start() = runBlocking {
        val plugin = manager.add(manager.inspect(assets.open("lib14-debug.apk"))) as Plugin.Ready
        source = plugin.sources.single() as ConfigurableSource
        before = source.sourcePreferences().all.toMap()
        source.sourcePreferences().edit().clear().commit()
        // It has read the old ones already.
        source = (manager.restart("lumi.test14") as Plugin.Ready).sources.single() as ConfigurableSource
    }

    @After fun tidy() {
        source.sourcePreferences().edit().clear().apply {
            before.forEach { (k, v) -> if (v is Boolean) putBoolean(k, v) else if (v is String) putString(k, v) }
        }.commit()
        scope.cancel()
        root.deleteRecursively()
    }

    private fun onPage(test: suspend SourceSettings.() -> Unit) = runBlocking {
        withContext(Dispatchers.Main) { SourceSettings(app, source) { k, v -> chosen[k] = v }.run { test(); close() } }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T : Preference> SourceSettings.get(key: String) = all().first { it.key == key } as T
    private fun SourceSettings.type(key: String, text: String): Boolean = get<EditTextPreference>(key).let { p -> change(p, p.text, text) { p.text = it } }
    private fun saved(key: String) = source.sourcePreferences().all[key]
    private suspend fun titles() = (manager.get((source as CatalogueSource).id) as CatalogueSource).getPopularManga(1).mangas.map { it.title }

    @Test fun openingItChangesNothing() = onPage {
        assertEquals(
            listOf("Hide extra chapters", "Image quality", "Genres to leave out", "Mark in front of titles", "Server address", "Password", "Shelf", "Load slowly"),
            all().map { it.title.toString() },
        )
        assertTrue(get<TwoStatePreference>("extras").isChecked)
        assertEquals("High", get<ListPreference>("quality").summary.toString())
        assertEquals(emptyMap<String, Any?>(), source.sourcePreferences().all)
        assertFalse(changed)
    }

    @Test fun choicesAreSavedWhereTheSourceLooks() = onPage {
        val extras = get<TwoStatePreference>("extras")
        assertTrue(change(extras, true, false) { extras.isChecked = it })
        val quality = get<ListPreference>("quality")
        assertTrue(change(quality, quality.value, "30") { quality.value = it })
        val skip = get<MultiSelectListPreference>("skip")
        assertTrue(change(skip, skip.values.toSet(), setOf("h")) { skip.values = it })
        assertEquals(mapOf("extras" to false, "quality" to "30", "skip" to setOf("h")), source.sourcePreferences().all)
        assertEquals("Low", quality.summary.toString())
        assertEquals(mapOf("extras" to JsonPrimitive(false), "quality" to JsonPrimitive("30"), "skip" to JsonArray(listOf(JsonPrimitive("h")))), chosen.toMap())
        assertTrue(changed)
    }

    @Test fun aSourceMaySaveItItselfAndSayNo() = onPage {
        assertTrue(type("address", "https://my.server/"))
        assertEquals("https://my.server", saved("address"))
        assertEquals(JsonPrimitive("https://my.server"), chosen["address"])
        assertFalse("a real no", type("address", "https://nowhere"))
        assertEquals("https://my.server", saved("address"))
    }

    @Test fun theSourceChecksWhatIsTyped() = onPage {
        val field = field(get("address"))
        assertEquals("https://", field.hint)
        assertTrue(field.address)
        assertNotNull(field.problemWith("my server"))
        assertNull(field.problemWith("https://my.server"))
        assertNull(field.problemWith(""))
    }

    @Test fun passwordsStayOutOfBackupsAndLateChangesShow() = onPage {
        assertTrue(field(get("code")).secret)
        assertFalse(field(get("mark")).secret)
        assertTrue(type("code", "swordfish"))
        assertEquals("swordfish", saved("code"))
        assertFalse("code" in chosen)
        val then = version
        assertFalse(get<Preference>("shelf").isEnabled)
        delay(1_500)
        assertTrue(version > then)
        assertTrue(get<Preference>("shelf").isEnabled)
    }

    @Test fun aFreshStartUsesThem() = runBlocking {
        assertEquals("Rust", titles().first())
        onPage { type("mark", "* ") }
        assertEquals("Rust", titles().first())
        assertTrue(manager.restart("lumi.test14") is Plugin.Ready)
        assertEquals("* Rust", titles().first())
    }

    @Test fun onesItCannotStartWithGoBack() = runBlocking {
        onPage { type("mark", "* ") }
        onPage {
            type("address", "https://broken.invalid")
            assertTrue(manager.restart("lumi.test14") is Plugin.Broken)
            putBack()
        }
        assertTrue(manager.restart("lumi.test14") is Plugin.Ready)
        assertEquals("* Rust", titles().first())
    }

    @Test fun aBackupBringsThemBack() {
        val id = (source as CatalogueSource).id
        source.sourcePreferences().edit().putString("quality", "30").putString("code", "swordfish").commit()
        SourceSettings.restore(app, mapOf(id to mapOf("quality" to JsonPrimitive("30"))), mapOf(id to mapOf("extras" to JsonPrimitive(false), "skip" to JsonArray(listOf(JsonPrimitive("h"))))))
        assertEquals(mapOf("extras" to false, "skip" to setOf("h"), "code" to "swordfish"), source.sourcePreferences().all)
    }
}
