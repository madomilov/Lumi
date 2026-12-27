package app.lumi

import android.app.Application
import androidx.datastore.core.DataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.lumi.data.Chapter
import app.lumi.data.DownloadState
import app.lumi.data.LibraryRepository
import app.lumi.data.LumiDatabase
import app.lumi.data.LumiSettingsSerializer
import app.lumi.data.Series
import app.lumi.data.after
import app.lumi.data.before
import app.lumi.engine.Turns
import app.lumi.updates.UpdateChecker
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** What was read, and the news about it, when a source answers late, gives chapters other addresses or lists them twice. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class LibrarySafetyTest {
    private class Site : Source {
        override val id = 9L
        override val name = "Fake"
        override val supportsLatest = false
        /** Address, number and translator, the oldest first. */
        var list = chapters(1..6)
        /** A series that doesn't get its answer until [go]. */
        var slow = ""
        val asked = CompletableDeferred<Unit>()
        val go = CompletableDeferred<Unit>()

        fun chapters(numbers: IntRange) = numbers.map { Triple("/$it", it.toFloat(), "A") }
        override suspend fun getPopularManga(page: Int) = MangasPage(emptyList(), false)
        override suspend fun getLatestUpdates(page: Int) = getPopularManga(page)
        override suspend fun getSearchManga(page: Int, query: String, filters: FilterList) = getPopularManga(page)
        override suspend fun getPageList(chapter: SChapter) = emptyList<Page>()
        override suspend fun getMangaUpdate(manga: SManga, chapters: List<SChapter>, fetchDetails: Boolean, fetchChapters: Boolean): SMangaUpdate {
            val answer = SMangaUpdate(
                SManga.create().apply { url = manga.url; title = manga.title; description = "Made up"; status = SManga.ONGOING },
                list.asReversed().map { (at, n, who) -> SChapter.create().apply { url = at; name = "Chapter $n"; chapter_number = n; scanlator = who } },
            )
            if (manga.url == slow) { asked.complete(Unit); go.await() }
            return answer
        }
    }

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val db = Room.inMemoryDatabaseBuilder(app, LumiDatabase::class.java).build()
    private val site = Site()
    private val library = LibraryRepository(db, { site }, { _, _ -> true }, Turns())
    private val file = File(app.cacheDir, "safety-${System.nanoTime()}.json")
    private val settings = DataStoreFactory.create(LumiSettingsSerializer, scope = scope) { file }
    private val checker = UpdateChecker(db, library, { site }, settings)

    @After fun tidy() {
        site.go.complete(Unit)
        scope.cancel()
        db.close()
        file.delete()
    }

    private suspend fun series(title: String = "A", add: Boolean = true): Long {
        val id = library.open(Series(sourceId = site.id, url = "/$title", title = title))
        library.refresh(id)
        if (add) library.add(id)
        return id
    }

    private suspend fun caughtUp(title: String = "A") = series(title).also { library.markRead(library.chaptersOnce(it)) }

    @Test fun aLateAnswerDoesNotOverwriteARestoredSeries() = runBlocking {
        val id = series()
        site.slow = "/A"
        val late = async { library.refresh(id) }
        withTimeout(5_000) { site.asked.await() }
        // As a restored backup does it: the same number belongs to another series now.
        db.series().deleteAll()
        db.series().insert(Series(id = id, sourceId = 12, url = "/B", title = "B", inLibrary = true))
        val chapter = Chapter(seriesId = id, url = "/B/18", name = "Chapter 18", number = 18f, page = 15, pageOffset = .4f, progress = .65f)
        db.chapters().insert(listOf(chapter))
        site.go.complete(Unit)
        late.await()

        assertEquals("B", db.series().get(id)!!.title)
        assertEquals(listOf("/B/18" to 15), library.chaptersOnce(id).map { it.url to it.page })
    }

    @Test fun aLateChangeOfSourceDoesNotOverwriteARestoredSeriesEither() = runBlocking {
        val id = series()
        site.slow = "/elsewhere"
        val late = async { library.move(id, site, SManga.create().apply { url = "/elsewhere"; title = "A" }) }
        withTimeout(5_000) { site.asked.await() }
        db.series().deleteAll()
        db.series().insert(Series(id = id, sourceId = 12, url = "/B", title = "B", inLibrary = true))
        site.go.complete(Unit)
        late.await()
        assertEquals("/B", db.series().get(id)!!.url)
    }

    @Test fun aDownloadedChapterWithoutANumberStaysWhenAnotherOneArrives() = runBlocking {
        site.list = listOf(Triple("/prologue", -1f, "A")) + site.list
        val id = series()
        val prologue = library.chaptersOnce(id).first()
        library.savePlace(prologue, 2, .3f, .4f)
        db.chapters().setDownload(prologue.id, DownloadState.Done, 4096)
        site.list = site.list.drop(1) + Triple("/bonus", -1f, "A")
        library.refresh(id)

        val kept = db.chapters().get(prologue.id)
        assertNotNull(kept)
        assertEquals(.4f, kept!!.progress)
        assertEquals(DownloadState.Done, kept.download)
        assertTrue(library.chaptersOnce(id).any { it.url == "/bonus" })
    }

    @Test fun whatWasMarkedOutsideTheLibraryIsKept() = runBlocking {
        val id = series(add = false)
        library.markRead(library.chaptersOnce(id).take(2))
        assertEquals("in a backup", 2, db.chapters().known().count { it.read })
        db.series().update(db.series().get(id)!!.copy(checkedAt = System.currentTimeMillis() - 2 * 86_400_000L))
        series("B")
        assertEquals("after opening another series days later", 2, library.chaptersOnce(id).count { it.read })
    }

    @Test fun anOpenChapterKeepsItsPlaceWhenItsAddressChanges() = runBlocking {
        val id = series()
        val open = library.chaptersOnce(id)[4]
        library.savePlace(open, 5, .3f, .4f)
        site.list = site.list.map { if (it.second == 5f) it.copy(first = "/new/5") else it }
        library.refresh(id)

        // The reader still holds the chapter it opened.
        library.savePlace(open, 8, .3f, .7f)
        val now = library.chaptersOnce(id)
        assertEquals("/new/5", now[4].url)
        assertEquals(8 to .7f, now[4].page to now[4].progress)
        assertEquals(6f, now.after(open)?.number)
        assertEquals(4f, now.before(open)?.number)
    }

    @Test fun afterAndBeforeAChapterThatIsGone() = runBlocking {
        site.list = site.chapters(1..3) + Triple("/extra", -1f, "A") + site.chapters(4..6)
        val id = series()
        val open = library.chaptersOnce(id)[3]
        site.list = site.chapters(1..6)
        library.refresh(id)

        val now = library.chaptersOnce(id)
        assertEquals(4f, now.after(open)?.number)
        assertEquals(3f, now.before(open)?.number)
    }

    @Test fun aNewAddressIsNotANewChapter() = runBlocking {
        caughtUp()
        site.list += Triple("/7", 7f, "A")
        assertEquals(listOf(7f), checker.check().found.single().chapters.map { it.number })
        site.list = site.list.dropLast(1) + Triple("/moved/7", 7f, "A")
        assertTrue(checker.check().found.isEmpty())
        // The one after it is.
        site.list += Triple("/8", 8f, "A")
        assertEquals(listOf(8f), checker.check().found.single().chapters.map { it.number })
    }

    @Test fun anotherTranslationOfAReadChapterIsReadToo() = runBlocking {
        val id = caughtUp()
        site.list += Triple("/b/6", 6f, "B")
        assertTrue(checker.check().found.isEmpty())
        assertEquals(0, library.chaptersOnce(id).count { !it.read })
    }

    @Test fun aSecondTranslationIsToldAboutOnlyOnce() = runBlocking {
        val id = caughtUp()
        site.list += Triple("/7", 7f, "A")
        assertEquals(1, checker.check().found.size)
        site.list += Triple("/b/7", 7f, "B")
        assertTrue(checker.check().found.isEmpty())
        assertEquals("both can still be read", 2, library.chaptersOnce(id).count { !it.read })
    }

    @Test fun bothTranslationsAtOnceAreOnlyNewTogether() = runBlocking {
        caughtUp()
        site.list = site.list + Triple("/7", 7f, "A") + Triple("/b/7", 7f, "B")
        assertEquals(1, checker.check().found.size)
    }

    @Test fun aNewSeasonThatCountsFromOneAgainIsStillNew() = runBlocking {
        val id = caughtUp()
        site.list += Triple("/season-2/1", 1f, "A")
        assertEquals(1, checker.check().found.size)
        assertEquals(1, library.chaptersOnce(id).count { !it.read })
    }

    @Test fun twoTranslationsCountAsOneChapterWhileMarinating() = runBlocking {
        val id = caughtUp()
        library.marinate(id, goal = 2)
        site.list += Triple("/7", 7f, "A")
        assertTrue(checker.check().ready.isEmpty())
        site.list += Triple("/b/7", 7f, "B")
        assertTrue(checker.check().ready.isEmpty())
        assertTrue(db.series().get(id)!!.marinating)
        site.list += Triple("/8", 8f, "A")
        assertEquals(listOf(2), checker.check().ready.map { it.unread })
    }

    @Test fun twoTranslationsAreOneNewChapterInTheLibrary() = runBlocking {
        caughtUp()
        site.list = site.list + Triple("/7", 7f, "A") + Triple("/b/7", 7f, "B")
        checker.check()
        assertEquals(1 to 1, library.library().first().single().let { it.unread to it.fresh })
    }

    @Test fun chaptersWithoutANumberCountOneByOne() = runBlocking {
        site.list = listOf(Triple("/x", -1f, "A"), Triple("/y", -1f, "A"), Triple("/1", 1f, "A"), Triple("/b/1", 1f, "B"))
        assertEquals(3, db.chapters().unread(series()))
    }

    /** Two series: A is caught up and has chapter 7 now, and B never gets an answer. */
    private suspend fun oneFastOneSlow(): Long {
        val id = caughtUp("A")
        caughtUp("B")
        site.slow = "/B"
        site.list += Triple("/7", 7f, "A")
        return id
    }

    @Test fun whatAStoppedCheckFoundIsToldByTheNextOne() = runBlocking {
        val id = oneFastOneSlow()
        val stopped = async { checker.check { } }
        withTimeout(5_000) { site.asked.await() }
        while (library.chaptersOnce(id).none { it.fresh }) delay(10)
        stopped.cancelAndJoin()
        site.go.complete(Unit)

        val told = mutableListOf<UpdateChecker.Result>()
        withTimeout(5_000) { checker.check { told += it } }
        assertEquals(listOf("A", "B"), told.single().found.map { it.series.title }.sorted())
        assertEquals("only once", 0, checker.check { }.found.size)
    }

    @Test fun newsThatCouldNotBeToldAreToldLater() = runBlocking {
        caughtUp()
        site.list += Triple("/7", 7f, "A")
        runCatching { checker.check { error("Android stops it here") } }
        assertEquals(listOf(7f), checker.check { }.found.single().chapters.map { it.number })
        assertTrue(checker.check { }.found.isEmpty())
    }

    @Test fun aMarinatingSeriesThatGotReadyInAStoppedCheckIsTold() = runBlocking {
        val id = caughtUp()
        library.marinate(id, goal = 1)
        site.list += Triple("/7", 7f, "A")
        runCatching { checker.check { error("Android stops it here") } }
        assertEquals(listOf(id), checker.check { }.ready.map { it.series.id })
        assertTrue(checker.check { }.ready.isEmpty())
    }

    @Test fun whatTheUserDidDuringACheckCounts() = runBlocking {
        val id = oneFastOneSlow()
        val check = async { checker.check() }
        withTimeout(5_000) { site.asked.await() }
        while (library.chaptersOnce(id).none { it.fresh }) delay(10)
        library.drop(id)
        site.go.complete(Unit)
        assertFalse("a dropped series", check.await().found.any { it.series.id == id })
    }

    @Test fun aChapterReadDuringTheCheckIsNoNews() = runBlocking {
        val id = oneFastOneSlow()
        val check = async { checker.check() }
        withTimeout(5_000) { site.asked.await() }
        while (library.chaptersOnce(id).none { it.fresh }) delay(10)
        library.markRead(library.chaptersOnce(id))
        site.go.complete(Unit)
        assertFalse(check.await().found.any { it.series.id == id })
    }

    @Test fun checkingByHandLeavesTheAlertsToTheNextCheck() = runBlocking {
        caughtUp()
        site.list += Triple("/7", 7f, "A")
        runCatching { checker.check { error("Android stops it here") } }
        assertTrue("it's in the library already", checker.check().found.isEmpty())
        assertEquals(listOf(7f), checker.check { }.found.single().chapters.map { it.number })
    }

    @Test fun whatWasFoundByHandIsNotToldLater() = runBlocking {
        caughtUp()
        site.list += Triple("/7", 7f, "A")
        assertEquals(1, checker.check().found.size)
        assertTrue(checker.check { }.found.isEmpty())
    }
}
