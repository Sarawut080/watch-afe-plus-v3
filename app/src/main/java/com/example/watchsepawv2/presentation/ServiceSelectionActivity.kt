package com.example.watchsepawv2.presentation

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityCompat
import com.example.watchsepawv2.data.PreferenceRepository
import com.example.watchsepawv2.databinding.ActivityServiceSelectionBinding
import com.example.watchsepawv2.domain.PermissionPlan
import com.example.watchsepawv2.service.BackgroundService

class ServiceSelectionActivity : ComponentActivity() {
    private lateinit var prefs: PreferenceRepository

    private val activityRecognitionPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                selectSamsungHealthServices()
            } else {
                Toast.makeText(
                    this,
                    "Activity recognition permission is required for Samsung fall events",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = PreferenceRepository(this)
        val binding = ActivityServiceSelectionBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnAfePlus.setOnClickListener {
            prefs.selectFallMode(PreferenceRepository.FALL_MODE_CUSTOM)
            SamsungHealthEventManager.unregister(this)
            notifyServiceFallModeChanged()
            navigateToMain()
        }

        binding.btnHealthServices.setOnClickListener {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
                ActivityCompat.checkSelfPermission(this, Manifest.permission.ACTIVITY_RECOGNITION) ==
                PackageManager.PERMISSION_GRANTED
            ) {
                selectSamsungHealthServices()
            } else {
                activityRecognitionPermissionLauncher.launch(Manifest.permission.ACTIVITY_RECOGNITION)
            }
        }
    }

    private fun selectSamsungHealthServices() {
        prefs.selectFallMode(PreferenceRepository.FALL_MODE_SAMSUNG)
        SamsungHealthEventManager.register(this)
        notifyServiceFallModeChanged()
        navigateToMain()
    }

    /** แจ้ง Service เฉพาะเมื่อมีสิทธิ์พอเริ่มได้ (มิฉะนั้นหน้าหลักจะเริ่มให้หลังขอสิทธิ์) */
    private fun notifyServiceFallModeChanged() {
        val granted = PermissionPlan.REQUIRED_FOR_SERVICE.filter {
            ActivityCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }.toSet()
        if (PermissionPlan.canStartService(granted)) {
            BackgroundService.start(this, BackgroundService.ACTION_SET_FALL_MODE)
        }
    }

    private fun navigateToMain() {
        startActivity(Intent(this, StandbyMainActivity::class.java))
        finish()
    }
}
