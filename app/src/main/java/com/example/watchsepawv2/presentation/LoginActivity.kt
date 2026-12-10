package com.example.watchsepawv2.presentation

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.example.watchsepawv2.data.AfeApiClient
import com.example.watchsepawv2.data.LoginResponseParser
import com.example.watchsepawv2.data.PreferenceRepository
import com.example.watchsepawv2.databinding.LoginBinding
import com.example.watchsepawv2.domain.AppNavigationPolicy
import kotlinx.coroutines.launch

class LoginActivity : ComponentActivity() {
    private lateinit var binding: LoginBinding
    private lateinit var prefs: PreferenceRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = PreferenceRepository(this)

        // จำสถานะ: เคย login + เลือกโหมดแล้ว → เข้าหน้าหลักทันที
        val destination = AppNavigationPolicy.destination(prefs.isLoggedIn, prefs.isFallModeSelected)
        if (destination != AppNavigationPolicy.Destination.LOGIN) {
            navigate(destination)
            return
        }

        binding = LoginBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.btnConnect.setOnClickListener {
            val uId = binding.inputID.text.toString()
            val uPin = binding.inputPIN.text.toString()
            connect(uId, uPin)
        }
    }

    private fun connect(uId: String, uPin: String) {
        binding.btnConnect.isEnabled = false
        lifecycleScope.launch {
            val result = AfeApiClient.login(uId, uPin)
            binding.btnConnect.isEnabled = true
            result.fold(
                onSuccess = { json ->
                    val response = LoginResponseParser.parse(json, uId, uPin)
                    val session = response.session
                    if (response.success && session != null) {
                        prefs.saveLoginSession(session)
                        Toast.makeText(
                            this@LoginActivity,
                            "การเชื่อมต่อกับ ผู้ดูแลรหัส $uId สำเร็จ",
                            Toast.LENGTH_SHORT
                        ).show()
                        navigate(AppNavigationPolicy.destination(true, prefs.isFallModeSelected))
                    } else {
                        showAlert("การเชื่อมต่อผิดพลาด โปรดตรวจสอบ ID: $uId หรือ PIN: $uPin อีกครั้ง")
                    }
                },
                onFailure = { e ->
                    showAlert("การเชื่อมต่อผิดพลาด โปรดตรวจสอบ สัญญาณอินเทอร์เน็ต: ${e.message}")
                }
            )
        }
    }

    private fun showAlert(message: String) {
        AlertDialog.Builder(this)
            .setTitle("!!! แจ้งเตือน !!!")
            .setMessage(message)
            .setPositiveButton("OK", null)
            .show()
    }

    private fun navigate(destination: AppNavigationPolicy.Destination) {
        val target = when (destination) {
            AppNavigationPolicy.Destination.STANDBY -> StandbyMainActivity::class.java
            else -> ServiceSelectionActivity::class.java
        }
        startActivity(Intent(this, target))
        finish()
    }
}
