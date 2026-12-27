package app.lumi.engine

import java.io.File
import android.content.Context
import androidx.datastore.core.DataStore
import app.lumi.data.LumiSettings
import app.lumi.novels.NovelSource
import app.lumi.novels.NovelSources
import eu.kanade.tachiyomi.source.Source
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.InputStream

/** A source and whether it's switched on. */
data class SourceEntry(val source: Source, val plugin: Plugin.Ready, val on: Boolean)

/** Its name, with the language when [all] has another one with the same name. */
fun SourceEntry.label(all: List<SourceEntry>): String =
    if (all.count { it.source.name == source.name } > 1) "${source.name} (${source.lang})" else source.name

/** Every plugin and source on the phone. */
class SourceManager(
    context: Context,
    private val settings: DataStore<LumiSettings>,
    private val scope: CoroutineScope,
    novels: NovelSources,
    /** Not a plugin, and not shown among them: the user's own files. */
    private val files: Source? = null,
) {
    private val loader = PluginLoader(context, novels)
    private val changes = Mutex()
    private val _plugins = MutableStateFlow<List<Plugin>?>(null)

    /** Null while they're still loading at start. */
    val plugins: StateFlow<List<Plugin>?> = _plugins.asStateFlow()

    val entries: StateFlow<List<SourceEntry>?> = combine(_plugins, settings.data) { plugins, s ->
        plugins?.filterIsInstance<Plugin.Ready>()
            ?.flatMap { p -> p.sources.map { SourceEntry(it, p, it.id !in s.sourcesOff) } }
            ?.sortedBy { it.source.name.lowercase() }
    }.stateIn(scope, SharingStarted.Eagerly, null)

    init {
        scope.launch { changes.withLock { _plugins.value = loader.loadAll() } }
    }

    /** Waits until the plugins are loaded. Null if no plugin has this source, or it's switched off. */
    suspend fun get(id: Long): Source? {
        if (id == files?.id) return files
        val loaded = plugins.filterNotNull().first()
        if (id in settings.data.first().sourcesOff) return null
        return loaded.filterIsInstance<Plugin.Ready>().firstNotNullOfOrNull { p -> p.sources.find { it.id == id } }
    }

    /** What the source is called, even when it's off. With its language if there are two of the same name. */
    fun name(id: Long): String? = files?.name?.takeIf { id == files.id } ?: entries.value?.let { all -> all.find { it.source.id == id }?.label(all) }

    /** Waits for the start, because that clears away files like the one this makes. */
    suspend fun inspect(input: InputStream, from: ListedPlugin? = null, list: String? = null): PluginLoader.Candidate {
        plugins.filterNotNull().first()
        return loader.inspect(input, from, list)
    }

    suspend fun add(candidate: PluginLoader.Candidate): Plugin = changes.withLock {
        loader.add(candidate).also { put(it) }
    }

    /** Starts a plugin afresh. Many read their settings only once, when they start. */
    suspend fun restart(packageName: String): Plugin? = changes.withLock { loader.again(packageName)?.also { put(it) } }

    private suspend fun put(plugin: Plugin) {
        _plugins.value.orEmpty().filter { it.packageName == plugin.packageName }.forEach { stop(it) }
        _plugins.value = (_plugins.value.orEmpty().filter { it.packageName != plugin.packageName } + plugin).sortedBy { it.name.lowercase() }
    }

    /** Call the result to put it back. */
    suspend fun remove(packageName: String): suspend () -> Unit = changes.withLock {
        val removed = loader.remove(packageName)
        _plugins.value.orEmpty().filter { it.packageName == packageName }.forEach { stop(it) }
        _plugins.value = _plugins.value?.filter { it.packageName != packageName }
        return@withLock { if (removed != null) add(removed) }
    }

    /** A script goes on running until it's told, or left alone for a while. */
    private suspend fun stop(plugin: Plugin) = (plugin as? Plugin.Ready)?.sources?.filterIsInstance<NovelSource>().orEmpty().forEach { it.script.stop() }

    /** The names and files of all plugins, for a backup. */
    suspend fun files(): List<Pair<String, File>> = plugins.filterNotNull().first().mapNotNull { p -> loader.file(p.packageName)?.let { p.name to it } }

    /** Makes the plugins the ones in [files]. One that's here in a newer version stays as it is. */
    suspend fun replaceAll(files: List<File>) = changes.withLock {
        val new = files.mapNotNull { runCatching { loader.inspect(it.inputStream(), own = true) }.getOrNull() }
        // Also the ones that couldn't be read just now, such as on a full phone. A plugin's file has its name.
        val names = files.mapTo(HashSet()) { it.nameWithoutExtension }.apply { new.mapTo(this) { it.info.packageName } }
        _plugins.value.orEmpty().filter { it.packageName !in names }.forEach { loader.remove(it.packageName)?.discard() }
        new.forEach { runCatching { loader.add(it) } }
        _plugins.value = loader.loadAll()
    }

    suspend fun setOn(id: Long, on: Boolean) {
        settings.updateData { it.copy(sourcesOff = if (on) it.sourcesOff - id else it.sourcesOff + id) }
    }
}
