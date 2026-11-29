package com.beaconradar

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/** 提醒：震动 + 闹钟铃声。铃声走闹钟通道，静音模式也能听见 */
class AlertPlayer(private val context: Context) {

    private var ringtone: Ringtone? = null

    @SuppressLint("MissingPermission")
    fun fire(vibrate: Boolean, sound: Boolean) {
        if (vibrate) vibratePhone()

        if (sound && ringtone == null) {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            if (uri != null) {
                runCatching {
                    ringtone = RingtoneManager.getRingtone(context, uri).apply {
                        audioAttributes = AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                            isLooping = false
                        }
                        play()
                    }
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun vibratePhone() {
        val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
        vibrator?.let { v ->
            runCatching {
                v.vibrate(
                    VibrationEffect.createWaveform(
                        longArrayOf(0, 320, 160, 320, 160, 700),
                        -1
                    )
                )
            }
        }
    }

    fun stopSound() {
        runCatching { ringtone?.stop() }
        ringtone = null
    }
}
