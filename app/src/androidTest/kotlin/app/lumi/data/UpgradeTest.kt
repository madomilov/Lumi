package app.lumi.data

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Someone who comes from an older Lumi has to find everything where it was. */
@RunWith(AndroidJUnit4::class)
class UpgradeTest {
    private val here = InstrumentationRegistry.getInstrumentation()

    @get:Rule val helper = MigrationTestHelper(here, LumiDatabase::class.java)

    @Test fun aLibraryFromBeforeNovelsStays() {
        helper.createDatabase(NAME, 1).use { old ->
            old.execSQL(
                "INSERT INTO series (id, sourceId, url, title, status, memo, inLibrary, pinned, alerts, addedAt, lastReadAt, checkedAt, bannerCheckedAt) " +
                    "VALUES (7, 99, '/s', 'Old Series', 1, '{}', 1, 1, 0, 5, 6, 7, 8)",
            )
            for (i in 0..2) old.execSQL(
                "INSERT INTO chapters (id, seriesId, url, name, number, uploadedAt, foundAt, position, memo, read, fresh, page, pageOffset, progress, readAt, download, bytes, asked) " +
                    "VALUES (${i + 1}, 7, '/c$i', 'Chapter ${i + 1}', ${i + 1}, 1, 1, $i, '{}', ${if (i == 0) 1 else 0}, 0, ${if (i == 1) 12 else 0}, 0.25, ${if (i == 1) 0.5 else 0}, 3, 'Done', 1000, 0)",
            )
            old.execSQL("INSERT INTO searches (text, at) VALUES ('old', 1)")
        }
        helper.runMigrationsAndValidate(NAME, 2, true).close()

        val db = Room.databaseBuilder(here.targetContext, LumiDatabase::class.java, NAME).build()
        try {
            runBlocking {
                val s = db.series().libraryOnce().single()
                assertEquals(listOf("Old Series", true, false, 6L), listOf(s.title, s.pinned, s.alerts, s.lastReadAt))
                assertFalse(s.novel)
                val chapters = db.chapters().of(7)
                assertEquals(listOf(true, false, false), chapters.map { it.read })
                assertEquals(12 to .5f, chapters[1].page to chapters[1].progress)
                assertEquals(List(3) { DownloadState.Done }, chapters.map { it.download })
            }
        } finally {
            db.close()
            here.targetContext.deleteDatabase(NAME)
        }
    }

    private companion object {
        const val NAME = "upgrade-test"
    }
}
