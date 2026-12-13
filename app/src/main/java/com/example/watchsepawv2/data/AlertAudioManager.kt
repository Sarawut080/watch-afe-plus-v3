package com.example.watchsepawv2.data

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.util.Log
import androidx.annotation.RawRes
import com.example.watchsepawv2.R
import com.example.watchsepawv2.domain.AlertSound

/** เล่นเสียงเขตปลอดภัยจากจุดเดียว (Service) และ release ทุกครั้ง ไม่ให้ MediaPlayer รั่ว */
class AlertAudioManager(context: Context) {
    private val appContext = context.applicationContext
    private var player: MediaPlayer? = null

    fun play(sound: AlertSound) = playRaw(
        when (sound) {
            AlertSound.SAFE_ZONE_IN -> R.raw.safezonein
            AlertSound.HOME_OUT -> R.raw.homeout
            AlertSound.SAFE_ZONE_OUT -> R.raw.safezoneout
        }
    )

    private fun playRaw(@RawRes resId: Int) {
        try {
            val audio = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            audio.setStreamVolume(
                AudioManager.STREAM_ALARM,
                audio.getStreamMaxVolume(AudioManager.STREAM_ALARM),
                0
            )
            release()
            val afd = appContext.resources.openRawResourceFd(resId) ?: return
            player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .build()
                )
                afd.use { setDataSource(it.fileDescriptor, it.startOffset, it.length) }
                setOnCompletionListener { release() }
                prepare()
                start()
            }
        } catch (e: Exception) {
            Log.e("AlertAudio", "play failed: ${e.message}")
        }
    }

    fun release() {
        player?.let {
            try { it.release() } catch (_: Exception) {}
        }
        player = null
    }
}
