package com.example.watchsepawv2.sensor

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.watchsepawv2.domain.BestLocationWindow
import com.example.watchsepawv2.domain.LocationFilter
import com.example.watchsepawv2.domain.RawLocationSample
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.Granularity
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority

/**
 * ติดตามพิกัดด้วย FusedLocationProviderClient (v21+):
 * - ตรวจ lastLocation ผ่าน LocationFilter (อายุ <= 2 นาที และแม่น <= 30m) เพื่อ warm-start
 * - ตอนหาพิกัดแรกหรือ fetchOnce() เปิดโหมด PRIORITY_HIGH_ACCURACY แบบ Best-of-Window 10 วินาที
 *   (หยุดเร็วทันทีถ้าได้จุดที่แม่น <= 12m)
 * - ทุกพิกัดผ่าน LocationFilter (ตัดค่าหยาบ > 40m, กันจุดกระโดด, และ 1D Kalman smoothing)
 *
 * เรียกเมธอดจาก Main Thread (callbacks ก็มาที่ Main Looper)
 */
@SuppressLint("MissingPermission")
class LocationTracker(
    private val context: Context,
    private val onLocation: (Double, Double) -> Unit
) {
    private val client: FusedLocationProviderClient = LocationServices.getFusedLocationProviderClient(context)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val filter = LocationFilter()
    private val burstWindow = BestLocationWindow()

    private var callback: LocationCallback? = null
    private var burstCallback: LocationCallback? = null
    private var activeIntervalMs: Long? = null
    private var hasFix = false
    private var requestedIntervalMs: Long? = null
    private var started = false

    private val burstTimeoutRunnable = Runnable { finishBurst() }

    private fun hasPermission() =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    /** เรียกเมื่อได้รับสิทธิ์ครั้งแรก: ดึง lastLocation เฉพาะจุดที่ยังสดและแม่นพอ */
    fun start() {
        if (started || !hasPermission()) return
        started = true
        client.lastLocation.addOnSuccessListener { loc ->
            if (!started || loc == null) return@addOnSuccessListener
            val sample = loc.toSample()
            if (filter.isUsableLastLocation(sample, System.currentTimeMillis())) {
                deliverFiltered(sample)
            }
        }
        applyUpdates()
    }

    /**
     * @param intervalMs null = ปิด GPS ต่อเนื่อง (State 1), มิฉะนั้นขอทุก interval นั้น
     * ถ้ายังไม่เคยได้ fix จะเปิด burst หาพิกัดแม่นยำสูงก่อนเสมอ แม้อยู่ State 1
     */
    fun setInterval(intervalMs: Long?) {
        requestedIntervalMs = intervalMs
        if (started) applyUpdates()
    }

    /** ขอพิกัดแม่นยำสูงแบบ Best-of-Window 20 วินาที (เมื่อ LAT ขยับ หรือรอยืนยันออกนอกเขต) */
    fun fetchOnce() {
        if (!hasPermission()) return
        startBurst()
    }

    /** ให้แน่ใจว่ากำลังติดตามพิกัดอยู่ (retry burst อัตโนมัติหากรอบก่อนยังไม่เคยได้ fix) */
    fun ensureTracking() {
        if (!hasPermission()) return
        if (!started) {
            start()
        } else if (!hasFix && burstCallback == null && callback == null) {
            startBurst()
        }
    }

    private fun applyUpdates() {
        if (!hasPermission()) return
        if (!hasFix) {
            removeUpdates()
            startBurst()
            return
        }

        val wanted = requestedIntervalMs
        if (wanted == activeIntervalMs) return
        removeUpdates()
        if (wanted == null) return

        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, wanted)
            .setMinUpdateIntervalMillis(wanted)
            .setGranularity(Granularity.GRANULARITY_FINE)
            .setWaitForAccurateLocation(true)
            .build()

        val cb = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                for (loc in result.locations) {
                    deliverFiltered(loc.toSample())
                }
            }
        }
        callback = cb
        activeIntervalMs = wanted
        client.requestLocationUpdates(request, cb, Looper.getMainLooper())
        Log.d(TAG, "location updates every ${wanted}ms (fix=$hasFix)")
    }

    private fun startBurst() {
        if (burstCallback != null || !hasPermission()) return
        burstWindow.clear()

        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, BURST_INTERVAL_MS)
            .setMinUpdateIntervalMillis(BURST_MIN_INTERVAL_MS)
            .setGranularity(Granularity.GRANULARITY_FINE)
            .setDurationMillis(BURST_WINDOW_MS)
            .build()

        val cb = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                for (loc in result.locations) {
                    val sample = loc.toSample()
                    if (burstWindow.offer(sample)) {
                        Log.d(TAG, "burst excellent fix acc=${sample.accuracyMeters}m -> early stop")
                        finishBurst()
                        return
                    }
                }
            }
        }
        burstCallback = cb
        client.requestLocationUpdates(request, cb, Looper.getMainLooper())
        mainHandler.removeCallbacks(burstTimeoutRunnable)
        mainHandler.postDelayed(burstTimeoutRunnable, BURST_WINDOW_MS)
        Log.d(TAG, "high-accuracy burst started (${BURST_WINDOW_MS}ms)")
    }

    private fun finishBurst() {
        mainHandler.removeCallbacks(burstTimeoutRunnable)
        burstCallback?.let { client.removeLocationUpdates(it) }
        burstCallback = null
        val best = burstWindow.consumeBest()
        if (best != null) {
            val isFallback = best.accuracyMeters > LocationFilter.MAX_ACCURACY_METERS
            val bypassJump = best.accuracyMeters <= 25f
            deliverFiltered(best, allowFallback = isFallback, bypassJumpCheck = bypassJump)
        } else {
            Log.d(TAG, "burst finished without usable fix (acc <= ${LocationFilter.MAX_FALLBACK_ACCURACY_METERS}m)")
        }
    }

    private fun deliverFiltered(
        sample: RawLocationSample,
        allowFallback: Boolean = false,
        bypassJumpCheck: Boolean = false
    ) {
        val filtered = filter.process(sample, allowFallback = allowFallback, bypassJumpCheck = bypassJumpCheck)
        if (filtered == null) {
            Log.d(TAG, "dropped location acc=${sample.accuracyMeters}m")
            return
        }
        val first = !hasFix
        hasFix = true
        Log.d(TAG, "accepted location acc=${sample.accuracyMeters}m -> filteredAcc=${filtered.accuracyMeters}m")
        onLocation(filtered.latitude, filtered.longitude)
        if (first && started) applyUpdates()
    }

    private fun removeUpdates() {
        callback?.let { client.removeLocationUpdates(it) }
        callback = null
        activeIntervalMs = null
    }

    fun stop() {
        mainHandler.removeCallbacks(burstTimeoutRunnable)
        burstCallback?.let { client.removeLocationUpdates(it) }
        burstCallback = null
        burstWindow.clear()
        removeUpdates()
        filter.reset()
        started = false
        hasFix = false
    }

    private fun Location.toSample(): RawLocationSample = RawLocationSample(
        latitude = latitude,
        longitude = longitude,
        accuracyMeters = if (hasAccuracy()) accuracy else Float.MAX_VALUE,
        timestampMs = if (time > 0L) time else System.currentTimeMillis()
    )

    private companion object {
        const val TAG = "LocationTracker"
        const val BURST_INTERVAL_MS = 1_500L
        const val BURST_MIN_INTERVAL_MS = 1_000L
        const val BURST_WINDOW_MS = 20_000L
    }
}
