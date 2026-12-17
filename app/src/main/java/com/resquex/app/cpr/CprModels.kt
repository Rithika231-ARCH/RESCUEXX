package com.resquex.app.cpr

/**
 * Domain models and constants for the RESQUE-X CPR Assistance Module.
 * Aligns with standard adult CPR guidance (100–120 compressions per minute)
 * while strictly avoiding unvalidated compression-depth claims.
 */
object CprConstants {
    const val TARGET_CPM_MIN = 100
    const val TARGET_CPM_MAX = 120
    const val DEFAULT_METRONOME_BPM = 110
    const val STANDARD_GRAVITY_MS2 = 9.81
}

enum class CprSessionState {
    IDLE,
    RUNNING,
    PAUSED,
    STOPPED
}

enum class CprRhythmStatus(val title: String, val guidance: String) {
    WAITING_FOR_COMPRESSIONS(
        title = "Waiting for Compressions",
        guidance = "Place phone flat nearby or follow the audio/visual beat (100–120 CPM)."
    ),
    ON_TARGET(
        title = "Good Rhythm (100–120 CPM)",
        guidance = "Maintain steady compressions and allow full chest recoil."
    ),
    TOO_SLOW(
        title = "Too Slow (< 100 CPM)",
        guidance = "Push slightly faster to match the 100–120 CPM metronome beat."
    ),
    TOO_FAST(
        title = "Too Fast (> 120 CPM)",
        guidance = "Slow down slightly so the chest can fully recoil between compressions."
    ),
    IRREGULAR(
        title = "Irregular Rhythm",
        guidance = "Keep even, consistent intervals and minimize phone movement."
    ),
    PAUSED_DETECTED(
        title = "Pause Detected",
        guidance = "Minimize interruptions — resume compressions if safe and trained."
    )
}

data class CprSensorAvailability(
    val hasAccelerometer: Boolean = false,
    val hasGyroscope: Boolean = false,
    val statusMessage: String = "Checking motion sensors..."
) {
    val isSensorDetectionAvailable: Boolean get() = hasAccelerometer
}

data class CprCompressionAnalysis(
    val currentCpm: Int = 0,
    val compressionCount: Int = 0,
    val rhythmStatus: CprRhythmStatus = CprRhythmStatus.WAITING_FOR_COMPRESSIONS,
    val rhythmConsistencyPercent: Int = 0,
    val lastCompressionTimestampMs: Long = 0L,
    val isIrregular: Boolean = false,
    val isPauseDetected: Boolean = false,
    val signalStrength: Float = 0f,
    val gyroStabilityNote: String? = null
)

data class CprGuidanceStep(
    val number: Int,
    val title: String,
    val detail: String
)

data class CprUiState(
    val sessionState: CprSessionState = CprSessionState.IDLE,
    val elapsedSeconds: Long = 0L,
    val metronomeEnabled: Boolean = true,
    val metronomeBpm: Int = CprConstants.DEFAULT_METRONOME_BPM,
    val metronomeBeatTick: Long = 0L,
    val isBeatFlash: Boolean = false,
    val audioFocusStatus: String = "Metronome ready (110 BPM)",
    val sensorAvailability: CprSensorAvailability = CprSensorAvailability(),
    val analysis: CprCompressionAnalysis = CprCompressionAnalysis(),
    val currentStepIndex: Int = 0
)
