package com.resquex.app

import com.resquex.app.cpr.CprConstants
import com.resquex.app.cpr.CprRhythmStatus
import com.resquex.app.cpr.CprSignalProcessor
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class CprSignalProcessorTest {

    private val g = CprConstants.STANDARD_GRAVITY_MS2.toFloat()

    @Test
    fun testTargetRate110CpmDetectedAccurately() {
        val processor = CprSignalProcessor()
        val targetCpm = 110.0
        val freqHz = targetCpm / 60.0
        var lastResult = processor.addAccelerometerSample(0f, 0f, g, 1_000_000_000L, 1000L)!!

        // Feed 5 seconds of 50 Hz samples with 3.2 m/s^2 vertical CPR oscillations
        for (i in 1..250) {
            val tMs = 1000L + i * 20L
            val tNs = tMs * 1_000_000L
            val tSec = (i * 20L) / 1000.0
            val z = g + (3.2 * sin(2.0 * PI * freqHz * tSec)).toFloat()
            lastResult = processor.addAccelerometerSample(0.15f, -0.1f, z, tNs, tMs)!!
        }

        assertEquals(CprRhythmStatus.ON_TARGET, lastResult.rhythmStatus)
        assertTrue("Detected CPM (${lastResult.currentCpm}) should be within ±5 of 110", lastResult.currentCpm in 105..115)
        assertTrue("Should detect ~8-10 compressions in 5s at 110 CPM, got ${lastResult.compressionCount}", lastResult.compressionCount in 7..11)
        assertTrue("Consistency should be high for steady rhythm", lastResult.rhythmConsistencyPercent >= 80)
        assertFalse(lastResult.isIrregular)
        assertFalse(lastResult.isPauseDetected)
    }

    @Test
    fun testTooSlowAndTooFastClassification() {
        // 82 CPM -> TOO_SLOW
        val slowProc = CprSignalProcessor()
        var slowResult = slowProc.addAccelerometerSample(0f, 0f, g, 1_000_000_000L, 1000L)!!
        val slowFreq = 82.0 / 60.0
        for (i in 1..250) {
            val tMs = 1000L + i * 20L
            val tSec = (i * 20L) / 1000.0
            val z = g + (3.0 * sin(2.0 * PI * slowFreq * tSec)).toFloat()
            slowResult = slowProc.addAccelerometerSample(0f, 0f, z, tMs * 1_000_000L, tMs)!!
        }
        assertEquals(CprRhythmStatus.TOO_SLOW, slowResult.rhythmStatus)
        assertTrue(slowResult.currentCpm in 76..88)

        // 138 CPM -> TOO_FAST
        val fastProc = CprSignalProcessor()
        var fastResult = fastProc.addAccelerometerSample(0f, 0f, g, 1_000_000_000L, 1000L)!!
        val fastFreq = 138.0 / 60.0
        for (i in 1..250) {
            val tMs = 1000L + i * 20L
            val tSec = (i * 20L) / 1000.0
            val z = g + (3.0 * sin(2.0 * PI * fastFreq * tSec)).toFloat()
            fastResult = fastProc.addAccelerometerSample(0f, 0f, z, tMs * 1_000_000L, tMs)!!
        }
        assertEquals(CprRhythmStatus.TOO_FAST, fastResult.rhythmStatus)
        assertTrue(fastResult.currentCpm in 130..146)
    }

    @Test
    fun testIrregularRhythmDetection() {
        val processor = CprSignalProcessor()
        var tMs = 1000L
        // Emit uneven pulses at alternating intervals: 410ms, 920ms, 400ms, 940ms, 420ms
        val pulseOffsets = listOf(400L, 810L, 1730L, 2130L, 3070L, 3490L)
        var lastResult = processor.addAccelerometerSample(0f, 0f, g, tMs * 1_000_000L, tMs)!!

        for (step in 1..190) {
            tMs = 1000L + step * 20L
            val nearPulse = pulseOffsets.any { kotlin.math.abs((tMs - 1000L) - it) <= 25L }
            val z = if (nearPulse) g + 4.2f else g
            lastResult = processor.addAccelerometerSample(0f, 0f, z, tMs * 1_000_000L, tMs)!!
        }

        assertTrue("Irregular rhythm flag must be true", lastResult.isIrregular)
        assertEquals(CprRhythmStatus.IRREGULAR, lastResult.rhythmStatus)
    }

    @Test
    fun testPauseDetectionAfterCompressions() {
        val processor = CprSignalProcessor()
        val freqHz = 110.0 / 60.0
        for (i in 0..160) {
            val tMs = 1000L + i * 20L
            val z = g + (3.2 * sin(2.0 * PI * freqHz * (i * 20L / 1000.0))).toFloat()
            processor.addAccelerometerSample(0f, 0f, z, tMs * 1_000_000L, tMs)
        }

        // Advance 2.2 seconds with stationary phone (pause)
        val paused = processor.evaluatePauseAt(1000L + 160 * 20L + 2200L)
        assertTrue(paused.isPauseDetected)
        assertEquals(CprRhythmStatus.PAUSED_DETECTED, paused.rhythmStatus)
        assertEquals(0, paused.currentCpm)
    }

    @Test
    fun testRandomPhoneHandlingRejectedByGyroscope() {
        val processor = CprSignalProcessor()
        var lastResult = processor.addAccelerometerSample(0f, 0f, g, 1_000_000_000L, 1000L)!!

        // Simulate vigorous waving/rotating phone in hand (gyro = 4.2 rad/s > threshold 2.4 rad/s)
        for (i in 1..150) {
            val tMs = 1000L + i * 20L
            val tNs = tMs * 1_000_000L
            processor.updateGyroscope(2.8f, 2.5f, 1.9f, tNs)
            val z = g + (4.0 * sin(2.0 * PI * 1.8 * (i * 20L / 1000.0))).toFloat()
            lastResult = processor.addAccelerometerSample(1.5f, 1.2f, z, tNs, tMs)!!
        }

        assertEquals("Random rotational handling must not count CPR compressions", 0, lastResult.compressionCount)
        assertNotNull(lastResult.gyroStabilityNote)
    }

    @Test
    fun testInvalidAndAmbientNoiseSamplesIgnored() {
        val processor = CprSignalProcessor()
        assertNull(processor.addAccelerometerSample(Float.NaN, 0f, g, 1_000_000_000L, 1000L))
        assertNotNull(processor.addAccelerometerSample(0f, 0f, g, 1_000_000_000L, 1000L))
        assertNull(processor.addAccelerometerSample(0f, 0f, g, 1_000_000_000L, 1000L)) // duplicate timestamp

        var lastResult = processor.evaluatePauseAt(1020L)
        for (i in 1..120) {
            val tMs = 1020L + i * 20L
            val noise = 0.25f * sin(i * 0.5f)
            lastResult = processor.addAccelerometerSample(noise, noise, g + noise, tMs * 1_000_000L, tMs)!!
        }

        assertEquals(0, lastResult.compressionCount)
        assertEquals(CprRhythmStatus.WAITING_FOR_COMPRESSIONS, lastResult.rhythmStatus)
    }
}
