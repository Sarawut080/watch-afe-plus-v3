package com.example.watchsepawv2.data

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

data class LocationRequestStatus(
    val requested: Boolean,
    val requestedAt: Long? = null
)

/**
 * Client เดียวของทั้งแอป (แชร์ OkHttpClient/ConnectionPool/Dispatcher ตัวเดียว
 * แทนการ `OkHttpClient()` ใหม่ทุกครั้งซึ่งทำให้เธรดและ socket รั่ว)
 */
object AfeApiClient {
    private const val TAG = "AfeApi"
    private val JSON = "application/json".toMediaType()

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    // ---------- Upload (เข้ารหัส AES + PUT) ----------
    suspend fun sendFall(payload: JSONObject): Int = putEncrypted("api/sentFall", payload)
    suspend fun sendHeartRate(payload: JSONObject): Int = putEncrypted("api/sentHeartRate", payload)
    suspend fun sendTemperature(payload: JSONObject): Int = putEncrypted("api/sentTemperature", payload)
    suspend fun sendLocation(payload: JSONObject): Int = putEncrypted("api/sentlocation", payload)

    /** ตรวจสอบว่าฝั่งเว็บแอปกำลังเปิดดูพิกัดอยู่หรือไม่ */
    suspend fun checkLocationRequest(userId: String, takecareId: String): LocationRequestStatus {
        val url = ApiConfig.url("api/watch/location-request").toHttpUrl().newBuilder()
            .addQueryParameter("uId", userId)
            .addQueryParameter("takecare_id", takecareId)
            .build()
        return try {
            val text = executeForBody(Request.Builder().url(url).get().build())
            val json = JSONObject(text)
            val requested = json.optBoolean("requested", false)
            val requestedAt = if (json.isNull("requestedAt")) null else json.optLong("requestedAt")
            LocationRequestStatus(requested = requested, requestedAt = requestedAt)
        } catch (e: Exception) {
            Log.w(TAG, "checkLocationRequest failed: ${e.message}")
            LocationRequestStatus(requested = false, requestedAt = null)
        }
    }

    /** SOS ใช้ POST แบบไม่เข้ารหัส ตามที่ backend เดิมกำหนด */
    suspend fun requestSos(userId: String): Int {
        val body = ApiPayloads.sos(userId).toString().toRequestBody(JSON)
        return execute(Request.Builder().url(ApiConfig.url("api/requestSOS")).post(body).build())
    }

    /** @return ผลตอบกลับ JSON หรือ null ถ้าเชื่อมต่อ/แปลงไม่สำเร็จ */
    suspend fun login(userId: String, userPin: String): Result<JSONObject> {
        val url = ApiConfig.url("api/watchconnphone").toHttpUrl().newBuilder()
            .addQueryParameter("uId", userId)
            .addQueryParameter("uPin", userPin)
            .build()
        return try {
            val text = executeForBody(Request.Builder().url(url).get().build())
            Result.success(JSONObject(text))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun putEncrypted(path: String, payload: JSONObject): Int {
        val body = AesCrypto.encrypt(payload.toString()).toString().toRequestBody(JSON)
        val request = Request.Builder()
            .url(ApiConfig.url(path))
            .put(body)
            .addHeader("Content-Type", "application/json")
            .build()
        return execute(request)
    }

    /** @return HTTP status code หรือ -1 เมื่อเชื่อมต่อไม่ได้ (ไม่ throw) */
    private suspend fun execute(request: Request): Int = withContext(Dispatchers.IO) {
        try {
            awaitResponse(request).use { it.code }
        } catch (e: IOException) {
            Log.w(TAG, "${request.url.encodedPath} failed: ${e.message}")
            -1
        }
    }

    private suspend fun executeForBody(request: Request): String = withContext(Dispatchers.IO) {
        awaitResponse(request).use { it.body?.string().orEmpty() }
    }

    private suspend fun awaitResponse(request: Request): Response =
        suspendCancellableCoroutine { cont ->
            val call = client.newCall(request)
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWith(Result.failure(e))
                }

                override fun onResponse(call: Call, response: Response) {
                    if (cont.isActive) cont.resume(response) else response.close()
                }
            })
        }
}
