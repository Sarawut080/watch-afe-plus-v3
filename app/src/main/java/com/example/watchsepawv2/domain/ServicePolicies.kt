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
        lastSentMs: Long
    ): Boolean {
        if (!hasLocation) return false
        if (!firstLocationSent) return true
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

/** แผนขอ Runtime Permission เป็นขั้น ๆ ตามข้อกำหนดของ Android แต่ละเวอร์ชัน */
object PermissionPlan {
    const val POST_NOTIFICATIONS = "android.permission.POST_NOTIFICATIONS"
    const val BODY_SENSORS = "android.permission.BODY_SENSORS"
    const val BODY_SENSORS_BACKGROUND = "android.permission.BODY_SENSORS_BACKGROUND"
    const val FINE_LOCATION = "android.permission.ACCESS_FINE_LOCATION"
    const val BACKGROUND_LOCATION = "android.permission.ACCESS_BACKGROUND_LOCATION"

    /** สิทธิ์ที่ต้องมีก่อนเริ่ม Foreground Service */
    val REQUIRED_FOR_SERVICE = listOf(FINE_LOCATION, BODY_SENSORS)

    /** @return ลิสต์ของ "ขั้น" ที่ต้องขอ (แต่ละขั้นขอพร้อมกันได้) เฉพาะสิทธิ์ที่ยังไม่ได้รับ */
    fun steps(sdkInt: Int, granted: Set<String>): List<List<String>> {
        val steps = mutableListOf<List<String>>()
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

    fun canStartService(granted: Set<String>): Boolean = granted.containsAll(REQUIRED_FOR_SERVICE)
}
