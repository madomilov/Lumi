package app.lumi.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Database(entities = [Series::class, Chapter::class, PastSearch::class], version = 1)
abstract class LumiDatabase : RoomDatabase() {
    abstract fun series(): SeriesDao
    abstract fun chapters(): ChapterDao
    abstract fun searches(): SearchDao
}

private const val CARD = """
    SELECT s.*,
        (SELECT COUNT(*) FROM chapters c WHERE c.seriesId = s.id AND NOT c.read) AS unread,
        (SELECT COUNT(*) FROM chapters c WHERE c.seriesId = s.id AND c.fresh AND NOT c.read) AS fresh,
        (SELECT COUNT(*) FROM chapters c WHERE c.seriesId = s.id) AS total,
        EXISTS (SELECT 1 FROM chapters c WHERE c.seriesId = s.id AND (c.read OR c.progress > 0)) AS begun
    FROM series s
"""

@Dao
interface SeriesDao {
    @Transaction
    @Query("$CARD WHERE s.inLibrary ORDER BY s.lastReadAt DESC, s.addedAt DESC")
    fun library(): Flow<List<SeriesCard>>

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

    @Query("UPDATE series SET pinned = :on WHERE id = :id")
    suspend fun setPinned(id: Long, on: Boolean)

    @Query("UPDATE series SET alerts = :on WHERE id = :id")
    suspend fun setAlerts(id: Long, on: Boolean)

    @Query("UPDATE series SET cropX = :x, cropY = :y WHERE id = :id")
    suspend fun setCrop(id: Long, x: Float?, y: Float?)

    @Query("UPDATE series SET bannerX = :x WHERE id = :id")
    suspend fun setBannerCrop(id: Long, x: Float?)

    /** Library series that AniList wasn't asked about since [before]. */
    @Query("SELECT * FROM series WHERE inLibrary AND bannerUrl IS NULL AND bannerCheckedAt < :before ORDER BY lastReadAt DESC")
    fun withoutBanner(before: Long): Flow<List<Series>>

    @Query("UPDATE series SET bannerUrl = :url, bannerCheckedAt = :at WHERE id = :id")
    suspend fun setBanner(id: Long, url: String?, at: Long)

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

    @Query("SELECT * FROM chapters WHERE download IN ('Queued', 'Running', 'Done', 'Failed')")
    fun watchDownloads(): Flow<List<Chapter>>

    /** Unread chapters of the library, in reading order. */
    @Query("SELECT c.* FROM chapters c JOIN series s ON s.id = c.seriesId WHERE s.inLibrary AND NOT c.read ORDER BY c.seriesId, c.position")
    fun watchUnread(): Flow<List<Chapter>>

    /** The last chapter of each series that was read or started. */
    @Query("SELECT seriesId, MAX(position) AS position FROM chapters WHERE read OR progress > 0 GROUP BY seriesId")
    fun watchPlaces(): Flow<List<LastPlace>>

    /** What to download, the most important first. */
    @Query("SELECT c.* FROM chapters c JOIN series s ON s.id = c.seriesId WHERE c.download = 'Queued' ORDER BY c.asked DESC, s.lastReadAt DESC, c.seriesId, c.position")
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
    suspend fun delete(ids: List<Long>)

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
