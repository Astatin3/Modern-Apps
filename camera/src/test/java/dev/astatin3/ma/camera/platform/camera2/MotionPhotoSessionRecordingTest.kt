package dev.astatin3.ma.camera.platform.camera2

import android.graphics.ImageFormat
import android.util.Range
import android.util.Size
import android.view.Surface
import dev.astatin3.ma.camera.platform.MotionPhotoStopAction
import dev.astatin3.ma.camera.platform.MotionPhotoTakeLifecycle
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.robolectric.RobolectricTestRunner

/**
 * Motion Photo's in-session recording seam: the pure take lifecycle that
 * keeps stop-during-start from saving a partial clip, and the session-side
 * target add/drop + configure-combo fallback that keeps the preview alive.
 */
@RunWith(RobolectricTestRunner::class)
class MotionPhotoSessionRecordingTest {

    private class FakeSessionHandle : CaptureSessionHandle {
        val targets = mutableListOf<List<Surface>>()
        override fun setRepeatingPreview(params: ResolvedRequestParams, target: Surface) {
            targets += listOf(target)
        }
        override fun setRepeatingStreaming(
            params: ResolvedRequestParams,
            targets: List<Surface>,
            callback: PreviewResultCallback?,
        ) {
            this.targets += targets
        }
        override fun captureStill(
            params: ResolvedStillParams,
            stillTarget: Surface,
            callback: StillResultCallback,
        ) {
            callback.onCompleted(RawStillMetadata())
        }
        override fun close() {}
    }

    private class FakeDeviceHandle(
        override val cameraId: String = "0",
        val sessionHandle: FakeSessionHandle = FakeSessionHandle(),
        private val failWhenSurface: Surface? = null,
    ) : DeviceHandle {
        val configuredSurfaces = mutableListOf<List<Surface>>()
        override fun createCaptureSession(
            surfaces: List<Surface>,
            callback: CaptureSessionCallback,
        ) {
            configuredSurfaces += surfaces
            if (failWhenSurface != null && failWhenSurface in surfaces) {
                callback.onConfigureFailed()
            } else {
                callback.onConfigured(sessionHandle)
            }
        }
        override fun close() {}
    }

    private class FakeDriver(val device: FakeDeviceHandle) : Camera2Driver {
        override fun openCamera(cameraId: String, callback: DeviceCallback) {
            callback.onOpened(device)
        }
        override fun createStillOutput(size: FrameSize): StillOutput? = null
    }

    private class RecordingListener : Camera2Session.Listener {
        var motionDropped = 0
        val errors = mutableListOf<String>()
        override fun onMotionSurfaceDropped() { motionDropped++ }
        override fun onError(message: String) { errors += message }
    }

    private fun snapshot(): LensCharacteristicsSnapshot = CharacteristicsFacade.fromFakeMap(
        cameraId = "0",
        zoomRatioRange = Range(1f, 10f),
        hasFlashUnit = true,
        exposureCompensationEvRange = Range(-4f, 4f),
        sizesByFormat = mapOf(ImageFormat.PRIVATE to listOf(Size(1920, 1080), Size(1280, 720))),
        activeArrayWidth = 4000,
        activeArrayHeight = 3000,
        exposureCompensationStepEv = 1f / 6f,
        maxAfRegions = 1,
        maxAeRegions = 1,
    ).snapshot

    private fun Camera2Executor.drain() {
        val latch = CountDownLatch(1)
        execute { latch.countDown() }
        assertTrue(latch.await(5, TimeUnit.SECONDS), "executor did not drain")
    }

    @Test fun stopBeforeStartDiscardsTheTake() {
        val lifecycle = MotionPhotoTakeLifecycle()
        assertEquals(MotionPhotoStopAction.CANCEL_START, lifecycle.requestStop())
        assertFalse(lifecycle.beginStart())
        assertTrue(lifecycle.markFinished())
        assertFalse(lifecycle.markFinished())
        assertEquals(MotionPhotoStopAction.NONE, lifecycle.requestStop())
    }

    @Test fun stopDuringStartRejectsStreaming() {
        val lifecycle = MotionPhotoTakeLifecycle()
        assertTrue(lifecycle.beginStart())
        assertEquals(MotionPhotoStopAction.WAIT_FOR_START, lifecycle.requestStop())
        assertFalse(lifecycle.markStreaming())
        assertEquals(MotionPhotoStopAction.NONE, lifecycle.requestStop())
    }

    @Test fun stopWhileStreamingRunsOnce() {
        val lifecycle = MotionPhotoTakeLifecycle()
        assertTrue(lifecycle.beginStart())
        assertTrue(lifecycle.markStreaming())
        assertEquals(MotionPhotoStopAction.STOP_STREAMING, lifecycle.requestStop())
        assertEquals(MotionPhotoStopAction.NONE, lifecycle.requestStop())
        assertTrue(lifecycle.markFinished())
    }

    @Test fun finishBeforeStreamingRejectsLateStreaming() {
        val lifecycle = MotionPhotoTakeLifecycle()
        assertTrue(lifecycle.beginStart())
        assertTrue(lifecycle.markFinished())
        assertFalse(lifecycle.markStreaming())
        assertEquals(MotionPhotoStopAction.NONE, lifecycle.requestStop())
    }

    @Test fun encoderTargetIsInTheRepeatingRequestOnlyWhileRecording() {
        val executor = Camera2Executor("MotionPhotoSessionTest")
        try {
            val device = FakeDeviceHandle()
            val listener = RecordingListener()
            val motionSurface = mock(Surface::class.java)
            val previewSurface = mock(Surface::class.java)
            val session = Camera2Session(
                driver = FakeDriver(device),
                executor = executor,
                snapshot = snapshot(),
                listener = listener,
                motionPhotoEncoderSurface = motionSurface,
            )

            session.open("0", previewSurface, FrameSize(1280, 720))
            executor.drain()
            assertEquals(SessionState.STREAMING, session.state)
            assertTrue(session.motionPhotoRecordingAvailable)
            assertTrue(motionSurface in device.configuredSurfaces.single())

            var streamed = false
            var failure: String? = null
            session.startMotionPhotoRecording(
                onStreaming = { streamed = true },
                onFailed = { failure = it },
            )
            executor.drain()
            assertTrue(streamed)
            assertEquals(null, failure)
            assertEquals(
                listOf(previewSurface, motionSurface),
                device.sessionHandle.targets.last(),
            )

            session.stopMotionPhotoRecording {}
            executor.drain()
            assertEquals(listOf(previewSurface), device.sessionHandle.targets.last())
            assertFalse(session.motionRecordingActive)
            session.close()
        } finally {
            executor.shutdown()
        }
    }

    @Test fun configureFailureDropsTheEncoderTargetAndKeepsPreviewStreaming() {
        val executor = Camera2Executor("MotionPhotoSessionTest-drop")
        try {
            val motionSurface = mock(Surface::class.java)
            val previewSurface = mock(Surface::class.java)
            val device = FakeDeviceHandle(failWhenSurface = motionSurface)
            val listener = RecordingListener()
            val session = Camera2Session(
                driver = FakeDriver(device),
                executor = executor,
                snapshot = snapshot(),
                listener = listener,
                motionPhotoEncoderSurface = motionSurface,
            )

            session.open("0", previewSurface, FrameSize(1280, 720))
            executor.drain()

            assertEquals(SessionState.STREAMING, session.state)
            assertEquals(1, listener.motionDropped)
            assertEquals(null, session.motionPhotoEncoderSurface)
            assertTrue(session.motionComboDropped)
            assertFalse(session.motionPhotoRecordingAvailable)
            assertEquals(2, device.configuredSurfaces.size)
            assertTrue(motionSurface in device.configuredSurfaces[0])
            assertFalse(motionSurface in device.configuredSurfaces[1])
            session.close()
        } finally {
            executor.shutdown()
        }
    }
}
