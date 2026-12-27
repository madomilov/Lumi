package app.lumi

import app.lumi.data.now
import app.lumi.data.once
import app.lumi.data.ahead
import app.lumi.data.unread
import app.lumi.updates.alerts
import app.lumi.updates.words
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
        var list: List<Triple<String, Float, String?>> = chapters(1..6)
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

    @Test fun noAlertsWhileThereAreManyOthersToReadFirst() = runBlocking {
        suspend fun told(): List<String> { var some = emptyList<String>(); checker.check { r -> some = r.alerts(db.series()::card).map { it.text } }; return some }
        site.list = site.chapters(1..30)
        val id = series()
        library.markRead(library.chaptersOnce(id).filter { it.number <= 3 })
        site.list += Triple("/31", 31f, "A")
        assertEquals("27 others come first", emptyList<String>(), told())
        assertEquals("it's in the library all the same", 28, db.chapters().unread(id))
        library.markRead(library.chaptersOnce(id).filter { it.number <= 19 })
        site.list += Triple("/32", 32f, "A")
        assertEquals("11 others", emptyList<String>(), told())
        library.markRead(library.chaptersOnce(id).filter { it.number <= 20 })
        site.list += Triple("/33", 33f, "A")
        assertEquals("only the newest, not the ones from before", listOf("Chapter 33 is out: Chapter 33.0"), told())
        // Many new ones, but nothing else before them.
        site.list = site.chapters(1..60)
        assertEquals(listOf("Chapters 34 to 60 are out"), told())
        library.setAlerts(id, false)
        site.list = site.chapters(1..61)
        assertEquals(emptyList<String>(), told())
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

    /** Its page looks for chapters when it opens, and so does "Add to library". */
    private suspend fun waitedAndLookedAt(): Long {
        val id = series(add = false)
        library.saveForLater(id)
        site.list += Triple("/7", 7f, "A")
        db.series().update(db.series().get(id)!!.copy(checkedAt = 1))
        delay(5)
        library.refreshIfOld(id)
        assertTrue("what came out while it waited isn't new", library.chaptersOnce(id).none { it.fresh })
        return id
    }

    @Test fun theFirstNewChapterAfterReadLaterIsTold() = runBlocking {
        val added = waitedAndLookedAt()
        library.add(added)
        site.list += Triple("/8", 8f, "A")
        assertEquals(listOf(8f), checker.check { }.found.single().chapters.map { it.number })
    }

    @Test fun theFirstNewChapterAfterStartingToReadIsTold() = runBlocking {
        val begun = waitedAndLookedAt()
        library.markRead(library.chaptersOnce(begun).take(1))
        site.list += Triple("/8", 8f, "A")
        assertEquals(listOf(8f), checker.check { }.found.single().chapters.map { it.number })
    }

    @Test fun whatCameOutLongAgoStillIsNoNews() = runBlocking {
        val id = waitedAndLookedAt()
        db.series().update(db.series().get(id)!!.copy(checkedAt = System.currentTimeMillis() - 2 * 60 * 60_000L))
        library.add(id)
        site.list += Triple("/8", 8f, "A")
        assertTrue(checker.check { }.found.isEmpty())
    }

    /** Two translations of chapter 2. The first one is half read and on the phone. */
    private suspend fun halfRead(): Long {
        site.list = listOf(Triple("/1", 1f, "A"), Triple("/a2", 2f, "A"), Triple("/b2", 2f, "B"))
        val id = series()
        val one = library.chaptersOnce(id)[1]
        library.savePlace(one, page = 12, offset = .4f, progress = .6f)
        db.chapters().setDownload(one.id, DownloadState.Done, 1234)
        return id
    }

    private fun Chapter.kept() = listOf(page, pageOffset, progress, download)
    private val halfway = listOf<Any>(12, .4f, .6f, DownloadState.Done)

    @Test fun theHalfReadTranslationIsTheOneThatCounts() = runBlocking {
        val id = halfRead()
        site.list = listOf(Triple("/1", 1f, "A"), Triple("/new2", 2f, "C"))
        library.refresh(id)
        assertEquals(halfway, library.chaptersOnce(id).single { it.number == 2f }.kept())
    }

    @Test fun bothTranslationsKeepTheirOwnPlace() = runBlocking {
        val id = halfRead()
        site.list = listOf(Triple("/1", 1f, "A"), Triple("/newb2", 2f, "B"), Triple("/newa2", 2f, "A"))
        library.refresh(id)
        val (b, a) = library.chaptersOnce(id).drop(1)
        assertEquals(halfway, a.kept())
        assertEquals(listOf<Any>(0, 0f, 0f, DownloadState.None), b.kept())
    }

    @Test fun seasonsKeepTheirOrderAtNewAddresses() = runBlocking {
        site.list = listOf(Triple("/s1/1", 1f, "A"), Triple("/s2/1", 1f, "A"))
        val id = series()
        db.chapters().markRead(listOf(library.chaptersOnce(id)[0].id))
        site.list = listOf(Triple("/new/s1/1", 1f, "A"), Triple("/new/s2/1", 1f, "A"))
        library.refresh(id)
        assertEquals(listOf(true, false), library.chaptersOnce(id).map { it.read })
    }

    @Test fun twoTranslationsAtOnceAreOneNewChapter() = runBlocking {
        val id = caughtUp()
        site.list += listOf(Triple("/7a", 7f, "A"), Triple("/7b", 7f, "B"))
        assertEquals("A: chapter 7 is out.", checker.check().words())
        assertEquals(1, library.chaptersOnce(id).count { it.fresh })
        assertEquals(1, library.chaptersOnce(id).unread())
    }

    @Test fun anotherSourceCanUseTheSameAddressForAnotherChapter() = runBlocking {
        site.list = listOf(Triple("/read/1", 1f, "A"), Triple("/read/2", 2f, "A"), Triple("/read/9", 9f, "A"))
        val id = series()
        val (_, two, nine) = library.chaptersOnce(id)
        library.savePlace(two, 12, .4f, .6f)
        db.chapters().setDownload(two.id, DownloadState.Done, 1234)
        db.chapters().setDownload(nine.id, DownloadState.Done, 99)
        site.list = listOf(Triple("/read/2", 1f, "A"), Triple("/read/3", 2f, "A"), Triple("/read/9", 3f, "A"))
        library.move(id, site, SManga.create().apply { url = "/moved"; title = "A" })

        val after = library.chaptersOnce(id)
        assertEquals(listOf(1f, 2f, 3f, 9f), after.map { it.number })
        assertEquals(halfway, after[1].kept())
        assertEquals(listOf<Any>(0, 0f, 0f, DownloadState.None), after[0].kept())
        assertEquals("a downloaded one that isn't there any more", nine.id, after[3].id)
        library.refresh(id)
        assertEquals(after.map { it.kept() }, library.chaptersOnce(id).map { it.kept() })
    }

    @Test fun readingOneSeasonLeavesTheOthersAlone() = runBlocking {
        site.list = listOf(Triple("/s1/1", 1f, "A"), Triple("/s1/2", 2f, "A"), Triple("/s2/1", 1f, "A"))
        val id = series()
        val card = suspend { db.series().library().first().single { it.series.id == id }.unread }
        assertEquals(listOf(3, 3, 3), listOf(db.chapters().unread(id), card(), library.chaptersOnce(id).unread()))
        library.markRead(library.chaptersOnce(id).take(1))
        val all = library.chaptersOnce(id)
        assertEquals(listOf(true, false, false), all.map { it.read })
        assertEquals(listOf(2, 2, 2), listOf(db.chapters().unread(id), card(), all.unread()))
        assertEquals("/s2/1", all.after(all[1])?.url)
        assertEquals(listOf("/s1/2", "/s2/1"), ahead(all.filter { !it.read }, null, 5).all.map { it.url })
    }

    @Test fun twoTranslationsStillCountAsOne() = runBlocking {
        site.list = listOf(Triple("/a1", 1f, "A"), Triple("/b1", 1f, "B"), Triple("/a2", 2f, "A"), Triple("/b2", 2f, null))
        val id = series()
        assertEquals(listOf(2, 2), listOf(db.chapters().unread(id), library.chaptersOnce(id).unread()))
        val all = library.chaptersOnce(id)
        assertEquals("/a2", all.after(all[0])?.url)
        assertEquals(listOf("/a1", "/a2"), all.once().map { it.url })
        library.markRead(all.take(1))
        assertEquals(listOf(true, true, false, false), library.chaptersOnce(id).map { it.read })
    }

    @Test fun whatWasFoundByHandInBetweenIsNotToldEither() = runBlocking {
        caughtUp()
        site.list += Triple("/7", 7f, "A")
        runCatching { checker.check { error("Android stops it here") } }
        site.list += Triple("/8", 8f, "A")
        assertEquals(listOf(8f), checker.check().found.single().chapters.map { it.number })
        assertEquals(listOf(7f), checker.check { }.found.single().chapters.map { it.number })
    }

    @Test fun aDownloadedTranslationStaysWhenOnlyTheOtherOneMoves() = runBlocking {
        val id = halfRead()
        site.list = listOf(Triple("/1", 1f, "A"), Triple("/newb2", 2f, "B"))
        library.refresh(id)
        assertEquals(listOf<List<Any>>(halfway, listOf(0, 0f, 0f, DownloadState.None)), library.chaptersOnce(id).drop(1).sortedBy { it.scanlator }.map { it.kept() })
    }

    @Test fun aNewSeasonStaysNewWhenTheAddressesChange() = runBlocking {
        site.list = listOf(Triple("/s1/1", 1f, "A"), Triple("/s1/2", 2f, "A"))
        val id = caughtUp()
        site.list = listOf(Triple("/new/s1/1", 1f, "A"), Triple("/new/s1/2", 2f, "A"), Triple("/new/s2/1", 1f, "A"))
        assertEquals(listOf("/new/s2/1"), checker.check { }.found.single().chapters.map { it.url })
        assertEquals(listOf(true, true, false), library.chaptersOnce(id).map { it.read })
    }

    @Test fun aDownloadTheUserAskedForStaysAtItsNewAddress() = runBlocking {
        val id = caughtUp()
        val one = library.chaptersOnce(id).first()
        db.chapters().setDownloads(listOf(one.id), DownloadState.Done, asked = true)
        site.list = site.list.map { it.copy(first = "/new" + it.first) }
        library.refresh(id)
        val moved = library.chaptersOnce(id).first()
        assertEquals(DownloadState.Done to true, moved.download to moved.asked)
        assertTrue("it may not be cleared away as one that was read", db.chapters().done().isEmpty())
    }

    @Test fun finishingAnOpenChapterCountsAtItsNewAddress() = runBlocking {
        site.list = listOf(Triple("/s1/1", 1f, "A"), Triple("/s2/1", 1f, "A"))
        val id = series()
        val open = library.chaptersOnce(id).last()
        site.list = site.list.map { it.copy(first = "/new" + it.first) }
        library.refresh(id)
        library.markRead(listOf(open))
        assertEquals(listOf(false, true), library.chaptersOnce(id).map { it.read })
        assertEquals(library.chaptersOnce(id).last().id, library.chaptersOnce(id).now(open)?.id)
    }

    private val twice = listOf(Triple("/s1/a", 1f, "A"), Triple("/s1/b", 1f, "B"), Triple("/s2/a", 1f, "A"), Triple("/s2/b", 1f, "B"))

    @Test fun readingASeasonCountsForItsOtherTranslation() = runBlocking {
        site.list = twice
        val id = series()
        library.markRead(library.chaptersOnce(id).take(1))
        assertEquals(listOf(true, true, false, false), library.chaptersOnce(id).map { it.read })
        assertEquals(listOf(1, 1), listOf(db.chapters().unread(id), library.chaptersOnce(id).unread()))
    }

    @Test fun twoSeasonsInTwoTranslationsAreTwoNewChapters() = runBlocking {
        site.list = listOf(Triple("/0", 0f, "A"))
        val id = caughtUp()
        site.list += twice
        assertEquals(listOf("/s1/a", "/s2/a"), checker.check { }.found.single().chapters.map { it.url })
        val card = db.series().library().first().single { it.series.id == id }
        assertEquals(2 to 2, card.fresh to card.unread)
    }

    @Test fun whenOneTranslationHasMoreSeasonsNothingIsGuessed() = runBlocking {
        site.list = listOf(Triple("/s2/b", 1f, "B"), Triple("/s1/a", 1f, "A"), Triple("/s2/a", 1f, "A"))
        val id = series()
        library.markRead(library.chaptersOnce(id).drop(1).take(1))
        assertEquals(listOf(false, true, false), library.chaptersOnce(id).map { it.read })
    }

    @Test fun aSeasonIsLoadedAlsoWhenAnotherTranslationComesFirst() = runBlocking {
        site.list = listOf(Triple("/s1/b", 1f, "B"), Triple("/s1/a", 1f, "A"), Triple("/s2/a", 1f, "A"))
        val all = library.chaptersOnce(series())
        assertEquals(2, all.unread())
        assertEquals(listOf("/s1/b", "/s2/a"), ahead(all, null, 5).all.map { it.url })
    }

    @Test fun seasonsStayApartAtAnotherSourceWithAnotherTranslator() = runBlocking {
        site.list = listOf(Triple("/s1/1", 1f, "A"), Triple("/s2/1", 1f, "A"))
        val id = series()
        val (one, two) = library.chaptersOnce(id)
        library.markRead(listOf(one))
        library.savePlace(two, page = 12, offset = .4f, progress = .6f)
        db.chapters().setDownload(two.id, DownloadState.Done, 1234)
        site.list = listOf(Triple("/one/1", 1f, "B"), Triple("/two/1", 1f, "B"))
        library.move(id, site, SManga.create().apply { url = "/moved"; title = "A" })
        val after = library.chaptersOnce(id)
        assertEquals(listOf(true, false), after.map { it.read })
        assertEquals(listOf<List<Any>>(listOf(0, 0f, 0f, DownloadState.None), halfway), after.map { it.kept() })
    }

    /** Its page, Read later, and the library after all, within a minute. */
    @Test fun aQuickChangeOfMindDoesNotMissTheNextChapter() = runBlocking {
        val id = library.open(Series(sourceId = site.id, url = "/quick", title = "Quick"))
        library.refreshIfOld(id)
        delay(5)
        library.saveForLater(id)
        delay(5)
        library.refreshIfOld(id)
        library.add(id)
        site.list += Triple("/7", 7f, "A")
        assertEquals(listOf(7f), checker.check { }.found.singleOrNull()?.chapters?.map { it.number })
    }

    @Test fun aNewTranslationDoesNotTakeTheDownloadOfTheOtherOne() = runBlocking {
        val id = halfRead()
        site.list = listOf(Triple("/1", 1f, "A"), Triple("/c2", 2f, "C"), Triple("/newa2", 2f, "A"), Triple("/b2", 2f, "B"))
        library.refresh(id)
        val (c, a) = library.chaptersOnce(id).drop(1)
        assertEquals(halfway, a.kept())
        assertEquals(listOf<Any>(0, 0f, 0f, DownloadState.None), c.kept())
        assertFalse("it's the same chapter, so it isn't new", c.fresh)
    }

    @Test fun aTranslationThatComesLaterBelongsToItsSeason() = runBlocking {
        site.list = listOf(twice[0], twice[2])
        val id = series()
        library.markRead(library.chaptersOnce(id).take(1))
        site.list = twice
        assertTrue(library.refresh(id).isEmpty())
        assertEquals(listOf(true, true, false, false), library.chaptersOnce(id).map { it.read })
    }

    @Test fun aTranslatorWhoCatchesUpIsNoNews() = runBlocking {
        site.list = twice.take(3)
        val id = caughtUp()
        site.list = twice
        assertTrue(checker.check { }.found.isEmpty())
        assertEquals(0, library.chaptersOnce(id).unread())
        // The next season is news again, whoever has it first.
        site.list = twice + Triple("/s3/b", 1f, "B")
        assertEquals(listOf("/s3/b"), checker.check { }.found.single().chapters.map { it.url })
    }

    @Test fun whatWasReadAtTheOtherSourceIsKeptToo() = runBlocking {
        val id = series()
        library.markRead(library.chaptersOnce(id).take(1))
        val there = SManga.create().apply { url = "/there"; title = "A" }
        site.list = (1..6).map { Triple("/there/$it", it.toFloat(), "B") }
        val tried = library.open(site, there)
        library.refresh(tried)
        val (_, two, three) = library.chaptersOnce(tried)
        library.markRead(listOf(two))
        library.savePlace(three, page = 12, offset = .4f, progress = .6f)
        library.move(id, site, there)
        val after = library.chaptersOnce(id)
        assertEquals(listOf(true, true, false, false, false, false), after.map { it.read })
        assertEquals(halfway.take(3), after[2].kept().take(3))
    }

    @Test fun anOpenSeasonStaysTheSameWhenTheListGetsLonger() = runBlocking {
        site.list = listOf(Triple("/s1/1", 1f, "A"), Triple("/s2/1", 1f, "A"))
        val id = series()
        val open = library.chaptersOnce(id).last()
        site.list = listOf(Triple("/0", 0f, "A")) + site.list.map { it.copy(first = "/new" + it.first) }
        library.refresh(id)
        library.savePlace(open, 9, .7f, .65f)
        assertEquals(listOf(0, 0, 9), library.chaptersOnce(id).map { it.page })
        library.markRead(listOf(open))
        assertEquals(listOf(false, false, true), library.chaptersOnce(id).map { it.read })
        assertEquals(library.chaptersOnce(id).last().id, library.idNow(open.id))
    }

    @Test fun aNewSeasonIsNewsAlsoFromAnotherTranslator() = runBlocking {
        site.list = twice.take(1)
        val id = caughtUp()
        site.list = listOf(twice[0], twice[1], twice[3])
        assertEquals(listOf("/s2/b"), checker.check { }.found.single().chapters.map { it.url })
        assertEquals(listOf(true, true, false), library.chaptersOnce(id).map { it.read })
    }

    @Test fun aSeasonGoesOnWithTheTranslatorWhoIsLeft() = runBlocking {
        site.list = twice.take(3)
        val id = series()
        val (a, b, next) = library.chaptersOnce(id)
        library.markRead(listOf(a, b))
        library.savePlace(next, page = 12, offset = .4f, progress = .6f)
        site.list = listOf(twice[1], twice[3])
        library.refresh(id)
        val after = library.chaptersOnce(id)
        assertEquals(listOf(true, false), after.map { it.read })
        assertEquals(halfway.take(3), after[1].kept().take(3))
    }

    @Test fun whatOneTranslatorLeavesBehindGoesToTheOther() = runBlocking {
        site.list = listOf(twice[0], twice[2])
        val id = series()
        library.savePlace(library.chaptersOnce(id).last(), page = 12, offset = .4f, progress = .6f)
        site.list = listOf(Triple("/n/s1/a", 1f, "A"), Triple("/n/s1/b", 1f, "B"), Triple("/n/s2/b", 1f, "B"))
        library.move(id, site, SManga.create().apply { url = "/moved"; title = "A" })
        assertEquals(listOf(0, 0, 12), library.chaptersOnce(id).map { it.page })
    }

    @Test fun aRequestedDownloadStaysWhenItWasReadAtTheOtherSourceToo() = runBlocking {
        val id = caughtUp()
        db.chapters().setDownloads(listOf(library.chaptersOnce(id).first().id), DownloadState.Done, asked = true)
        val there = SManga.create().apply { url = "/there"; title = "A" }
        site.list = (1..6).map { Triple("/there/$it", it.toFloat(), "A") }
        val tried = library.open(site, there)
        library.refresh(tried)
        library.markRead(library.chaptersOnce(tried).take(1))
        library.move(id, site, there)
        assertEquals(DownloadState.Done, library.chaptersOnce(id).first().download)
        assertTrue(db.chapters().done().isEmpty())
    }

    @Test fun afterARestoreNothingIsKnownAboutOldAddresses() = runBlocking {
        val id = series()
        val one = library.chaptersOnce(id).first()
        site.list = site.list.map { it.copy(first = "/new" + it.first) }
        library.refresh(id)
        assertEquals(library.chaptersOnce(id).first().id, library.idNow(one.id))
        library.replaced()
        assertEquals(one.id, library.idNow(one.id))
    }

    @Test fun aSeasonGoesOnAlsoWhenTheOtherTranslatorMovesMeanwhile() = runBlocking {
        site.list = twice.take(3)
        val id = series()
        library.savePlace(library.chaptersOnce(id).last(), page = 12, offset = .4f, progress = .6f)
        site.list = listOf(Triple("/n/s1/b", 1f, "B"), Triple("/n/s2/b", 1f, "B"))
        assertTrue("it was there already", library.refresh(id).isEmpty())
        assertEquals(listOf(0, 12), library.chaptersOnce(id).map { it.page })
    }
}
