package app.lumi

import app.lumi.data.NotAnImage
import app.lumi.data.friendlyMessage
import app.lumi.data.passes
import app.lumi.data.wantsPerson
import eu.kanade.tachiyomi.network.HttpException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class ErrorsTest {
    private val offline = UnknownHostException("site.example")

    @Test fun wrappedErrorsSayTheSameAsBareOnes() {
        val words = "Couldn't connect. Check your internet."
        assertEquals(words, friendlyMessage(offline))
        assertEquals("newer sources", words, friendlyMessage(IOException(offline.message, offline)))
        assertEquals("older sources", words, friendlyMessage(RuntimeException(IOException(offline.message, offline))))
        assertEquals("The source took too long to answer.", friendlyMessage(IOException("timeout", SocketTimeoutException("timeout"))))
        assertEquals("It isn't there any more.", friendlyMessage(RuntimeException(HttpException(404))))
    }

    @Test fun whatASourceSaysItselfStays() {
        assertEquals("Log in to read this", friendlyMessage(Exception("Log in to read this")))
        assertEquals("Log in to read this", friendlyMessage(IOException("Log in to read this")))
    }

    @Test fun onlyConnectionTroublePasses() {
        assertTrue(offline.passes)
        assertTrue(RuntimeException(IOException(offline.message, offline)).passes)
        assertFalse(HttpException(404).passes)
        assertFalse(NotAnImage().passes)
    }

    @Test fun personChecks() {
        assertTrue(HttpException(403).wantsPerson)
        assertTrue(RuntimeException(HttpException(503)).wantsPerson)
        assertFalse(HttpException(404).wantsPerson)
        assertFalse(offline.wantsPerson)
    }
}
