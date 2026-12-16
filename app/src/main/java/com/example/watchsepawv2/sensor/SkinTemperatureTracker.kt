package com.example.watchsepawv2.sensor

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.watchsepawv2.data.PreferenceRepository
import com.example.watchsepawv2.data.TelemetryRepository
import com.example.watchsepawv2.domain.PermissionPlan
import com.example.watchsepawv2.domain.ReconnectBackoff
import com.example.watchsepawv2.domain.SensorValidators
import com.example.watchsepawv2.domain.SkinTempPolicy
import com.example.watchsepawv2.domain.SkinTrackerMode
import com.example.watchsepawv2.domain.TemperatureReading
import com.samsung.android.service.health.tracking.ConnectionListener
import com.samsung.android.service.health.tracking.HealthTracker
import com.samsung.android.service.health.tracking.HealthTrackerException
import com.samsung.android.service.health.tracking.HealthTrackingService
import com.samsung.android.service.health.tracking.data.DataPoint
import com.samsung.android.service.health.tracking.data.HealthTrackerType
import com.samsung.android.service.health.tracking.data.ValueKey

/**
 * อุณหภูมิผิวหนังผ่าน Samsung Health Sensor SDK:
 * - ตรวจสิทธิ์ตามเวอร์ชัน Android (API 36+ ต้องมี READ_SKIN_TEMPERATURE)
 * - วัดด่วนครั้งแรกด้วย SKIN_TEMPERATURE_ON_DEMAND เมื่อหน้าแอปเปิดอยู่ (~5–12 วินาที)
 * - สลับเป็น SKIN_TEMPERATURE_CONTINUOUS ทันทีหลังได้ค่าแรก/จอดับ/ครบ timeout 25 วินาที
 * - สั่ง flush() เมื่อเปิดหน้าจอหรือครบรอบ 60 วินาที เพื่อไม่ให้ข้อมูลค้างใน batch นาน 10 นาทีตอนจอดับ
 * เรียกเมธอดสาธารณะจาก Main Thread
 */
class SkinTemperatureTracker(
    private val context: Context,
    private val prefs: PreferenceRepository,
    private val onFirstReading: ((TemperatureReading) -> Unit)? = null
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val backoff = ReconnectBackoff()

    private var service: HealthTrackingService? = null
    private var tracker: HealthTracker? = null
    private var activeMode: SkinTrackerMode = SkinTrackerMode.NONE
    private var connected = false
    private var continuousSupported = false
    private var onDemandSupported = false
    private var wanted = false
    private var uiInForeground = false
    private var hasValidReading = false
    private var onDemandTimedOut = false
    private var lastFlushMs = 0L
    private var released = false

    private val reconnectRunnable = Runnable { connect() }
    private val onDemandTimeoutRunnable = Runnable {
        if (activeMode == SkinTrackerMode.ON_DEMAND) {
            Log.i(TAG, "on-demand timeout -> switching to continuous")
            onDemandTimedOut = true
            syncTracking()
        }
    }

    private val connectionListener = object : ConnectionListener {
        override fun onConnectionSuccess() {
            mainHandler.post {
                if (released) return@post
                Log.i(TAG, "connected")
                connected = true
                backoff.reset()
                val types = service?.trackingCapability?.supportHealthTrackerTypes.orEmpty()
                continuousSupported = types.contains(HealthTrackerType.SKIN_TEMPERATURE_CONTINUOUS)
                onDemandSupported = types.contains(HealthTrackerType.SKIN_TEMPERATURE_ON_DEMAND)
                if (!continuousSupported && !onDemandSupported) {
                    Log.w(TAG, "skin temperature not supported on this device")
                }
                syncTracking()
            }
        }

        override fun onConnectionEnded() {
            mainHandler.post {
                Log.i(TAG, "connection ended")
                handleDisconnect()
            }
        }

        override fun onConnectionFailed(e: HealthTrackerException) {
            mainHandler.post {
                Log.e(TAG, "connection failed: ${e.message}")
                handleDisconnect()
            }
        }
    }

    private val eventListener = object : HealthTracker.TrackerEventListener {
        override fun onDataReceived(list: List<DataPoint>) {
            mainHandler.post {
                if (released) return@post
                for (data in list) handleDataPoint(data)
            }
        }

        override fun onFlushCompleted() {
            Log.d(TAG, "flush completed")
        }

        override fun onError(error: HealthTracker.TrackerError) {
            mainHandler.post {
                Log.e(TAG, "tracker error ($activeMode): $error")
                if (activeMode == SkinTrackerMode.ON_DEMAND) {
                    onDemandTimedOut = true
                    syncTracking()
                }
            }
        }
    }

    /** ขอให้วัด (true) หรือหยุดวัด (false เช่น STATE_3_ALERT) */
    fun setWanted(value: Boolean) {
        wanted = value
        if (released) return
        if (!value) {
            hasValidReading = false
            onDemandTimedOut = false
            stopActiveTracker()
            TelemetryRepository.update { it.copy(skinTempC = null, skinTempStatus = 0) }
            return
        }
        if (service == null && hasPermission()) connect()
        syncTracking()
    }

    /** แจ้งสถานะหน้าจอหลัก (เปิด = วัดด่วนได้/สั่ง flush ทันที, ปิด = ห้ามค้าง ON_DEMAND ในพื้นหลัง) */
    fun setUiInForeground(inForeground: Boolean) {
        uiInForeground = inForeground
        if (released) return
        if (inForeground && !hasValidReading) {
            onDemandTimedOut = false
        }
        if (wanted && service == null && hasPermission()) connect()
        syncTracking()
        if (inForeground) {
            flushIfDue(force = true)
        }
    }

    /** เรียกเมื่อผู้ใช้เพิ่งกดอนุญาตสิทธิ์ใหม่ เพื่อเริ่มวัดทันทีโดยไม่ต้องเปิดแอปซ้ำ */
    fun onPermissionsUpdated() {
        if (released || !wanted) return
        if (service == null && hasPermission()) connect()
        syncTracking()
    }

    /** ดึงข้อมูลที่ค้างใน batch ของโหมด CONTINUOUS ออกมาทันทีเมื่อครบกำหนด */
    fun flushIfDue(force: Boolean, nowMs: Long = System.currentTimeMillis()) {
        if (released || !SkinTempPolicy.shouldFlush(activeMode, nowMs, lastFlushMs, force)) return
        val ok = try {
            tracker?.flush() == true
        } catch (e: Exception) {
            Log.w(TAG, "flush failed: ${e.message}")
            false
        }
        if (ok) lastFlushMs = nowMs
        Log.d(TAG, "flush requested (force=$force, ok=$ok)")
    }

    fun release() {
        released = true
        wanted = false
        mainHandler.removeCallbacks(reconnectRunnable)
        mainHandler.removeCallbacks(onDemandTimeoutRunnable)
        stopActiveTracker()
        TelemetryRepository.update { it.copy(skinTempC = null, skinTempStatus = 0) }
        disconnect()
    }

    private fun hasPermission(): Boolean {
        val granted = buildSet {
            if (ContextCompat.checkSelfPermission(context, PermissionPlan.BODY_SENSORS) ==
                PackageManager.PERMISSION_GRANTED
            ) add(PermissionPlan.BODY_SENSORS)
            if (ContextCompat.checkSelfPermission(context, PermissionPlan.READ_SKIN_TEMPERATURE) ==
                PackageManager.PERMISSION_GRANTED
            ) add(PermissionPlan.READ_SKIN_TEMPERATURE)
        }
        return PermissionPlan.hasSkinTemperaturePermission(Build.VERSION.SDK_INT, granted)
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
        mainHandler.removeCallbacks(onDemandTimeoutRunnable)
        activeMode = SkinTrackerMode.NONE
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
        val permGranted = hasPermission()
        if (wanted && !permGranted) {
            Log.d(TAG, "waiting for skin temperature permission")
        }
        val desired = SkinTempPolicy.desiredMode(
            wanted = wanted,
            connected = connected,
            hasPermission = permGranted,
            continuousSupported = continuousSupported,
            onDemandSupported = onDemandSupported,
            uiInForeground = uiInForeground,
            hasValidReading = hasValidReading,
            onDemandTimedOut = onDemandTimedOut
        )
        if (desired == activeMode) return

        stopActiveTracker()
        if (desired != SkinTrackerMode.NONE) {
            startMode(desired)
        }
    }

    private fun startMode(mode: SkinTrackerMode) {
        val svc = service ?: return
        val sdkType = when (mode) {
            SkinTrackerMode.ON_DEMAND -> HealthTrackerType.SKIN_TEMPERATURE_ON_DEMAND
            SkinTrackerMode.CONTINUOUS -> HealthTrackerType.SKIN_TEMPERATURE_CONTINUOUS
            SkinTrackerMode.NONE -> return
        }
        try {
            val t = svc.getHealthTracker(sdkType)
            t.setEventListener(eventListener)
            tracker = t
            activeMode = mode
            if (mode == SkinTrackerMode.ON_DEMAND) {
                mainHandler.removeCallbacks(onDemandTimeoutRunnable)
                mainHandler.postDelayed(onDemandTimeoutRunnable, SkinTempPolicy.ON_DEMAND_TIMEOUT_MS)
            } else {
                lastFlushMs = System.currentTimeMillis()
            }
            Log.i(TAG, "tracking started (mode=$mode)")
        } catch (e: Exception) {
            Log.e(TAG, "start $mode failed: ${e.message}")
            if (mode == SkinTrackerMode.ON_DEMAND) {
                onDemandTimedOut = true
                syncTracking()
            }
        }
    }

    private fun stopActiveTracker() {
        mainHandler.removeCallbacks(onDemandTimeoutRunnable)
        if (activeMode == SkinTrackerMode.NONE && tracker == null) return
        try { tracker?.unsetEventListener() } catch (_: Exception) {}
        tracker = null
        activeMode = SkinTrackerMode.NONE
    }

    private fun handleDataPoint(data: DataPoint) {
        try {
            val status = data.getValue(ValueKey.SkinTemperatureSet.STATUS)
            val temp = data.getValue(ValueKey.SkinTemperatureSet.OBJECT_TEMPERATURE)
            Log.d(TAG, "data temp=$temp status=$status mode=$activeMode")
            val reading = SensorValidators.validateSkinTemperature(temp, status, prefs.maxTemperature)
            if (reading == null) {
                // ON_DEMAND ส่งแค่จุดเดียวแล้วหยุด — ถ้าจุดแรกวัดไม่ติด ให้สลับไปรอใน CONTINUOUS ต่อ
                if (activeMode == SkinTrackerMode.ON_DEMAND) {
                    onDemandTimedOut = true
                    syncTracking()
                }
                return
            }
            val wasFirst = !hasValidReading
            hasValidReading = true
            TelemetryRepository.update {
                it.copy(skinTempC = reading.celsius, skinTempStatus = reading.status)
            }
            if (wasFirst) {
                onFirstReading?.invoke(reading)
            }
            if (activeMode == SkinTrackerMode.ON_DEMAND) {
                syncTracking()
            }
        } catch (e: Exception) {
            Log.e(TAG, "parse error: ${e.message}")
        }
    }

    private companion object {
        const val TAG = "SkinTempTracker"
    }
}
