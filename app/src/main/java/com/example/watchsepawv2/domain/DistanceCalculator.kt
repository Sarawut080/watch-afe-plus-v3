package com.example.watchsepawv2.domain

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** คำนวณระยะทางบนผิวโลกด้วยสูตร Haversine */
object DistanceCalculator {
    private const val EARTH_RADIUS_KM = 6371.0

    fun kilometersBetween(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(dLon / 2) * sin(dLon / 2)
        // clamp ป้องกัน sqrt ของค่าติดลบ/เกิน 1 จากความคลาดเคลื่อนทศนิยม
        val clamped = a.coerceIn(0.0, 1.0)
        return EARTH_RADIUS_KM * 2 * atan2(sqrt(clamped), sqrt(1 - clamped))
    }

    fun metersBetween(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Int =
        Math.round(kilometersBetween(lat1, lon1, lat2, lon2) * 1000.0).toInt()
}
