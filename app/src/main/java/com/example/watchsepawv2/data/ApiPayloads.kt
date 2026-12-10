package com.example.watchsepawv2.data

import org.json.JSONObject

/** ที่อยู่ backend รวมไว้จุดเดียว (ไม่ลงท้ายด้วย `/` เพื่อกัน `//api/...`) */
object ApiConfig {
    const val BASE_URL = "https://afe-plus-v3-production.up.railway.app"

    fun url(path: String): String = BASE_URL.trimEnd('/') + "/" + path.trimStart('/')
}

/** สร้าง JSON payload ด้วย JSONObject (escape ถูกต้อง) — ชื่อฟิลด์ตรงกับ backend เดิม */
object ApiPayloads {
    fun fall(
        userId: String, takecareId: String,
        x: Float, y: Float, z: Float,
        fallStatus: Int, lat: Double, lon: Double
    ): JSONObject = JSONObject()
        .put("users_id", userId)
        .put("takecare_id", takecareId)
        .put("x_axis", x.toString())
        .put("y_axis", y.toString())
        .put("z_axis", z.toString())
        .put("fall_status", fallStatus.toString())
        .put("latitude", lat.toString())
        .put("longitude", lon.toString())

    fun heartRate(userId: String, takecareId: String, bpm: Int, status: Int): JSONObject =
        JSONObject()
            .put("uId", userId)
            .put("takecare_id", takecareId)
            .put("bpm", bpm.toString())
            .put("status", status.toString())

    fun temperature(userId: String, takecareId: String, celsius: Float, status: Int): JSONObject =
        JSONObject()
            .put("uId", userId)
            .put("takecare_id", takecareId)
            .put("temperature_value", celsius.toString())
            .put("status", status.toString())

    fun location(
        userId: String, takecareId: String,
        distance: Int, lat: Double, lon: Double, battery: Int, status: Int
    ): JSONObject = JSONObject()
        .put("uId", userId)
        .put("takecare_id", takecareId)
        .put("distance", distance.toString())
        .put("latitude", lat.toString())
        .put("longitude", lon.toString())
        .put("battery", battery.toString())
        .put("status", status.toString())

    fun sos(userId: String): JSONObject = JSONObject().put("uid", userId)
}

/** ผลตอบกลับของ /api/watchconnphone */
data class LoginResponse(val success: Boolean, val session: LoginSession?)

object LoginResponseParser {
    fun parse(json: JSONObject, userId: String, userPin: String): LoginResponse {
        val ok = json.optString("status") == "true"
        if (!ok) return LoginResponse(false, null)
        return LoginResponse(
            true,
            LoginSession(
                userId = userId,
                userPin = userPin,
                safeZoneLat = json.optString("lat", "0.0"),
                safeZoneLong = json.optString("long", "0.0"),
                r1 = json.optString("r1", "0.0"),
                r2 = json.optString("r2", "0.0"),
                takecareId = json.optString("takecare_id", "0")
            )
        )
    }
}
