package com.example.watchsepawv2.sensor

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.tasks.CancellationTokenSource

/**
 * ติดตามพิกัด: ใช้ lastLocation ทันทีเพื่อให้ UI/ระยะทางขึ้นเร็ว
 * จากนั้นขอพิกัดแบบ "acquisition" (ทุก 5 วินาที) จนได้ fix แรก แล้วค่อยใช้ interval ตาม AFE State
 *
 * เรียกเมธอดจาก Main Thread (callbacks ก็มาที่ Main Looper)
 */
@SuppressLint("MissingPermission")
@Suppress("DEPRECATION")
class LocationTracker(
    private val context: Context,
    private val onLocation: (Double, Double) -> Unit
) {
    private val client: FusedLocationProviderClient = LocationServices.getFusedLocationProviderClient(context)

    private var callback: LocationCallback? = null
    private var activeIntervalMs: Long? = null
    private var hasFix = false
    private var requestedIntervalMs: Long? = null
    private var started = false

    private fun hasPermission() =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    /** เรียกเมื่อได้รับสิทธิ์ครั้งแรก: ดึง lastLocation ทันที */
    fun start() {
        if (started || !hasPermission()) return
        started = true
        client.lastLocation.addOnSuccessListener { loc ->
            if (loc != null && System.currentTimeMillis() - loc.time <= MAX_LAST_LOCATION_AGE_MS) {
                markFix(loc.latitude, loc.longitude)
            }
        }
        applyUpdates()
    }

    /**
     * @param intervalMs null = ปิด GPS (State 1), มิฉะนั้นขอทุก interval นั้น
     * ถ้ายังไม่เคยได้ fix จะใช้ acquisition mode ก่อนเสมอ แม้อยู่ State 1
     */
    fun setInterval(intervalMs: Long?) {
        requestedIntervalMs = intervalMs
        if (started) applyUpdates()
    }

    /** ขอพิกัดครั้งเดียวแบบเงียบ ๆ (เมื่อ LAT ตรวจพบการขยับ) */
    fun fetchOnce() {
        if (!hasPermission()) return
        val token = CancellationTokenSource()
        client.getCurrentLocation(LocationRequest.PRIORITY_HIGH_ACCURACY, token.token)
            .addOnSuccessListener { loc -> loc?.let { markFix(it.latitude, it.longitude) } }
    }

    private fun markFix(lat: Double, lon: Double) {
        val first = !hasFix
        hasFix = true
        onLocation(lat, lon)
        if (first) applyUpdates() // ออกจาก acquisition mode
    }

    private fun applyUpdates() {
        if (!hasPermission()) return
        val wanted: Long? = when {
            !hasFix -> ACQUISITION_INTERVAL_MS
            else -> requestedIntervalMs
        }
        if (wanted == activeIntervalMs) return
        removeUpdates()
        if (wanted == null) return

        val request = LocationRequest.create().apply {
            priority = if (hasFix) LocationRequest.PRIORITY_HIGH_ACCURACY
            else LocationRequest.PRIORITY_BALANCED_POWER_ACCURACY
            interval = wanted
            fastestInterval = wanted
        }
        val cb = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                result.lastLocation?.let { markFix(it.latitude, it.longitude) }
            }
        }
        callback = cb
        activeIntervalMs = wanted
        client.requestLocationUpdates(request, cb, Looper.getMainLooper())
        Log.d(TAG, "location updates every ${wanted}ms (fix=$hasFix)")
    }

    private fun removeUpdates() {
        callback?.let { client.removeLocationUpdates(it) }
        callback = null
        activeIntervalMs = null
    }

    fun stop() {
        removeUpdates()
        started = false
    }

    private companion object {
        const val TAG = "LocationTracker"
        const val ACQUISITION_INTERVAL_MS = 5_000L
        const val MAX_LAST_LOCATION_AGE_MS = 5 * 60 * 1000L
    }
}
