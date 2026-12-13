package com.example.watchsepawv2.domain

/** ค่า Safe Zone + takecare_id ที่ใช้เทียบว่ามีการเปลี่ยนแปลงจากเซิร์ฟเวอร์หรือไม่ */
data class SafeZoneConfig(
    val lat: Double,
    val lon: Double,
    val r1: Double,
    val r2: Double,
    val takecareId: String
)

/**
 * นโยบายควบคุมการดึงค่าตั้งค่า Safe Zone อัตโนมัติ (ประหยัดแบตและกันยิงซ้ำถี่)
 */
object ConfigSyncPolicy {
    const val MIN_COOLDOWN_MS = 15_000L
    const val PERIODIC_INTERVAL_MS = 60_000L

    fun shouldSync(
        nowMs: Long,
        lastSyncMs: Long,
        force: Boolean,
        minCooldownMs: Long = MIN_COOLDOWN_MS,
        periodicIntervalMs: Long = PERIODIC_INTERVAL_MS
    ): Boolean {
        if (lastSyncMs <= 0L) return true
        val elapsed = nowMs - lastSyncMs
        return if (force) elapsed >= minCooldownMs else elapsed >= periodicIntervalMs
    }

    fun hasChanged(old: SafeZoneConfig, new: SafeZoneConfig): Boolean = old != new
}
