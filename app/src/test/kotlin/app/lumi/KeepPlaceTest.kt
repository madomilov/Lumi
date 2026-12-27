package app.lumi

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import app.lumi.reader.OpenChapter
import app.lumi.reader.Spot
import app.lumi.reader.StripState
import app.lumi.reader.keepsPlace
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** While reading, chapters above the screen come and go. What's on screen has to stay. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SCREEN, sdk = [36], application = android.app.Application::class)
class KeepPlaceTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private class Parts(list: LazyListState, first: List<String>) : StripState<OpenChapter>(list) {
        var all by mutableStateOf(first)
        override val screen = 1f
        override val now: Spot<OpenChapter>? = null
        override val places: Map<Any, Int> by derivedStateOf { all.withIndex().associate { (i, key) -> key to i } }
        override fun goTo(section: OpenChapter, y: Float, at: Float) {}
        fun send(index: Int) = sendTo(index, 0)
        val top get() = all[list.firstVisibleItemIndex] to list.firstVisibleItemScrollOffset
    }

    private fun chapters(some: IntRange, parts: Int) = some.flatMap { n -> List(parts) { "$n/$it" } }

    private fun strip(some: IntRange, parts: Int, at: Int): Parts {
        val strip = Parts(LazyListState(at, 20), chapters(some, parts))
        rule.setContent {
            LazyColumn(Modifier.fillMaxSize().keepsPlace(strip), strip.list) {
                items(strip.all, key = { it }) { Spacer(Modifier.fillMaxWidth().height(60.dp)) }
            }
        }
        rule.waitForIdle()
        return strip
    }

    private fun dropsTheFirst(parts: Int) {
        val strip = strip(1..4, parts, at = 3 * parts + 2)
        assertEquals("4/2" to 20, strip.top)
        rule.runOnIdle { strip.all = chapters(2..4, parts) }
        rule.runOnIdle { assertEquals("4/2" to 20, strip.top) }
    }

    @Test fun shortChapters() = dropsTheFirst(60)
    @Test fun longChapters() = dropsTheFirst(160)
    @Test fun veryLongChapters() = dropsTheFirst(900)

    /** Pages above the screen turn into many slices once they load. */
    @Test fun whatComesAbove() {
        val strip = strip(2..4, 160, at = 200)
        rule.runOnIdle { strip.all = chapters(1..4, 160) }
        rule.runOnIdle { assertEquals("3/40" to 20, strip.top) }
    }

    /** Going somewhere at the same moment wins over staying. */
    @Test fun aPlaceThatWasAskedForWins() {
        val strip = strip(1..4, 160, at = 482)
        rule.runOnIdle { strip.all = chapters(2..4, 160); strip.send(10) }
        rule.runOnIdle { assertEquals("2/10" to 0, strip.top) }
    }

    /** A short chapter below a long one can put the third chapter at the middle while the first is still at the top. */
    @Test fun droppingTopVisibleItemDoesNotJumpAhead() {
        fun chapter(n: Int, parts: Int) = List(parts) { "$n/$it" } + "$n/end"
        val initial = chapter(1, 160) + chapter(2, 3) + chapter(3, 160) + chapter(4, 160)
        val strip = Parts(LazyListState(160, 20), initial)
        rule.setContent {
            LazyColumn(Modifier.fillMaxSize().keepsPlace(strip), strip.list) {
                items(strip.all, key = { it }) { Spacer(Modifier.fillMaxWidth().height(60.dp)) }
            }
        }
        rule.waitForIdle()
        assertEquals("1/end" to 20, strip.top)
        rule.runOnIdle { strip.all = chapter(2, 3) + chapter(3, 160) + chapter(4, 160) }
        rule.runOnIdle { assertEquals("2/0" to 0, strip.top) }
    }
}
