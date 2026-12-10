package com.example.watchsepawv2.sensor

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import com.example.watchsepawv2.data.TelemetryRepository
import com.example.watchsepawv2.domain.FallDetectionEngine
import com.example.watchsepawv2.domain.FallEvent
import com.example.watchsepawv2.domain.ImuWindowAssembler

/**
 * เซ็นเซอร์ Accelerometer + Gyroscope ชุดเดียวบน HandlerThread เดียว (ไม่อยู่บน Main Thread)
 * ป้อนทั้ง LAT window และ FallDetectionEngine (เมื่อเปิดโหมด AFE Plus)
 *
 * ใช้ hardware FIFO batching ([maxReportLatencyUs]) ลดการปลุก CPU
 */
class ImuSensorManager(
    context: Context,
    private val onLatWindow: (FloatArray) -> Unit,
    private val onFall: (FallEvent) -> Unit
) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val gyroscope = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)

    private val fallEngine = FallDetectionEngine()
    private val assembler = ImuWindowAssembler(onWindow = { onLatWindow(it) })

    private var thread: HandlerThread? = null
    private var handler: Handler? = null

    @Volatile private var fallDetectionEnabled = false
    @Volatile private var running = false

    val isRunning: Boolean get() = running

    /** เปิด/ปิดการตรวจจับการล้มเอง (เฉพาะโหมด AFE Plus) — ทำงานบนเธรดเซ็นเซอร์ */
    fun setFallDetectionEnabled(enabled: Boolean) {
        fallDetectionEnabled = enabled
        handler?.post { fallEngine.reset() }
    }

    fun start() {
        if (running) return
        if (accelerometer == null || gyroscope == null) {
            Log.e(TAG, "Accelerometer/Gyroscope not available")
            return
        }
        val t = HandlerThread("imu-sensor-thread", android.os.Process.THREAD_PRIORITY_MORE_FAVORABLE).also { it.start() }
        val h = Handler(t.looper)
        thread = t
        handler = h
        sensorManager.registerListener(this, accelerometer, SAMPLING_US, MAX_REPORT_LATENCY_US, h)
        sensorManager.registerListener(this, gyroscope, SAMPLING_US, MAX_REPORT_LATENCY_US, h)
        running = true
        Log.i(TAG, "IMU started")
    }

    fun stop() {
        if (!running) return
        sensorManager.unregisterListener(this)
        thread?.let {
            it.quitSafely()
            try { it.join(500) } catch (_: InterruptedException) {}
        }
        thread = null
        handler = null
        running = false
        Log.i(TAG, "IMU stopped")
    }

    override fun onSensorChanged(event: SensorEvent) {
        val v = event.values
        val tsNs = event.timestamp
        val imu = TelemetryRepository.latestImu
        when (event.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> {
                imu[0] = v[0]; imu[1] = v[1]; imu[2] = v[2]
                assembler.onAccel(tsNs, v[0], v[1], v[2])
                if (fallDetectionEnabled) fallEngine.onAccel(tsNs / 1_000_000L, v[0], v[1], v[2])?.let(onFall)
            }
            Sensor.TYPE_GYROSCOPE -> {
                imu[3] = v[0]; imu[4] = v[1]; imu[5] = v[2]
                assembler.onGyro(tsNs, v[0], v[1], v[2])
                if (fallDetectionEnabled) fallEngine.onGyro(tsNs / 1_000_000L, v[0], v[1], v[2])?.let(onFall)
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private companion object {
        const val TAG = "ImuSensor"
        const val SAMPLING_US = 20_000          // 50 Hz
        const val MAX_REPORT_LATENCY_US = 200_000 // batch ≤ 200 ms
    }
}
