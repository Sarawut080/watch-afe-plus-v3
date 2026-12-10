package com.example.watchsepawv2.sensor

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.example.watchsepawv2.data.PreferenceRepository
import com.example.watchsepawv2.data.TelemetryRepository
import com.example.watchsepawv2.domain.ReconnectBackoff
import com.example.watchsepawv2.domain.SensorValidators
import com.samsung.android.service.health.tracking.ConnectionListener
import com.samsung.android.service.health.tracking.HealthTracker
import com.samsung.android.service.health.tracking.HealthTrackerException
import com.samsung.android.service.health.tracking.HealthTrackingService
import com.samsung.android.service.health.tracking.data.DataPoint
import com.samsung.android.service.health.tracking.data.HealthTrackerType
import com.samsung.android.service.health.tracking.data.ValueKey

/**
 * อุณหภูมิผิวหนังผ่าน Samsung Health Sensor SDK — รวมการเชื่อมต่อ + ตัวอ่านไว้ที่เดียว
 * - เชื่อมต่อใหม่อัตโนมัติด้วย exponential backoff เมื่อ service หลุด/ล้มเหลว
 * - กรองค่าที่วัดไม่สำเร็จ/นอกช่วงก่อนบันทึก
 * เรียกทุกเมธอดจาก Main Thread
 */
class SkinTemperatureTracker(
    private val context: Context,
    private val prefs: PreferenceRepository
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val backoff = ReconnectBackoff()

    private var service: HealthTrackingService? = null
    private var tracker: HealthTracker? = null
    private var connected = false
    private var supported = false
    private var wanted = false
    private var tracking = false
    private var released = false

    private val reconnectRunnable = Runnable { connect() }

    private val connectionListener = object : ConnectionListener {
        override fun onConnectionSuccess() {
            Log.i(TAG, "connected")
            connected = true
            backoff.reset()
            supported = service?.trackingCapability?.supportHealthTrackerTypes
                ?.contains(HealthTrackerType.SKIN_TEMPERATURE_CONTINUOUS) == true
            if (!supported) Log.w(TAG, "skin temperature not supported on this device")
            syncTracking()
        }

        override fun onConnectionEnded() {
            Log.i(TAG, "connection ended")
            handleDisconnect()
        }

        override fun onConnectionFailed(e: HealthTrackerException) {
            Log.e(TAG, "connection failed: ${e.message}")
            handleDisconnect()
        }
    }

    private val eventListener = object : HealthTracker.TrackerEventListener {
        override fun onDataReceived(list: List<DataPoint>) {
            for (data in list) handleDataPoint(data)
        }

        override fun onFlushCompleted() {}

        override fun onError(error: HealthTracker.TrackerError) {
            Log.e(TAG, "tracker error: $error")
        }
    }

    /** ขอให้วัด (true) หรือหยุดวัด (false) — เชื่อมต่อให้เองถ้ายังไม่เชื่อม */
    fun setWanted(value: Boolean) {
        wanted = value
        if (released) return
        if (value && service == null) connect()
        syncTracking()
    }

    fun release() {
        released = true
        wanted = false
        mainHandler.removeCallbacks(reconnectRunnable)
        stopTracking()
        disconnect()
    }

    private fun connect() {
        if (released || service != null) return
        try {
            service = HealthTrackingService(connectionListener, context).also { it.connectService() }
        } catch (e: Exception) {
            Log.e(TAG, "connectService threw: ${e.message}")
            service = null
            scheduleReconnect()
        }
    }

    private fun disconnect() {
        try { service?.disconnectService() } catch (_: Exception) {}
        service = null
        connected = false
    }

    private fun handleDisconnect() {
        tracking = false
        tracker = null
        disconnect()
        scheduleReconnect()
    }

    private fun scheduleReconnect() {
        if (released || !wanted) return
        val delayMs = backoff.next()
        Log.i(TAG, "reconnect in ${delayMs}ms")
        mainHandler.removeCallbacks(reconnectRunnable)
        mainHandler.postDelayed(reconnectRunnable, delayMs)
    }

    private fun syncTracking() {
        if (wanted && connected && supported) startTracking() else stopTracking()
    }

    private fun startTracking() {
        if (tracking) return
        val svc = service ?: return
        try {
            val t = svc.getHealthTracker(HealthTrackerType.SKIN_TEMPERATURE_CONTINUOUS)
            t.setEventListener(eventListener)
            tracker = t
            tracking = true
            Log.i(TAG, "tracking started")
        } catch (e: Exception) {
            Log.e(TAG, "start failed: ${e.message}")
        }
    }

    private fun stopTracking() {
        if (!tracking) return
        try { tracker?.unsetEventListener() } catch (_: Exception) {}
        tracker = null
        tracking = false
        TelemetryRepository.update { it.copy(skinTempC = null, skinTempStatus = 0) }
    }

    private fun handleDataPoint(data: DataPoint) {
        try {
            val status = data.getValue(ValueKey.SkinTemperatureSet.STATUS)
            val temp = data.getValue(ValueKey.SkinTemperatureSet.OBJECT_TEMPERATURE)
            val reading = SensorValidators.validateSkinTemperature(temp, status, prefs.maxTemperature)
                ?: return
            TelemetryRepository.update {
                it.copy(skinTempC = reading.celsius, skinTempStatus = reading.status)
            }
        } catch (e: Exception) {
            Log.e(TAG, "parse error: ${e.message}")
        }
    }

    private companion object {
        const val TAG = "SkinTempTracker"
    }
}
