package app.lumi

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.lumi.data.Chapter
import app.lumi.data.LumiDatabase
import app.lumi.data.Series
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Deleting many chapters at once stays within SQLite's bound-parameter limit. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class ChapterDeleteChunkTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LumiDatabase::class.java)
        .allowMainThreadQueries()
        .build()

    @After fun tidy() = db.close()

    @Test fun deletingManyChapterIdsChunksStatements() = runBlocking {
        val seriesId = db.series().insert(Series(sourceId = 1L, url = "/long", title = "Long Novel", inLibrary = true, novel = true))
        val chapters = (1..1_050).map { i -> Chapter(seriesId = seriesId, url = "/$i", name = "Chapter $i", number = i.toFloat(), position = i - 1) }
        val ids = db.chapters().insert(chapters)
        assertEquals(1_050, db.chapters().of(seriesId).size)

        // Exceeds both SQLite 3.28's 999-variable limit (Android 10) and SQLite 3.32+'s 32,766-variable limit.
        db.chapters().delete(ids + (100_000L..133_000L).toList())
        assertTrue(db.chapters().of(seriesId).isEmpty())
    }
}
