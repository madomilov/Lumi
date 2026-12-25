package app.lumi

import app.lumi.updates.LumiUpdates.Companion.isNewer
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NewVersionTest {
    @Test fun numbersAreComparedAsNumbers() {
        assertTrue(isNewer("v0.2.1", "0.2.0"))
        assertTrue(isNewer("v0.10.0", "0.9.9"))
        assertTrue(isNewer("1.0.0", "0.99.99"))
        assertFalse(isNewer("v0.2.0", "0.2.0"))
        assertFalse(isNewer("v0.1.9", "0.2.0"))
    }

    @Test fun anythingElseIsNoVersion() {
        for (tag in listOf("", "latest", "v1", "v1.2", "v1.2.3-beta", "v1.2.3.4")) assertFalse(tag, isNewer(tag, "0.2.0"))
    }
}
