package com.resquex.app.cpr

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Real-time sensor signal processor for rhythmic CPR compression rate and consistency analysis.
 *
 * Processing pipeline:
 * 1. Validates finite, monotonic sensor timestamps.
 * 2. Separates gravity via adaptive exponential low-pass filter to obtain linear acceleration.
 * 3. Projects linear acceleration onto the normalized gravity axis so vertical compressions
 *    produce one distinct positive cycle per compression without frequency-doubling.
 * 4. Applies 3-tap moving-average smoothing to attenuate high-frequency MEMS jitter.
 * 5. Uses gyroscope angular speed (when available) to reject random phone handling/waving.
 * 6. Detects rhythmic peaks with adaptive envelope thresholding + 350 ms refractory guard,
 *    computes trimmed-mean CPM, Coefficient of Variation (CV) rhythm consistency, and pauses.
 *
 * Pure Kotlin (JVM unit-testable with zero fake/simulated internal values).
 */
class CprSignalProcessor {

    companion object {
        private const val GRAVITY_TAU_SEC = 0.35
        private const val WINDOW_MS = 4800L
        private const val MIN_PEAK_INTERVAL_MS = 350L     // ~171 CPM upper physiological bound
        private const val MAX_PEAK_INTERVAL_MS = 1350L    // ~44 CPM lower bound
        private const val PAUSE_TIMEOUT_MS = 1850L
        private const val MIN_DYNAMIC_AMPLITUDE_MS2 = 1.25
        private const val GYRO_UNSTABLE_THRESHOLD_RAD_S = 2.4
        private const val IRREGULAR_CV_THRESHOLD = 0.22
    }

    private data class EnvelopeSample(
        val timestampMs: Long,
        val value: Double,
        val isHandlingUnstable: Boolean
    )

    private val gravity = DoubleArray(3)
    private var gravityInitialized = false
    private var lastAccelNs = -1L

    private val smoothingRing = DoubleArray(3)
    private var smoothingCount = 0

    private val recentSamples = ArrayDeque<EnvelopeSample>(300)
    private val compressionTimestampsMs = ArrayDeque<Long>(32)

    private var lastPeakCandidateMs = -1L
    private var adaptivePeakEnvelope = MIN_DYNAMIC_AMPLITUDE_MS2
    private var totalCompressionCount = 0

    private var latestGyroAngularSpeed = 0.0
    private var latestGyroTimestampNs = -1L
    private var recentUnstableSamples = 0

    @Synchronized
    fun reset(keepCount: Boolean = false) {
        gravityInitialized = false
        lastAccelNs = -1L
        smoothingCount = 0
        recentSamples.clear()
        compressionTimestampsMs.clear()
        lastPeakCandidateMs = -1L
        adaptivePeakEnvelope = MIN_DYNAMIC_AMPLITUDE_MS2
        latestGyroAngularSpeed = 0.0
        latestGyroTimestampNs = -1L
        recentUnstableSamples = 0
        if (!keepCount) {
            totalCompressionCount = 0
        }
    }

    @Synchronized
    fun updateGyroscope(gx: Float, gy: Float, gz: Float, timestampNs: Long) {
        if (!gx.isFinite() || !gy.isFinite() || !gz.isFinite()) return
        if (timestampNs <= latestGyroTimestampNs) return
        latestGyroTimestampNs = timestampNs
        latestGyroAngularSpeed = sqrt((gx * gx + gy * gy + gz * gz).toDouble())
    }

    /**
     * Processes one live accelerometer sample (m/s^2) and returns updated real-time CPR analysis.
     */
    @Synchronized
    fun addAccelerometerSample(
        x: Float,
        y: Float,
        z: Float,
        timestampNs: Long,
        timestampMs: Long = timestampNs / 1_000_000L
    ): CprCompressionAnalysis? {
        if (!x.isFinite() || !y.isFinite() || !z.isFinite()) return null
        if (timestampNs <= lastAccelNs) return null

        val dtSec = if (lastAccelNs > 0L) {
            ((timestampNs - lastAccelNs) / 1_000_000_000.0).coerceIn(0.005, 0.25)
        } else {
            0.02
        }
        lastAccelNs = timestampNs

        val cx = x.toDouble().coerceIn(-150.0, 150.0)
        val cy = y.toDouble().coerceIn(-150.0, 150.0)
        val cz = z.toDouble().coerceIn(-150.0, 150.0)

        // 1. Adaptive LPF gravity estimation
        val alpha = GRAVITY_TAU_SEC / (GRAVITY_TAU_SEC + dtSec)
        if (!gravityInitialized) {
            gravity[0] = cx
            gravity[1] = cy
            gravity[2] = cz
            gravityInitialized = true
        } else {
            gravity[0] = alpha * gravity[0] + (1.0 - alpha) * cx
            gravity[1] = alpha * gravity[1] + (1.0 - alpha) * cy
            gravity[2] = alpha * gravity[2] + (1.0 - alpha) * cz
        }

        // 2. Linear acceleration projected onto normalized gravity axis (eliminates 2x freq doubling)
        val lx = cx - gravity[0]
        val ly = cy - gravity[1]
        val lz = cz - gravity[2]
        val gNorm = sqrt(gravity[0] * gravity[0] + gravity[1] * gravity[1] + gravity[2] * gravity[2])
        val verticalLinear = if (gNorm > 1.0) {
            (lx * gravity[0] + ly * gravity[1] + lz * gravity[2]) / gNorm
        } else {
            0.0
        }

        // 3. 3-tap moving average to suppress high-frequency MEMS noise
        smoothingRing[smoothingCount % 3] = verticalLinear
        smoothingCount++
        val smoothed = if (smoothingCount >= 3) {
            (smoothingRing[0] + smoothingRing[1] + smoothingRing[2]) / 3.0
        } else {
            verticalLinear
        }

        // 4. Gyroscope random handling / waving filter
        val gyroFresh = latestGyroTimestampNs > 0L && (timestampNs - latestGyroTimestampNs) in 0..400_000_000L
        val isHandlingUnstable = gyroFresh && latestGyroAngularSpeed >= GYRO_UNSTABLE_THRESHOLD_RAD_S
        if (isHandlingUnstable) {
            recentUnstableSamples = (recentUnstableSamples + 1).coerceAtMost(25)
        } else if (recentUnstableSamples > 0) {
            recentUnstableSamples--
        }

        // Decay adaptive peak envelope gradually so sensitivity adapts after loud bumps
        adaptivePeakEnvelope = maxOf(
            MIN_DYNAMIC_AMPLITUDE_MS2,
            adaptivePeakEnvelope * 0.992,
            abs(smoothed) * 0.85
        )

        if (recentSamples.size >= 300) {
            recentSamples.removeFirst()
        }
        recentSamples.addLast(EnvelopeSample(timestampMs, smoothed, isHandlingUnstable))

        // Prune samples & compression timestamps outside sliding window
        val cutoffMs = timestampMs - WINDOW_MS
        while (recentSamples.isNotEmpty() && recentSamples.first().timestampMs < cutoffMs) {
            recentSamples.removeFirst()
        }
        while (compressionTimestampsMs.isNotEmpty() && compressionTimestampsMs.first() < cutoffMs) {
            compressionTimestampsMs.removeFirst()
        }

        // 5. Peak detection on 3-sample local maximum when handling is steady
        val threshold = maxOf(MIN_DYNAMIC_AMPLITUDE_MS2, adaptivePeakEnvelope * 0.42)
        if (recentSamples.size >= 3) {
            val n = recentSamples.size
            val s0 = recentSamples[n - 3]
            val s1 = recentSamples[n - 2]
            val s2 = recentSamples[n - 1]

            if (!s1.isHandlingUnstable &&
                s1.value > threshold &&
                s1.value >= s0.value &&
                s1.value > s2.value
            ) {
                if (lastPeakCandidateMs < 0L || (s1.timestampMs - lastPeakCandidateMs) >= MIN_PEAK_INTERVAL_MS) {
                    lastPeakCandidateMs = s1.timestampMs
                    compressionTimestampsMs.addLast(s1.timestampMs)
                    totalCompressionCount++
                }
            }
        }

        val normalizedSignal = (abs(smoothed) / maxOf(4.0, adaptivePeakEnvelope)).toFloat().coerceIn(0f, 1f)
        return computeAnalysis(timestampMs, normalizedSignal)
    }

    /**
     * Evaluates pause state even if no new spikes have occurred recently.
     */
    @Synchronized
    fun evaluatePauseAt(nowMs: Long): CprCompressionAnalysis {
        val cutoffMs = nowMs - WINDOW_MS
        while (compressionTimestampsMs.isNotEmpty() && compressionTimestampsMs.first() < cutoffMs) {
            compressionTimestampsMs.removeFirst()
        }
        return computeAnalysis(nowMs, 0f)
    }

    private fun computeAnalysis(nowMs: Long, signalStrength: Float): CprCompressionAnalysis {
        val unstableNote = if (recentUnstableSamples >= 5) {
            "Excessive phone rotation detected — keep phone steady"
        } else {
            null
        }

        if (totalCompressionCount == 0 || lastPeakCandidateMs < 0L) {
            return CprCompressionAnalysis(
                currentCpm = 0,
                compressionCount = totalCompressionCount,
                rhythmStatus = CprRhythmStatus.WAITING_FOR_COMPRESSIONS,
                rhythmConsistencyPercent = 0,
                lastCompressionTimestampMs = 0L,
                isIrregular = false,
                isPauseDetected = false,
                signalStrength = signalStrength,
                gyroStabilityNote = unstableNote
            )
        }

        val sinceLastMs = nowMs - lastPeakCandidateMs
        if (sinceLastMs > PAUSE_TIMEOUT_MS) {
            return CprCompressionAnalysis(
                currentCpm = 0,
                compressionCount = totalCompressionCount,
                rhythmStatus = CprRhythmStatus.PAUSED_DETECTED,
                rhythmConsistencyPercent = 0,
                lastCompressionTimestampMs = lastPeakCandidateMs,
                isIrregular = false,
                isPauseDetected = true,
                signalStrength = signalStrength,
                gyroStabilityNote = unstableNote
            )
        }

        val validIntervals = mutableListOf<Double>()
        val times = compressionTimestampsMs.toList()
        for (i in 0 until times.size - 1) {
            val interval = (times[i + 1] - times[i]).toDouble()
            if (interval in MIN_PEAK_INTERVAL_MS.toDouble()..MAX_PEAK_INTERVAL_MS.toDouble()) {
                validIntervals.add(interval)
            }
        }

        if (validIntervals.size < 2) {
            return CprCompressionAnalysis(
                currentCpm = 0,
                compressionCount = totalCompressionCount,
                rhythmStatus = CprRhythmStatus.WAITING_FOR_COMPRESSIONS,
                rhythmConsistencyPercent = 0,
                lastCompressionTimestampMs = lastPeakCandidateMs,
                isIrregular = false,
                isPauseDetected = false,
                signalStrength = signalStrength,
                gyroStabilityNote = unstableNote
            )
        }

        // Median interval resists isolated dropped beats while tracking rate accurately
        val sortedIntervals = validIntervals.sorted()
        val medianIntervalMs = if (sortedIntervals.size % 2 == 1) {
            sortedIntervals[sortedIntervals.size / 2]
        } else {
            (sortedIntervals[sortedIntervals.size / 2 - 1] + sortedIntervals[sortedIntervals.size / 2]) / 2.0
        }

        val meanInterval = validIntervals.average()
        val stdDev = sqrt(validIntervals.sumOf { (it - meanInterval).pow(2) } / validIntervals.size)
        val cv = if (meanInterval > 0.0) stdDev / meanInterval else 1.0
        val consistencyPercent = ((1.0 - cv * 2.2) * 100.0).roundToInt().coerceIn(0, 100)

        val cpm = (60_000.0 / medianIntervalMs).roundToInt().coerceIn(0, 200)
        val isIrregular = cv > IRREGULAR_CV_THRESHOLD || recentUnstableSamples >= 8

        val status = when {
            isIrregular -> CprRhythmStatus.IRREGULAR
            cpm in CprConstants.TARGET_CPM_MIN..CprConstants.TARGET_CPM_MAX -> CprRhythmStatus.ON_TARGET
            cpm < CprConstants.TARGET_CPM_MIN -> CprRhythmStatus.TOO_SLOW
            else -> CprRhythmStatus.TOO_FAST
        }

        return CprCompressionAnalysis(
            currentCpm = cpm,
            compressionCount = totalCompressionCount,
            rhythmStatus = status,
            rhythmConsistencyPercent = consistencyPercent,
            lastCompressionTimestampMs = lastPeakCandidateMs,
            isIrregular = isIrregular,
            isPauseDetected = false,
            signalStrength = signalStrength,
            gyroStabilityNote = unstableNote
        )
    }
}
