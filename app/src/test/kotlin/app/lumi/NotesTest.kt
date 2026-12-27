package app.lumi

import app.lumi.data.Chapter
import app.lumi.data.CoverKind
import app.lumi.data.LookText
import app.lumi.data.NoteDao
import app.lumi.data.OwnLook
import app.lumi.data.ReadingNote
import app.lumi.data.ReadingNotes
import app.lumi.data.Series
import app.lumi.data.SpineKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotesTest {
    private class Notes : NoteDao {
        val all = sortedMapOf<Long, ReadingNote>()
        override suspend fun insert(note: ReadingNote): Long = (all.size + 1L).also { all[it] = note.copy(id = it) }
        override suspend fun insertAll(notes: List<ReadingNote>) = notes.forEach { insert(it) }
        override suspend fun update(note: ReadingNote) { all[note.id] = note }
        override suspend fun all() = all.values.toList()
        override suspend fun clear() = all.clear()
    }

    private val dao = Notes()
    private val job = Job()
    private var time = 0L
    private val notes = ReadingNotes(dao, CoroutineScope(job), { time }, { 1_000_000 + time })
    private val series = Series(id = 5, sourceId = 1, url = "/", title = "A Series")
    private fun chapter(n: Int) = Chapter(id = n.toLong(), seriesId = 5, url = "$n", name = "Chapter $n", number = n.toFloat())

    private fun after(seconds: Int, what: () -> Unit) { time += seconds * 1000L; what() }
    private fun saved(): List<ReadingNote> = runBlocking { job.children.toList().joinAll(); dao.all() }

    @Test fun oneNoteForEachChapter() {
        notes.seen(series, chapter(1))
        repeat(10) { after(20) { notes.seen(series, chapter(1)) } }
        after(10) { notes.seen(series, chapter(2)) }
        notes.finished(chapter(1))
        after(30) { notes.rest() }
        val (one, two) = saved()
        assertEquals(listOf("Chapter 1", 210, true, 1_000_000L), listOf(one.chapter, one.seconds, one.finished, one.at))
        assertEquals(listOf("Chapter 2", 30, false, 1_210_000L), listOf(two.chapter, two.seconds, two.finished, two.at))
    }

    @Test fun aPhoneThatLiesAroundDoesntCount() {
        notes.seen(series, chapter(1))
        after(3600) { notes.seen(series, chapter(1)) }
        after(10) { notes.rest() }
        assertEquals(listOf(190), saved().map { it.seconds })
    }

    @Test fun comingBackSoonGoesOnWithTheSameNote() {
        notes.seen(series, chapter(1))
        after(60) { notes.rest() }
        after(600) { notes.seen(series, chapter(1)) }
        after(60) { notes.rest() }
        assertEquals(listOf(120), saved().map { it.seconds })
        after(7200) { notes.seen(series, chapter(1)) }
        after(60) { notes.rest() }
        assertEquals("much later is a new one", listOf(120, 60), saved().map { it.seconds })
    }

    @Test fun passingByDoesntCount() {
        notes.seen(series, chapter(1))
        after(2) { notes.seen(series, chapter(2)) }
        after(2) { notes.rest() }
        notes.finished(chapter(3))
        assertTrue(saved().isEmpty())
    }

    @Test fun aShortChapterCanEndBeforeItsNoteBegins() {
        notes.finished(chapter(1))
        notes.seen(series, chapter(1))
        after(20) { notes.rest() }
        assertEquals(listOf(true), saved().map { it.finished })
        // Opening it again hours later is a new note, and that one hasn't ended.
        after(7200) { notes.seen(series, chapter(1)) }
        after(20) { notes.rest() }
        assertEquals(listOf(true, false), saved().map { it.finished })
    }

    @Test fun scrollingAddsUp() {
        // The first bit is scrolled before it's clear which chapter is on screen.
        notes.moved(chapter(1), .25f)
        notes.seen(series, chapter(1))
        repeat(4) { after(10) { notes.moved(chapter(1), .5f) } }
        after(10) { notes.moved(chapter(2), .125f); notes.seen(series, chapter(2)) }
        after(20) { notes.rest() }
        assertEquals(listOf(2.25f, .125f), saved().map { it.metres })
        // Coming back soon goes on with the same note, and its distance as well.
        after(60) { notes.seen(series, chapter(2)); notes.moved(chapter(2), 1f) }
        after(20) { notes.rest() }
        assertEquals(listOf(2.25f, 1.125f), saved().map { it.metres })
    }

    @Test fun aLookKeepsEverything() {
        val text = LookText()
        val look = OwnLook(CoverKind.Own, "a.jpg", -5, 7, .2f, .3f, SpineKind.Own, 9, "b.jpg", .1f, .9f, 2.5f, "Short", false)
        assertEquals(look, text.read(text.write(look)))
        assertNull(text.read(null))
        assertNull("a damaged one is the default look", text.read("{"))
        assertTrue(OwnLook(picture = "tried.jpg", cloth = 3).untouched)
        assertFalse(OwnLook(named = false).untouched)
        assertFalse(OwnLook(x = .4f).untouched)
    }

    @Test fun aNoteFromBeforeARestoreLeavesTheNewOnesAlone() {
        notes.seen(series, chapter(1))
        after(60) { notes.rest() }
        val restored = saved().single().copy(title = "Another", chapter = "Prologue", seconds = 500)
        runBlocking { dao.clear(); dao.insertAll(listOf(restored)) }
        notes.replaced()
        after(60) { notes.seen(series, chapter(1)) }
        after(60) { notes.rest() }
        assertEquals(listOf("Prologue" to 500, "Chapter 1" to 60), saved().map { it.chapter to it.seconds })
    }
}
