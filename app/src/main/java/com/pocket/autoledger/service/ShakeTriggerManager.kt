package com.pocket.autoledger.service

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import kotlin.math.sqrt

/**
 * Lightweight optional Shake-to-OCR trigger (inspired by huiming-ledger / Within).
 * When enabled, shaking the phone on ANY obscure payment screen triggers instant
 * Accessibility screenshot + offline ML Kit OCR bookkeeping.
 */
class ShakeTriggerManager(
    context: Context,
    private val onShakeDetected: () -> Unit
) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val accelerometer = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    private var isRegistered = false
    private var lastTriggerMs = 0L
    private var shakeCount = 0
    private var lastShakeSpikeMs = 0L

    fun setEnabled(enabled: Boolean) {
        if (enabled && !isRegistered && accelerometer != null) {
            isRegistered = sensorManager?.registerListener(
                this,
                accelerometer,
                SensorManager.SENSOR_DELAY_NORMAL
            ) == true
        } else if (!enabled && isRegistered) {
            sensorManager?.unregisterListener(this)
            isRegistered = false
            shakeCount = 0
        }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (!isRegistered || event == null ||
            event.sensor.type != Sensor.TYPE_ACCELEROMETER || event.values.size < 3
        ) return
        val gx = event.values[0] / SensorManager.GRAVITY_EARTH
        val gy = event.values[1] / SensorManager.GRAVITY_EARTH
        val gz = event.values[2] / SensorManager.GRAVITY_EARTH
        val gForce = sqrt(gx * gx + gy * gy + gz * gz)
        val now = SystemClock.elapsedRealtime()

        if (lastTriggerMs != 0L && now - lastTriggerMs < 3_500L) return
        if (shakeCount != 0 && now - lastShakeSpikeMs > 650L) shakeCount = 0

        when (shakeCount) {
            0 -> if (gForce > 2.55f) {
                lastShakeSpikeMs = now
                shakeCount = 1
            }
            1 -> if (gForce < 1.55f) shakeCount = 2
            2 -> if (gForce > 2.55f) {
                shakeCount = 0
                lastTriggerMs = now
                onShakeDetected()
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
