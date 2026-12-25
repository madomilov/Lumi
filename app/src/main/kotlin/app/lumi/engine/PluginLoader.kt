package app.lumi.engine

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.content.pm.PackageInfoCompat
import app.lumi.novels.NotANovelSource
import app.lumi.novels.NovelHeader
import app.lumi.novels.NovelSources
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.SourceFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/**
 * Keeps source plugins in Lumi's private folder and runs them. The ones for novels are scripts, see [NovelSources].
 *
 * The ones for comics are Mihon-format APK files. They aren't installed on the phone, and nothing outside Lumi can
 * add one. Based on Mihon's ExtensionLoader (Apache-2.0).
 */
class PluginLoader(private val context: Context, private val novels: NovelSources) {

    private val folder = File(context.filesDir, "plugins")

    /**
     * Copies a file the user picked and reads what it is. Nothing in an APK runs until [add]. A script has to run to
     * say what it is, but it does that sealed off from everything.
     *
     * @param from the list it's from, and the language that list gives. Only for scripts
     * @param own the file is one of Lumi's own copies, so what's written on it is true
     */
    suspend fun inspect(input: InputStream, from: ListedPlugin? = null, list: String? = null, own: Boolean = false): Candidate = withContext(Dispatchers.IO) {
        val file = File.createTempFile("plugin", ".apk", context.cacheDir)
        try {
            input.use { source -> file.outputStream().use { source.copyTo(it) } }
            Candidate(if (isArchive(file)) readInfo(file) else readScript(file, from, list, own), file)
        } catch (e: Throwable) {
            file.delete()
            throw e
        }
    }

    /** Keeps a plugin that the user said yes to. Replaces an older version only if the same key signed it. */
    suspend fun add(candidate: Candidate): Plugin = withContext(Dispatchers.IO) {
        try {
            val info = candidate.info
            val target = fileOf(info.packageName, info.novels)
            if (target.exists()) {
                val current = runCatching { infoOf(target) }.getOrNull()
                if (current != null) {
                    if (!info.signers.containsAll(current.signers)) throw PluginProblem.OtherSigner()
                    if (info.versionCode < current.versionCode) throw PluginProblem.Older()
                }
            }
            folder.mkdirs()
            // Android only runs code from files that can't be written to. The finished copy is moved into
            // place in one go, so a crash halfway never leaves half a plugin behind.
            val staged = File(folder, "${target.name}.part")
            staged.delete()
            candidate.file.copyTo(staged)
            check(staged.setReadOnly()) { "Couldn't lock the plugin file" }
            check(staged.renameTo(target)) { "Couldn't save the plugin file" }
            load(target)
        } finally {
            candidate.discard()
        }
    }

    /** Starts a plugin that's here afresh, so it reads its settings again. */
    suspend fun again(packageName: String): Plugin? = withContext(Dispatchers.IO) { file(packageName)?.let(::load) }

    fun file(packageName: String): File? = listOf(false, true).map { fileOf(packageName, it) }.find { it.exists() }

    /** Returns the removed plugin, so that it can be added again. */
    suspend fun remove(packageName: String): Candidate? = withContext(Dispatchers.IO) {
        val file = file(packageName) ?: return@withContext null
        val kept = runCatching { inspect(file.inputStream(), own = true) }.getOrNull()
        file.delete()
        kept
    }

    /** Loads every plugin. One that fails comes back as [Plugin.Broken] and doesn't stop the others. */
    suspend fun loadAll(): List<Plugin> = withContext(Dispatchers.IO) {
        // Files from the last run that were waiting for a yes or an undo.
        context.cacheDir.listFiles { f -> f.name.startsWith("plugin") && f.extension == "apk" }?.forEach { it.delete() }
        // What a script saved for itself goes once the script is gone for good.
        folder.listFiles { f -> f.extension in setOf("kept", "site") && !File(folder, "${f.nameWithoutExtension}.js").exists() }?.forEach { it.delete() }
        folder.listFiles { f -> f.extension == "apk" || f.extension == "js" }.orEmpty()
            .map { async { load(it) } }
            .awaitAll()
            .sortedBy { it.name.lowercase() }
    }

    private fun fileOf(packageName: String, novels: Boolean): File {
        require(PACKAGE_NAME.matches(packageName)) { "Bad package name" }
        return File(folder, packageName + if (novels) ".js" else ".apk")
    }

    private fun isArchive(file: File) = file.inputStream().use { it.read() == 'P'.code && it.read() == 'K'.code }

    private fun infoOf(file: File) = if (isArchive(file)) readInfo(file) else NovelHeader.read(file)?.first?.info() ?: throw PluginProblem.NotAPlugin()

    private suspend fun readScript(file: File, from: ListedPlugin?, list: String?, own: Boolean): PluginInfo {
        val (header, code) = NovelHeader.read(file) ?: (null to file.readText())
        if (own && header != null) return header.info()
        if (file.length() > SCRIPT_SIZE || '\u0000' in code || "exports" !in code) throw PluginProblem.NotAPlugin()
        val about = try {
            novels.ask(code)
        } catch (e: NotANovelSource) {
            Log.w(TAG, "Not a novel source: ${e.details}")
            throw PluginProblem.NotAPlugin()
        }
        val new = NovelHeader(about.copy(lang = from?.languages?.firstOrNull() ?: NovelHeader.languageCode(about.lang)), list)
        NovelHeader.write(file, new, code)
        return new.info()
    }

    private fun load(file: File): Plugin {
        var name = file.nameWithoutExtension
        return try {
            val info = infoOf(file)
            name = info.name
            Plugin.Ready(info, if (info.novels) listOf(novels.make(file)) else createSources(file, info))
        } catch (e: PluginProblem) {
            Plugin.Broken(file.nameWithoutExtension, name, e)
        } catch (e: Throwable) {
            // A plugin can fail in any way, including linkage errors, so nothing narrower is enough.
            Log.w(TAG, "Couldn't load ${file.name}", e)
            val cause = generateSequence(e) { it.cause }.last()
            val details = listOfNotNull(cause::class.simpleName, cause.message).joinToString(": ")
            Plugin.Broken(file.nameWithoutExtension, name, PluginProblem.Crashed(details))
        }
    }

    private fun createSources(file: File, info: PluginInfo): List<Source> {
        if (file.canWrite()) file.setReadOnly()
        val classes = archiveInfo(file)?.applicationInfo?.metaData?.getString(META_CLASS)
        if (classes.isNullOrBlank()) throw PluginProblem.NotAPlugin()
        val loader = pluginClassLoader(file.path, context.classLoader)
        return classes.split(";")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .flatMap { name ->
                val full = if (name.startsWith(".")) info.packageName + name else name
                when (val made = Class.forName(full, false, loader).getDeclaredConstructor().newInstance()) {
                    is Source -> listOf(made)
                    is SourceFactory -> made.createSources()
                    else -> throw PluginProblem.NotAPlugin()
                }
            }
    }

    private fun readInfo(file: File): PluginInfo {
        val pkg = archiveInfo(file) ?: throw PluginProblem.NotAPlugin()
        val meta = pkg.applicationInfo?.metaData
        if (pkg.reqFeatures.orEmpty().none { it.name == FEATURE } || meta == null) throw PluginProblem.NotAPlugin()
        if (!PACKAGE_NAME.matches(pkg.packageName)) throw PluginProblem.NotAPlugin()

        val versionName = pkg.versionName.orEmpty()
        // Version 1.6 says so in the manifest. In 1.4 it's the start of the version name, as in 1.4.27.
        val lib = meta.getFloat(META_LIB).takeIf { it != 0f }?.toString()?.toDouble()
            ?: versionName.substringBeforeLast('.').toDoubleOrNull()
        if (lib == null || lib !in LIB_VERSIONS) throw PluginProblem.WrongVersion(lib)

        val signing = pkg.signingInfo
        val keys = when {
            signing == null -> null
            signing.hasMultipleSigners() -> signing.apkContentsSigners
            else -> signing.signingCertificateHistory
        }
        val signers = keys.orEmpty().map { sha256(it.toByteArray()) }
        if (signers.isEmpty()) throw PluginProblem.Unsigned()

        return PluginInfo(
            packageName = pkg.packageName,
            name = meta.getString(META_NAME) ?: labelOf(pkg, file).removePrefix("Tachiyomi: "),
            versionName = versionName,
            versionCode = PackageInfoCompat.getLongVersionCode(pkg),
            libVersion = lib,
            signers = signers,
            adult = if (meta.containsKey(META_WARNING)) meta.getInt(META_WARNING) == 2 else meta.getInt(META_NSFW) == 1,
        )
    }

    private fun labelOf(pkg: PackageInfo, file: File): String {
        val app = pkg.applicationInfo ?: return pkg.packageName
        app.sourceDir = file.path
        app.publicSourceDir = file.path
        return context.packageManager.getApplicationLabel(app).toString()
    }

    private fun archiveInfo(file: File): PackageInfo? = context.packageManager.getPackageArchiveInfo(
        file.path,
        PackageManager.GET_CONFIGURATIONS or PackageManager.GET_META_DATA or PackageManager.GET_SIGNING_CERTIFICATES,
    )

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** A plugin file waiting for the user's yes. Call [discard] if they say no. */
    class Candidate internal constructor(val info: PluginInfo, internal val file: File) {
        fun discard() {
            file.delete()
        }
    }

    companion object {
        /** The plugin versions that Mihon v0.21.3 accepts. */
        val LIB_VERSIONS = listOf(1.4, 1.6)

        private const val TAG = "LumiPlugins"
        private const val SCRIPT_SIZE = 5L * 1024 * 1024
        private const val FEATURE = "tachiyomi.extension"
        private const val META_CLASS = "tachiyomi.extension.class"
        private const val META_NSFW = "tachiyomi.extension.nsfw"
        private const val META_NAME = "tachiyomix.name"
        private const val META_LIB = "tachiyomix.extensionLib"
        private const val META_WARNING = "tachiyomix.contentWarning"
        private val PACKAGE_NAME = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")
    }
}
