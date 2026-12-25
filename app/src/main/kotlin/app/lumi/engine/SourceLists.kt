package app.lumi.engine

import android.content.Context
import androidx.datastore.core.DataStore
import app.lumi.BuildConfig
import app.lumi.data.LumiSettings
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.awaitSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import java.io.File
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap

/** What was at a link that the user pasted. */
sealed interface Linked {
    class File(val candidate: PluginLoader.Candidate) : Linked
    class List(val list: SourceList) : Linked
}

/** A newer version of a plugin the user has. */
class PluginUpdate(val plugin: ListedPlugin, val list: SourceList)

/** Plugins from links: opening one, picking from a list, and finding updates. */
class SourceLists(
    private val context: Context,
    private val client: OkHttpClient,
    private val settings: DataStore<LumiSettings>,
    private val manager: SourceManager,
    scope: CoroutineScope,
) {
    private val reader = SourceListReader { bytes(it) }
    private val opened = ConcurrentHashMap<String, SourceList>()
    private val latest = MutableStateFlow<List<SourceList>>(emptyList())
    private var checkedAt = 0L

    /** Newer versions of what's on this phone, by package name. */
    val updates: StateFlow<Map<String, PluginUpdate>> = combine(manager.plugins, latest) { plugins, lists ->
        val have = plugins.orEmpty().filterIsInstance<Plugin.Ready>().associateBy { it.packageName }
        lists.flatMap { list -> list.plugins.map { PluginUpdate(it, list) } }
            .filter { u -> have[u.plugin.packageName]?.let { u.plugin.works && u.plugin.versionCode > it.info.versionCode && (!it.novels || it.info.from == u.list.link) } == true }
            .groupBy { it.plugin.packageName }.mapValues { (_, some) -> some.maxBy { it.plugin.versionCode } }
    }.stateIn(scope, SharingStarted.Eagerly, emptyMap())

    /** Opens a pasted link: a list, or a single plugin file. A list is kept from then on. */
    suspend fun open(link: String): Linked = load(link).also { if (it is Linked.List) keep(it.list) }

    private suspend fun keep(list: SourceList) {
        settings.updateData {
            it.copy(sourceLists = if (list.link in it.sourceLists) it.sourceLists else it.sourceLists + list.link, sourceListNames = it.sourceListNames + (list.link to list.name))
        }
    }

    private suspend fun load(link: String): Linked {
        val url = link.trim()
        problemWith(url)?.let { throw NotAList(it) }
        return withFile(url) { file ->
            val start = file.inputStream().use { it.readNBytesCompat(2) }
            if (start.decodeToString() == "PK" || url.toHttpUrlOrNull()?.encodedPath?.endsWith(".js") == true) Linked.File(manager.inspect(file.inputStream()))
            else Linked.List(reader.read(url, file.readBytes()).also { opened[url] = it })
        }
    }

    /** The list at a link, from memory if it was opened before. */
    suspend fun list(link: String): SourceList =
        opened[link] ?: (load(link) as? Linked.List)?.list ?: throw NotAList()

    /** Gets a plugin from a list and adds it. What arrives has to be what the list promised. */
    suspend fun add(plugin: ListedPlugin, list: SourceList): Plugin {
        problemWith(plugin.file)?.let { throw NotAList("The list points to a file Lumi can't get safely.") }
        val candidate = withFile(plugin.file) { manager.inspect(it.inputStream(), plugin, list.link) }
        if (candidate.info.packageName != plugin.packageName || list.signer != null && list.signer !in candidate.info.signers) {
            candidate.discard()
            throw NotAList("That file isn't the one the list promised, so it wasn't added.")
        }
        val added = manager.add(candidate)
        keep(list)
        latest.value = latest.value.filter { it.link != list.link } + list
        return added
    }

    /** Asks every saved list again. Lists that don't answer are left as they were. */
    suspend fun check(force: Boolean = false) {
        if (!force && System.currentTimeMillis() - checkedAt < 3_600_000) return
        checkedAt = System.currentTimeMillis()
        val links = settings.data.first().sourceLists
        val fresh = coroutineScope {
            links.map { link ->
                async {
                    try {
                        (load(link) as? Linked.List)?.list
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        latest.value.find { it.link == link }
                    }
                }
            }.awaitAll()
        }
        latest.value = fresh.filterNotNull()
        // One that was removed in the meantime stays removed.
        settings.updateData { s -> s.copy(sourceListNames = s.sourceListNames + latest.value.filter { it.link in s.sourceLists }.map { it.link to it.name }) }
    }

    suspend fun forget(link: String) {
        settings.updateData { it.copy(sourceLists = it.sourceLists - link, sourceListNames = it.sourceListNames - link) }
        latest.value = latest.value.filter { it.link != link }
        opened.remove(link)
    }

    private suspend fun bytes(url: String): ByteArray = withFile(url) { it.readBytes() }

    /** Loads a link into a file that's gone when [use] ends. */
    private suspend fun <T> withFile(url: String, use: suspend (File) -> T): T = withContext(Dispatchers.IO) {
        val file = File.createTempFile("link", null, context.cacheDir)
        try {
            client.newCall(GET(url, cache = CacheControl.FORCE_NETWORK)).awaitSuccess().use { r -> file.outputStream().use { r.body.byteStream().copyTo(it) } }
            use(file)
        } finally {
            file.delete()
        }
    }

    companion object {
        /** Why a link can't be used, or null when it can. A plugin runs inside Lumi, so nobody may be able to swap it on its way here. */
        fun problemWith(link: String): String? {
            val url = link.toHttpUrlOrNull()
            return when {
                link.isEmpty() -> "Paste a link first."
                url == null || link.any { it.isWhitespace() } -> "A link starts with https:// and has no spaces."
                url.isHttps || BuildConfig.DEBUG && url.host == "localhost" -> null
                else -> "Lumi only adds sources over https, so nobody can swap them on the way."
            }
        }
    }
}

private fun InputStream.readNBytesCompat(n: Int): ByteArray {
    val out = ByteArray(n)
    var at = 0
    while (at < n) {
        val got = read(out, at, n - at)
        if (got < 0) break
        at += got
    }
    return out.copyOf(at)
}
