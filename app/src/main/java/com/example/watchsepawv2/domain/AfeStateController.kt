package com.example.watchsepawv2.domain

/** ผลการประเมินรอบหนึ่งของ [AfeStateController] */
data class AfeDecision(
    val state: AfeControlState,
    val stateChanged: Boolean,
    val safeZoneStatus: Int,
    val safeZoneChanged: Boolean,
    /** เสียงที่ควรเล่น (null = ไม่ต้องเล่น) */
    val sound: AlertSound?,
    /** true เมื่อเจอพิกัดนอก r2 แต่ยังไม่ครบจำนวนครั้งยืนยัน */
    val pendingAlertConfirmation: Boolean = false
)

/**
 * ควบคุม 3-State และสถานะเขตปลอดภัยจากระยะทาง GPS ล้วน ๆ
 * (การขยับตัว LAT ไม่เปลี่ยน State แค่กระตุ้นให้เช็ค GPS)
 */
class AfeStateController(
    private val outOfAreaConfirmCount: Int = 1
) {
    var currentState: AfeControlState? = null
        private set
    var safeZoneStatus: Int = SafeZoneStatus.INSIDE_HOME
        private set
    private var consecutiveOutOfArea = 0

    fun evaluate(distanceMeters: Double?, r1: Double, r2: Double): AfeDecision {
        var sound: AlertSound? = null
        var zoneChanged = false
        var pendingConfirm = false

        val effectiveDistance: Double? = when {
            distanceMeters == null -> null
            distanceMeters > r2 -> {
                consecutiveOutOfArea = (consecutiveOutOfArea + 1).coerceAtMost(outOfAreaConfirmCount)
                if (consecutiveOutOfArea < outOfAreaConfirmCount && currentState != AfeControlState.STATE_3_ALERT) {
                    pendingConfirm = true
                    r2 // คงสถานะสูงสุดแค่ STATE_2_TRACKING จนกว่าจะยืนยันครบ
                } else {
                    distanceMeters
                }
            }
            else -> {
                consecutiveOutOfArea = 0
                distanceMeters
            }
        }

        if (effectiveDistance != null) {
            val newStatus = zoneFor(effectiveDistance, r1, r2)
            if (newStatus != safeZoneStatus) {
                sound = soundFor(previous = safeZoneStatus, next = newStatus)
                safeZoneStatus = newStatus
                zoneChanged = true
            }
        }
        val next = stateFor(effectiveDistance, r1, r2)
        val changed = next != currentState
        currentState = next
        return AfeDecision(next, changed, safeZoneStatus, zoneChanged, sound, pendingConfirm)
    }

    companion object {
        fun zoneFor(distance: Double, r1: Double, r2: Double): Int = when {
            distance > r2 -> SafeZoneStatus.OUT_OF_AREA
            distance > r1 -> SafeZoneStatus.OUTSIDE_HOME
            else -> SafeZoneStatus.INSIDE_HOME
        }

        fun stateFor(distance: Double?, r1: Double, r2: Double): AfeControlState = when {
            distance == null -> AfeControlState.STATE_2_TRACKING
            distance > r2 -> AfeControlState.STATE_3_ALERT
            distance > r1 -> AfeControlState.STATE_2_TRACKING
            else -> AfeControlState.STATE_1_HOME
        }

        fun soundFor(previous: Int, next: Int): AlertSound? = when (next) {
            SafeZoneStatus.INSIDE_HOME -> AlertSound.SAFE_ZONE_IN
            SafeZoneStatus.OUTSIDE_HOME ->
                if (previous == SafeZoneStatus.INSIDE_HOME) AlertSound.HOME_OUT else null
            SafeZoneStatus.OUT_OF_AREA -> AlertSound.SAFE_ZONE_OUT
            else -> null
        }
    }
}

/**
 * Buffer ผล LAT: เริ่มเก็บเมื่อเจอ 1, ครบ [bufferSize] ผลแล้วถือว่า trigger
 * เมื่อมี 1 อย่างน้อย [triggerCount]
 */
class LatTriggerBuffer(
    private val bufferSize: Int = 10,
    private val triggerCount: Int = 6
) {
    private val buffer = ArrayDeque<Int>()
    private var collecting = false

    fun update(latResult: Int): Boolean {
        if (!collecting && latResult == 0) return false
        if (latResult == 1) collecting = true
        buffer.addLast(latResult)
        if (buffer.size >= bufferSize) {
            val ones = buffer.count { it == 1 }
            buffer.clear()
            collecting = false
            return ones >= triggerCount
        }
        return false
    }
}
