package app.lumi.backup

import app.lumi.data.OwnPictures
import app.lumi.data.ReadingNote
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteConstraintException
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.datastore.core.DataStore
import androidx.documentfile.provider.DocumentFile
import androidx.room.withTransaction
import app.lumi.data.Chapter
import app.lumi.data.DownloadState
import app.lumi.data.LumiDatabase
import app.lumi.data.LumiSettings
import app.lumi.data.PastSearch
import app.lumi.data.Series
import app.lumi.downloads.Downloads
import app.lumi.engine.SourceManager
import app.lumi.engine.SourceSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** What a backup says about itself. It's at the start of the file, so a list of backups is quick to read. */
@Serializable
data class BackupInfo(val format: Int = 1, val madeAt: Long, val series: Int, val sources: List<String>)

@Serializable
private class BackupData(
    val series: List<Series>, val chapters: List<Chapter>, val searches: List<PastSearch>, val settings: LumiSettings,
    /** Null in backups from before Lumi took notes. */
    val notes: List<ReadingNote>? = null,
)

/** A backup in the user's folder. */
data class SavedBackup(val uri: Uri, val info: BackupInfo)

/** That file isn't a backup, or it's damaged. */
class BadBackup(message: String = "That file isn't a Lumi backup.") : IOException(message)

/**
 * Backups: one zip with the library, what was read and when, the user's own covers, the settings and the sources. Downloaded chapters
 * stay out, because Lumi loads the next few again by itself.
 */
@OptIn(ExperimentalSerializationApi::class)
class Backups(
    private val context: Context,
    private val db: LumiDatabase,
    private val settings: DataStore<LumiSettings>,
    private val sources: SourceManager,
    private val downloads: Downloads,
    private val pictures: OwnPictures,
    /** Whatever still holds on to numbers of series, chapters or notes has to let go. */
    private val onReplaced: () -> Unit = {},
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Mutex()

    /** @throws IllegalStateException if there's nothing to back up */
    suspend fun write(out: OutputStream): BackupInfo = withContext(Dispatchers.IO) {
        val s = settings.data.first()
        val (series, chapters, searches) = db.withTransaction { Triple(db.series().known(), db.chapters().known(), db.searches().recent().first()) }
        val files = sources.files()
        val info = BackupInfo(madeAt = System.currentTimeMillis(), series = series.count { it.inLibrary }, sources = files.map { it.first })
        val zip = ZipOutputStream(out)
        zip.putNextEntry(ZipEntry(INFO))
        json.encodeToStream(info, zip)
        zip.putNextEntry(ZipEntry(DATA))
        val data = BackupData(
            series, chapters.map { it.copy(download = DownloadState.None, bytes = 0, asked = false) }, searches,
            s.withPhoneOf(LumiSettings()), db.notes().all(),
        )
        json.encodeToStream(data, zip)
        for ((_, file) in files) {
            zip.putNextEntry(ZipEntry(SOURCES + file.name))
            file.inputStream().use { it.copyTo(zip) }
        }
        for (file in series.flatMap { it.look?.pictures.orEmpty() }.distinct().map(pictures::file).filter { it.exists() }) {
            zip.putNextEntry(ZipEntry(PICTURES + file.name))
            file.inputStream().use { it.copyTo(zip) }
        }
        zip.finish()
        zip.flush()
        info
    }

    fun readInfo(input: InputStream): BackupInfo = try {
        ZipInputStream(input).use { zip ->
            if (zip.nextEntry?.name != INFO) throw BadBackup()
            json.decodeFromStream<BackupInfo>(zip).also { if (it.format > 1) throw BadBackup("That backup is from a newer version of Lumi.") }
        }
    } catch (e: SerializationException) {
        throw BadBackup()
    }

    /** Puts a backup in place of what's here now. Nothing changes if the file turns out to be damaged. Call the result to undo it. */
    suspend fun restore(input: InputStream): suspend () -> Unit = lock.withLock {
        withContext(Dispatchers.IO) {
            val before = File(context.cacheDir, "before-restore.zip")
            before.outputStream().use { write(it) }
            val had = replace(input)
            return@withContext { withContext(Dispatchers.IO) { lock.withLock { before.inputStream().use { replace(it, had) } } } }
        }
    }

    /**
     * @param back the chapters that were on the phone before, when this undoes a restore
     * @return the chapters that are on the phone now, before it's replaced
     */
    private suspend fun replace(input: InputStream, back: List<Chapter>? = null): List<Chapter> {
        val folder = File(context.cacheDir, "restoring").apply { deleteRecursively(); mkdirs() }
        try {
            var info: BackupInfo? = null
            var data: BackupData? = null
            val plugins = mutableListOf<File>()
            val looks = mutableListOf<File>()
            try {
                ZipInputStream(input).use { zip ->
                    generateSequence { zip.nextEntry }.forEach { entry ->
                        when {
                            entry.name == INFO -> info = json.decodeFromStream<BackupInfo>(zip)
                            entry.name == DATA -> data = json.decodeFromStream<BackupData>(zip)
                            // Only the last part of the name, so a file can't end up anywhere else.
                            entry.name.startsWith(SOURCES) -> File(folder, File(entry.name).name).also { f -> f.outputStream().use { zip.copyTo(it) }; plugins += f }
                            entry.name.startsWith(PICTURES) -> File(folder, File(entry.name).name).also { f -> f.outputStream().use { zip.copyTo(it) }; looks += f }
                        }
                    }
                }
            } catch (e: SerializationException) {
                throw BadBackup("That backup is damaged.")
            } catch (e: java.util.zip.ZipException) {
                throw BadBackup("That backup is damaged.")
            }
            val new = data ?: throw BadBackup()
            // A copy that broke off between two files looks whole otherwise, and the sources that aren't in it would go.
            if (plugins.size < info?.sources.orEmpty().size) throw BadBackup("That backup is damaged.")

            looks.forEach(pictures::putBack)
            // Nothing may load meanwhile: it would write about its own chapter, under a number that belongs to another one by then.
            return downloads.whileStill {
                val had = db.chapters().touched()
                swap(new, plugins)
                onReplaced()
                // Chapters get the numbers from the backup, so anything stored under the old ones has to go. Only now, because
                // until here everything can still stay as it was.
                if (back == null) downloads.setAside() else downloads.putBack(back)
                had
            }
        } finally {
            folder.deleteRecursively()
        }
    }

    /** Rows that can't be saved change nothing, and neither does closing Lumi before all of them are in. The sources come last for that reason. */
    private suspend fun swap(new: BackupData, plugins: List<File>) {
        try {
            db.withTransaction {
                db.series().deleteAll()
                db.searches().clear()
                new.series.chunked(100).forEach { db.series().insertAll(it) }
                new.chapters.chunked(500).forEach { db.chapters().insert(it) }
                new.searches.forEach { db.searches().save(it) }
                new.notes?.let { notes ->
                    db.notes().clear()
                    notes.chunked(500).forEach { db.notes().insertAll(it) }
                }
                val before = settings.data.first().sourceSettings
                settings.updateData { new.settings.withPhoneOf(it) }
                // Before the sources, because many read their settings only once, when they start.
                SourceSettings.restore(context, before, new.settings.sourceSettings)
                sources.replaceAll(plugins)
            }
        } catch (e: SQLiteConstraintException) {
            throw BadBackup("That backup is damaged.")
        }
    }

    /** These settings, with everything that's about the phone and not about the user taken from [other]. */
    private fun LumiSettings.withPhoneOf(other: LumiSettings) = copy(
        backupFolder = other.backupFolder, lastBackupAt = other.lastBackupAt, backupProblem = other.backupProblem,
        lastCheckAt = other.lastCheckAt, checkingSince = 0, readyBefore = emptySet(), askedAboutAlerts = other.askedAboutAlerts, newVersionSeen = other.newVersionSeen,
    )

    // ---- the folder

    /** The folder's name, for Settings. */
    fun folderName(tree: String?): String =
        if (tree == null) DEFAULT_FOLDER else DocumentFile.fromTreeUri(context, Uri.parse(tree))?.name ?: "A folder that's gone"

    /** Uses another folder from now on. Null is the one Lumi starts with. */
    suspend fun setFolder(tree: Uri?) {
        val old = settings.data.first().backupFolder
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        if (tree != null) context.contentResolver.takePersistableUriPermission(tree, flags)
        if (old != null && old != tree?.toString()) runCatching { context.contentResolver.releasePersistableUriPermission(Uri.parse(old), flags) }
        settings.updateData { it.copy(backupFolder = tree?.toString(), backupProblem = null) }
    }

    /** An empty library is never backed up, because that would push out the good backups. */
    suspend fun nothingToSave(): Boolean = db.series().libraryOnce().isEmpty()

    /** Saves a backup in the folder and keeps the last [KEEP], one for each day. Settings remember how it went. False if it didn't work, or if there's [nothingToSave]. */
    suspend fun save(): Boolean = lock.withLock {
        if (nothingToSave()) return@withLock false
        withContext(Dispatchers.IO) {
            val problem = try {
                val temp = File(context.cacheDir, "backup.zip")
                val name = "Lumi ${NAME.format(LocalDateTime.now())}.zip"
                try {
                    temp.outputStream().use { write(it) }
                    val tree = settings.data.first().backupFolder
                    if (tree == null) saveToDocuments(name, temp) else saveToTree(Uri.parse(tree), name, temp)
                } finally {
                    temp.delete()
                }
                prune(name)
                null
            } catch (e: IOException) {
                e.message ?: "The backup couldn't be saved."
            } catch (e: SecurityException) {
                "Lumi can't use that folder any more. Pick it again."
            }
            settings.updateData { it.copy(backupProblem = problem, lastBackupAt = if (problem == null) System.currentTimeMillis() else it.lastBackupAt) }
            problem == null
        }
    }

    /** The backups in the folder, the newest first. After Lumi is installed again it can't see the ones in Documents, so those have to be picked by hand. */
    suspend fun saved(): List<SavedBackup> = withContext(Dispatchers.IO) {
        files().mapNotNull { (_, uri) -> runCatching { SavedBackup(uri, readInfo(open(uri))) }.getOrNull() }.sortedByDescending { it.info.madeAt }
    }

    fun open(uri: Uri): InputStream = context.contentResolver.openInputStream(uri) ?: throw IOException("That file can't be opened.")

    private fun saveToDocuments(name: String, from: File) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "application/zip")
            put(MediaStore.MediaColumns.RELATIVE_PATH, DEFAULT_FOLDER)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(documents, values) ?: throw IOException("Android didn't let Lumi save in $DEFAULT_FOLDER.")
        try {
            resolver.openOutputStream(uri)?.use { out -> from.inputStream().use { it.copyTo(out) } } ?: throw IOException("The backup couldn't be saved.")
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: IOException) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    private fun saveToTree(tree: Uri, name: String, from: File) {
        val folder = DocumentFile.fromTreeUri(context, tree)?.takeIf { it.canWrite() } ?: throw IOException("The backup folder isn't there any more. Pick another one.")
        val file = folder.createFile("application/zip", name) ?: throw IOException("The backup couldn't be saved in ${folder.name}.")
        try {
            context.contentResolver.openOutputStream(file.uri)?.use { out -> from.inputStream().use { it.copyTo(out) } } ?: throw IOException("The backup couldn't be saved.")
        } catch (e: IOException) {
            file.delete()
            throw e
        }
    }

    /** Lumi's own backups in the folder, by name. Nothing else in there is ever touched. */
    private suspend fun files(): List<Pair<String, Uri>> {
        val tree = settings.data.first().backupFolder
        val all = if (tree != null) {
            DocumentFile.fromTreeUri(context, Uri.parse(tree))?.listFiles().orEmpty().mapNotNull { f -> f.name?.let { it to f.uri } }
        } else {
            val found = mutableListOf<Pair<String, Uri>>()
            context.contentResolver.query(
                documents, arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME),
                "${MediaStore.MediaColumns.RELATIVE_PATH} = ?", arrayOf("$DEFAULT_FOLDER/"), null,
            )?.use { c -> while (c.moveToNext()) found += c.getString(1) to MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY, c.getLong(0)) }
            found
        }
        return all.filter { OURS.matches(it.first) }.sortedByDescending { it.first }
    }

    /** The one that was [just] saved always stays. After the clock went back, its name isn't the newest. */
    private suspend fun prune(just: String) {
        for ((_, uri) in tooMany(files().map { it.first to it }, just)) {
            if (settings.data.first().backupFolder != null) DocumentFile.fromSingleUri(context, uri)?.delete() else context.contentResolver.delete(uri, null, null)
        }
    }

    companion object {
        const val KEEP = 7
        const val DEFAULT_FOLDER = "Documents/Lumi"
        private const val INFO = "about.json"
        private const val DATA = "lumi.json"
        private const val SOURCES = "sources/"
        private const val PICTURES = "pictures/"
        private val NAME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH.mm.ss")
        private val OURS = Regex("""Lumi \d{4}-\d{2}-\d{2} \d{2}\.\d{2}\.\d{2}( \(\d+\))?\.zip""")
        private val documents get() = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

        /** From files with the newest first: everything but the newest of each of the last [KEEP] days that have one. */
        internal fun <T> tooMany(files: List<Pair<String, T>>, just: String? = null): List<T> {
            val keep = files.groupBy { it.first.substring(5, 15) }.toSortedMap(reverseOrder()).values.take(KEEP).map { day -> day.find { it.first == just } ?: day.first() }.toSet()
            return files.filter { it !in keep && it.first != just }.map { it.second }
        }

        /** "Today, 03:12". */
        fun day(time: Long, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): String {
            val at = Instant.ofEpochMilli(time).atZone(zone)
            val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
            val date = when (at.toLocalDate()) {
                today -> "Today"
                today.minusDays(1) -> "Yesterday"
                else -> DateTimeFormatter.ofPattern(if (at.year == today.year) "d MMMM" else "d MMMM yyyy", java.util.Locale.ENGLISH).format(at)
            }
            return "$date, ${DateTimeFormatter.ofPattern("HH:mm").format(at)}"
        }
    }
}
