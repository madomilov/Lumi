package app.lumi

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import androidx.datastore.core.DataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.lumi.data.Chapter
import app.lumi.data.DownloadState
import app.lumi.data.LibraryRepository
import app.lumi.data.LumiDatabase
import app.lumi.data.LumiSettingsSerializer
import app.lumi.data.Pace
import app.lumi.data.Series
import app.lumi.data.SeriesCard
import app.lumi.data.settled
import app.lumi.data.time
import app.lumi.engine.Turns
import app.lumi.library.goalsAfter
import app.lumi.updates.UpdateChecker
import app.lumi.updates.readyAlert
import app.lumi.updates.words
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Read later, Marinating, Finished and Dropped: how a series gets there and back, and that it's quiet in between. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class PlacesTest {
    /** A site with one series, whose chapters the test adds. */
    private class Site : Source {
        var chapters = 0
        var over = false
        override val id = 9L
        override val name = "Site"
        override val supportsLatest = false
        override suspend fun getPopularManga(page: Int) = MangasPage(emptyList(), false)
        override suspend fun getLatestUpdates(page: Int) = getPopularManga(page)
        override suspend fun getSearchManga(page: Int, query: String, filters: FilterList) = getPopularManga(page)
        override suspend fun getPageList(chapter: SChapter) = emptyList<Page>()
        override suspend fun getMangaUpdate(manga: SManga, chapters: List<SChapter>, fetchDetails: Boolean, fetchChapters: Boolean) = SMangaUpdate(
            SManga.create().apply { url = "/s"; title = "A Series"; description = "About it"; status = if (over) SManga.COMPLETED else SManga.ONGOING },
            (this.chapters downTo 1).map { n -> SChapter.create().apply { url = "/$n"; name = "Chapter $n"; chapter_number = n.toFloat() } },
        )
    }

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val db = Room.inMemoryDatabaseBuilder(app, LumiDatabase::class.java).build()
    private val site = Site()
    private val library = LibraryRepository(db, { site }, { _, _ -> false }, Turns())
    private val settings = DataStoreFactory.create(LumiSettingsSerializer, scope = scope) { File(app.cacheDir, "places-${System.nanoTime()}.json") }
    private val checker = UpdateChecker(db, library, { site }, settings)

    @After fun tidy() {
        scope.cancel()
        db.close()
    }

    /** In the library with [chapters], and all of them read. */
    private suspend fun caughtUp(chapters: Int = 20): Long {
        site.chapters = chapters
        val id = library.open(site, SManga.create().apply { url = "/s"; title = "A Series" })
        library.refresh(id)
        library.add(id, caughtUp = true)
        return id
    }
    private suspend fun now(id: Long) = db.series().get(id)!!

    @Test fun marinatingIsQuietUntilThereAreEnough() = runBlocking {
        val id = caughtUp()
        library.marinate(id, 5)
        assertTrue(now(id).marinating)
        assertFalse(now(id).onPage)

        site.chapters = 24
        val four = checker.check()
        assertEquals(0 to 0, four.found.size to four.ready.size)
        assertEquals("No new chapters.", four.words())
        assertTrue(now(id).marinating)

        site.chapters = 26
        val six = checker.check()
        assertEquals("one alert, and not one for each chapter", 0, six.found.size)
        assertEquals(6, six.ready.single().unread)
        assertEquals("A Series is ready, with 6 chapters.", six.words())
        assertEquals("Done marinating. 6 chapters to read in one go", readyAlert(now(id), 6).text)
        assertTrue(now(id).onPage)

        // More of them come before anyone reads. Nobody has to hear about it twice.
        site.chapters = 27
        val more = checker.check()
        assertEquals(0 to 0, more.found.size to more.ready.size)
    }

    @Test fun onceItsReadItMarinatesAgain() = runBlocking {
        val id = caughtUp()
        library.marinate(id, 3)
        site.chapters = 23
        checker.check()
        val pile = library.chaptersOnce(id).filter { !it.read }
        library.markRead(pile.take(2))
        assertTrue("it stays until all of it is read", now(id).ready)
        library.markRead(pile.drop(2))
        assertTrue(now(id).marinating)
        assertEquals(3, now(id).goal)
        site.chapters = 26
        assertEquals(3, checker.check().ready.single().unread)
    }

    @Test fun aStoryThatEndsIsReadyWithFewer() = runBlocking {
        val id = caughtUp()
        library.marinate(id, 50)
        site.chapters = 22
        site.over = true
        val end = checker.check()
        assertEquals(2, end.ready.single().unread)
        assertEquals("The story is over. 2 chapters to read in one go", readyAlert(end.ready.single().series, 2).text)
        library.markRead(library.chaptersOnce(id))
        assertEquals("nothing is left to wait for", Pace.Following, now(id).pace)
    }

    @Test fun droppedIsLeftAlone() = runBlocking {
        val id = caughtUp()
        site.chapters = 23
        library.refresh(id)
        val before = library.chaptersOnce(id)
        db.chapters().setDownloads(before.filter { !it.read }.map { it.id }, DownloadState.Done)
        assertEquals("what's to be read stays on the phone", 0, db.chapters().done().size)

        library.drop(id)
        assertTrue(now(id).dropped && now(id).droppedAt > 0 && !now(id).onPage)
        assertEquals("its downloads go", 3, db.chapters().done().size)
        site.chapters = 30
        assertEquals(0, checker.check().asked)
        assertEquals("the place stays", before.map { it.read }, library.chaptersOnce(id).map { it.read })

        library.follow(id)
        assertEquals(listOf(Pace.Following, 0L, true), now(id).let { listOf(it.pace, it.droppedAt, it.onPage) })
        assertEquals(7, checker.check().found.single().chapters.size)
    }

    /** Known, but not in the library, with [chapters]. */
    private suspend fun found(chapters: Int = 20): Long {
        site.chapters = chapters
        val id = library.open(site, SManga.create().apply { url = "/s"; title = "A Series" })
        library.refresh(id)
        return id
    }

    @Test fun savedForLaterIsLeftAlone() = runBlocking {
        val id = found()
        db.chapters().setDownloads(library.chaptersOnce(id).take(5).map { it.id }, DownloadState.Done)
        library.saveForLater(id)
        assertTrue(now(id).inLibrary && now(id).later && !now(id).onPage)
        assertEquals("nothing of it stays on the phone", 5, db.chapters().done().size)
        site.chapters = 25
        assertEquals("its source isn't asked", 0, checker.check().asked)
        // Its own page does ask.
        library.refresh(id)
        assertEquals(25 to 0, library.library().first().single().let { it.total to it.fresh })
        // Looking into a chapter isn't reading it.
        library.savePlace(library.chaptersOnce(id).first(), 3, .5f, .4f)
        assertTrue(now(id).later)
    }

    @Test fun readingAChapterPutsItOnThePage() = runBlocking {
        val id = found()
        library.saveForLater(id)
        library.markRead(library.chaptersOnce(id).take(1))
        assertEquals(listOf(Pace.Following, true, true), now(id).let { listOf(it.pace, it.onPage, it.lastReadAt > 0) })
        // What came out while it waited is there, but nobody gets an alert for old chapters.
        site.chapters = 30
        val first = checker.check()
        assertEquals(1 to 0, first.asked to first.found.size)
        assertEquals(29 to 0, library.library().first().single().let { it.unread to it.fresh })
        site.chapters = 31
        assertEquals(1, checker.check().found.single().chapters.size)
    }

    @Test fun savedForLaterAndThenAdded() = runBlocking {
        val id = found()
        library.saveForLater(id)
        library.add(id, startAt = library.chaptersOnce(id)[7])
        assertEquals(Pace.Following to 13, now(id).pace to library.chaptersOnce(id).count { !it.read })
        site.chapters = 22
        assertEquals("these two came out before it was added", 0, checker.check().found.size)
    }

    @Test fun undoTakesItOutOfReadLaterAgain() = runBlocking {
        val id = found()
        val undo = library.remember(id)
        library.saveForLater(id)
        undo()
        assertFalse(now(id).inLibrary)
        assertEquals(Pace.Following, now(id).pace)
    }

    @Test fun aStoryReadToItsEndIsFinished() = runBlocking {
        val id = caughtUp()
        suspend fun card() = library.library().first().single()
        assertFalse("more chapters may come", card().finished)
        site.chapters = 21
        site.over = true
        assertEquals("the last chapter is news like any other", 1, checker.check().found.single().chapters.size)
        assertFalse("there's still something to read", card().finished)
        library.markRead(library.chaptersOnce(id))
        assertTrue(card().finished)
        assertEquals("its source isn't asked any more", 0, checker.check().asked)

        // Its own page asks, and finds that it goes on after all.
        site.chapters = 22
        library.refresh(id)
        assertFalse(card().finished)
        library.markRead(library.chaptersOnce(id))
        library.drop(id)
        assertFalse("it's in one place only", card().finished)
    }

    @Test fun aMarinatingStoryIsFinishedOnceItsRead() = runBlocking {
        val id = caughtUp()
        library.marinate(id, 50)
        site.chapters = 22
        site.over = true
        checker.check()
        assertFalse(library.library().first().single().finished)
        library.markRead(library.chaptersOnce(id))
        assertTrue(library.library().first().single().finished)
    }

    @Test fun whatCountsAsFinished() {
        val s = Series(id = 1, sourceId = 9, url = "/s", title = "S", inLibrary = true)
        fun finished(status: Int, unread: Int = 0, total: Int = 9, novel: Boolean = false) = SeriesCard(s.copy(status = status, novel = novel), unread, 0, total, true).finished
        val ends = listOf(SManga.COMPLETED, SManga.PUBLISHING_FINISHED, SManga.CANCELLED)
        assertTrue(ends.all { finished(it) })
        assertTrue(listOf(SManga.UNKNOWN, SManga.ONGOING, SManga.LICENSED, SManga.ON_HIATUS).none { finished(it) })
        assertTrue("one chapter is left", ends.none { finished(it, unread = 1) })
        assertTrue("its chapters aren't here yet", ends.none { finished(it, total = 0) })
        assertTrue("novels stay on their shelf", ends.none { finished(it, novel = true) })
    }

    @Test fun undoPutsItBackWhereItWas() = runBlocking {
        val id = caughtUp()
        library.marinate(id, 10)
        val marinating = now(id)
        val undo = library.remember(id)
        library.drop(id)
        undo()
        assertEquals(marinating, now(id))
    }

    @Test fun takenOutAndAddedAgainItStartsFresh() = runBlocking {
        val id = caughtUp()
        library.drop(id)
        library.remove(id)
        library.add(id)
        assertEquals(listOf(Pace.Following, 0L, 0), now(id).let { listOf(it.pace, it.droppedAt, it.goal) })
    }

    @Test fun whereAMarinatingSeriesBelongs() {
        val s = Series(id = 1, sourceId = 9, url = "/s", title = "S", status = SManga.ONGOING, pace = Pace.Marinating, goal = 10)
        assertEquals(s, s.settled(9))
        assertTrue(s.settled(10).ready)
        assertTrue(s.copy(ready = true).settled(1).ready)
        assertFalse(s.copy(ready = true).settled(0).ready)
        assertTrue(s.copy(status = SManga.CANCELLED).settled(1).ready)
        val followed = s.copy(pace = Pace.Following, goal = 0)
        assertEquals("others are never touched", followed, followed.settled(500))
    }

    @Test fun newChaptersOnlyMatterCloseToTheEnd() {
        val s = Series(id = 1, sourceId = 9, url = "/s", title = "S")
        assertEquals("chapter 3 of 3265", 0, SeriesCard(s, 3263, 2, 3265, true).news)
        assertEquals(null, SeriesCard(s, 3263, 2, 3265, true).said)
        assertEquals("a pile of new ones, all of them next", 30, SeriesCard(s, 30, 30, 200, true).news)
        assertEquals(2, SeriesCard(s, 12, 2, 200, true).news)
        assertEquals(0, SeriesCard(s, 13, 2, 200, true).news)
        assertEquals("one that's done marinating always counts", 60, SeriesCard(s.copy(pace = Pace.Marinating, goal = 10, ready = true), 60, 3, 90, true).news)
    }

    @Test fun whatTheBubbleSays() {
        val s = Series(id = 1, sourceId = 9, url = "/s", title = "S")
        assertEquals(null, SeriesCard(s, 4, 0, 9, true).said)
        assertEquals("2 new", SeriesCard(s, 4, 2, 9, true).said)
        assertEquals("11 ready", SeriesCard(s.copy(pace = Pace.Marinating, goal = 10, ready = true), 11, 3, 30, true).said)
        assertEquals(.7f, SeriesCard(s.copy(pace = Pace.Marinating, goal = 10), 7, 0, 30, true).soaked, .001f)
    }

    @Test fun thereAreAlwaysFourNumbersToChooseFrom() {
        assertEquals(listOf(5, 10, 20, 30), goalsAfter(0))
        assertEquals(listOf(10, 20, 30, 50), goalsAfter(5))
        for (unread in 0..2500) goalsAfter(unread).let { all ->
            assertEquals("$unread", 4, all.toSet().size)
            assertTrue("$unread: $all", all.first() > unread && all == all.sorted())
        }
    }

    @Test fun aNumberOfDaysInWords() =
        assertEquals(listOf("1 day", "13 days", "2 weeks", "8 weeks", "2 months", "12 months", "2 years"), listOf(0, 13, 14, 59, 60, 365, 720).map(::time))

    /** The same as UpgradeTest does on a phone: a library from 0.3.2 opens in this version, with everything in it. */
    @Test fun aLibraryFromTheLastVersionOpens() = runBlocking {
        val name = "upgrade.db"
        val file = app.getDatabasePath(name).apply { parentFile!!.mkdirs() }
        val schema = Json.parseToJsonElement(File("schemas/app.lumi.data.LumiDatabase/3.json").readText()).jsonObject.getValue("database").jsonObject
        SQLiteDatabase.openOrCreateDatabase(file, null).use { old ->
            for (t in schema.getValue("entities").jsonArray.map { it.jsonObject }) {
                val table = t.getValue("tableName").jsonPrimitive.content
                val all = listOf(t.getValue("createSql")) + t["indices"]?.jsonArray.orEmpty().map { it.jsonObject.getValue("createSql") }
                all.forEach { old.execSQL(it.jsonPrimitive.content.replace("\${TABLE_NAME}", table)) }
            }
            schema.getValue("setupQueries").jsonArray.forEach { old.execSQL(it.jsonPrimitive.content) }
            old.execSQL(
                "INSERT INTO series (id, sourceId, url, title, status, memo, inLibrary, pinned, alerts, addedAt, lastReadAt, checkedAt, bannerCheckedAt, novel) " +
                    "VALUES (7, 99, '/s', 'Old Series', 1, '{}', 1, 1, 0, 5, 6, 7, 8, 0)",
            )
            old.execSQL(
                "INSERT INTO chapters (id, seriesId, url, name, number, uploadedAt, foundAt, position, memo, read, fresh, page, pageOffset, progress, readAt, download, bytes, asked) " +
                    "VALUES (1, 7, '/c', 'Chapter 1', 1, 1, 1, 0, '{}', 0, 0, 12, 0.25, 0.5, 3, 'Done', 1000, 0)",
            )
            old.execSQL("INSERT INTO notes (id, seriesId, title, novel, chapter, number, at, seconds, finished) VALUES (1, 7, 'Old Series', 0, 'Chapter 1', 1, 1000, 60, 1)")
            old.version = 3
        }
        val new = Room.databaseBuilder(app, LumiDatabase::class.java, name).build()
        try {
            val s = new.series().libraryOnce().single()
            assertEquals(listOf("Old Series", true, false, 6L), listOf(s.title, s.pinned, s.alerts, s.lastReadAt))
            assertEquals(listOf(Pace.Following, 0, false, 0L), listOf(s.pace, s.goal, s.ready, s.droppedAt))
            val c: Chapter = new.chapters().of(7).single()
            assertEquals(listOf(12, .5f, DownloadState.Done), listOf(c.page, c.progress, c.download))
            assertEquals(60 to 0f, new.notes().all().single().let { it.seconds to it.metres })
        } finally {
            new.close()
        }
    }
}
