package com.headphonealarm.audio

import com.headphonealarm.data.AlarmItem
import com.headphonealarm.data.NoHeadphoneAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VolumeRampTest {
    private val alarm = AlarmItem(
        id = 1, hour = 7, minute = 30,
        volumeRampSeconds = 30, rampStartPercent = 5, maxVolumePercent = 65
    )

    @Test fun thirtySecondRampStartsAtFiveAndReachesSixtyFiveOnlyAtTheEnd() {
        val ramp = VolumeRamp(alarm)
        assertEquals(30_000L, ramp.durationMs)
        assertEquals(5f, ramp.at(0).percent, 0f)
        assertEquals(15f, ramp.at(5_000).percent, 0.001f)
        assertEquals(35f, ramp.at(15_000).percent, 0f)
        assertEquals(65f, ramp.at(30_000).percent, 0f)
        assertEquals(0.012589f, ramp.at(0).gain(), 0.000001f)
        assertEquals(0.050119f, ramp.at(15_000).gain(), 0.000001f)
        assertEquals(0.199526f, ramp.at(30_000).gain(), 0.000001f)
        var previous = 0f
        for (time in 0L until 30_000L step 50L) {
            val gain = ramp.at(time).gain()
            assertTrue(gain > previous && gain < ramp.at(30_000).gain())
            previous = gain
        }
        assertEquals(ramp.at(30_000), ramp.at(40_000))
    }

    @Test fun previewRetainsRampAndHeadphoneProtection() {
        val preview = alarm.copy(headphoneOnly = false, noHeadphoneAction = NoHeadphoneAction.SPEAKER).forPreview()
        assertTrue(preview.headphoneOnly)
        assertFalse(preview.vibrate)
        assertEquals(NoHeadphoneAction.WAIT, preview.noHeadphoneAction)
        assertEquals(alarm.copy(enabled = true, vibrate = false), preview)
        assertEquals(0L, VolumeRamp(alarm.copy(volumeRampSeconds = 0).forPreview()).durationMs)
    }

    @Test fun disabledRampAndLegacyStartAboveTargetUseOnlyTarget() {
        for (item in listOf(alarm.copy(volumeRampSeconds = 0), alarm.copy(rampStartPercent = 90))) {
            val ramp = VolumeRamp(item)
            assertEquals(0L, ramp.durationMs)
            assertEquals(VolumeRamp.Step(1f, 65f), ramp.at(0))
        }
    }

    @Test fun quietSystemVolumeIsRaisedOnlyAsNeededAndRestoredOnce() {
        val ramp = VolumeRamp(alarm)
        val override = MediaVolumeOverride()
        val writes = mutableListOf<Int>()
        var current = 0
        val media = MediaVolumeRamp(maxLevel = 20, initialLevel = current) { expected, target ->
            assertEquals(current, expected)
            override.observe(current, route = 1)
            override.recordIncrease(current, target, route = 1)
            writes.add(target)
            current = target
            true
        }
        for (time in 0L..30_000L step 50L) {
            media.advance(ramp.at(time))
            assertEquals(1 + (time / 2_500L).toInt(), current)
        }
        assertEquals((1..13).toList(), writes)
        assertEquals(0, override.takeRestoration(current, route = 1))
    }

    @Test fun highSystemVolumeIsLeftAloneDuringNormalRamp() {
        val ramp = VolumeRamp(alarm)
        val media = MediaVolumeRamp(maxLevel = 15, initialLevel = 12) { _, _ ->
            error("Unexpected media volume change")
        }
        media.advance(ramp.at(0))
        media.advance(ramp.at(30_000))
    }

    @Test fun deviceAttenuationIsCompensatedGraduallyFromTheSameQuietStart() {
        val ramp = VolumeRamp(alarm)
        val correction = ramp.endCorrectionDb(maxDb = 0f, endDb = -10f)
        val media = MediaVolumeRamp(20, 1, correction) { _, _ -> true }
        assertEquals(ramp.at(0).gain(), media.advance(ramp.at(0)), 0f)
        assertEquals(0.089125f, media.advance(ramp.at(15_000)), 0.000001f)
        // The device supplies -10 dB, so the player supplies only -4 dB at 65%.
        assertEquals(0.630957f, media.advance(ramp.at(30_000)), 0.000001f)
        assertEquals(0f, ramp.endCorrectionDb(0f, Float.NEGATIVE_INFINITY), 0f)
        assertEquals(0f, ramp.endCorrectionDb(Float.NaN, -10f), 0f)
        assertEquals(14f, ramp.endCorrectionDb(0f, -50f), 0.00001f)
    }

    @Test fun rejectedChangeStopsFurtherAutomaticWrites() {
        var attempts = 0
        val media = MediaVolumeRamp(maxLevel = 15, initialLevel = 4, endCorrectionDb = 10f) { expected, _ ->
            assertEquals(4, expected)
            attempts++
            false
        }
        val ramp = VolumeRamp(alarm)
        for (time in 0L..30_000L step 50L) media.advance(ramp.at(time))
        assertEquals(1, attempts)
        assertEquals(ramp.at(30_000).gain(), media.advance(ramp.at(30_000)), 0f)
    }
}
