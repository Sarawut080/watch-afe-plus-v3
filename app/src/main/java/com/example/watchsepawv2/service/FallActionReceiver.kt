package com.example.watchsepawv2.service

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.watchsepawv2.data.AfeApiClient
import com.example.watchsepawv2.data.ApiPayloads
import com.example.watchsepawv2.data.FallSession
import com.example.watchsepawv2.data.PreferenceRepository
import com.example.watchsepawv2.data.TelemetryRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** ปุ่ม "โอเค"/"ไม่โอเค" บนการแจ้งเตือนการล้ม */
class FallActionReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_OK = "com.example.watchsepawv2.FALL_OK"
        const val ACTION_NOT_OK = "com.example.watchsepawv2.FALL_NOT_OK"
        const val NOTIF_ID = 999
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    override fun onReceive(context: Context, intent: Intent) {
        val fallStatus = when (intent.action) {
            ACTION_OK -> 1
            ACTION_NOT_OK -> 2
            else -> return
        }
        val prefs = PreferenceRepository(context)
        prefs.fallStatus = fallStatus
        FallSession.markHandled()

        // ปิดแจ้งเตือน และสั่งปิดหน้า HelpActivity (ไม่ให้นับถอยหลังแล้วส่งซ้ำ)
        (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(NOTIF_ID)
        context.sendBroadcast(Intent(FallSession.ACTION_FALL_HANDLED).setPackage(context.packageName))
        BackgroundService.start(context, BackgroundService.ACTION_INCIDENT_LOCATION_SYNC)

        val imu = TelemetryRepository.latestImu
        val state = TelemetryRepository.state.value
        val last = prefs.lastLocation()
        val payload = ApiPayloads.fall(
            prefs.userId, prefs.takecareId, imu[0], imu[1], imu[2], fallStatus,
            state.latitude ?: last?.first ?: 0.0,
            state.longitude ?: last?.second ?: 0.0
        )

        // goAsync: ให้ระบบไม่ฆ่า receiver ก่อนส่งถึง server
        val pending = goAsync()
        scope.launch {
            try {
                AfeApiClient.sendFall(payload)
            } finally {
                pending.finish()
            }
        }
    }
}
