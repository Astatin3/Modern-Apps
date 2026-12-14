package dev.astatin3.ma.camera.platform.camera2

import dev.astatin3.ma.camera.domain.FrameCrop
import dev.astatin3.ma.camera.domain.PlaneView
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Plain-JVM tests for the dispatch/teardown ordering seam that keeps an
 * `ImageReader` teardown from freeing a frame under its consumer (issue
 * 0017): `seal()` must wait for the in-flight `onFrame`, and a delivery
 * whose task never ran must be closed without reaching the consumer.
 */
class AnalysisFrameDeliveryFenceTest {
    private class FakeFrame : AnalysisFrame {
        val closed = AtomicInteger(0)
        override val width = 2
        override val height = 2
        override val timestampNs = 7L
        override val rotationDegrees = 0
        override val cropRect = FrameCrop.fullFrame(2, 2)
        override val yPlane = PlaneView(ByteBuffer.wrap(ByteArray(4)), 2, 1, 2, 2)
        override val planes: List<PlaneView> = listOf(yPlane)

        override fun close() {
            closed.incrementAndGet()
        }
    }

    @Test
    fun sealWaitsForInFlightConsumerAndFrameClosesExactlyOnceAfterIt() {
        val executor = Executors.newSingleThreadExecutor()
        try {
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)
            val dispatcher =
                AnalysisFrameDispatcher(
                    consumer = {
                        entered.countDown()
                        release.await(5, TimeUnit.SECONDS)
                    },
                    executor = executor,
                )
            val frame = FakeFrame()
            assertTrue(dispatcher.dispatch(frame))
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            assertEquals(0, frame.closed.get(), "the frame must stay open while the consumer reads it")

            val sealed = CountDownLatch(1)
            val teardown =
                Thread {
                    dispatcher.seal()
                    sealed.countDown()
                }
            teardown.start()
            assertFalse(
                sealed.await(200, TimeUnit.MILLISECONDS),
                "seal must block until the in-flight consumer returns",
            )

            release.countDown()
            assertTrue(sealed.await(5, TimeUnit.SECONDS))
            executor.submit { }.get(5, TimeUnit.SECONDS)
            assertEquals(1, frame.closed.get(), "the consumer task still closes its own frame")
            assertFalse(dispatcher.gate.isBusy)
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun deliveryQueuedBeforeSealIsClosedWithoutReachingTheConsumer() {
        val queued = ArrayDeque<Runnable>()
        val consumerCalls = AtomicInteger(0)
        val dispatcher =
            AnalysisFrameDispatcher(
                consumer = { consumerCalls.incrementAndGet() },
                executor = Executor { queued.addLast(it) },
            )
        val frame = FakeFrame()
        assertTrue(dispatcher.dispatch(frame))
        dispatcher.seal()
        assertEquals(1, queued.size, "the task must still be pending when seal wins")
        queued.removeFirst().run()
        assertEquals(0, consumerCalls.get(), "a sealed delivery must not reach the consumer")
        assertEquals(1, frame.closed.get(), "the late frame is still closed exactly once")
        assertFalse(dispatcher.gate.isBusy)
    }

    @Test
    fun dispatchAfterSealClosesWithoutConsuming() {
        val consumerCalls = AtomicInteger(0)
        val dispatcher =
            AnalysisFrameDispatcher(
                consumer = { consumerCalls.incrementAndGet() },
                executor = Executor { it.run() },
            )
        dispatcher.seal()
        val frame = FakeFrame()
        assertTrue(dispatcher.dispatch(frame))
        assertEquals(0, consumerCalls.get(), "a sealed dispatcher must not deliver")
        assertEquals(1, frame.closed.get())
        assertFalse(dispatcher.gate.isBusy)
    }

    @Test
    fun sealedFenceRefusesEveryLaterEntry() {
        val fence = FrameDeliveryFence()
        assertTrue(fence.enter())
        fence.exit()
        fence.seal()
        assertFalse(fence.enter())
        fence.seal()
        assertFalse(fence.enter())
    }
}
