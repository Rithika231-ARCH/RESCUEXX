package com.resquex.app.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.resquex.app.cpr.CprCompressionAnalysis
import com.resquex.app.cpr.CprConstants
import com.resquex.app.cpr.CprGuidanceStep
import com.resquex.app.cpr.CprMetronomeEngine
import com.resquex.app.cpr.CprSensorManager
import com.resquex.app.cpr.CprSessionState
import com.resquex.app.cpr.CprUiState
import com.resquex.app.emergency.EmergencyDetectionCoordinator
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Lifecycle-aware ViewModel for the RESQUE-X CPR Assistance Module.
 * Survives configuration changes (screen rotation), coordinates sensors + audio metronome,
 * prevents false auto-SOS triggers during CPR, and releases hardware resources on stop.
 */
class CprViewModel(application: Application) : AndroidViewModel(application) {

    private val coordinator = EmergencyDetectionCoordinator.getInstance(application)

    private val _uiState = MutableStateFlow(CprUiState())
    val uiState: StateFlow<CprUiState> = _uiState.asStateFlow()

    val adultCprSteps: List<CprGuidanceStep> = listOf(
        CprGuidanceStep(
            number = 1,
            title = "Ensure Safety & Check Response",
            detail = "Check that the area is safe. Tap shoulders firmly and shout 'Are you okay?' Watch chest for normal breathing (max 10 seconds)."
        ),
        CprGuidanceStep(
            number = 2,
            title = "Call 112 / 911 & Get an AED",
            detail = "If unresponsive and not breathing normally (or only gasping), call emergency services immediately (use speakerphone) and send someone for an AED."
        ),
        CprGuidanceStep(
            number = 3,
            title = "Position Hands on Center of Chest",
            detail = "Kneel beside the person on a firm surface. Place heel of one hand on the center of the chest (lower half of breastbone) and interlock your other hand on top."
        ),
        CprGuidanceStep(
            number = 4,
            title = "Push Hard & Fast (100–120/min)",
            detail = "Keep arms straight, press down firmly to the metronome beat (100–120 compressions/min), and allow the chest to fully recoil between compressions."
        ),
        CprGuidanceStep(
            number = 5,
            title = "Use AED As Soon As Available",
            detail = "Turn on the AED immediately when it arrives, attach the pads as illustrated, and follow its voice prompts without unnecessary pauses."
        )
    )

    private val sensorManager = CprSensorManager(application) { analysis ->
        _uiState.update { it.copy(analysis = analysis) }
    }

    private val metronome = CprMetronomeEngine(
        context = application,
        onBeat = { tick ->
            _uiState.update { it.copy(metronomeBeatTick = tick, isBeatFlash = true) }
            viewModelScope.launch {
                delay(140L)
                _uiState.update { current ->
                    if (current.metronomeBeatTick == tick) current.copy(isBeatFlash = false) else current
                }
            }
        },
        onAudioFocusStatusChanged = { status ->
            _uiState.update { it.copy(audioFocusStatus = status) }
        }
    )

    private var timerJob: Job? = null

    init {
        val availability = sensorManager.queryAvailability()
        _uiState.update { it.copy(sensorAvailability = availability) }
    }

    fun startSession() {
        val current = _uiState.value.sessionState
        if (current == CprSessionState.RUNNING) return

        val isFreshStart = (current == CprSessionState.IDLE || current == CprSessionState.STOPPED)
        coordinator.setCprSessionActive(true)

        val availability = sensorManager.start(resetCount = isFreshStart)
        metronome.setBpm(_uiState.value.metronomeBpm)
        metronome.setAudioEnabled(_uiState.value.metronomeEnabled)
        metronome.start()

        _uiState.update { state ->
            state.copy(
                sessionState = CprSessionState.RUNNING,
                elapsedSeconds = if (isFreshStart) 0L else state.elapsedSeconds,
                analysis = if (isFreshStart) CprCompressionAnalysis() else state.analysis,
                sensorAvailability = availability
            )
        }
        startTimerLoop()
    }

    fun pauseSession() {
        if (_uiState.value.sessionState != CprSessionState.RUNNING) return
        timerJob?.cancel()
        timerJob = null
        sensorManager.stop()
        metronome.stop()
        coordinator.setCprSessionActive(false)
        _uiState.update { it.copy(sessionState = CprSessionState.PAUSED, isBeatFlash = false) }
    }

    fun resumeSession() {
        if (_uiState.value.sessionState != CprSessionState.PAUSED) return
        startSession()
    }

    fun stopSession() {
        timerJob?.cancel()
        timerJob = null
        sensorManager.stop()
        metronome.stop()
        coordinator.setCprSessionActive(false)
        _uiState.update {
            it.copy(
                sessionState = CprSessionState.STOPPED,
                isBeatFlash = false
            )
        }
    }

    fun resetSession() {
        stopSession()
        _uiState.update {
            it.copy(
                sessionState = CprSessionState.IDLE,
                elapsedSeconds = 0L,
                metronomeBeatTick = 0L,
                analysis = CprCompressionAnalysis(),
                audioFocusStatus = "Metronome ready (${it.metronomeBpm} BPM)"
            )
        }
    }

    fun setMetronomeEnabled(enabled: Boolean) {
        metronome.setAudioEnabled(enabled)
        _uiState.update {
            it.copy(
                metronomeEnabled = enabled,
                audioFocusStatus = if (enabled) {
                    "Metronome audio active (${it.metronomeBpm} BPM)"
                } else {
                    "Visual beat only (${it.metronomeBpm} BPM muted)"
                }
            )
        }
    }

    fun setMetronomeBpm(bpm: Int) {
        val clamped = bpm.coerceIn(CprConstants.TARGET_CPM_MIN, CprConstants.TARGET_CPM_MAX)
        metronome.setBpm(clamped)
        _uiState.update { it.copy(metronomeBpm = clamped) }
    }

    fun selectStep(index: Int) {
        _uiState.update { it.copy(currentStepIndex = index.coerceIn(0, adultCprSteps.lastIndex)) }
    }

    /**
     * Safely pauses sensors and audio when the app moves into background, preserving session
     * timer & compression count so the user can immediately resume when returning.
     */
    fun onAppBackgrounded() {
        if (_uiState.value.sessionState == CprSessionState.RUNNING) {
            pauseSession()
        }
    }

    private fun startTimerLoop() {
        timerJob?.cancel()
        timerJob = viewModelScope.launch {
            while (isActive && _uiState.value.sessionState == CprSessionState.RUNNING) {
                delay(1000L)
                _uiState.update { it.copy(elapsedSeconds = it.elapsedSeconds + 1L) }
                sensorManager.refreshPauseState()
            }
        }
    }

    override fun onCleared() {
        timerJob?.cancel()
        sensorManager.stop()
        metronome.release()
        coordinator.setCprSessionActive(false)
        super.onCleared()
    }
}
