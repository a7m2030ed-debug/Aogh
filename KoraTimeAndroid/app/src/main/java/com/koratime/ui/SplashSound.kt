package com.koratime.ui

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import com.koratime.R

/**
 * هتاف الجماهير مع شاشة البداية.
 *
 * يُحترم وضع الجوال: الصامت والاهتزاز لا يُسمع فيهما شيء، ومن أطفأه من
 * الإعدادات لا يسمعه. ويخفت الصوت تدريجياً حين تختفي الشاشة بدل أن ينقطع.
 */
object SplashSound {

    private var player: MediaPlayer? = null
    private val main = Handler(Looper.getMainLooper())

    fun start(context: Context) {
        if (player != null) return
        val audio = context.getSystemService(AudioManager::class.java) ?: return
        if (audio.ringerMode != AudioManager.RINGER_MODE_NORMAL) return

        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val created = try {
            MediaPlayer.create(context, R.raw.splash_crowd, attributes, audio.generateAudioSessionId())
        } catch (_: Exception) {
            null
        } ?: return

        player = created
        created.setOnCompletionListener { release(it) }
        try {
            created.start()
        } catch (_: Exception) {
            release(created)
        }
    }

    /** يخفت خلال نصف ثانية ثم يتوقّف. */
    fun fadeOut() {
        val current = player ?: return
        val steps = 10
        for (step in 1..steps) {
            main.postDelayed({
                if (player !== current) return@postDelayed
                val volume = 1f - step.toFloat() / steps
                try {
                    current.setVolume(volume, volume)
                } catch (_: Exception) {
                }
                if (step == steps) release(current)
            }, step * 150L)
        }
    }

    fun stop() {
        player?.let { release(it) }
    }

    private fun release(target: MediaPlayer) {
        if (player !== target) return
        player = null
        try {
            target.stop()
        } catch (_: Exception) {
        }
        target.release()
    }
}
