package com.resquex.app.cpr

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import android.util.Log

/**
 * Manages dedicated accelerometer + optional gyroscope streams on a background HandlerThread
 * during active CPR sessions, safely handling unavailable sensors and lifecycle cleanup.
 */
class CprSensorManager(
    context: Context,
    private val onAnalysisUpdated: (CprCompressionAnalysis) -> Unit
) : SensorEventListener {

    companion object {
        private const val TAG = "CprSensorManager"
        private const val SAMPLING_PERIOD_US = 20_000 // ~50 Hz for responsive 100-120 CPM resolution
    }

    private val sensorManager =
        context.applicationContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val accelerometer: Sensor? = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val gyroscope: Sensor? = sensorManager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)

    private val processor = CprSignalProcessor()
    private var sensorThread: HandlerThread? = null
    private var sensorHandler: Handler? = null

    @Volatile private var isListening = false
    @Volatile private var lastPublishWallMs = 0L

    fun queryAvailability(): CprSensorAvailability {
        val hasAccel = accelerometer != null
        val hasGyro = gyroscope != null
        val msg = when {
            hasAccel && hasGyro -> "Accelerometer + Gyroscope ready"
            hasAccel -> "Accelerometer ready (no gyroscope — handling filter limited)"
            else -> "Accelerometer unavailable — audio/visual metronome active"
        }
        return CprSensorAvailability(
            hasAccelerometer = hasAccel,
            hasGyroscope = hasGyro,
            statusMessage = msg
        )
    }

    fun start(resetCount: Boolean): CprSensorAvailability {
        val availability = queryAvailability()
        if (resetCount) {
            processor.reset(keepCount = false)
        } else {
            processor.reset(keepCount = true)
        }

        if (!availability.hasAccelerometer || sensorManager == null) {
            return availability
        }
        if (isListening) return availability

        startThread()
        val accelOk = sensorManager.registerListener(
            this,
            accelerometer,
            SAMPLING_PERIOD_US,
            0,
            sensorHandler
        )
        gyroscope?.let {
            sensorManager.registerListener(this, it, SAMPLING_PERIOD_US, 0, sensorHandler)
        }

        isListening = accelOk
        if (!accelOk) {
            stopThread()
            return availability.copy(
                hasAccelerometer = false,
                statusMessage = "Unable to access accelerometer — metronome active"
            )
        }
        Log.i(TAG, "CPR sensor monitoring started (gyro=${availability.hasGyroscope})")
        return availability
    }

    fun stop() {
        if (!isListening) return
        isListening = false
        try {
            sensorManager?.unregisterListener(this)
        } catch (e: Exception) {
            Log.w(TAG, "Error unregistering CPR sensor listener", e)
        }
        stopThread()
        Log.i(TAG, "CPR sensor monitoring stopped")
    }

    fun refreshPauseState() {
        if (!isListening) return
        val analysis = processor.evaluatePauseAt(System.currentTimeMillis())
        onAnalysisUpdated(analysis)
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (!isListening || event == null || event.values.size < 3) return

        when (event.sensor.type) {
            Sensor.TYPE_GYROSCOPE -> {
                processor.updateGyroscope(
                    event.values[0],
                    event.values[1],
                    event.values[2],
                    event.timestamp
                )
            }
            Sensor.TYPE_ACCELEROMETER -> {
                val nowWallMs = System.currentTimeMillis()
                val analysis = processor.addAccelerometerSample(
                    x = event.values[0],
                    y = event.values[1],
                    z = event.values[2],
                    timestampNs = event.timestamp,
                    timestampMs = nowWallMs
                ) ?: return

                if ((nowWallMs - lastPublishWallMs) >= 100L || analysis.compressionCount > 0) {
                    lastPublishWallMs = nowWallMs
                    onAnalysisUpdated(analysis)
                }
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        // Handled gracefully without interrupting metronome/UI
    }

    private fun startThread() {
        if (sensorThread != null) return
        sensorThread = HandlerThread("ResqueXCprSensorThread").apply { start() }
        sensorHandler = Handler(sensorThread!!.looper)
    }

    private fun stopThread() {
        sensorThread?.quitSafely()
        try {
            sensorThread?.join(350)
        } catch (_: InterruptedException) {
        }
        sensorThread = null
        sensorHandler = null
    }
}
