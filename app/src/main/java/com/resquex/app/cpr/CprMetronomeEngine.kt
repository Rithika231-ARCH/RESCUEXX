package com.resquex.app.cpr

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin

/**
 * Precision CPR audio/visual metronome using PCM AudioTrack synthesis and proper AudioFocus handling.
 * Never interrupts emergency phone calls (automatically ducks/pauses on audio focus loss).
 */
class CprMetronomeEngine(
    context: Context,
    private val onBeat: (Long) -> Unit,
    private val onAudioFocusStatusChanged: (String) -> Unit
) {
    companion object {
        private const val TAG = "CprMetronomeEngine"
        private const val SAMPLE_RATE = 22050
        private const val TONE_DURATION_MS = 38
    }

    private val audioManager =
        context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var beatJob: Job? = null
    private var audioTrack: AudioTrack? = null
    private var focusRequest: AudioFocusRequest? = null

    private val beatPcmBuffer: ShortArray = synthesizeTonePcm(freqHz = 920.0)

    @Volatile private var currentBpm: Int = CprConstants.DEFAULT_METRONOME_BPM
    @Volatile private var isAudioEnabled: Boolean = true
    @Volatile private var hasAudioFocus: Boolean = false
    @Volatile private var isRunning: Boolean = false
    private var beatCounter: Long = 0L

    private val audioFocusListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                hasAudioFocus = false
                onAudioFocusStatusChanged("Audio paused for active call/system audio")
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                audioTrack?.setVolume(0.25f)
                onAudioFocusStatusChanged("Audio ducked for system announcement")
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                hasAudioFocus = true
                audioTrack?.setVolume(1.0f)
                onAudioFocusStatusChanged(if (isAudioEnabled) "Metronome audio active ($currentBpm BPM)" else "Visual beat only (muted)")
            }
        }
    }

    fun setBpm(bpm: Int) {
        currentBpm = bpm.coerceIn(CprConstants.TARGET_CPM_MIN, CprConstants.TARGET_CPM_MAX)
        if (isRunning) {
            onAudioFocusStatusChanged(
                when {
                    !isAudioEnabled -> "Visual beat only ($currentBpm BPM muted)"
                    !hasAudioFocus -> "Audio paused for active call/system audio"
                    else -> "Metronome audio active ($currentBpm BPM)"
                }
            )
        }
    }

    fun setAudioEnabled(enabled: Boolean) {
        isAudioEnabled = enabled
        if (isRunning) {
            if (enabled && !hasAudioFocus) {
                requestFocus()
            } else if (!enabled) {
                abandonFocus()
            }
            onAudioFocusStatusChanged(
                if (enabled) "Metronome audio active ($currentBpm BPM)" else "Visual beat only ($currentBpm BPM muted)"
            )
        }
    }

    fun start() {
        if (isRunning) return
        isRunning = true
        beatCounter = 0L
        initAudioTrack()
        if (isAudioEnabled) {
            requestFocus()
        } else {
            onAudioFocusStatusChanged("Visual beat only ($currentBpm BPM muted)")
        }

        beatJob?.cancel()
        beatJob = scope.launch {
            var nextBeatAtMs = SystemClock.elapsedRealtime()
            while (isActive && isRunning) {
                beatCounter++
                onBeat(beatCounter)

                if (isAudioEnabled && hasAudioFocus) {
                    playClickSound()
                }

                val intervalMs = (60_000.0 / currentBpm).toLong()
                nextBeatAtMs += intervalMs
                val sleepMs = (nextBeatAtMs - SystemClock.elapsedRealtime()).coerceAtLeast(10L)
                delay(sleepMs)
            }
        }
    }

    fun stop() {
        isRunning = false
        beatJob?.cancel()
        beatJob = null
        abandonFocus()
        releaseAudioTrack()
        onAudioFocusStatusChanged("Metronome stopped")
    }

    fun release() {
        stop()
    }

    private fun initAudioTrack() {
        if (audioTrack != null) return
        try {
            val minBuf = AudioTrack.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            val bufferBytes = maxOf(minBuf, beatPcmBuffer.size * 2)
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()

            audioTrack = AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(format)
                .setBufferSizeInBytes(bufferBytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
                .apply { play() }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to initialize AudioTrack metronome: ${e.message}")
            audioTrack = null
        }
    }

    private fun playClickSound() {
        try {
            audioTrack?.write(beatPcmBuffer, 0, beatPcmBuffer.size)
        } catch (e: Exception) {
            Log.w(TAG, "AudioTrack write error: ${e.message}")
        }
    }

    private fun releaseAudioTrack() {
        try {
            audioTrack?.pause()
            audioTrack?.flush()
            audioTrack?.release()
        } catch (_: Exception) {
        } finally {
            audioTrack = null
        }
    }

    private fun requestFocus() {
        val am = audioManager ?: run {
            hasAudioFocus = true
            return
        }
        val granted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setOnAudioFocusChangeListener(audioFocusListener)
                .build()
            focusRequest = req
            am.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } else {
            @Suppress("DEPRECATION")
            am.requestAudioFocus(
                audioFocusListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
            ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
        hasAudioFocus = granted
        onAudioFocusStatusChanged(
            if (granted) "Metronome audio active ($currentBpm BPM)"
            else "Audio focus unavailable — visual beat active"
        )
    }

    private fun abandonFocus() {
        val am = audioManager ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                focusRequest?.let { am.abandonAudioFocusRequest(it) }
            } else {
                @Suppress("DEPRECATION")
                am.abandonAudioFocus(audioFocusListener)
            }
        } catch (_: Exception) {
        } finally {
            hasAudioFocus = false
            focusRequest = null
        }
    }

    private fun synthesizeTonePcm(freqHz: Double): ShortArray {
        val count = (SAMPLE_RATE * TONE_DURATION_MS) / 1000
        val samples = ShortArray(count)
        for (i in 0 until count) {
            val progress = i.toDouble() / count
            // Smooth attack/decay envelope to avoid speaker pop
            val env = sin(PI * progress)
            val wave = sin(2.0 * PI * freqHz * i / SAMPLE_RATE)
            samples[i] = (wave * env * 0.75 * Short.MAX_VALUE).toInt().toShort()
        }
        return samples
    }
}
