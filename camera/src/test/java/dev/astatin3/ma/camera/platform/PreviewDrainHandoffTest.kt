package dev.astatin3.ma.camera.platform

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Regression tests for the slo-mo preview-drain -> recording-drain handoff:
 * the encoder reports its output format exactly once during preview, so the
 * recording muxer must receive that remembered format once and only once.
 * Without the replay the recording never gets a video track; a second claim
 * would add a duplicate one.
 */
class PreviewDrainHandoffTest {
    @Test fun rememberedFormatIsClaimedOnceByTheRecordingMuxer() {
        val handoff = PreviewDrainHandoff<String>()
        assertNull(handoff.claimForMuxer(), "no format seen yet: drain loop adds it normally")
        handoff.remember("avc-format")
        assertEquals("avc-format", handoff.claimForMuxer())
        assertNull(handoff.claimForMuxer(), "a second claim would add a duplicate video track")
    }

    @Test fun resetClearsTheClaimForAFreshCycle() {
        val handoff = PreviewDrainHandoff<String>()
        handoff.remember("first")
        assertEquals("first", handoff.claimForMuxer())
        handoff.reset()
        assertNull(handoff.claimForMuxer(), "reset must clear the previous recording's claim")
        handoff.remember("second")
        assertEquals("second", handoff.claimForMuxer())
    }
}
