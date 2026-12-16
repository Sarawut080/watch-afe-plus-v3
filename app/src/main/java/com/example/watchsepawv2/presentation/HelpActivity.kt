package com.example.watchsepawv2.presentation

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.os.CountDownTimer
import android.os.PowerManager
import android.view.WindowManager
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.example.watchsepawv2.data.AfeApiClient
import com.example.watchsepawv2.data.ApiPayloads
import com.example.watchsepawv2.data.FallSession
import com.example.watchsepawv2.data.PreferenceRepository
import com.example.watchsepawv2.data.TelemetryRepository
import com.example.watchsepawv2.databinding.ActivityHelpBinding
import com.example.watchsepawv2.service.BackgroundService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** หน้าแจ้งเตือนการล้ม: นับถอยหลัง 15 วินาที แล้วส่งสถานะ 3 ถ้าไม่ตอบ */
class HelpActivity : Activity() {

    private lateinit var binding: ActivityHelpBinding
    private lateinit var prefs: PreferenceRepository
    private var timer: CountDownTimer? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var answered = false

    /** ผู้ใช้กดปุ่มบนการแจ้งเตือนแล้ว → ปิดหน้านี้โดยไม่ส่งซ้ำ */
    private val handledReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            answered = true
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.attributes = window.attributes.apply { screenBrightness = 1f }

        try {
            val pm = getSystemService(POWER_SERVICE) as PowerManager
            @Suppress("DEPRECATION")
            wakeLock = pm.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                "FallHelp:WakeLock"
            ).apply { acquire(35_000L) }
        } catch (_: Exception) {
        }

        binding = ActivityHelpBinding.inflate(layoutInflater)
        setContentView(binding.root)
        prefs = PreferenceRepository(this)

        ContextCompat.registerReceiver(
            this, handledReceiver, IntentFilter(FallSession.ACTION_FALL_HANDLED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        binding.btnOk.setOnClickListener { respond(1, "ยืนยันว่าปลอดภัย") }
        binding.btnNotOk.setOnClickListener { respond(2, "แจ้งเตือนขอความช่วยเหลือแล้ว") }
        startCountdown()
    }

    private fun startCountdown() {
        timer = object : CountDownTimer(15_000, 1_000) {
            override fun onTick(millisUntilFinished: Long) {
                binding.txtTimer.text = (millisUntilFinished / 1000).toInt().toString()
            }

            override fun onFinish() {
                binding.txtTimer.text = "0"
                if (FallSession.handled || answered) {
                    finish()
                    return
                }
                binding.txtHelp.text = "กำลังแจ้งเตือน..."
                respond(3, "แจ้งเตือนขอความช่วยเหลือแล้ว")
            }
        }.also { it.start() }
    }

    private fun respond(status: Int, message: String) {
        if (answered) return
        answered = true
        FallSession.markHandled()
        timer?.cancel()
        prefs.fallStatus = status
        sendFall(status)
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        startActivity(
            Intent(this, StandbyMainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        finish()
    }

    private fun sendFall(status: Int) {
        val imu = TelemetryRepository.latestImu
        val s = TelemetryRepository.state.value
        val last = prefs.lastLocation()
        val payload = ApiPayloads.fall(
            prefs.userId, prefs.takecareId, imu[0], imu[1], imu[2], status,
            s.latitude ?: last?.first ?: 0.0, s.longitude ?: last?.second ?: 0.0
        )
        // scope ระดับ process: ส่งต่อได้แม้ Activity ถูกปิด
        sendScope.launch { AfeApiClient.sendFall(payload) }
        BackgroundService.start(this, BackgroundService.ACTION_INCIDENT_LOCATION_SYNC)
    }

    override fun onDestroy() {
        super.onDestroy()
        timer?.cancel()
        try { unregisterReceiver(handledReceiver) } catch (_: Exception) {}
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        try { wakeLock?.takeIf { it.isHeld }?.release() } catch (_: Exception) {}
        wakeLock = null
    }

    private companion object {
        val sendScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
