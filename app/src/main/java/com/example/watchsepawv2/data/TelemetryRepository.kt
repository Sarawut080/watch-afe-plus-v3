package com.example.watchsepawv2.data

import com.example.watchsepawv2.domain.AfeControlState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** สถานะเซ็นเซอร์/ตำแหน่งปัจจุบัน — แหล่งความจริงเดียวระหว่าง Service และ UI */
data class TelemetryState(
    val heartRateBpm: Int? = null,
    val heartRateStatus: Int = 0,
    val skinTempC: Float? = null,
    val skinTempStatus: Int = 0,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val distanceMeters: Int? = null,
    val safeZoneStatus: Int = 0,
    val afeState: AfeControlState? = null,
    val batteryPercent: Int? = null,
    val latResult: Int = -1,
    val latProbability: Float = 0f
)

/**
 * Singleton ใน process เดียว ส่งค่าให้ UI ทันทีผ่าน StateFlow (ไม่ต้อง poll SharedPreferences)
 */
object TelemetryRepository {
    private val _state = MutableStateFlow(TelemetryState())
    val state: StateFlow<TelemetryState> = _state.asStateFlow()

    fun update(transform: (TelemetryState) -> TelemetryState) = _state.update(transform)

    fun reset() {
        _state.value = TelemetryState()
    }

    /**
     * ค่า accelerometer/gyro ล่าสุด [ax, ay, az, gx, gy, gz] — เขียนในที่เดิมจากเธรดเซ็นเซอร์
     * (ไม่ผ่าน SharedPreferences) ใช้แนบไปกับ payload แจ้งเตือนการล้มเท่านั้น
     */
    val latestImu = FloatArray(6)
}
