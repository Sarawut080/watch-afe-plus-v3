package com.example.watchsepawv2.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.watchsepawv2.data.AfeApiClient
import com.example.watchsepawv2.data.AlertAudioManager
import com.example.watchsepawv2.data.ApiPayloads
import com.example.watchsepawv2.data.LoginResponseParser
import com.example.watchsepawv2.data.PreferenceRepository
import com.example.watchsepawv2.data.TelemetryRepository
import com.example.watchsepawv2.domain.AfeControlState
import com.example.watchsepawv2.domain.AfeStateController
import com.example.watchsepawv2.domain.ConfigSyncPolicy
import com.example.watchsepawv2.domain.DistanceCalculator
import com.example.watchsepawv2.domain.FallEvent
import com.example.watchsepawv2.domain.LatTriggerBuffer
import com.example.watchsepawv2.domain.PermissionPlan
import com.example.watchsepawv2.domain.UploadPolicy
import com.example.watchsepawv2.presentation.FallAlertNotifier
import com.example.watchsepawv2.sensor.HeartRateTracker
import com.example.watchsepawv2.sensor.ImuSensorManager
import com.example.watchsepawv2.sensor.LatInferenceEngine
import com.example.watchsepawv2.sensor.LocationTracker
import com.example.watchsepawv2.sensor.SkinTemperatureTracker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Foreground service ที่ทำหน้าที่ "ประสานงาน" เท่านั้น — ตรรกะอยู่ใน domain/ และ sensor/
 * ทำงานบน Main thread (เบา) ยกเว้นเซ็นเซอร์ IMU/LAT ที่อยู่บน HandlerThread ของตัวเอง
 */
class BackgroundService : Service() {

    companion object {
        const val ACTION_SET_FALL_MODE = "ACTION_SET_FALL_MODE"
        const val ACTION_PERMISSIONS_UPDATED = "ACTION_PERMISSIONS_UPDATED"
        const val ACTION_SYNC_CONFIG = "ACTION_SYNC_CONFIG"
        private const val TAG = "BackgroundService"
        private const val CHANNEL_ID = "GPS_Tracking_Channel"
        private const val NOTIFICATION_ID = 1
        private const val SYNC_INTERVAL_MS = 10_000L
        private const val GPS_STATE_2_INTERVAL_MS = 3 * 60 * 1000L
        private const val GPS_STATE_3_INTERVAL_MS = 3 * 1000L

        fun start(context: Context, action: String? = null) {
            val intent = Intent(context, BackgroundService::class.java).apply { this.action = action }
            ContextCompat.startForegroundService(context, intent)
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var syncJob: Job? = null

    private lateinit var prefs: PreferenceRepository
    private lateinit var audio: AlertAudioManager
    private lateinit var locationTracker: LocationTracker
    private lateinit var heartRateTracker: HeartRateTracker
    private lateinit var skinTracker: SkinTemperatureTracker
    private lateinit var imu: ImuSensorManager
    private var latEngine: LatInferenceEngine? = null

    private val afe = AfeStateController()
    private val latTrigger = LatTriggerBuffer()
    private var vitalsEnabled = false
    private var firstLocationSent = false
    private var lastLocationSentMs = 0L
    private var lastConfigSyncMs = 0L
    private var isSyncingConfig = false
    private var created = false

    override fun onCreate() {
        super.onCreate()
        prefs = PreferenceRepository(this)
        if (!enterForeground()) {
            stopSelf()
            return
        }
        audio = AlertAudioManager(this)
        locationTracker = LocationTracker(this) { lat, lon -> onLocation(lat, lon) }
        heartRateTracker = HeartRateTracker(this, prefs)
        skinTracker = SkinTemperatureTracker(this, prefs)
        latEngine = try {
            LatInferenceEngine(this)
        } catch (e: Exception) {
            Log.e(TAG, "LAT model init failed: ${e.message}")
            null
        }
        imu = ImuSensorManager(this, onLatWindow = ::onLatWindow, onFall = ::onFallFromSensorThread)
        created = true

        applyFallMode()
        imu.start()
        startPermittedSensors()
        reevaluate()
        syncSafeZoneIfDue(force = true)
        startSyncLoop()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!created) return START_NOT_STICKY
        when (intent?.action) {
            ACTION_SET_FALL_MODE -> applyFallMode()
            ACTION_PERMISSIONS_UPDATED -> {
                startPermittedSensors()
                reevaluate()
            }
            ACTION_SYNC_CONFIG -> syncSafeZoneIfDue(force = true)
        }
        return START_STICKY
    }

    // ---------------- foreground ----------------
    private fun enterForeground(): Boolean {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "GPS Tracking", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Tracking location and health in the background"
                }
            )
        }
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("GPS & Health Tracking")
            .setContentText("Tracking in background")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setOngoing(true)
            .build()
        return try {
            startForeground(NOTIFICATION_ID, notification)
            true
        } catch (e: SecurityException) {
            // ยังไม่ได้รับสิทธิ์ location/body sensors — Activity จะสั่งเริ่มใหม่หลังผู้ใช้อนุญาต
            Log.e(TAG, "startForeground denied: ${e.message}")
            false
        }
    }

    // ---------------- mode / sensors ----------------
    private fun applyFallMode() {
        imu.setFallDetectionEnabled(prefs.fallMode == PreferenceRepository.FALL_MODE_CUSTOM)
    }

    private fun granted(permission: String) =
        ContextCompat.checkSelfPermission(this, permission) == android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun startPermittedSensors() {
        if (granted(PermissionPlan.FINE_LOCATION)) locationTracker.start()
        if (vitalsEnabled) startVitals()
    }

    private fun startVitals() {
        if (!heartRateTracker.isListening) heartRateTracker.start()
        skinTracker.setWanted(true)
    }

    private fun setVitals(enabled: Boolean) {
        vitalsEnabled = enabled
        if (enabled) {
            startVitals()
        } else {
            heartRateTracker.stop()
            skinTracker.setWanted(false)
        }
    }

    // ---------------- AFE logic ----------------
    private fun onLocation(lat: Double, lon: Double) {
        if (lat == 0.0 && lon == 0.0) return
        val distance = DistanceCalculator.metersBetween(lat, lon, prefs.safeZoneLat, prefs.safeZoneLong)
        prefs.saveLastLocation(lat, lon)
        TelemetryRepository.update {
            it.copy(latitude = lat, longitude = lon, distanceMeters = distance)
        }
        reevaluate()
    }

    private fun reevaluate() {
        val distance = TelemetryRepository.state.value.distanceMeters?.toDouble()
        val decision = afe.evaluate(distance, prefs.radius1, prefs.radius2)
        decision.sound?.let { audio.play(it) }
        TelemetryRepository.update {
            it.copy(afeState = decision.state, safeZoneStatus = decision.safeZoneStatus)
        }
        if (decision.stateChanged) applyAfeState(decision.state)
    }

    private fun applyAfeState(state: AfeControlState) {
        Log.d(TAG, "AFE state -> $state")
        when (state) {
            AfeControlState.STATE_1_HOME -> {
                locationTracker.setInterval(null)
                setVitals(true)
            }
            AfeControlState.STATE_2_TRACKING -> {
                locationTracker.setInterval(GPS_STATE_2_INTERVAL_MS)
                locationTracker.fetchOnce()
                setVitals(true)
            }
            AfeControlState.STATE_3_ALERT -> {
                locationTracker.setInterval(GPS_STATE_3_INTERVAL_MS)
                locationTracker.fetchOnce()
                setVitals(false)
            }
        }
    }

    /** เรียกจากเธรด IMU — ทำ inference ที่นั่น แล้วส่งผลกลับ Main */
    private fun onLatWindow(window: FloatArray) {
        val engine = latEngine ?: return
        val probability = try {
            engine.predict(window)
        } catch (e: Exception) {
            Log.e(TAG, "LAT predict failed: ${e.message}")
            return
        }
        val result = if (probability >= LAT_THRESHOLD) 1 else 0
        mainHandler.post {
            TelemetryRepository.update { it.copy(latResult = result, latProbability = probability) }
            if (latTrigger.update(result)) {
                Log.d(TAG, "LAT motion -> silent GPS check")
                locationTracker.fetchOnce()
            }
        }
    }

    private val LAT_THRESHOLD = 0.5f

    private fun onFallFromSensorThread(event: FallEvent) {
        mainHandler.post { onConfirmedFall(event) }
    }

    private fun onConfirmedFall(event: FallEvent) {
        Log.i(TAG, "FALL confirmed: A=${event.aPeak} G=${event.gPeak} dMax=${event.deltaMax}")
        FallAlertNotifier.show(this)
        val state = TelemetryRepository.state.value
        val imuNow = TelemetryRepository.latestImu
        val payload = ApiPayloads.fall(
            prefs.userId, prefs.takecareId, imuNow[0], imuNow[1], imuNow[2], 1,
            state.latitude ?: 0.0, state.longitude ?: 0.0
        )
        scope.launch { AfeApiClient.sendFall(payload) }
    }

    private fun syncSafeZoneIfDue(force: Boolean) {
        val now = System.currentTimeMillis()
        if (isSyncingConfig || !prefs.isLoggedIn) return
        if (!ConfigSyncPolicy.shouldSync(now, lastConfigSyncMs, force)) return

        val uId = prefs.userId
        val uPin = prefs.userPin
        if (uId == "0") return

        isSyncingConfig = true
        lastConfigSyncMs = now
        scope.launch {
            try {
                AfeApiClient.login(uId, uPin).onSuccess { json ->
                    val parsed = LoginResponseParser.parse(json, uId, uPin)
                    val session = parsed.session
                    if (parsed.success && session != null && prefs.updateSafeZone(session)) {
                        Log.i(TAG, "SafeZone updated from server: r1=${prefs.radius1}, r2=${prefs.radius2}")
                        val s = TelemetryRepository.state.value
                        val lat = s.latitude
                        val lon = s.longitude
                        if (lat != null && lon != null) {
                            val distance = DistanceCalculator.metersBetween(
                                lat, lon, prefs.safeZoneLat, prefs.safeZoneLong
                            )
                            TelemetryRepository.update { it.copy(distanceMeters = distance) }
                        }
                        reevaluate()
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "SafeZone sync failed: ${e.message}")
            } finally {
                isSyncingConfig = false
            }
        }
    }

    // ---------------- periodic sync (ลูปเดียว ยกเลิกใน onDestroy) ----------------
    private fun startSyncLoop() {
        if (syncJob?.isActive == true) return
        syncJob = scope.launch {
            while (isActive) {
                try {
                    syncTick()
                } catch (e: Exception) {
                    Log.e(TAG, "sync tick failed: ${e.message}")
                }
                delay(SYNC_INTERVAL_MS)
            }
        }
    }

    private fun syncTick() {
        val now = System.currentTimeMillis()
        val bm = getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val battery = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        TelemetryRepository.update { it.copy(batteryPercent = battery) }

        // เผื่อสิทธิ์เพิ่งได้รับ / เซ็นเซอร์ลงทะเบียนไม่สำเร็จรอบก่อน
        if (vitalsEnabled && !heartRateTracker.isListening) heartRateTracker.start()
        if (granted(PermissionPlan.FINE_LOCATION)) locationTracker.start()

        // ดึงค่า Safe Zone ใหม่จากเซิร์ฟเวอร์อัตโนมัติทุก 60 วินาที
        syncSafeZoneIfDue(force = false)

        val s = TelemetryRepository.state.value
        val state = afe.currentState
        val userId = prefs.userId
        val takecare = prefs.takecareId

        val lat = s.latitude
        val lon = s.longitude
        if (lat != null && lon != null &&
            UploadPolicy.shouldSendLocation(state, s.latResult, true, firstLocationSent, now, lastLocationSentMs)
        ) {
            firstLocationSent = true
            lastLocationSentMs = now
            val payload = ApiPayloads.location(
                userId, takecare, s.distanceMeters ?: 0, lat, lon, battery, s.safeZoneStatus
            )
            scope.launch { AfeApiClient.sendLocation(payload) }
        }

        if (UploadPolicy.shouldSendVitals(state)) {
            s.skinTempC?.let {
                val payload = ApiPayloads.temperature(userId, takecare, it, s.skinTempStatus)
                scope.launch { AfeApiClient.sendTemperature(payload) }
            }
            s.heartRateBpm?.let {
                val payload = ApiPayloads.heartRate(userId, takecare, it, s.heartRateStatus)
                scope.launch { AfeApiClient.sendHeartRate(payload) }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        syncJob?.cancel()
        scope.cancel()
        mainHandler.removeCallbacksAndMessages(null)
        if (created) {
            imu.stop() // join เธรดเซ็นเซอร์ก่อน close โมเดล
            latEngine?.close()
            locationTracker.stop()
            heartRateTracker.stop()
            skinTracker.release()
            audio.release()
        }
        TelemetryRepository.reset()
        super.onDestroy()
    }
}
