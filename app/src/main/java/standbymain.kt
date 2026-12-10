package com.example.watchsepawv2.presentation

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.media.MediaPlayer
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.GestureDetector
import android.view.MotionEvent
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.VisibleForTesting
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.wear.ambient.AmbientModeSupport
import com.android.volley.RequestQueue
import com.android.volley.toolbox.Volley
import com.example.watchsepawv2.R
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationServices
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.time.Duration

class standbymain : FragmentActivity(), AmbientModeSupport.AmbientCallbackProvider, TrackerObserver,
    ConnectionObserver {
    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var requestQueue: RequestQueue
    private lateinit var txtTemperature: TextView
    private lateinit var txtHeartRate: TextView
    private lateinit var txtBattery: TextView
    private lateinit var preferenceData: MyPreferenceData
    private val appTag = "standbymain"

    private val REQ_BODY_SENSORS = 100
    private val REQ_BODY_SENSORS_BACKGROUND = 101
    private val REQ_POST_NOTIFICATIONS = 102
    private val REQ_FINE_LOCATION = 103
    private val REQ_BACKGROUND_LOCATION = 104

    private fun isGranted(permission: String): Boolean =
        ActivityCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun hasPostNotifications(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            isGranted(Manifest.permission.POST_NOTIFICATIONS) else true

    private fun hasLocationPermissions(): Boolean {
        val fine = isGranted(Manifest.permission.ACCESS_FINE_LOCATION)
        val bg = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
            isGranted(Manifest.permission.ACCESS_BACKGROUND_LOCATION) else true
        return fine && bg
    }

    private fun hasSensorsPermissions(): Boolean {
        val body = isGranted(Manifest.permission.BODY_SENSORS)
        val bg = if (Build.VERSION.SDK_INT >= 34)
            isGranted(Manifest.permission.BODY_SENSORS_BACKGROUND) else true
        return body && bg
    }

    private fun hasAllRuntimePermissions(): Boolean =
        hasPostNotifications() && hasLocationPermissions() && hasSensorsPermissions()

    private fun requestAllRuntimePermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !isGranted(Manifest.permission.POST_NOTIFICATIONS)
        ) {
            ActivityCompat.requestPermissions(
                this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_POST_NOTIFICATIONS
            )
            return
        }

        if (!isGranted(Manifest.permission.BODY_SENSORS)) {
            ActivityCompat.requestPermissions(
                this, arrayOf(Manifest.permission.BODY_SENSORS), REQ_BODY_SENSORS
            )
            return
        }
        if (Build.VERSION.SDK_INT >= 34 &&
            !isGranted(Manifest.permission.BODY_SENSORS_BACKGROUND)
        ) {
            ActivityCompat.requestPermissions(
                this, arrayOf(Manifest.permission.BODY_SENSORS_BACKGROUND),
                REQ_BODY_SENSORS_BACKGROUND
            )
            return
        }

        if (!isGranted(Manifest.permission.ACCESS_FINE_LOCATION)) {
            ActivityCompat.requestPermissions(
                this, arrayOf(Manifest.permission.ACCESS_FINE_LOCATION), REQ_FINE_LOCATION
            )
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            !isGranted(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        ) {
            ActivityCompat.requestPermissions(
                this, arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION),
                REQ_BACKGROUND_LOCATION
            )
            return
        }

        Log.d(appTag, "✅ All runtime permissions granted")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.standbymain)

        preferenceData = MyPreferenceData(this)
        myPreferenceMain = preferenceData

        txtHeartRate = findViewById(R.id.txtHeartRate)
        txtTemperature = findViewById(R.id.txtTemperature)
        txtBattery = findViewById(R.id.txtBattery)

        findViewById<ImageButton>(R.id.btnLogOff).setOnClickListener {
            val uPin = preferenceData.getUserPin()
            showInputDialog(this, "โปรดระบุ PIN") { inputText ->
                if (uPin == inputText.trim()) {
                    goToLogOff(preferenceData)
                } else {
                    Toast.makeText(this, "รหัส PIN ไม่ถูกต้อง", Toast.LENGTH_SHORT).show()
                }
            }
        }

        findViewById<androidx.constraintlayout.widget.ConstraintLayout>(R.id.btnSos).setOnClickListener {
            val uId = preferenceData.getUserId()
            if (uId != "0") {
                Thread {
                    val statusCode = requestSOS(uId)
                    runOnUiThread {
                        if (statusCode == 200) {
                            Toast.makeText(this, "แจ้งขอความช่วยเหลือสำเร็จ", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(this, "แจ้งขอความช่วยเหลือไม่สำเร็จ ($statusCode)", Toast.LENGTH_SHORT).show()
                        }
                    }
                }.start()
            } else {
                Toast.makeText(this, "ยังไม่ได้เข้าสู่ระบบ", Toast.LENGTH_SHORT).show()
            }
        }

        requestAllRuntimePermissions()

        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)
        requestQueue = Volley.newRequestQueue(this)
        uid = preferenceData.getUserId()
        r1 = preferenceData.getR1().toDoubleOrNull() ?: 0.0
        r2 = preferenceData.getR2().toDoubleOrNull() ?: 0.0
        safeZoneLat = preferenceData.getLat().toDoubleOrNull() ?: 0.0
        safeZoneLong = preferenceData.getLong().toDoubleOrNull() ?: 0.0

        // Start Foreground Service
        val serviceIntent = Intent(this, BackgroundService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ContextCompat.startForegroundService(this, serviceIntent)
        } else {
            startService(serviceIntent)
        }

        AmbientModeSupport.attach(this)
        startDataUpdateLoop()
    }

    private fun startDataUpdateLoop() {
        val updateRunnable = object : Runnable {
            @SuppressLint("SetTextI18n")
            override fun run() {
                val hrValue = preferenceData.getHeartRate()
                txtHeartRate.text = if (hrValue == "0" || hrValue.isEmpty()) "--" else hrValue

                val temp = preferenceData.getTemperature()
                val tempFormatted = temp.toFloatOrNull()?.let { "%.1f".format(it) } ?: "--"
                txtTemperature.text = "$tempFormatted°C"

                // Update Battery
                val bm = getSystemService(Context.BATTERY_SERVICE) as BatteryManager
                val level = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                txtBattery.text = "$level%"
                batLevel = level

                refreshDisplay(r1, r2)
                handler.postDelayed(this, 10_000)
            }
        }
        handler.post(updateRunnable)
    }

    override fun getAmbientCallback(): AmbientModeSupport.AmbientCallback = MyAmbientCallback()

    override fun onSkinTemperatureChanged(status: Int, wristSkinTemperature: Float) {
        runOnUiThread {
            txtTemperature.text = "%.1f°C".format(wristSkinTemperature)
        }
    }

    override fun notifyTrackerError(errorResourceId: Int) {
        Log.e(appTag, "Tracker Error resource ID: $errorResourceId")
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
    }

    private fun showInputDialog(context: Context, title: String, onResult: (String) -> Unit) {
        val input = android.widget.EditText(context)
        input.inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
        AlertDialog.Builder(context)
            .setTitle(title)
            .setView(input)
            .setPositiveButton("OK") { _, _ -> onResult(input.text.toString()) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    @SuppressLint("SetTextI18n")
    fun refreshDisplay(r1: Double, r2: Double) {
        val textStatus = findViewById<TextView>(R.id.txtStatus) ?: return
        if (curLat != 0.0 && curLong != 0.0) {
            if (distance <= r1) {
                textStatus.text = "สถานะ: อยู่ในบ้าน"
                if (status != 0) controllSound(currentSong3[0])
                status = 0
            } else if (distance > r1 && distance <= r2) {
                textStatus.text = "สถานะ: นอกบ้าน"
                if (status != 1) {
                    if (currentSong2.isNotEmpty()) controllSound(currentSong2[0])
                }
                status = 1
            } else {
                textStatus.text = "สถานะ: ออกนอกพื้นที่"
                if (status != 2) {
                    if (currentSong.isNotEmpty()) controllSound(currentSong[0])
                }
                status = 2
            }
        }
    }

    fun controllSound(song: Int) {
        mediaPlayer?.stop()
        mediaPlayer = MediaPlayer.create(this, song)
        mediaPlayer?.start()
    }

    fun hasGps(): Boolean = packageManager.hasSystemFeature(PackageManager.FEATURE_LOCATION_GPS)

    inner class MyAmbientCallback : AmbientModeSupport.AmbientCallback() {
        override fun onEnterAmbient(ambientDetails: Bundle?) {
            super.onEnterAmbient(ambientDetails)
        }
        override fun onUpdateAmbient() {
            super.onUpdateAmbient()
        }
        override fun onExitAmbient() {
            super.onExitAmbient()
        }
    }

    private fun requestSOS(uId: String): Int {
        val client = OkHttpClient()
        // endpoint จริงชื่อ requestSOS และอ่านฟิลด์ uid ตัวเล็ก (ของเดิมยิง sentSos + uId จึงได้ 404)
        val url = "${ApiConfig.BASE_URL}/api/requestSOS"
        val body = """{"uid": "$uId"}""".toRequestBody("application/json".toMediaTypeOrNull())
        val request = Request.Builder().url(url).post(body).build()
        return try {
            client.newCall(request).execute().use { it.code }
        } catch (e: Exception) {
            -1
        }
    }

    private fun goToLogOff(pref: MyPreferenceData) {
        pref.setLoginStatus(false)
        startActivity(Intent(this, login::class.java))
        finish()
    }

    override fun onConnectionResult(stringResourceId: Int) {
        Log.d(appTag, "Connection Result resource ID: $stringResourceId")
    }

    override fun onSkinTemperatureAvailability(isAvailable: Boolean) {
        Log.d(appTag, "Skin Temperature Available: $isAvailable")
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            requestAllRuntimePermissions()
        }
    }

    companion object {
        var run_app = true
        const val TAG = "standbymain"
        lateinit var myPreferenceMain: MyPreferenceData
        var uid = "0"
        var curLat = 0.0
        var curLong = 0.0
        var safeZoneLat = 0.0
        var safeZoneLong = 0.0
        var r1 = 0.0
        var r2 = 0.0
        var distance = 0
        var distanceKM = "0"
        var status = 0
        var batLevel = 0
        var response = 0
        var mediaPlayer: MediaPlayer? = null
        val currentSong = mutableListOf<Int>().apply {
            // Mapping from old resources if they exist or new ones
            add(R.raw.safezoneout)
        }
        val currentSong2 = mutableListOf<Int>().apply {
            add(R.raw.homeout)
        }
        val currentSong3 = mutableListOf<Int>().apply {
            add(R.raw.safezonein)
        }
    }
}
