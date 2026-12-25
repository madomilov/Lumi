package app.lumi.engine

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.ConcurrentHashMap

/**
 * Decides who asks a source first. Most sources allow only two or three requests a second, and count
 * covers and pages too. Without this, a tap waits behind every cover and download that was there before it.
 */
class Turns {
    private class Line {
        val now = MutableStateFlow(0)
        val soon = MutableStateFlow(0)
        // What already went out can't be called back, so there are never more than a few ahead of the user.
        val fewSoon = Semaphore(3)
        val fewLater = Semaphore(2)
    }

    private val lines = ConcurrentHashMap<Long, Line>()
    private fun line(source: Long) = lines.getOrPut(source) { Line() }

    /** The user is waiting for this. It never waits itself. */
    suspend fun <T> now(source: Long, block: suspend () -> T): T = counted(line(source).now, block)

    /** The user sees this fill in, such as covers. */
    suspend fun <T> soon(source: Long, block: suspend () -> T): T {
        val line = line(source)
        return counted(line.soon) {
            line.fewSoon.withPermit {
                line.now.first { it == 0 }
                block()
            }
        }
    }

    /** Nobody is waiting for this, such as downloads and checks for new chapters. */
    suspend fun <T> later(source: Long, block: suspend () -> T): T {
        val line = line(source)
        return line.fewLater.withPermit {
            combine(line.now, line.soon) { now, soon -> now + soon }.first { it == 0 }
            block()
        }
    }

    private suspend fun <T> counted(count: MutableStateFlow<Int>, block: suspend () -> T): T {
        count.update { it + 1 }
        try {
            return block()
        } finally {
            count.update { it - 1 }
        }
    }
}
