package com.example.watchsepawv2.domain

/** 3 สถานะควบคุมพลังงานเซ็นเซอร์ของ AFE Plus */
enum class AfeControlState {
    /** อยู่ในบ้าน: GPS ปิด, HR+Temp เปิด */
    STATE_1_HOME,

    /** นอกบ้าน: GPS ทุก 3 นาที, HR+Temp เปิด */
    STATE_2_TRACKING,

    /** ออกนอกพื้นที่: GPS ทุก 3 วินาที, HR+Temp ปิด */
    STATE_3_ALERT
}

/** สถานะเขตปลอดภัย (ค่าเดียวกับที่ส่งไป backend ฟิลด์ `status`) */
object SafeZoneStatus {
    const val INSIDE_HOME = 0
    const val OUTSIDE_HOME = 1
    const val OUT_OF_AREA = 2
}

/** เสียงแจ้งเตือนที่ควรเล่นเมื่อเปลี่ยนเขต */
enum class AlertSound { SAFE_ZONE_IN, HOME_OUT, SAFE_ZONE_OUT }

/** ค่าชีพจรที่ผ่านการตรวจสอบแล้ว */
data class HeartRateReading(val bpm: Int, val status: Int)

/** ค่าอุณหภูมิผิวหนังที่ผ่านการตรวจสอบแล้ว (status 0 = ปกติ, 1 = สูง) */
data class TemperatureReading(val celsius: Float, val status: Int)
