package app.lumi.data

import android.os.SystemClock
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

/**
 * One chapter that was read, and when. They're for looking back at a year, and never leave the phone, except in the user's
 * own backups. They stay when a series goes, so the title is in here too.
 */
@Serializable
@Entity(tableName = "notes", indices = [Index("at")])
data class ReadingNote(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val seriesId: Long,
    val title: String,
    val novel: Boolean,
    val chapter: String,
    /** -1 when the source doesn't say. */
    val number: Float,
    /** When reading began, in milliseconds. */
    val at: Long,
    val seconds: Int,
    /** Whether the end was reached. */
    val finished: Boolean,
    /** How far the page moved under the finger, up and down. 0 in notes from before Lumi measured it. */
    @ColumnInfo(defaultValue = "0") val metres: Float = 0f,
)

@Dao
interface NoteDao {
    @Insert
    suspend fun insert(note: ReadingNote): Long

    @Insert
    suspend fun insertAll(notes: List<ReadingNote>)

    @Update
    suspend fun update(note: ReadingNote)

    @Query("SELECT * FROM notes ORDER BY at, id")
    suspend fun all(): List<ReadingNote>

    @Query("DELETE FROM notes")
    suspend fun clear()
}

/**
 * Measures how long each chapter is on screen while someone reads, and how far they scroll. Only the readers tell it anything, so marking chapters
 * as read never counts.
 */
class ReadingNotes(
    private val dao: NoteDao,
    private val scope: CoroutineScope,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
    private val date: () -> Long = System::currentTimeMillis,
) {
    private class Open(val note: ReadingNote, val era: Int) { var time = 0L; var last = 0L; var way = 0f; var finished = false; var id = 0L; var saved: ReadingNote? = null }

    private val open = HashMap<Long, Open>()
    private var now: Open? = null
    private var since = 0L

    /** Chapters whose end came before anyone looked which one is on screen. Very short ones do that. */
    private val ended = HashSet<Long>()

    /** How far a chapter was scrolled before anyone looked which one is on screen. */
    private val early = HashMap<Long, Float>()

    /** Goes up with every restore. */
    @Volatile private var era = 0

    // One after the other, because the first save of a note gives it the number that the next ones need.
    private val line = Dispatchers.IO.limitedParallelism(1)

    /** Other notes took the place of all these, with the same numbers. */
    fun replaced() { era++ }

    /** [chapter] is on screen, and something just moved. */
    fun seen(series: Series, chapter: Chapter) {
        count()
        val time = clock()
        val before = open[chapter.id]?.takeIf { time - it.last < SITTING && it.era == era }
        if (now != null && now !== before) now?.let(::save)
        now = before ?: Open(ReadingNote(0, series.id, series.title, series.novel, chapter.name, chapter.number, date(), 0, false), era).also { open[chapter.id] = it }
        if (ended.remove(chapter.id)) now!!.finished = true
        early.remove(chapter.id)?.let { now!!.way += it }
        now!!.last = time
        since = time
    }

    /** [chapter] was scrolled a bit further, or back. */
    fun moved(chapter: Chapter, metres: Float) {
        val it = open[chapter.id]?.takeIf { clock() - it.last < SITTING }
        if (it != null) it.way += metres else early.merge(chapter.id, metres, Float::plus)
    }

    /** The end of [chapter] was reached. */
    fun finished(chapter: Chapter) {
        val it = open[chapter.id]?.takeIf { clock() - it.last < SITTING }
        if (it == null) { ended += chapter.id; return }
        it.finished = true
        if (it !== now) save(it)
    }

    /** The reader closes, or Lumi goes to the background. */
    fun rest() {
        count()
        now?.let(::save)
        now = null
        ended.clear()
        early.clear()
    }

    private fun count() {
        val it = now ?: return
        // Someone who put the phone down isn't reading any more.
        it.time += (clock() - since).coerceIn(0, STILL)
        since = clock()
        it.last = since
    }

    private fun save(it: Open) {
        val note = it.note.copy(seconds = (it.time / 1000).toInt(), finished = it.finished, metres = it.way)
        if (note.seconds < LEAST) return
        scope.launch(line) {
            if (note == it.saved || it.era != era) return@launch
            if (it.id == 0L) it.id = dao.insert(note) else dao.update(note.copy(id = it.id))
            it.saved = note
        }
    }

    private companion object {
        /** The longest anyone looks at one spot, in milliseconds. */
        const val STILL = 3 * 60_000L
        /** After a break this long, the same chapter gets a new note. */
        const val SITTING = 30 * 60_000L
        /** Shorter than this, in seconds, is only passing by. */
        const val LEAST = 5
    }
}
