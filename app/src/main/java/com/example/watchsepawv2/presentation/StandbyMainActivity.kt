package com.example.watchsepawv2.presentation

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.widget.EditText
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.wear.ambient.AmbientModeSupport
import com.example.watchsepawv2.data.AfeApiClient
import com.example.watchsepawv2.data.PreferenceRepository
import com.example.watchsepawv2.data.TelemetryRepository
import com.example.watchsepawv2.data.TelemetryState
import com.example.watchsepawv2.databinding.StandbymainBinding
import android.graphics.Color
import com.example.watchsepawv2.domain.AfeControlState
import com.example.watchsepawv2.domain.PermissionPlan
import com.example.watchsepawv2.service.BackgroundService
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/** หน้าหลัก: แสดงค่าจาก [TelemetryRepository] แบบ reactive (ไม่ poll SharedPreferences) */
class StandbyMainActivity : FragmentActivity(), AmbientModeSupport.AmbientCallbackProvider {

    private lateinit var binding: StandbymainBinding
    private lateinit var prefs: PreferenceRepository
    private val permissionQueue = ArrayDeque<List<String>>()

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            // ได้สิทธิ์ใหม่แล้ว บอก Service ให้เริ่มเซ็นเซอร์ทันที (ไม่ต้องเปิดแอปใหม่)
            startOrNotifyService(BackgroundService.ACTION_PERMISSIONS_UPDATED)
            requestNextPermissionStep()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = StandbymainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        prefs = PreferenceRepository(this)

        binding.btnLogOff.setOnClickListener {
            showPinDialog { pin ->
                if (pin == prefs.userPin) logOff() else
                    Toast.makeText(this, "รหัส PIN ไม่ถูกต้อง", Toast.LENGTH_SHORT).show()
            }
        }
        binding.btnSos.setOnClickListener { sendSos() }

        AmbientModeSupport.attach(this)

        // Service ต้องเริ่มหลังมีสิทธิ์ขั้นต่ำเท่านั้น (เดิมเริ่มก่อนผู้ใช้กดอนุญาต → GPS/HR ไม่ขึ้น)
        startOrNotifyService(null)
        permissionQueue.addAll(PermissionPlan.steps(Build.VERSION.SDK_INT, grantedPermissions()))
        requestNextPermissionStep()
    }

    override fun onStart() {
        super.onStart()
        // แจ้ง Service ว่าหน้าแอปเปิดอยู่ (เร่งวัดอุณหภูมิครั้งแรก/flush batch + ซิงก์ Safe Zone)
        startOrNotifyService(BackgroundService.ACTION_UI_FOREGROUND)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                TelemetryRepository.state.collect { render(it) }
            }
        }
    }

    override fun onStop() {
        startOrNotifyService(BackgroundService.ACTION_UI_BACKGROUND)
        super.onStop()
    }

    @SuppressLint("SetTextI18n")
    private fun render(s: TelemetryState) {
        val outOfZone = s.afeState == AfeControlState.STATE_3_ALERT
        if (outOfZone) {
            val alertColor = Color.parseColor("#FF8A80")
            binding.txtHeartRate.text = "นอกเขต"
            binding.txtHeartRate.setTextColor(alertColor)
            binding.txtTemperature.text = "นอกเขต"
            binding.txtTemperature.setTextColor(alertColor)
        } else {
            binding.txtHeartRate.setTextColor(Color.WHITE)
            binding.txtTemperature.setTextColor(Color.WHITE)
            binding.txtHeartRate.text = s.heartRateBpm?.toString() ?: "กำลังวัด..."
            binding.txtTemperature.text = s.skinTempC?.let { "%.1f°C".format(it) } ?: "กำลังวัด..."
        }
        binding.txtBattery.text = s.batteryPercent?.let { "$it%" } ?: "--%"
    }

    // ---------------- permissions / service ----------------
    private fun grantedPermissions(): Set<String> {
        val all = PermissionPlan.steps(Build.VERSION.SDK_INT, emptySet()).flatten() +
            PermissionPlan.REQUIRED_FOR_SERVICE
        return all.filter {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }.toSet()
    }

    private fun requestNextPermissionStep() {
        val step = permissionQueue.removeFirstOrNull() ?: return
        permissionLauncher.launch(step.toTypedArray())
    }

    private fun startOrNotifyService(action: String?) {
        if (prefs.isLoggedIn && PermissionPlan.canStartService(grantedPermissions())) {
            BackgroundService.start(this, action)
        }
    }

    // ---------------- actions ----------------
    private fun sendSos() {
        val uId = prefs.userId
        if (uId == "0") {
            Toast.makeText(this, "ยังไม่ได้เข้าสู่ระบบ", Toast.LENGTH_SHORT).show()
            return
        }
        startOrNotifyService(BackgroundService.ACTION_INCIDENT_LOCATION_SYNC)
        lifecycleScope.launch {
            val code = AfeApiClient.requestSos(uId)
            val msg = if (code == 200) "แจ้งขอความช่วยเหลือสำเร็จ" else "แจ้งขอความช่วยเหลือไม่สำเร็จ ($code)"
            Toast.makeText(this@StandbyMainActivity, msg, Toast.LENGTH_SHORT).show()
        }
    }

    private fun logOff() {
        prefs.clearSessionForLogOff()
        stopService(Intent(this, BackgroundService::class.java))
        SamsungHealthEventManager.unregister(this)
        startActivity(Intent(this, LoginActivity::class.java))
        finish()
    }

    private fun showPinDialog(onResult: (String) -> Unit) {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
        AlertDialog.Builder(this)
            .setTitle("โปรดระบุ PIN")
            .setView(input)
            .setPositiveButton("OK") { _, _ -> onResult(input.text.toString().trim()) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    override fun getAmbientCallback(): AmbientModeSupport.AmbientCallback =
        object : AmbientModeSupport.AmbientCallback() {}
}
