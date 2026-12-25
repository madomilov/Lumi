package app.lumi.novels

import android.content.Context
import app.lumi.engine.PluginInfo
import eu.kanade.tachiyomi.network.NetworkHelper
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * A novel source as Lumi keeps it: the script as it came, with one line on top that says what it is. So the sources
 * can be shown without running any of them.
 */
@Serializable
class NovelHeader(val about: NovelScript.About, /** The list it came from. Only that one can bring a newer version. */ val from: String? = null) {
    fun info() = PluginInfo(
        packageName = packageOf(about.id), name = about.name, versionName = about.version, versionCode = versionCode(about.version),
        libVersion = null, signers = emptyList(), adult = false, novels = true, from = from,
    )

    companion object {
        private const val MARK = "//lumi "
        private val json = Json { ignoreUnknownKeys = true }

        /** The header and the script, or null if the file doesn't have one. */
        fun read(file: File): Pair<NovelHeader, String>? {
            val text = file.readText()
            if (!text.startsWith(MARK)) return null
            return runCatching { json.decodeFromString<NovelHeader>(text.substring(MARK.length, text.indexOf('\n'))) to text.substring(text.indexOf('\n') + 1) }.getOrNull()
        }

        fun write(file: File, header: NovelHeader, code: String) = file.writeText("$MARK${json.encodeToString(serializer(), header)}\n$code")

        /** A name for its file. It has to be different for every id, whatever is in it. */
        fun packageOf(id: String): String {
            val hash = MessageDigest.getInstance("SHA-256").digest(id.toByteArray()).take(4).joinToString("") { "%02x".format(it) }
            return "novel.n${id.lowercase().filter { it in 'a'..'z' || it in '0'..'9' }.take(40)}_$hash"
        }

        /** 1.2.3 as one number that's higher for a newer version. */
        fun versionCode(version: String): Long =
            version.split('.', '-', '+').take(3).map { it.toLongOrNull()?.coerceIn(0, 99_999) ?: 0 }.let { it + List(3 - it.size) { 0L } }.fold(0L) { all, part -> all * 100_000 + part }

        /** LNReader's lists name languages in words, some in English and some in their own language. */
        fun languageCode(words: String): String {
            // Some start with an invisible mark for the writing direction.
            val first = words.filter { it != '\u200e' && it != '\u200f' }.split(',', '،').first().trim().lowercase()
            if (first.isEmpty() || first == "multi") return "all"
            return Locale.getISOLanguages().firstOrNull { code ->
                val locale = Locale.forLanguageTag(code)
                listOf(locale.getDisplayLanguage(Locale.ENGLISH), locale.getDisplayLanguage(locale)).any { it.lowercase() == first || first.endsWith(" ${it.lowercase()}") }
            } ?: ""
        }
    }
}

/** Runs the novel sources that Lumi keeps. There can only be one of these, because a phone gives an app one sandbox. */
class NovelSources(private val context: Context, network: NetworkHelper) {
    private val room = ScriptRoom(context)
    private val web by lazy { network.client }
    private val files = ConcurrentHashMap<Long, File>()

    /** Runs a script once, sealed off, to hear what it is. */
    suspend fun ask(code: String): NovelScript.About {
        val script = NovelScript(room, web, code, Nothing)
        try {
            return script.about().also { if (it.id.isEmpty() || it.name.isEmpty()) throw NotANovelSource("It has no name.") }
        } finally {
            script.stop()
        }
    }

    fun make(file: File): NovelSource {
        val (header, code) = NovelHeader.read(file) ?: throw NotANovelSource("It has no header.")
        val about = header.about
        files[NovelSource.idOf(about.id)] = file
        val script = NovelScript(room, web, code, KeptBy(about, file), fromSite = { siteFile(file).takeIf { it.exists() }?.readText() })
        return if (about.settings.isEmpty()) NovelSource(about, script) else NovelSourceWithSettings(about, script)
    }

    /** The user was on the site of [source], which left [storage] in the browser. It starts again with that. */
    suspend fun visited(source: NovelSource, storage: String) {
        files[source.id]?.takeIf { it.exists() }?.let { siteFile(it).writeText(storage) }
        source.script.stop()
    }

    private object Nothing : Kept {
        override fun all() = emptyMap<String, String>()
        override fun put(key: String, item: String?) = Unit
    }

    /** What a source saved goes in a file next to it. What the user chose in its settings comes on top. */
    private inner class KeptBy(private val about: NovelScript.About, script: File) : Kept {
        private val file = keptFile(script)
        private var saved: Map<String, String>? = null

        @Synchronized
        private fun saved() = saved ?: runCatching { Json.decodeFromString<Map<String, String>>(file.readText()) }.getOrDefault(emptyMap()).also { saved = it }

        override fun all(): Map<String, String> {
            val chosen = context.getSharedPreferences("source_${NovelSource.idOf(about.id)}", Context.MODE_PRIVATE).all
            val settings = about.settings.mapNotNull { s ->
                val value = chosen[s.key]?.let(::toJson) ?: Json.parseToJsonElement(s.value).takeIf { it is JsonPrimitive && (it.booleanOrNull != null || !it.contentOrNull.isNullOrEmpty()) || it is JsonArray }
                value?.let { s.key to buildJsonObject { put("value", it) }.toString() }
            }
            return saved() + settings
        }

        @Synchronized
        override fun put(key: String, item: String?) {
            val next = if (item == null) saved() - key else saved() + (key to item)
            saved = next
            file.writeText(Json.encodeToString(next))
        }

        private fun toJson(value: Any): JsonElement? = when (value) {
            is Boolean -> JsonPrimitive(value)
            is String -> JsonPrimitive(value)
            is Set<*> -> JsonArray(value.map { JsonPrimitive(it.toString()) })
            else -> null
        }
    }

    companion object {
        /** What the source saved for itself. */
        fun keptFile(script: File) = File(script.path.removeSuffix(".js") + ".kept")
        /** What its site saved in the browser. */
        fun siteFile(script: File) = File(script.path.removeSuffix(".js") + ".site")
    }
}
