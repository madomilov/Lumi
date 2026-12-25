package app.lumi

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import app.lumi.data.CoverKind
import app.lumi.data.OwnLook
import app.lumi.data.SpineKind
import app.lumi.novels.Moved
import app.lumi.novels.wallHue
import app.lumi.novels.withSpine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Changing how a book looks, and the colour of the wall behind it. */
@RunWith(RobolectricTestRunner::class)
class LooksTest {
    private val picture = Size(400f, 400f)
    private val box = Size(100f, 200f)

    @Test
    fun aPictureFollowsTheFinger() {
        // It fills the box at half its size, so 100 are left over sideways and nothing up and down.
        val moved = Moved(.5f, .5f, 1f).by(Offset(-20f, -20f), 1f, picture, box, 1f..1f)
        assertEquals(.7f, moved.x, .001f)
        assertEquals(.5f, moved.y, .001f)
    }

    @Test
    fun aPictureStopsAtItsEdge() {
        val moved = Moved(.5f, .5f, 1f).by(Offset(500f, 0f), 1f, picture, box, 1f..1f)
        assertEquals(0f, moved.x, .001f)
    }

    @Test
    fun zoomingKeepsTheMiddle() {
        fun middle(m: Moved) = ((400f * .5f * m.zoom - box.width) * m.x + box.width / 2) / (400f * .5f * m.zoom)
        val before = Moved(.3f, .6f, 2f)
        val after = before.by(Offset.Zero, 1.5f, picture, box, 1f..8f)
        assertEquals(3f, after.zoom, .001f)
        assertEquals(middle(before), middle(after), .001f)
    }

    @Test
    fun zoomingHasLimits() {
        assertEquals(8f, Moved(.5f, .5f, 7f).by(Offset.Zero, 4f, picture, box, 1f..8f).zoom, .001f)
        assertEquals(1f, Moved(.5f, .5f, 2f).by(Offset.Zero, .1f, picture, box, 1f..8f).zoom, .001f)
    }

    @Test
    fun anOwnSpineStartsWithoutAName() {
        val own = OwnLook().withSpine(SpineKind.Own)
        assertFalse(own.named)
        // Another picture leaves the name as it was chosen, and another kind of spine brings it back.
        assertTrue(own.copy(named = true).withSpine(SpineKind.Own).named)
        assertTrue(own.withSpine(SpineKind.Colour).named)
    }

    @Test
    fun anUntouchedLookIsNothingToKeep() {
        assertTrue(OwnLook().untouched)
        assertFalse(OwnLook(cover = CoverKind.Cloth).untouched)
        assertFalse(OwnLook(named = false).untouched)
        assertFalse(OwnLook(name = "Short").untouched)
    }

    @Test
    fun aGreyCoverTakesTheColourThereIsOnIt() {
        val grey = 0xFF808080.toInt()
        val purple = 0xFF7040A0.toInt()
        val hue = wallHue(IntArray(1000) { if (it % 40 == 0) purple else grey })[0]
        assertTrue("hue $hue", hue in 255f..285f)
    }

    @Test
    fun aCoverWithoutAnyColourStillGetsAWall() {
        assertEquals(205f, wallHue(IntArray(500) { if (it % 2 == 0) 0xFF202020.toInt() else 0xFFE0E0E0.toInt() })[0], .1f)
    }
}
