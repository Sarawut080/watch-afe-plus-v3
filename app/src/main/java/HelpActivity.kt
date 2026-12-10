package com.example.watchsepawv2.presentation

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.CountDownTimer
import android.os.PowerManager
import android.util.Log
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.widget.AppCompatButton
import androidx.constraintlayout.widget.ConstraintLayout
import com.example.watchsepawv2.R
import com.example.watchsepawv2.presentation.standbymain.Companion.curLat
import com.example.watchsepawv2.presentation.standbymain.Companion.curLong
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import okhttp3.MediaType.Companion.toMediaTypeOrNull

class HelpActivity : Activity() {

    private lateinit var txtHelp: TextView
    private lateinit var txtTimer: TextView
    private lateinit var btnOk: AppCompatButton
    private lateinit var btnNotOk: ConstraintLayout
    private lateinit var preferenceData: MyPreferenceData
    private var timer: CountDownTimer? = null

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                        WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.attributes = window.attributes.apply { screenBrightness = 1f }

        try {
            val pm = getSystemService(POWER_SERVICE) as PowerManager
            @Suppress("DEPRECATION")
            wakeLock = pm.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                "FallHelp:WakeLock"
            )
            wakeLock?.acquire(35_000L)
        } catch (_: Exception) { }

        setContentView(R.layout.activity_help)

        txtHelp = findViewById(R.id.txtHelp)
        txtTimer = findViewById(R.id.txtTimer)
        btnOk = findViewById(R.id.btnOk)
        btnNotOk = findViewById(R.id.btnNotOk)

        preferenceData = MyPreferenceData(this)

        startCountdown()

        btnOk.setOnClickListener {
            val fallstatus = 1
            preferenceData.setFallStatus(fallstatus)
            sendFallToServer(preferenceData, fallstatus)
            Toast.makeText(this, "ยืนยันว่าปลอดภัย", Toast.LENGTH_SHORT).show()
            navigateToMainActivity()
        }

        btnNotOk.setOnClickListener {
            val fallstatus = 2
            preferenceData.setFallStatus(fallstatus)
            sendFallToServer(preferenceData, fallstatus)
            Toast.makeText(this, "แจ้งเตือนขอความช่วยเหลือแล้ว", Toast.LENGTH_SHORT).show()
            navigateToMainActivity()
        }
    }

    private fun startCountdown() {
        timer = object : CountDownTimer(15000, 1000) {
            override fun onTick(millisUntilFinished: Long) {
                val secondsRemaining = (millisUntilFinished / 1000).toInt()
                txtTimer.text = secondsRemaining.toString()
            }

            override fun onFinish() {
                txtTimer.text = "0"
                txtHelp.text = "กำลังแจ้งเตือน..."
                val fallStatus = 3
                preferenceData.setFallStatus(fallStatus)
                sendFallToServer(preferenceData, fallStatus)
                Toast.makeText(this@HelpActivity, "แจ้งเตือนขอความช่วยเหลือแล้ว", Toast.LENGTH_SHORT).show()
                navigateToMainActivity()
            }
        }
        timer?.start()
    }

    private fun navigateToMainActivity() {
        val intent = Intent(this, standbymain::class.java)
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(intent)
        finish()
    }

    private fun sendFallToServer(preferenceData: MyPreferenceData, fallStatus: Int) {
        val client = OkHttpClient()
        val url = "${ApiConfig.BASE_URL}/api/sentFall"
        val jsonBody = """
            {
                "users_id": "${preferenceData.getUserId()}",
                "takecare_id": "${preferenceData.getTakecareId()}",
                "x_axis": "${preferenceData.getXAxis()}",
                "y_axis": "${preferenceData.getYAxis()}",
                "z_axis": "${preferenceData.getZAxis()}",
                "fall_status": "$fallStatus",
                "latitude": "$curLat",
                "longitude": "$curLong"
            }
        """.trimIndent()

        // แก้ไขตาม Logic เดิม ถ้า AesCrypto มีอยู่จริง
        // ถ้า compile error ที่ AesCrypto ให้แจ้งนะครับ
        val encryptedBody = AesCrypto.encrypt(jsonBody).toString()
            .toRequestBody("application/json".toMediaTypeOrNull())

        val request = Request.Builder()
            .url(url)
            .put(encryptedBody)
            .addHeader("Content-Type", "application/json")
            .build()

        Thread {
            try {
                client.newCall(request).enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        Log.d("FALL_API", "❌ Error: ${e.message}")
                    }
                    override fun onResponse(call: Call, response: Response) {
                        Log.d("FALL_API", "✅ Sent: ${response.code}")
                    }
                })
            } catch (e: IOException) {
                Log.d("FALL_API", "❌ IOException: ${e.message}")
            }
        }.start()
    }

    override fun onDestroy() {
        super.onDestroy()
        timer?.cancel()
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        try { wakeLock?.release() } catch (_: Exception) {}
        wakeLock = null
    }
}
