package com.example.watchsepawv2.domain

/** ตัดสินใจว่าเปิดแอปแล้วควรไปหน้าไหน (แก้บั๊กต้องเลือกโหมดตรวจจับการล้มทุกครั้ง) */
object AppNavigationPolicy {
    enum class Destination { LOGIN, SERVICE_SELECTION, STANDBY }

    fun destination(isLoggedIn: Boolean, isFallModeSelected: Boolean): Destination = when {
        !isLoggedIn -> Destination.LOGIN
        !isFallModeSelected -> Destination.SERVICE_SELECTION
        else -> Destination.STANDBY
    }
}
