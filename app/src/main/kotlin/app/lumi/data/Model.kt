package app.lumi.data

import eu.kanade.tachiyomi.source.model.SManga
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
    @ColumnInfo(defaultValue = "Following") val pace: Pace = Pace.Following,
    /** How many unread chapters a marinating series waits for. */
    @ColumnInfo(defaultValue = "0") val goal: Int = 0,
    /** That many are there, so it's back on the library page until they're all read. */
    @ColumnInfo(defaultValue = "0") val ready: Boolean = false,
    /** When the user dropped it. 0 when they didn't. */
    @ColumnInfo(defaultValue = "0") val droppedAt: Long = 0,
) {
    val dropped: Boolean get() = pace == Pace.Dropped
    /** Saved to read later, and not started since. */
    val later: Boolean get() = pace == Pace.Later
    /** Nothing of it loads, and nobody asks its source for new chapters. */
    val resting: Boolean get() = dropped || later
    /** Chapters are piling up, and there aren't enough of them yet. */
    val marinating: Boolean get() = pace == Pace.Marinating && !ready
    /** On the library page itself, and not in one of the places at its end. */
    val onPage: Boolean get() = !resting && !marinating
    /** No more chapters will come. */
    val ended: Boolean get() = status == SManga.COMPLETED || status == SManga.PUBLISHING_FINISHED || status == SManga.CANCELLED
}

/** How the user follows a series. */
enum class Pace {
    Following,
    /** Its chapters pile up quietly, to be read in one go. */
    Marinating,
    /** They stopped reading it. */
    Dropped,
    /** They want to read it one day. Reading a chapter makes it one they follow. */
    Later,
}

/**
 * Where a marinating series belongs, now that [unread] chapters aren't read: on the page once there are enough or the story
 * is over, and back in the marinade when all of them are read.
 */
fun Series.settled(unread: Int): Series = when {
    pace != Pace.Marinating -> this
    // There's nothing more to wait for.
    ended && unread == 0 -> copy(pace = Pace.Following, goal = 0, ready = false)
    ready && unread == 0 -> copy(ready = false)
    !ready && (unread >= goal || ended) -> copy(ready = true)
    else -> this
}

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

/** With this many chapters to read before the new ones, they still matter. */
const val NEAR_THE_END = 10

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

    /** A comic that's read to the end, with nothing more to come. Novels like that stay on their shelf. */
    val finished: Boolean get() = !series.novel && series.onPage && series.ended && total > 0 && unread == 0

    /**
     * How many new chapters are worth a word. None while there are many others to read first: in chapter 3 of 3000, it
     * doesn't matter that there are two more at the end. Every chapter of a marinating series that's done counts.
     */
    val news: Int get() = if (series.ready) unread else if (farBehind) 0 else fresh

    /** Whether there are many chapters to read before the new ones. Then nothing is said about those, and no alert comes. */
    val farBehind: Boolean get() = unread - fresh > NEAR_THE_END

    /** What its speech bubble or page marker says, or null when it has none. */
    val said: String? get() = if (news == 0) null else if (series.ready) "$news ready" else "$news new"

    /** How much of the marinade is done, from 0 to 1. */
    val soaked: Float get() = if (series.goal == 0) 1f else (unread / series.goal.toFloat()).coerceIn(0f, 1f)
}

@Serializable
@Entity(tableName = "searches")
data class PastSearch(@PrimaryKey val text: String, val at: Long)
