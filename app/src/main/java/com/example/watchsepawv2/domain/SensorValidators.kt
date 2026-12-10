package com.example.watchsepawv2.domain

/**
 * ตรวจสอบความน่าเชื่อถือของค่าจากเซ็นเซอร์ก่อนนำไปแสดง/ส่งขึ้น server
 * (เดิมค่า 0 ช่วงอุ่นเซ็นเซอร์ถูกเขียนทับและส่งเป็น "ชีพจรต่ำ")
 */
object SensorValidators {
    const val SENSOR_STATUS_NO_CONTACT = -1

    const val HR_MIN_PLAUSIBLE = 20f
    const val HR_MAX_PLAUSIBLE = 250f
    const val TEMP_MIN_PLAUSIBLE_C = 20f
    const val TEMP_MAX_PLAUSIBLE_C = 45f

    const val HR_STATUS_LOW = -1
    const val HR_STATUS_NORMAL = 0
    const val HR_STATUS_HIGH = 1

    /** @return null ถ้าค่าใช้ไม่ได้ (0, NaN, นอกช่วงที่เป็นไปได้, หรือไม่สัมผัสผิว) */
    fun validateHeartRate(bpm: Float, accuracy: Int, minHr: Int, maxHr: Int): HeartRateReading? {
        if (bpm.isNaN() || bpm.isInfinite()) return null
        if (accuracy == SENSOR_STATUS_NO_CONTACT) return null
        if (bpm < HR_MIN_PLAUSIBLE || bpm > HR_MAX_PLAUSIBLE) return null
        val status = when {
            bpm > maxHr -> HR_STATUS_HIGH
            bpm < minHr -> HR_STATUS_LOW
            else -> HR_STATUS_NORMAL
        }
        return HeartRateReading(bpm.toInt(), status)
    }

    /**
     * @param samsungStatus ค่า STATUS จาก Samsung SDK (0 = วัดสำเร็จ, -1 = ไม่ถูกต้อง)
     * @return null ถ้าการวัดไม่ถูกต้องหรือค่านอกช่วงที่เป็นไปได้
     */
    fun validateSkinTemperature(tempC: Float, samsungStatus: Int, maxTempC: Float): TemperatureReading? {
        if (samsungStatus != 0) return null
        if (tempC.isNaN() || tempC.isInfinite()) return null
        if (tempC < TEMP_MIN_PLAUSIBLE_C || tempC > TEMP_MAX_PLAUSIBLE_C) return null
        return TemperatureReading(tempC, if (tempC > maxTempC) 1 else 0)
    }
}
