package com.example.watchsepawv2.domain

enum class SkinTrackerMode {
    NONE,
    ON_DEMAND,
    CONTINUOUS
}

/**
 * นโยบายเลือกโหมดวัดอุณหภูมิผิวหนังตามข้อกำหนด Samsung Health Sensor SDK:
 * 1. ห้ามรัน ON_DEMAND กับ CONTINUOUS พร้อมกัน และ ON_DEMAND ต้องรันเฉพาะตอนหน้าจอเปิด (< 30 วินาที)
 * 2. ตอนเปิดหน้าแอปแล้วยังไม่มีค่า -> ใช้ ON_DEMAND เพื่อให้ได้ค่าแรกภายใน ~5–12 วินาที
 * 3. เมื่อได้ค่าแรกแล้ว หรือหน้าจอดับ/ครบ timeout 25 วินาที -> สลับเป็น CONTINUOUS เพื่อประหยัดแบต
 * 4. โหมด CONTINUOUS ใช้ flush() ดึงค่าออกจาก batch เมื่อเปิดหน้าจอ (cooldown 15 วิ) หรือทุก 60 วิ
 */
object SkinTempPolicy {
    const val ON_DEMAND_TIMEOUT_MS = 25_000L
    const val MIN_FLUSH_COOLDOWN_MS = 15_000L
    const val PERIODIC_FLUSH_INTERVAL_MS = 60_000L

    fun desiredMode(
        wanted: Boolean,
        connected: Boolean,
        hasPermission: Boolean,
        continuousSupported: Boolean,
        onDemandSupported: Boolean,
        uiInForeground: Boolean,
        hasValidReading: Boolean,
        onDemandTimedOut: Boolean
    ): SkinTrackerMode {
        if (!wanted || !connected || !hasPermission) return SkinTrackerMode.NONE
        if (uiInForeground && !hasValidReading && onDemandSupported && !onDemandTimedOut) {
            return SkinTrackerMode.ON_DEMAND
        }
        return if (continuousSupported) SkinTrackerMode.CONTINUOUS else SkinTrackerMode.NONE
    }

    fun shouldFlush(
        mode: SkinTrackerMode,
        nowMs: Long,
        lastFlushMs: Long,
        force: Boolean
    ): Boolean {
        if (mode != SkinTrackerMode.CONTINUOUS) return false
        if (lastFlushMs <= 0L) return true
        val elapsed = nowMs - lastFlushMs
        return if (force) elapsed >= MIN_FLUSH_COOLDOWN_MS else elapsed >= PERIODIC_FLUSH_INTERVAL_MS
    }
}
