package app.lumi.engine

import app.lumi.novels.NovelHeader
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNames
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.protobuf.ProtoBuf
import kotlinx.serialization.protobuf.ProtoNumber
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.ByteArrayInputStream
import java.util.zip.GZIPInputStream

/** One plugin that a list offers. */
data class ListedPlugin(
    val name: String,
    val packageName: String,
    /** Where its file is. */
    val file: String,
    val versionName: String,
    val versionCode: Long,
    val libVersion: Double?,
    val languages: List<String>,
    /** Names of its sources, when they differ from [name]. */
    val sourceNames: List<String>,
    val adult: Boolean,
    /** It's a script that brings novels. */
    val novels: Boolean = false,
) {
    val works: Boolean get() = novels || libVersion != null && libVersion in PluginLoader.LIB_VERSIONS
}

/** A list of plugins at a link, made by someone else. */
data class SourceList(
    val link: String,
    val name: String,
    /** SHA-256 of the key that signs everything on this list. Null when it doesn't say. */
    val signer: String?,
    val plugins: List<ListedPlugin>,
)

/** The link isn't a list Lumi can read. */
class NotAList(message: String = "There's no source at that link.", cause: Throwable? = null) : Exception(message, cause)

/**
 * Reads the list formats of Mihon v0.21.3: the old one, spread over two files, and the new one, as JSON or Protobuf,
 * possibly zipped. The specification is index.proto in mihonapp/extensions-lib. Also LNReader's, for novels.
 *
 * @param fetch gets another file that the list points to
 */
@OptIn(ExperimentalSerializationApi::class)
class SourceListReader(private val fetch: suspend (String) -> ByteArray) {
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    suspend fun read(link: String, file: ByteArray, depth: Int = 0): SourceList {
        if (depth > 3) throw NotAList()
        val bytes = file.unzipped()
        return try {
            when (bytes.firstOrNull { !it.toInt().toChar().isWhitespace() }?.toInt()?.toChar()) {
                null, '<' -> throw NotAList()
                '[' -> novels(link, bytes) ?: run {
                    val base = link.substringBeforeLast('/')
                    // The name and key are in a second file. Without it the list still works.
                    val about = runCatching { json.decodeFromString<OldAbout>(fetch("$base/repo.json").text()) }.getOrNull()
                    old(link, base, about?.meta, bytes)
                }
                '{' -> {
                    val about = runCatching { json.decodeFromString<OldAbout>(bytes.text()) }.getOrNull()
                    val next = about?.next
                    when {
                        next != null -> read(next, fetch(next), depth + 1)
                        about != null -> link.substringBeforeLast('/').let { old(link, it, about.meta, fetch("$it/index.min.json").unzipped()) }
                        else -> new(link, json.decodeFromString<NewIndex>(bytes.text()))
                    }
                }
                else -> new(link, ProtoBuf.decodeFromByteArray(NewIndex.serializer(), bytes))
            }
        } catch (e: IllegalArgumentException) {
            // Everything that goes wrong while reading a format, and links that aren't links.
            throw NotAList(cause = e)
        }
    }

    private fun old(link: String, base: String, about: OldAbout.Meta?, bytes: ByteArray): SourceList {
        val plugins = json.decodeFromString<List<OldPlugin>>(bytes.text()).map { p ->
            val name = p.name.removePrefix("Tachiyomi: ")
            ListedPlugin(
                name, p.pkg, "$base/apk/${p.apk}", p.version, p.code,
                p.version.substringBeforeLast('.').toDoubleOrNull(),
                p.sources.orEmpty().map { it.lang }.distinct().ifEmpty { listOf(p.lang) },
                p.sources.orEmpty().map { it.name }.distinct() - name,
                p.nsfw == 1,
            )
        }
        return SourceList(link, about?.name ?: hostOf(link), about?.signingKeyFingerprint.asKey(), plugins)
    }

    /** Null if it isn't a list of novel sources. They have an id and a site, and the others have a package. */
    private fun novels(link: String, bytes: ByteArray): SourceList? {
        val all = json.parseToJsonElement(bytes.text()).jsonArray
        if (all.isEmpty() || all.any { (it as? JsonObject)?.keys?.containsAll(setOf("id", "site", "url")) != true }) return null
        val listed = json.decodeFromJsonElement<List<NovelPlugin>>(all)
        val languages = listed.map { it.lang }.distinct().associateWith(NovelHeader::languageCode)
        val plugins = listed.map { p ->
            ListedPlugin(p.name, NovelHeader.packageOf(p.id), resolve(link, p.url), p.version, NovelHeader.versionCode(p.version), null, listOf(languages.getValue(p.lang)), emptyList(), adult = false, novels = true)
        }
        // On GitHub the address says whose list it is, and the site's name doesn't.
        val owner = java.net.URI(link).takeIf { it.host == "raw.githubusercontent.com" }?.path?.split('/')?.getOrNull(1)
        return SourceList(link, owner ?: hostOf(link), null, plugins)
    }

    @Serializable
    private class NovelPlugin(val id: String, val name: String, val url: String, val version: String, val lang: String = "")

    private suspend fun new(link: String, index: NewIndex): SourceList {
        val plugins = index.extensionList ?: index.extensionListUrl?.let { url ->
            val bytes = fetch(resolve(link, url)).unzipped()
            if (bytes.firstOrNull() == '{'.code.toByte()) json.decodeFromString<NewIndex.Plugins>(bytes.text())
            else ProtoBuf.decodeFromByteArray(NewIndex.Plugins.serializer(), bytes)
        } ?: throw NotAList("That list is empty.")
        return SourceList(link, index.name.ifBlank { hostOf(link) }, index.signingKey.asKey(), plugins.extensions.map { p ->
            ListedPlugin(
                p.name, p.packageName, resolve(link, p.resources.apkUrl), p.versionName, p.versionCode, p.extensionLib.toDoubleOrNull(),
                p.sources.map { it.language }.distinct(), p.sources.map { it.name }.distinct() - p.name, p.contentWarning == NewIndex.Warning.NSFW,
            )
        })
    }

    private fun ByteArray.unzipped(): ByteArray =
        if (size > 2 && this[0] == 0x1f.toByte() && this[1] == 0x8b.toByte()) GZIPInputStream(ByteArrayInputStream(this)).readBytes() else this

    private fun ByteArray.text() = decodeToString().removePrefix("\uFEFF").trim()
    /** Not with java.net.URI: it refuses file names like "Name[theme].js", which LNReader's own list is full of. */
    private fun resolve(link: String, url: String) = link.toHttpUrl().resolve(url)?.toString() ?: throw NotAList()
    private fun String?.asKey() = this?.filter { it.isLetterOrDigit() }?.lowercase()?.takeIf { it.length == 64 }

    companion object {
        fun hostOf(link: String): String = runCatching { java.net.URI(link).host }.getOrNull()?.removePrefix("www.") ?: link
    }

    @Serializable
    private class OldAbout(@SerialName("index_v2") val next: String? = null, val meta: Meta) {
        @Serializable class Meta(val name: String, val signingKeyFingerprint: String? = null)
    }

    @Serializable
    private class OldPlugin(
        val name: String, val pkg: String, val apk: String, val lang: String, val code: Long, val version: String,
        val nsfw: Int = 0, val sources: List<Source>? = null,
    ) {
        @Serializable class Source(val name: String, val lang: String)
    }

    @Serializable
    private class NewIndex(
        @ProtoNumber(1) val name: String = "",
        @ProtoNumber(3) val signingKey: String = "",
        @ProtoNumber(101) val extensionList: Plugins? = null,
        @ProtoNumber(102) val extensionListUrl: String? = null,
    ) {
        @Serializable class Plugins(@ProtoNumber(1) val extensions: List<Plugin> = emptyList())

        @Serializable
        class Plugin(
            @ProtoNumber(1) val name: String,
            @ProtoNumber(2) val packageName: String,
            @ProtoNumber(3) val resources: Resources,
            @ProtoNumber(4) val extensionLib: String,
            @ProtoNumber(5) val versionCode: Long,
            @ProtoNumber(6) val versionName: String = "",
            @ProtoNumber(7) val contentWarning: Warning = Warning.UNSPECIFIED,
            @ProtoNumber(8) val sources: List<Source> = emptyList(),
        )

        @Serializable class Resources(@ProtoNumber(1) val apkUrl: String)

        @Serializable
        class Source(@ProtoNumber(2) val name: String = "", @ProtoNumber(3) val language: String = "")

        @Suppress("unused")
        @Serializable
        enum class Warning {
            @ProtoNumber(0) @JsonNames("CONTENT_WARNING_UNSPECIFIED") UNSPECIFIED,
            @ProtoNumber(1) @JsonNames("CONTENT_WARNING_SAFE") SAFE,
            @ProtoNumber(2) @JsonNames("CONTENT_WARNING_MIXED") MIXED,
            @ProtoNumber(3) @JsonNames("CONTENT_WARNING_NSFW") NSFW,
        }
    }
}
