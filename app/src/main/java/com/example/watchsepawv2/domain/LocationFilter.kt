package com.example.watchsepawv2.domain

import kotlin.math.sqrt

data class RawLocationSample(
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float,
    val timestampMs: Long
)

data class FilteredLocation(
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float,
    val timestampMs: Long
)

/**
 * กรองพิกัด GPS จากนาฬิกา:
 * 1. คัดทิ้งพิกัดที่ไม่ถูกต้องหรือความแม่นยำหยาบเกิน [MAX_ACCURACY_METERS]
 * 2. กันจุดกระโดดผิดธรรมชาติ (Teleport/Spike) พร้อมกู้คืนอัตโนมัติเมื่อมี 2 จุดติดกันยืนยันตำแหน่งใหม่
 * 3. ปรับพิกัดให้เรียบด้วยน้ำหนักแบบ 1D Kalman (Inverse-Variance) และ snap ทันทีเมื่อห่างเกิน [SMOOTHING_RESET_GAP_MS]
 */
class LocationFilter {

    private var lastAccepted: FilteredLocation? = null
    private var pendingJump: RawLocationSample? = null

    fun isUsableLastLocation(sample: RawLocationSample, nowMs: Long): Boolean {
        if (!isValidCoords(sample.latitude, sample.longitude)) return false
        if (sample.accuracyMeters.isNaN() || sample.accuracyMeters.isInfinite()) return false
        if (sample.accuracyMeters <= 0f || sample.accuracyMeters > MAX_LAST_LOCATION_ACCURACY_METERS) return false
        val ageMs = nowMs - sample.timestampMs
        return ageMs in -MAX_CLOCK_SKEW_MS..MAX_LAST_LOCATION_AGE_MS
    }

    fun process(
        sample: RawLocationSample,
        allowFallback: Boolean = false,
        bypassJumpCheck: Boolean = false
    ): FilteredLocation? {
        if (!isValidSample(sample, allowFallback)) return null

        val prev = lastAccepted
        if (prev == null) {
            pendingJump = null
            return FilteredLocation(
                sample.latitude, sample.longitude, sample.accuracyMeters, sample.timestampMs
            ).also { lastAccepted = it }
        }

        val dtMs = sample.timestampMs - prev.timestampMs
        if (dtMs < 0L) return null

        if (!bypassJumpCheck && dtMs in 1 until SMOOTHING_RESET_GAP_MS) {
            val distM = DistanceCalculator.kilometersBetween(
                prev.latitude, prev.longitude, sample.latitude, sample.longitude
            ) * 1000.0
            val maxAllowed = MAX_HUMAN_SPEED_MPS * (dtMs / 1000.0) +
                prev.accuracyMeters + sample.accuracyMeters + JUMP_BUFFER_METERS

            if (distM > maxAllowed) {
                val pending = pendingJump
                if (pending == null) {
                    pendingJump = sample
                    return null
                }
                val pendingDtSec = ((sample.timestampMs - pending.timestampMs) / 1000.0).coerceAtLeast(1.0)
                val pendingDistM = DistanceCalculator.kilometersBetween(
                    pending.latitude, pending.longitude, sample.latitude, sample.longitude
                ) * 1000.0
                val pendingMaxAllowed = MAX_HUMAN_SPEED_MPS * pendingDtSec +
                    pending.accuracyMeters + sample.accuracyMeters + JUMP_BUFFER_METERS

                return if (pendingDistM <= pendingMaxAllowed) {
                    pendingJump = null
                    FilteredLocation(
                        sample.latitude, sample.longitude, sample.accuracyMeters, sample.timestampMs
                    ).also { lastAccepted = it }
                } else {
                    pendingJump = sample
                    null
                }
            }
        }

        pendingJump = null

        if (dtMs == 0L || dtMs >= SMOOTHING_RESET_GAP_MS || bypassJumpCheck) {
            return FilteredLocation(
                sample.latitude, sample.longitude, sample.accuracyMeters, sample.timestampMs
            ).also { lastAccepted = it }
        }

        val dtSec = (dtMs / 1000.0).coerceAtLeast(0.0)
        val processVar = (PROCESS_NOISE_MPS * dtSec * PROCESS_NOISE_MPS * dtSec).toFloat()
        val prevVar = (prev.accuracyMeters * prev.accuracyMeters + processVar).coerceAtLeast(MIN_VARIANCE_M2)
        val currVar = (sample.accuracyMeters * sample.accuracyMeters).coerceAtLeast(MIN_VARIANCE_M2)
        val alpha = (prevVar / (prevVar + currVar)).toDouble().coerceIn(MIN_ALPHA, MAX_ALPHA)
        val lat = prev.latitude + alpha * (sample.latitude - prev.latitude)
        val lon = prev.longitude + alpha * (sample.longitude - prev.longitude)
        val combinedVar = (prevVar * currVar) / (prevVar + currVar)
        val acc = sqrt(combinedVar).coerceAtLeast(MIN_POSTERIOR_ACCURACY_METERS)

        return FilteredLocation(lat, lon, acc, sample.timestampMs).also { lastAccepted = it }
    }

    fun reset() {
        lastAccepted = null
        pendingJump = null
    }

    private fun isValidSample(sample: RawLocationSample, allowFallback: Boolean = false): Boolean {
        if (!isValidCoords(sample.latitude, sample.longitude)) return false
        if (sample.accuracyMeters.isNaN() || sample.accuracyMeters.isInfinite()) return false
        val maxAcc = if (allowFallback) MAX_FALLBACK_ACCURACY_METERS else MAX_ACCURACY_METERS
        return sample.accuracyMeters > 0f && sample.accuracyMeters <= maxAcc
    }

    private fun isValidCoords(lat: Double, lon: Double): Boolean {
        if (lat.isNaN() || lon.isNaN() || lat.isInfinite() || lon.isInfinite()) return false
        if (lat == 0.0 && lon == 0.0) return false
        return lat in -90.0..90.0 && lon in -180.0..180.0
    }

    companion object {
        const val MAX_ACCURACY_METERS = 40f
        const val MAX_FALLBACK_ACCURACY_METERS = 100f
        const val MAX_LAST_LOCATION_ACCURACY_METERS = 30f
        const val MAX_LAST_LOCATION_AGE_MS = 2 * 60 * 1000L
        const val MAX_CLOCK_SKEW_MS = 30_000L
        const val EXCELLENT_ACCURACY_METERS = 12f
        const val MAX_HUMAN_SPEED_MPS = 15.0
        const val SMOOTHING_RESET_GAP_MS = 60_000L
        private const val PROCESS_NOISE_MPS = 1.5f
        private const val JUMP_BUFFER_METERS = 25.0
        private const val MIN_VARIANCE_M2 = 1f
        private const val MIN_POSTERIOR_ACCURACY_METERS = 8f
        private const val MIN_ALPHA = 0.35
        private const val MAX_ALPHA = 0.90
    }
}

/**
 * เก็บพิกัดที่แม่นที่สุดในช่วงเวลาสั้น ๆ (Best-of-Window) เพื่อเลือกจุดที่ accuracy ต่ำที่สุด
 * และหยุดรอทันทีเมื่อได้จุดที่แม่นระดับ [excellentAccuracyMeters]
 * หากครบเวลาแล้วยังไม่มีจุดที่แม่น <= [maxAccuracyMeters] จะคืนจุด fallback (<= [fallbackAccuracyMeters])
 */
class BestLocationWindow(
    private val maxAccuracyMeters: Float = LocationFilter.MAX_ACCURACY_METERS,
    private val excellentAccuracyMeters: Float = LocationFilter.EXCELLENT_ACCURACY_METERS,
    private val fallbackAccuracyMeters: Float = LocationFilter.MAX_FALLBACK_ACCURACY_METERS
) {
    private var best: RawLocationSample? = null
    private var bestFallback: RawLocationSample? = null

    /** @return true หากได้พิกัดที่แม่นมากพอสำหรับหยุดรอก่อนครบเวลา */
    fun offer(sample: RawLocationSample): Boolean {
        if (sample.latitude.isNaN() || sample.longitude.isNaN()) return false
        if (sample.latitude == 0.0 && sample.longitude == 0.0) return false
        if (sample.accuracyMeters.isNaN() || sample.accuracyMeters <= 0f || sample.accuracyMeters > fallbackAccuracyMeters) {
            return false
        }
        if (sample.accuracyMeters <= maxAccuracyMeters) {
            val currentBest = best
            if (currentBest == null || sample.accuracyMeters < currentBest.accuracyMeters) {
                best = sample
            }
            return sample.accuracyMeters <= excellentAccuracyMeters
        }
        val currentFallback = bestFallback
        if (currentFallback == null || sample.accuracyMeters < currentFallback.accuracyMeters) {
            bestFallback = sample
        }
        return false
    }

    fun consumeBest(): RawLocationSample? = (best ?: bestFallback).also {
        best = null
        bestFallback = null
    }

    fun clear() {
        best = null
        bestFallback = null
    }
}
