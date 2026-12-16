package com.example.watchsepawv2.domain

/** Exponential backoff สำหรับเชื่อมต่อ Samsung Health Service ใหม่ (2s → 4s → … สูงสุด 60s) */
class ReconnectBackoff(
    private val initialMs: Long = 2_000L,
    private val maxMs: Long = 60_000L
) {
    private var nextMs = initialMs

    fun next(): Long {
        val current = nextMs
        nextMs = (nextMs * 2).coerceAtMost(maxMs)
        return current
    }

    fun reset() {
        nextMs = initialMs
    }
}

/** ตัดสินใจว่ารอบนี้ควรส่งพิกัดขึ้น server หรือไม่ (ลดทราฟฟิกและแบตเตอรี่) */
object UploadPolicy {
    const val STATE_2_UPLOAD_INTERVAL_MS = 3 * 60 * 1000L

    fun shouldSendLocation(
        state: AfeControlState?,
        latResult: Int,
        hasLocation: Boolean,
        firstLocationSent: Boolean,
        nowMs: Long,
        lastSentMs: Long,
        hasNewLocation: Boolean = false,
        forceImmediate: Boolean = false
    ): Boolean {
        if (!hasLocation) return false
        if (!firstLocationSent || hasNewLocation || forceImmediate) return true
        return when (state) {
            AfeControlState.STATE_1_HOME -> latResult == 1
            AfeControlState.STATE_2_TRACKING -> nowMs - lastSentMs >= STATE_2_UPLOAD_INTERVAL_MS
            AfeControlState.STATE_3_ALERT -> true
            null -> false
        }
    }

    /** HR/Temp ส่งเมื่อไม่อยู่ State 3 และมีค่าที่ผ่านการตรวจสอบเท่านั้น */
    fun shouldSendVitals(state: AfeControlState?): Boolean =
        state != AfeControlState.STATE_3_ALERT
}

/** ควบคุมความถี่การกระตุ้น GPS + ส่งพิกัดทันทีเมื่อเว็บแอปเปิดดู เพื่อไม่ให้เรียกซ้ำถี่เกินไป */
class OnDemandLocationPolicy(
    private val cooldownMs: Long = DEFAULT_COOLDOWN_MS
) {
    private var lastTriggeredMs: Long = Long.MIN_VALUE
    private var lastHandledRequestedAt: Long? = null

    fun shouldTrigger(requested: Boolean, requestedAt: Long?, nowMs: Long): Boolean {
        if (!requested) return false
        if (requestedAt != null && requestedAt == lastHandledRequestedAt) return false
        if (lastTriggeredMs != Long.MIN_VALUE && nowMs - lastTriggeredMs < cooldownMs) return false
        lastTriggeredMs = nowMs
        lastHandledRequestedAt = requestedAt
        return true
    }

    companion object {
        const val DEFAULT_COOLDOWN_MS = 15_000L
    }
}

/** แผนขอ Runtime Permission เป็นขั้น ๆ ตามข้อกำหนดของ Android แต่ละเวอร์ชัน */
object PermissionPlan {
    const val POST_NOTIFICATIONS = "android.permission.POST_NOTIFICATIONS"
    const val BODY_SENSORS = "android.permission.BODY_SENSORS"
    const val BODY_SENSORS_BACKGROUND = "android.permission.BODY_SENSORS_BACKGROUND"
    const val READ_HEART_RATE = "android.permission.health.READ_HEART_RATE"
    const val READ_SKIN_TEMPERATURE = "android.permission.health.READ_SKIN_TEMPERATURE"
    const val READ_HEALTH_DATA_IN_BACKGROUND = "android.permission.health.READ_HEALTH_DATA_IN_BACKGROUND"
    const val FINE_LOCATION = "android.permission.ACCESS_FINE_LOCATION"
    const val BACKGROUND_LOCATION = "android.permission.ACCESS_BACKGROUND_LOCATION"

    private const val API_HEALTH_PERMISSIONS = 36

    /** สิทธิ์ขั้นต่ำชุดเดิมที่ใช้ตรวจความพร้อมของ Foreground Service */
    val REQUIRED_FOR_SERVICE = listOf(FINE_LOCATION, BODY_SENSORS)

    fun hasHeartRatePermission(granted: Set<String>): Boolean =
        BODY_SENSORS in granted || READ_HEART_RATE in granted

    /** Android 16 (API 36+) แยกสิทธิ์อุณหภูมิผิวหนังออกจาก BODY_SENSORS เป็น READ_SKIN_TEMPERATURE */
    fun hasSkinTemperaturePermission(sdkInt: Int, granted: Set<String>): Boolean =
        if (sdkInt >= API_HEALTH_PERMISSIONS) READ_SKIN_TEMPERATURE in granted else BODY_SENSORS in granted

    /** @return ลิสต์ของ "ขั้น" ที่ต้องขอ (แต่ละขั้นขอพร้อมกันได้) เฉพาะสิทธิ์ที่ยังไม่ได้รับ */
    fun steps(sdkInt: Int, granted: Set<String>): List<List<String>> {
        val steps = mutableListOf<List<String>>()
        if (sdkInt >= API_HEALTH_PERMISSIONS) {
            val foreground = listOf(
                POST_NOTIFICATIONS,
                READ_HEART_RATE,
                READ_SKIN_TEMPERATURE,
                FINE_LOCATION
            ).filter { it !in granted }
            if (foreground.isNotEmpty()) steps += foreground
            if (BACKGROUND_LOCATION !in granted) steps += listOf(BACKGROUND_LOCATION)
            if (READ_HEALTH_DATA_IN_BACKGROUND !in granted) steps += listOf(READ_HEALTH_DATA_IN_BACKGROUND)
            return steps
        }

        val foreground = buildList {
            if (sdkInt >= 33) add(POST_NOTIFICATIONS)
            add(BODY_SENSORS)
            add(FINE_LOCATION)
        }.filter { it !in granted }
        if (foreground.isNotEmpty()) steps += foreground
        // ต้องขอแยกขั้นหลังได้สิทธิ์ foreground แล้ว (Android 11+)
        if (sdkInt >= 30 && BACKGROUND_LOCATION !in granted) steps += listOf(BACKGROUND_LOCATION)
        // BODY_SENSORS_BACKGROUND เริ่มตั้งแต่ Android 13 (API 33)
        if (sdkInt >= 33 && BODY_SENSORS_BACKGROUND !in granted) steps += listOf(BODY_SENSORS_BACKGROUND)
        return steps
    }

    fun canStartService(granted: Set<String>): Boolean =
        FINE_LOCATION in granted && hasHeartRatePermission(granted)
}
