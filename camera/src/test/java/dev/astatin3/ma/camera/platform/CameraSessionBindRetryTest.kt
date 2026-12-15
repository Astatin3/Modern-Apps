package dev.astatin3.ma.camera.platform

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking

/**
 * Unbounded session-bind backoff: 300 ms, 600 ms, 1200 ms, then every 2 s,
 * retrying until success (or cancellation), never giving up.
 */
class CameraSessionBindRetryTest {

    /** Test-only escape hatch from the (deliberately) unbounded ladder. */
    private class StopLadder : RuntimeException()

    @Test fun backoffDoublesUntilSuccess() = runBlocking<Unit> {
        var attempts = 0
        val delays = mutableListOf<Long>()
        runSessionBindWithBackoff(delayFn = { delays += it }) {
            attempts++
            attempts >= 4 // three fake failures, then the bind succeeds
        }
        assertEquals(4, attempts)
        assertEquals(
            listOf(
                SESSION_BIND_RETRY_INITIAL_DELAY_MS,
                SESSION_BIND_RETRY_INITIAL_DELAY_MS * 2,
                SESSION_BIND_RETRY_INITIAL_DELAY_MS * 4,
                SESSION_BIND_RETRY_MAX_DELAY_MS,
            ),
            delays,
        )
    }

    @Test fun backoffCapsAtTwoSecondsAndNeverStopsRetrying() = runBlocking<Unit> {
        val delays = mutableListOf<Long>()
        try {
            runSessionBindWithBackoff(delayFn = {
                delays += it
                // The ladder is unbounded; stop the test after the cap is
                // clearly reached rather than letting it spin forever.
                if (delays.size == 6) throw StopLadder()
            }) {
                false
            }
        } catch (_: StopLadder) {
        }
        assertEquals(
            listOf(300L, 600L, 1200L, 2000L, 2000L, 2000L),
            delays,
        )
    }

    @Test fun nextDelayDoublesAndCaps() {
        assertEquals(600L, nextSessionBindRetryDelay(300L))
        assertEquals(1200L, nextSessionBindRetryDelay(600L))
        assertEquals(2000L, nextSessionBindRetryDelay(1200L))
        assertEquals(2000L, nextSessionBindRetryDelay(2000L))
    }

    @Test fun cancellationSupersedesRetryLadder() = runBlocking<Unit> {
        var attempts = 0
        var cancelled = false
        try {
            runSessionBindWithBackoff(delayFn = { throw CancellationException("key changed") }) {
                attempts++
                false
            }
        } catch (e: CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
        assertEquals(0, attempts)
    }

    @Test fun firstSuccessfulBindSkipsTheLadder() = runBlocking<Unit> {
        var delays = 0
        var attempts = 0
        runSessionBindWithBackoff(delayFn = { delays++ }) {
            attempts++
            true
        }
        assertEquals(1, delays)
        assertEquals(1, attempts)
    }
}
