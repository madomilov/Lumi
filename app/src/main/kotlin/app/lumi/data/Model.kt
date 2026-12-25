package app.lumi.data

import kotlinx.serialization.Serializable
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * A series Lumi knows about. Opening one from Search saves it too, with [inLibrary] false, so that
 * reading without adding it still keeps your place.
 */
@Serializable
@Entity(tableName = "series", indices = [Index("sourceId", "url", unique = true), Index("inLibrary")])
data class Series(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sourceId: Long,
    /** The source's own address for it. Only the source knows what it means. */
    val url: String,
    val title: String,
    val author: String? = null,
    val artist: String? = null,
    val description: String? = null,
    /** Separated by ", ". */
    val genres: String? = null,
    /** One of the SManga constants, such as SManga.ONGOING. */
    val status: Int = 0,
    val coverUrl: String? = null,
    /** Extra data that sources for plugin version 1.6 keep with a series, as JSON. */
    val memo: String = "{}",
    val inLibrary: Boolean = false,
    /** Pinned series keep their downloads after reading. A pinned novel is on the phone from the first chapter to the last. */
    val pinned: Boolean = false,
    val alerts: Boolean = true,
    /** Times are in milliseconds, and 0 means never. */
    val addedAt: Long = 0,
    val lastReadAt: Long = 0,
    val checkedAt: Long = 0,
    /** Where the user moved the cover to, from 0 to 1. Null means the automatic crop. */
    val cropX: Float? = null,
    val cropY: Float? = null,
    /** Wide art from AniList. */
    val bannerUrl: String? = null,
    /** Where the user moved the banner to, from 0 to 1. */
    val bannerX: Float? = null,
    /** When AniList was last asked, so a series without a banner isn't asked about every time. */
    val bannerCheckedAt: Long = 0,
    /** Text instead of pages. */
    @ColumnInfo(defaultValue = "0") val novel: Boolean = false,
    /** The colour of its spine on the shelf, taken from its own cover once that was seen. */
    val spine: Int? = null,
    /** What the user changed about how it looks. It's apart from [coverUrl], because the source sends that again and again. */
    val look: OwnLook? = null,
)

@Serializable
@Entity(
    tableName = "chapters",
    foreignKeys = [ForeignKey(Series::class, ["id"], ["seriesId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("seriesId", "url", unique = true), Index("seriesId", "position"), Index("download")],
)
data class Chapter(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val seriesId: Long,
    val url: String,
    val name: String,
    /** -1 when the source doesn't say. */
    val number: Float = -1f,
    val scanlator: String? = null,
    val uploadedAt: Long = 0,
    val foundAt: Long = 0,
    /** Reading order: 0 is the first chapter of the series. */
    val position: Int = 0,
    val memo: String = "{}",
    val read: Boolean = false,
    /** Found by a check after the series was added, and not read yet. Shown as "New". */
    val fresh: Boolean = false,
    /** Where the reader stopped: the page, and how far down that page from 0 to 1. In a novel, the paragraph. */
    val page: Int = 0,
    val pageOffset: Float = 0f,
    /** How far through the whole chapter, from 0 to 1. Only for showing. */
    val progress: Float = 0f,
    val readAt: Long = 0,
    @ColumnInfo(defaultValue = "None") val download: DownloadState = DownloadState.None,
    /** Size on the phone in bytes. */
    val bytes: Long = 0,
    /** The user asked for this download, so it isn't only here because it's one of the next few. */
    @ColumnInfo(defaultValue = "0") val asked: Boolean = false,
) {
    val started: Boolean get() = !read && progress > 0f
}

enum class DownloadState {
    None, Queued, Running, Done, Failed,
    /** The user deleted it, so it doesn't come back by itself. */
    Skipped,
}

/** A library series with the numbers its panel shows. */
data class SeriesCard(
    @androidx.room.Embedded val series: Series,
    val unread: Int,
    val fresh: Int,
    val total: Int,
    /** Whether any chapter was read or started. */
    val begun: Boolean,
) {
    val caughtUp: Boolean get() = unread == 0
}

@Serializable
@Entity(tableName = "searches")
data class PastSearch(@PrimaryKey val text: String, val at: Long)
