package com.example.watchsepawv2.data

import android.content.Context
import android.content.SharedPreferences
import com.example.watchsepawv2.domain.ConfigSyncPolicy
import com.example.watchsepawv2.domain.SafeZoneConfig

/**
 * เก็บค่าตั้งค่าผู้ใช้ — คงชื่อไฟล์/คีย์เดิมทุกตัวเพื่อให้ข้อมูลผู้ใช้เดิมไม่หาย
 * (ค่าเซ็นเซอร์ที่เปลี่ยนถี่ เช่น X/Y/Z, Gyro, HR, Temp ย้ายไปอยู่ใน RAM ที่ [TelemetryRepository])
 */
class PreferenceRepository(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFERENCE_NAME, Context.MODE_PRIVATE)

    companion object {
        const val PREFERENCE_NAME = "SharePreferenceExample"
        private const val KEY_LOGIN_STATUS = "LoginStatus"
        private const val KEY_USER_ID = "userId"
        private const val KEY_USER_PIN = "PIN"
        private const val KEY_LAT = "lat"
        private const val KEY_LONG = "long"
        private const val KEY_R1 = "r1"
        private const val KEY_R2 = "r2"
        private const val KEY_TAKECARE_ID = "takecare_id"
        private const val KEY_MAX_TEMP = "MAX_TEMP"
        private const val KEY_FALL_MODE = "FALL_MODE"
        private const val KEY_FALL_MODE_SELECTED = "FALL_MODE_SELECTED"
        private const val KEY_FALL_STATUS = "FALL_STATUS"
        private const val KEY_MIN_HR = "MIN_HEART_RATE"
        private const val KEY_MAX_HR = "MAX_HEART_RATE"
        private const val KEY_LAST_LAT = "LAST_LAT"
        private const val KEY_LAST_LONG = "LAST_LONG"

        const val FALL_MODE_CUSTOM = 0
        const val FALL_MODE_SAMSUNG = 1
    }

    // ---- Login session ----
    val isLoggedIn: Boolean get() = prefs.getBoolean(KEY_LOGIN_STATUS, false)
    val userId: String get() = prefs.getString(KEY_USER_ID, "0") ?: "0"
    val userPin: String get() = prefs.getString(KEY_USER_PIN, "0") ?: "0"
    val takecareId: String get() = prefs.getString(KEY_TAKECARE_ID, "0") ?: "0"

    fun saveLoginSession(session: LoginSession) {
        prefs.edit()
            .putBoolean(KEY_LOGIN_STATUS, true)
            .putString(KEY_USER_ID, session.userId)
            .putString(KEY_USER_PIN, session.userPin)
            .putString(KEY_LAT, session.safeZoneLat)
            .putString(KEY_LONG, session.safeZoneLong)
            .putString(KEY_R1, session.r1)
            .putString(KEY_R2, session.r2)
            .putString(KEY_TAKECARE_ID, session.takecareId)
            .apply()
    }

    /** Log Off: ล้างสถานะ login และการเลือกโหมด เพื่อให้ login ใหม่แล้วเลือกโหมดอีกครั้ง */
    fun clearSessionForLogOff() {
        prefs.edit()
            .putBoolean(KEY_LOGIN_STATUS, false)
            .putBoolean(KEY_FALL_MODE_SELECTED, false)
            .apply()
    }

    // ---- Safe zone ----
    val safeZoneLat: Double get() = (prefs.getString(KEY_LAT, "0.0") ?: "0.0").toDoubleOrNull() ?: 0.0
    val safeZoneLong: Double get() = (prefs.getString(KEY_LONG, "0.0") ?: "0.0").toDoubleOrNull() ?: 0.0
    val radius1: Double get() = (prefs.getString(KEY_R1, "0.0") ?: "0.0").toDoubleOrNull() ?: 0.0
    val radius2: Double get() = (prefs.getString(KEY_R2, "0.0") ?: "0.0").toDoubleOrNull() ?: 0.0

    fun currentSafeZoneConfig(): SafeZoneConfig =
        SafeZoneConfig(safeZoneLat, safeZoneLong, radius1, radius2, takecareId)

    /** อัปเดตเฉพาะเมื่อค่าเปลี่ยนจริง เพื่อลดการเขียน Disk */
    fun updateSafeZone(session: LoginSession): Boolean {
        val next = SafeZoneConfig(
            lat = session.safeZoneLat.toDoubleOrNull() ?: 0.0,
            lon = session.safeZoneLong.toDoubleOrNull() ?: 0.0,
            r1 = session.r1.toDoubleOrNull() ?: 0.0,
            r2 = session.r2.toDoubleOrNull() ?: 0.0,
            takecareId = session.takecareId
        )
        if (!ConfigSyncPolicy.hasChanged(currentSafeZoneConfig(), next)) return false
        prefs.edit()
            .putString(KEY_LAT, session.safeZoneLat)
            .putString(KEY_LONG, session.safeZoneLong)
            .putString(KEY_R1, session.r1)
            .putString(KEY_R2, session.r2)
            .putString(KEY_TAKECARE_ID, session.takecareId)
            .apply()
        return true
    }

    // ---- Fall mode ----
    val fallMode: Int get() = prefs.getInt(KEY_FALL_MODE, FALL_MODE_CUSTOM)

    /** เคยเลือกโหมดแล้วหรือยัง (ผู้ใช้เดิมที่มี FALL_MODE อยู่แล้วนับว่าเลือกแล้ว) */
    val isFallModeSelected: Boolean
        get() = prefs.getBoolean(KEY_FALL_MODE_SELECTED, prefs.contains(KEY_FALL_MODE))

    fun selectFallMode(mode: Int) {
        prefs.edit()
            .putInt(KEY_FALL_MODE, mode)
            .putBoolean(KEY_FALL_MODE_SELECTED, true)
            .apply()
    }

    var fallStatus: Int
        get() = prefs.getInt(KEY_FALL_STATUS, 0)
        set(value) {
            prefs.edit().putInt(KEY_FALL_STATUS, value).apply()
        }

    // ---- Thresholds ----
    val maxTemperature: Float get() = (prefs.getString(KEY_MAX_TEMP, "37") ?: "37").toFloatOrNull() ?: 37f
    val minHeartRate: Int get() = (prefs.getString(KEY_MIN_HR, "50") ?: "50").toIntOrNull() ?: 50
    val maxHeartRate: Int get() = (prefs.getString(KEY_MAX_HR, "120") ?: "120").toIntOrNull() ?: 120

    // ---- Last known location (ใช้เมื่อ process ถูกรีสตาร์ท) ----
    fun saveLastLocation(lat: Double, lon: Double) {
        prefs.edit().putString(KEY_LAST_LAT, lat.toString()).putString(KEY_LAST_LONG, lon.toString()).apply()
    }

    fun lastLocation(): Pair<Double, Double>? {
        val lat = prefs.getString(KEY_LAST_LAT, null)?.toDoubleOrNull() ?: return null
        val lon = prefs.getString(KEY_LAST_LONG, null)?.toDoubleOrNull() ?: return null
        return lat to lon
    }
}

data class LoginSession(
    val userId: String,
    val userPin: String,
    val safeZoneLat: String,
    val safeZoneLong: String,
    val r1: String,
    val r2: String,
    val takecareId: String
)
