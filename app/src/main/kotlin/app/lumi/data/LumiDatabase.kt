package app.lumi.data

import androidx.room.TypeConverters
import androidx.room.AutoMigration
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import app.lumi.novels.Books
import kotlinx.coroutines.flow.Flow

/** Version 2 brought novels, version 3 the user's own looks and the reading notes, and version 4 marinating and dropped series. */
@Database(
    entities = [Series::class, Chapter::class, PastSearch::class, ReadingNote::class],
    version = 4,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3), AutoMigration(from = 3, to = 4)],
)
@TypeConverters(LookText::class)
abstract class LumiDatabase : RoomDatabase() {
    abstract fun series(): SeriesDao
    abstract fun chapters(): ChapterDao
    abstract fun searches(): SearchDao
    abstract fun notes(): NoteDao
}

/** The same chapter from two translators counts as one, but a number that one of them uses twice is two chapters. Without a number, each is its own. */
private const val ONE = "CASE WHEN c.number >= 0 THEN c.number ELSE -1 - c.id END"

private const val CARD = """
    SELECT s.*,
        (SELECT IFNULL(SUM(n), 0) FROM (SELECT MAX(n) AS n FROM (SELECT $ONE AS one, CASE WHEN c.scanlator IS NULL THEN 1 ELSE COUNT(*) END AS n FROM chapters c WHERE c.seriesId = s.id AND NOT c.read GROUP BY one, c.scanlator) GROUP BY one)) AS unread,
        (SELECT IFNULL(SUM(n), 0) FROM (SELECT MAX(n) AS n FROM (SELECT $ONE AS one, CASE WHEN c.scanlator IS NULL THEN 1 ELSE COUNT(*) END AS n FROM chapters c WHERE c.seriesId = s.id AND c.fresh AND NOT c.read GROUP BY one, c.scanlator) GROUP BY one)) AS fresh,
        (SELECT COUNT(*) FROM chapters c WHERE c.seriesId = s.id) AS total,
        EXISTS (SELECT 1 FROM chapters c WHERE c.seriesId = s.id AND (c.read OR c.progress > 0)) AS begun
    FROM series s
"""

@Dao
interface SeriesDao {
    @Transaction
    @Query("$CARD WHERE s.inLibrary ORDER BY s.lastReadAt DESC, s.addedAt DESC")
    fun library(): Flow<List<SeriesCard>>

    @Query("$CARD WHERE s.id = :id")
    suspend fun card(id: Long): SeriesCard?

    @Query("SELECT * FROM series WHERE inLibrary ORDER BY title COLLATE NOCASE")
    suspend fun libraryOnce(): List<Series>

    @Query("SELECT * FROM series WHERE inLibrary AND title LIKE '%' || :text || '%' ORDER BY title COLLATE NOCASE")
    suspend fun find(text: String): List<Series>

    @Query("SELECT * FROM series WHERE id = :id")
    fun watch(id: Long): Flow<Series?>

    @Query("SELECT * FROM series WHERE id = :id")
    suspend fun get(id: Long): Series?

    @Query("SELECT * FROM series WHERE sourceId = :sourceId AND url = :url")
    suspend fun get(sourceId: Long, url: String): Series?

    @Query("SELECT sourceId, COUNT(*) AS count FROM series WHERE inLibrary GROUP BY sourceId")
    fun countBySource(): Flow<List<SourceCount>>

    /** The library, and what was read without adding it. */
    @Query("SELECT * FROM series WHERE inLibrary OR lastReadAt > 0 ORDER BY id")
    suspend fun known(): List<Series>

    @Insert
    suspend fun insert(series: Series): Long

    @Insert
    suspend fun insertAll(series: List<Series>)

    /** Their chapters go with them. */
    @Query("DELETE FROM series")
    suspend fun deleteAll()

    @Update
    suspend fun update(series: Series)

    /** The addresses of novels that are made from the user's own files. */
    @Query("SELECT url FROM series WHERE sourceId = ${Books.ID} AND inLibrary")
    suspend fun booksInLibrary(): List<String>

    @Query("SELECT url FROM series WHERE sourceId = ${Books.ID} AND inLibrary ORDER BY url")
    fun watchBooksInLibrary(): Flow<List<String>>

    @Query("UPDATE series SET pinned = :on WHERE id = :id")
    suspend fun setPinned(id: Long, on: Boolean)

    @Query("UPDATE series SET alerts = :on WHERE id = :id")
    suspend fun setAlerts(id: Long, on: Boolean)

    @Query("UPDATE series SET cropX = :x, cropY = :y WHERE id = :id")
    suspend fun setCrop(id: Long, x: Float?, y: Float?)

    @Query("UPDATE series SET bannerX = :x WHERE id = :id")
    suspend fun setBannerCrop(id: Long, x: Float?)

    /** Library series that AniList wasn't asked about since [before]. */
    @Query("SELECT * FROM series WHERE inLibrary AND NOT novel AND bannerUrl IS NULL AND bannerCheckedAt < :before ORDER BY lastReadAt DESC")
    fun withoutBanner(before: Long): Flow<List<Series>>

    @Query("UPDATE series SET bannerUrl = :url, bannerCheckedAt = :at WHERE id = :id")
    suspend fun setBanner(id: Long, url: String?, at: Long)

    @Query("UPDATE series SET spine = :colour WHERE id = :id")
    suspend fun setSpine(id: Long, colour: Int)

    @Query("UPDATE series SET look = :look WHERE id = :id")
    suspend fun setLook(id: Long, look: OwnLook?)

    @Query("SELECT * FROM series WHERE look IS NOT NULL")
    suspend fun withLook(): List<Series>

    @Query("UPDATE series SET lastReadAt = :at WHERE id = :id")
    suspend fun setLastRead(id: Long, at: Long)

    @Query("DELETE FROM series WHERE id = :id")
    suspend fun delete(id: Long)

    /** Series that were only looked at, and not since [before]. Nothing was read, so nothing is lost. */
    @Query("DELETE FROM series WHERE NOT inLibrary AND lastReadAt = 0 AND checkedAt < :before AND id NOT IN (:keep)")
    suspend fun deleteLeftovers(keep: List<Long>, before: Long)
}

/** Where the user is in a series, as a [Chapter.position]. */
data class LastPlace(val seriesId: Long, val position: Int)

data class SourceCount(val sourceId: Long, val count: Int)

data class OnPhone(val seriesId: Long, val count: Int, val bytes: Long)

@Dao
interface ChapterDao {
    /** In reading order. */
    @Query("SELECT * FROM chapters WHERE seriesId = :seriesId ORDER BY position")
    fun watch(seriesId: Long): Flow<List<Chapter>>

    @Query("SELECT * FROM chapters WHERE seriesId = :seriesId ORDER BY position")
    suspend fun of(seriesId: Long): List<Chapter>

    @Query("SELECT * FROM chapters WHERE id = :id")
    suspend fun get(id: Long): Chapter?

    @Query("SELECT * FROM chapters WHERE id = :id")
    fun watchOne(id: Long): Flow<Chapter?>

    /** What's on the phone, by series. */
    @Query("SELECT seriesId, COUNT(*) AS count, SUM(bytes) AS bytes FROM chapters WHERE download = 'Done' GROUP BY seriesId")
    fun watchOnPhone(): Flow<List<OnPhone>>

    /**
     * The unread chapters of the library that come next, in reading order. Not all of them, because a novel can have
     * thousands. Only someone who read the end first gets everything they skipped.
     */
    @Query("""
        WITH places AS (SELECT seriesId, MAX(position) AS at FROM chapters WHERE read OR progress > 0 GROUP BY seriesId)
        SELECT c.* FROM series s LEFT JOIN places p ON p.seriesId = s.id JOIN chapters c ON c.seriesId = s.id
        WHERE s.inLibrary AND NOT c.read AND (
            c.position BETWEEN COALESCE(p.at, 0) AND COALESCE(p.at, 0) + 120
            OR NOT EXISTS (SELECT 1 FROM chapters x WHERE x.seriesId = s.id AND x.position >= COALESCE(p.at, 0) AND NOT x.read)
        ) ORDER BY c.seriesId, c.position
    """)
    fun watchUnread(): Flow<List<Chapter>>

    /** These were told already, so [foundSince] leaves them out. */
    @Query("UPDATE chapters SET foundAt = 0 WHERE id IN (:ids)")
    suspend fun told(ids: List<Long>)

    /** New chapters of the library that turned up since [time] and aren't read. */
    @Query("SELECT c.* FROM chapters c JOIN series s ON s.id = c.seriesId WHERE s.inLibrary AND c.fresh AND NOT c.read AND c.foundAt >= :time ORDER BY c.seriesId, c.position")
    suspend fun foundSince(time: Long): List<Chapter>

    @Query("SELECT IFNULL(SUM(n), 0) FROM (SELECT MAX(n) AS n FROM (SELECT $ONE AS one, CASE WHEN c.scanlator IS NULL THEN 1 ELSE COUNT(*) END AS n FROM chapters c WHERE c.seriesId = :seriesId AND NOT c.read GROUP BY one, c.scanlator) GROUP BY one)")
    suspend fun unread(seriesId: Long): Int

    /** Queues everything of a series that isn't on the phone yet. */
    @Query("UPDATE chapters SET download = 'Queued' WHERE seriesId = :seriesId AND download = 'None'")
    suspend fun queueWhole(seriesId: Long)

    /** Downloads that aren't needed any more: read ones of comics that aren't pinned, and what was dropped, saved for later or left the library. */
    @Query("""
        SELECT c.* FROM chapters c JOIN series s ON s.id = c.seriesId
        WHERE c.download = 'Done' AND (NOT s.inLibrary OR s.pace IN ('Dropped', 'Later') OR c.read AND NOT c.asked AND NOT s.pinned AND NOT s.novel)
    """)
    suspend fun done(): List<Chapter>

    /** Every chapter that was loaded, waits for it or was deleted by hand. */
    @Query("SELECT * FROM chapters WHERE download != 'None'")
    suspend fun touched(): List<Chapter>

    /** Chapters that have a folder on the phone. */
    @Query("SELECT id FROM chapters WHERE download NOT IN ('None', 'Skipped')")
    suspend fun kept(): List<Long>

    /** The last chapter of each series that was read or started. */
    @Query("SELECT seriesId, MAX(position) AS position FROM chapters WHERE read OR progress > 0 GROUP BY seriesId")
    fun watchPlaces(): Flow<List<LastPlace>>

    /** What to download, the most important first. */
    @Query("SELECT c.* FROM chapters c JOIN series s ON s.id = c.seriesId WHERE c.download = 'Queued' ORDER BY c.asked DESC, s.novel AND s.pinned, s.lastReadAt DESC, c.seriesId, c.read, c.position")
    suspend fun queue(): List<Chapter>

    @Query("SELECT * FROM chapters WHERE download = :state ORDER BY seriesId, position")
    suspend fun withDownload(state: DownloadState): List<Chapter>

    @Query("SELECT c.* FROM chapters c JOIN series s ON s.id = c.seriesId WHERE s.inLibrary OR s.lastReadAt > 0 ORDER BY c.id")
    suspend fun known(): List<Chapter>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(chapters: List<Chapter>): List<Long>

    @Update
    suspend fun update(chapters: List<Chapter>)

    @Query("DELETE FROM chapters WHERE id IN (:ids)")
    suspend fun deleteSome(ids: List<Long>)

    /** SQLite on Android 10 takes at most 999 values in one statement. */
    @Transaction
    suspend fun delete(ids: List<Long>) = ids.chunked(900).forEach { deleteSome(it) }

    @Query("UPDATE chapters SET page = :page, pageOffset = :offset, progress = :progress, readAt = :at WHERE id = :id")
    suspend fun setPlace(id: Long, page: Int, offset: Float, progress: Float, at: Long)

    @Query("UPDATE chapters SET read = 1, fresh = 0, page = 0, pageOffset = 0, progress = 0, asked = 0 WHERE id IN (:ids)")
    suspend fun markRead(ids: List<Long>)

    @Query("UPDATE chapters SET read = 0, page = 0, pageOffset = 0, progress = 0 WHERE id IN (:ids)")
    suspend fun markUnread(ids: List<Long>)

    @Query("UPDATE chapters SET download = :state, bytes = :bytes WHERE id = :id")
    suspend fun setDownload(id: Long, state: DownloadState, bytes: Long = 0)

    @Query("UPDATE chapters SET download = :state, asked = :asked WHERE id IN (:ids)")
    suspend fun setSomeDownloads(ids: List<Long>, state: DownloadState, asked: Boolean)

    /** SQLite on Android 10 takes at most 999 values in one statement. */
    @Transaction
    suspend fun setDownloads(ids: List<Long>, state: DownloadState, asked: Boolean = false) = ids.chunked(900).forEach { setSomeDownloads(it, state, asked) }

    @Query("UPDATE chapters SET read = :read, fresh = :fresh, page = :page, pageOffset = :offset, progress = :progress, readAt = :at WHERE id = :id")
    suspend fun setReading(id: Long, read: Boolean, fresh: Boolean, page: Int, offset: Float, progress: Float, at: Long)

    @Query("UPDATE chapters SET download = :to WHERE download = :from")
    suspend fun moveDownloads(from: DownloadState, to: DownloadState)
}

@Dao
interface SearchDao {
    @Query("SELECT * FROM searches ORDER BY at DESC LIMIT 6")
    fun recent(): Flow<List<PastSearch>>

    @Upsert
    suspend fun save(search: PastSearch)

    @Query("DELETE FROM searches WHERE text = :text")
    suspend fun delete(text: String)

    @Query("DELETE FROM searches")
    suspend fun clear()
}
