package com.krishna.sleeptimer

import android.content.ComponentName
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.KeyEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 3-layer media-stop engine:
 * 1. KEYCODE_MEDIA_STOP + KEYCODE_MEDIA_PAUSE via AudioManager.
 * 2. transportControls.stop() + .pause() on all active external MediaSessions.
 * 3. Brief AUDIOFOCUS_GAIN claim if AudioManager.isMusicActive remains true.
 */
object MediaKiller {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile private var lastKillAt = 0L

    fun hasNotificationAccess(context: Context): Boolean {
        val enabled = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners") ?: return false
        return enabled.contains(context.packageName)
    }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun isExternalMediaPlaying(context: Context): Boolean {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        if (am?.isMusicActive == true) return true
        return runCatching {
            val msm = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return@runCatching false
            val cn = ComponentName(context, SleepMediaListenerService::class.java)
            msm.getActiveSessions(cn).any { ctrl ->
                val st = ctrl.playbackState?.state
                ctrl.packageName != context.packageName &&
                    (st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_BUFFERING)
            }
        }.getOrDefault(false)
    }

    fun stopAll(context: Context, countBlock: Boolean = false) {
        val c = context.applicationContext
        val now = System.currentTimeMillis()
        if (now - lastKillAt < 350L) return
        lastKillAt = now

        if (countBlock) {
            val prefs = SleepPrefs(c)
            prefs.blockedCount = prefs.blockedCount + 1
        }

        scope.launch {
            runCatching {
                val am = c.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                if (am != null) {
                    am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_STOP))
                    am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_STOP))
                    am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE))
                    am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE))
                }
                val msm = c.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
                val cn = ComponentName(c, SleepMediaListenerService::class.java)
                runCatching {
                    msm?.getActiveSessions(cn)?.forEach { ctrl ->
                        if (ctrl.packageName != c.packageName) {
                            runCatching { ctrl.transportControls.stop() }
                            runCatching { ctrl.transportControls.pause() }
                        }
                    }
                }
                delay(350L)
                if (am != null && am.isMusicActive && Build.VERSION.SDK_INT >= 26) {
                    val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
                        .setOnAudioFocusChangeListener { }
                        .build()
                    am.requestAudioFocus(req)
                    delay(800L)
                    am.abandonAudioFocusRequest(req)
                }
            }
        }
    }
}
