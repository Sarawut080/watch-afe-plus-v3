package com.example.watchsepawv2.sensor

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.watchsepawv2.data.PreferenceRepository
import com.example.watchsepawv2.data.TelemetryRepository
import com.example.watchsepawv2.domain.PermissionPlan
import com.example.watchsepawv2.domain.SensorValidators

/**
 * อ่านชีพจร: คืนค่า true จาก [start] เฉพาะเมื่อลงทะเบียนสำเร็จจริง
 * (เดิมตั้ง isHrStarted = true แม้สิทธิ์ยังไม่ได้ ทำให้ชีพจรไม่ขึ้นตลอด)
 * และกรองค่า 0 / ไม่สัมผัสผิว ไม่ให้เขียนทับค่าจริง
 */
class HeartRateTracker(
    private val context: Context,
    private val prefs: PreferenceRepository
) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private var listening = false

    val isListening: Boolean get() = listening

    fun start(): Boolean {
        if (listening) return true
        if (!hasPermission()) return false
        val sensor = sensorManager.getDefaultSensor(Sensor.TYPE_HEART_RATE) ?: return false
        listening = sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_NORMAL)
        Log.i(TAG, "heart rate listening=$listening")
        return listening
    }

    private fun hasPermission(): Boolean {
        val granted = buildSet {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.BODY_SENSORS) ==
                PackageManager.PERMISSION_GRANTED
            ) add(PermissionPlan.BODY_SENSORS)
            if (ContextCompat.checkSelfPermission(context, PermissionPlan.READ_HEART_RATE) ==
                PackageManager.PERMISSION_GRANTED
            ) add(PermissionPlan.READ_HEART_RATE)
        }
        return PermissionPlan.hasHeartRatePermission(granted)
    }

    fun stop() {
        if (!listening) return
        sensorManager.unregisterListener(this)
        listening = false
        TelemetryRepository.update { it.copy(heartRateBpm = null, heartRateStatus = 0) }
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_HEART_RATE) return
        val reading = SensorValidators.validateHeartRate(
            event.values[0], event.accuracy, prefs.minHeartRate, prefs.maxHeartRate
        ) ?: return
        TelemetryRepository.update {
            it.copy(heartRateBpm = reading.bpm, heartRateStatus = reading.status)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private companion object {
        const val TAG = "HeartRateTracker"
    }
}
