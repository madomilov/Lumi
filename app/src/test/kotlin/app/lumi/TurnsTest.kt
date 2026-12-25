package app.lumi

import app.lumi.engine.Turns
import app.lumi.search.Answers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TurnsTest {
    private val turns = Turns()
    private val done = mutableListOf<String>()

    @Test fun whatTheUserWaitsForGoesFirst() = runTest {
        val tap = CompletableDeferred<Unit>()
        launch { turns.now(1) { tap.await(); done += "tap" } }
        runCurrent()
        launch { turns.later(1) { done += "download" } }
        launch { turns.soon(1) { done += "cover" } }
        runCurrent()
        assertEquals(emptyList<String>(), done)
        tap.complete(Unit)
        runCurrent()
        assertEquals(listOf("tap", "cover", "download"), done)
    }

    @Test fun aTapNeverWaits() = runTest {
        val slow = CompletableDeferred<Unit>()
        repeat(20) { launch { turns.soon(1) { slow.await() } } }
        repeat(20) { launch { turns.later(1) { slow.await() } } }
        runCurrent()
        turns.now(1) { done += "tap" }
        assertEquals(listOf("tap"), done)
        slow.complete(Unit)
    }

    @Test fun onlyAFewCoversAreEverAhead() = runTest {
        val slow = CompletableDeferred<Unit>()
        repeat(20) { launch { turns.soon(1) { done += "cover"; slow.await() } } }
        runCurrent()
        assertEquals(3, done.size)
        slow.complete(Unit)
        runCurrent()
        assertEquals(20, done.size)
    }

    @Test fun sourcesDontHoldEachOtherUp() = runTest {
        val tap = CompletableDeferred<Unit>()
        launch { turns.now(1) { tap.await() } }
        runCurrent()
        launch { turns.soon(2) { done += "cover of another source" } }
        runCurrent()
        assertEquals(1, done.size)
        tap.complete(Unit)
    }

    @Test fun aFailedOrCancelledTapLetsTheOthersGo() = runTest {
        runCatching { turns.now(1) { error("The site is down") } }
        val left = launch { turns.now(1) { CompletableDeferred<Unit>().await() } }
        runCurrent()
        left.cancelAndJoin()
        turns.later(1) { done += "download" }
        assertEquals(1, done.size)
    }

    @Test fun answersAreKeptForTenMinutes() {
        var now = 0L
        val answers = Answers { now }
        answers.keep(1, "Sword ", emptyList())
        assertNotNull(answers.of(1, "sword"))
        assertNull(answers.of(2, "sword"))
        assertNull(answers.of(1, "swords"))
        now = 10 * 60_000L
        assertNull(answers.of(1, "sword"))
    }
}
