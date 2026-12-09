package com.krishna.sleeptimer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class SleepTimerService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var prefs: SleepPrefs
    private var audioManager: AudioManager? = null
    private var playbackCallback: AudioManager.AudioPlaybackCallback? = null
    private var started = false
    private var lastNotifKey = ""

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (prefs.mediaLocked && MediaKiller.isExternalMediaPlaying(this@SleepTimerService)) {
                MediaKiller.stopAll(this@SleepTimerService, countBlock = true)
                updateNotification()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        prefs = SleepPrefs(this)
        ensureChannel(this)
        audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        if (Build.VERSION.SDK_INT >= 26) {
            val cb = object : AudioManager.AudioPlaybackCallback() {
                override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>) {
                    val mediaOn = configs.any {
                        it.audioAttributes.usage == AudioAttributes.USAGE_MEDIA ||
                            it.audioAttributes.usage == AudioAttributes.USAGE_GAME
                    }
                    if (mediaOn && prefs.mediaLocked) {
                        MediaKiller.stopAll(this@SleepTimerService, countBlock = true)
                        updateNotification()
                    }
                }
            }
            playbackCallback = cb
            audioManager?.registerAudioPlaybackCallback(cb, Handler(Looper.getMainLooper()))
        }
        runCatching {
            registerReceiver(screenReceiver, IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            })
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!prefs.isActive()) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!started) {
            started = true
            val notif = buildNotification()
            if (Build.VERSION.SDK_INT >= 34) {
                ServiceCompat.startForeground(this, NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIF_ID, notif)
            }
            scope.launch {
                while (true) {
                    val now = System.currentTimeMillis()
                    val until = prefs.timerUntil
                    if (until > 0L && now >= until) {
                        prefs.timerUntil = 0L
                        prefs.mediaLocked = true
                        prefs.lockedSince = now
                        prefs.blockedCount = 0
                        MediaKiller.stopAll(this@SleepTimerService, countBlock = false)
                    } else if (prefs.mediaLocked) {
                        if (MediaKiller.isExternalMediaPlaying(this@SleepTimerService)) {
                            MediaKiller.stopAll(this@SleepTimerService, countBlock = true)
                        }
                    } else if (until <= 0L) {
                        stopSelf()
                        break
                    }
                    updateNotification()
                    delay(1000L)
                }
            }
        } else {
            updateNotification()
        }
        return START_STICKY
    }

    private fun updateNotification() {
        val now = System.currentTimeMillis()
        val key = if (prefs.mediaLocked) "L:${prefs.blockedCount}" else "T:${prefs.timerUntil / 1000L}"
        if (key == lastNotifKey) return
        lastNotifKey = key
        val nm = getSystemService(NotificationManager::class.java)
        nm?.notify(NOTIF_ID, buildNotification(now))
    }

    private fun buildNotification(now: Long = System.currentTimeMillis()): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val locked = prefs.mediaLocked
        val title = if (locked) "Media locked off" else "SleepTimer running"
        val text = if (locked) {
            val c = prefs.blockedCount
            val blocked = if (c > 0) " ($c Bluetooth play${if (c == 1) "" else "s"} blocked)" else ""
            "Bluetooth play blocked$blocked. Open SleepTimer to turn off."
        } else {
            "Music will stop and lock off at 00:00"
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .apply {
                if (!locked && prefs.timerUntil > now) {
                    setWhen(prefs.timerUntil)
                    setShowWhen(true)
                    setUsesChronometer(true)
                    setChronometerCountDown(true)
                }
            }
            .build()
    }

    override fun onDestroy() {
        scope.cancel()
        if (Build.VERSION.SDK_INT >= 26) {
            playbackCallback?.let { runCatching { audioManager?.unregisterAudioPlaybackCallback(it) } }
        }
        runCatching { unregisterReceiver(screenReceiver) }
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "sleeptimer_status"
        const val NOTIF_ID = 7101

        fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT < 26) return
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "SleepTimer Status", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shows countdown and Bluetooth-proof media lock status"
                    setShowBadge(false)
                }
            )
        }

        fun startTimer(context: Context, minutes: Int) {
            val c = context.applicationContext
            val mins = minutes.coerceIn(1, 240)
            val totalMs = mins * 60_000L
            val prefs = SleepPrefs(c)
            prefs.lastMinutes = mins
            prefs.mediaLocked = false
            prefs.blockedCount = 0
            prefs.timerTotalMs = totalMs
            prefs.timerUntil = System.currentTimeMillis() + totalMs
            startServiceSafe(c)
        }

        fun addMinutes(context: Context, extraMin: Int) {
            val c = context.applicationContext
            val prefs = SleepPrefs(c)
            val now = System.currentTimeMillis()
            val added = extraMin * 60_000L
            prefs.mediaLocked = false
            prefs.timerTotalMs = prefs.timerTotalMs + added
            prefs.timerUntil = maxOf(now, prefs.timerUntil) + added
            startServiceSafe(c)
        }

        fun lockMediaNow(context: Context) {
            val c = context.applicationContext
            val prefs = SleepPrefs(c)
            prefs.timerUntil = 0L
            prefs.mediaLocked = true
            prefs.lockedSince = System.currentTimeMillis()
            prefs.blockedCount = 0
            MediaKiller.stopAll(c, countBlock = false)
            startServiceSafe(c)
        }

        fun turnOffAndUnlock(context: Context) {
            val c = context.applicationContext
            val prefs = SleepPrefs(c)
            prefs.timerUntil = 0L
            prefs.mediaLocked = false
            prefs.blockedCount = 0
            runCatching { c.stopService(Intent(c, SleepTimerService::class.java)) }
        }

        fun startServiceSafe(context: Context) {
            ensureChannel(context)
            runCatching {
                ContextCompat.startForegroundService(context, Intent(context, SleepTimerService::class.java))
            }
        }
    }
}
