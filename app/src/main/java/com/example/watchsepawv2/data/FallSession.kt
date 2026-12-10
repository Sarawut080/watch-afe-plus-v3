package com.example.watchsepawv2.data

/**
 * สถานะของเหตุการณ์ล้มที่กำลังแจ้งเตือน — ป้องกันไม่ให้ HelpActivity นับถอยหลังแล้วส่ง
 * "ไม่ตอบสนอง" ซ้ำ หลังผู้ใช้กด OK/Not OK จากปุ่มบนการแจ้งเตือนไปแล้ว
 */
object FallSession {
    const val ACTION_FALL_HANDLED = "com.example.watchsepawv2.FALL_HANDLED"

    @Volatile
    var handled: Boolean = false
        private set

    fun begin() {
        handled = false
    }

    fun markHandled() {
        handled = true
    }
}
