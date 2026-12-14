package dev.astatin3.ma.camera.platform

import android.graphics.ImageFormat
import android.hardware.camera2.CameraMetadata
import android.util.Range
import android.util.Size
import android.view.Surface
import androidx.test.core.app.ApplicationProvider
import dev.astatin3.ma.camera.platform.camera2.Camera2Driver
import dev.astatin3.ma.camera.platform.camera2.Camera2Executor
import dev.astatin3.ma.camera.platform.camera2.Camera2Session
import dev.astatin3.ma.camera.platform.camera2.CaptureSessionCallback
import dev.astatin3.ma.camera.platform.camera2.CaptureSessionHandle
import dev.astatin3.ma.camera.platform.camera2.CapturedStill
import dev.astatin3.ma.camera.platform.camera2.CharacteristicsFacade
import dev.astatin3.ma.camera.platform.camera2.DeviceCallback
import dev.astatin3.ma.camera.platform.camera2.DeviceHandle
import dev.astatin3.ma.camera.platform.camera2.FrameSize
import dev.astatin3.ma.camera.platform.camera2.JpegImageListener
import dev.astatin3.ma.camera.platform.camera2.ResolvedRequestParams
import dev.astatin3.ma.camera.platform.camera2.ResolvedStillParams
import dev.astatin3.ma.camera.platform.camera2.SessionState
import dev.astatin3.ma.camera.platform.camera2.StillCaptureMetadata
import dev.astatin3.ma.camera.platform.camera2.StillOutput
import dev.astatin3.ma.camera.platform.camera2.StillResultCallback
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The shutter cue must fire when the sensor starts exposing a still, exactly
 * once per shot, and never from completion. The session callbacks are faked
 * (no device), so this drives the reported `onCaptureStarted` directly.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CameraShutterCueTest {
    private class FakeStillOutput : StillOutput {
        override val surface: Surface = mock(Surface::class.java)
        private var jpegListener: JpegImageListener? = null

        override fun setListener(listener: JpegImageListener?) {
            jpegListener = listener
        }

        override fun close() {}
    }

    private class FakeHandle : CaptureSessionHandle {
        var stillCallback: StillResultCallback? = null

        override fun setRepeatingPreview(
            params: ResolvedRequestParams,
            target: Surface,
        ) {}

        override fun captureStill(
            params: ResolvedStillParams,
            stillTarget: Surface,
            callback: StillResultCallback,
        ) {
            stillCallback = callback
        }

        override fun close() {}
    }

    private class FakeDevice(
        private val handle: FakeHandle,
    ) : DeviceHandle {
        override val cameraId: String = "0"

        override fun createCaptureSession(
            surfaces: List<Surface>,
            callback: CaptureSessionCallback,
        ) {
            callback.onConfigured(handle)
        }

        override fun close() {}
    }

    private class FakeDriver(
        private val device: FakeDevice,
        private val still: FakeStillOutput,
    ) : Camera2Driver {
        override fun openCamera(
            cameraId: String,
            callback: DeviceCallback,
        ) {
            callback.onOpened(device)
        }

        override fun createStillOutput(size: FrameSize): StillOutput = still
    }

    private fun snapshot() =
        CharacteristicsFacade
            .fromFakeMap(
                cameraId = "0",
                lensFacingRaw = CameraMetadata.LENS_FACING_BACK,
                zoomRatioRange = Range(1f, 10f),
                hasFlashUnit = true,
                exposureCompensationEvRange = Range(-4f, 4f),
                sizesByFormat =
                    mapOf(
                        ImageFormat.PRIVATE to listOf(Size(1280, 720)),
                        ImageFormat.JPEG to listOf(Size(4000, 3000)),
                    ),
                activeArrayWidth = 4000,
                activeArrayHeight = 3000,
                sensorOrientationDegrees = 90,
                exposureCompensationStepEv = 1f / 6f,
                maxAfRegions = 1,
                maxAeRegions = 1,
            ).snapshot

    private fun Camera2Executor.drain() {
        val latch = CountDownLatch(1)
        execute { latch.countDown() }
        assertTrue(latch.await(5, TimeUnit.SECONDS), "executor did not drain")
    }

    private fun streamingSession(
        executor: Camera2Executor,
        handle: FakeHandle,
    ): Camera2Session {
        val session =
            Camera2Session(
                FakeDriver(FakeDevice(handle), FakeStillOutput()),
                executor,
                snapshot(),
            )
        session.open("0", mock(Surface::class.java), FrameSize(1280, 720))
        executor.drain()
        assertEquals(SessionState.STREAMING, session.state)
        return session
    }

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    private fun vm() = CameraViewModel(context.applicationContext as android.app.Application)

    private fun still() =
        CapturedStill(
            jpegBytes = byteArrayOf(1, 2, 3),
            jpegWidth = 16,
            jpegHeight = 12,
            metadata = StillCaptureMetadata(rotationDegrees = 90, mirrored = false),
        )

    @Test fun captureStartEmitsOneFeedbackEvent() =
        runBlocking {
            val executor = Camera2Executor("ShutterCue-start")
            try {
                val handle = FakeHandle()
                val session = streamingSession(executor, handle)
                val viewModel = vm()
                viewModel.registerCamera2Session(session)
                val events = mutableListOf<Unit>()
                val collector =
                    launch(Dispatchers.Unconfined) {
                        viewModel.shutterFeedback.collect { events += it }
                    }
                viewModel.captureSinglePhoto()
                executor.drain()
                assertEquals(0, events.size)

                handle.stillCallback!!.onCaptureStarted()
                assertEquals(1, events.size)

                collector.cancel()
                session.close()
                executor.drain()
            } finally {
                executor.shutdown()
            }
        }

    @Test fun stillDeliveryAloneEmitsNoFeedback() =
        runBlocking {
            val executor = Camera2Executor("ShutterCue-delivery")
            try {
                val handle = FakeHandle()
                val session = streamingSession(executor, handle)
                val viewModel = vm()
                viewModel.registerCamera2Session(session)
                viewModel.captureSinglePhoto()
                executor.drain()

                val events = mutableListOf<Unit>()
                val collector =
                    launch(Dispatchers.Unconfined) {
                        viewModel.shutterFeedback.collect { events += it }
                    }
                session.pendingStill!!.callback.onStillCaptured(still())
                assertEquals(0, events.size)

                collector.cancel()
                session.close()
                executor.drain()
            } finally {
                executor.shutdown()
            }
        }
}
