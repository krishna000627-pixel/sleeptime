package dev.xitee.sleeptimer.core.service.media

import android.content.ComponentName
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.xitee.sleeptimer.core.data.model.FadeOutMethod
import dev.xitee.sleeptimer.core.service.shizuku.ShizukuManager
import dev.xitee.sleeptimer.core.service.shizuku.ShizukuPlayerFader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Fades media out before pausing it, through the chosen [FadeOutMethod]: stepping
 * the system media volume, or a smooth per-player fade via Shizuku.
 *
 * Also provides a persistent post-expiry Bluetooth Media Lock guard:
 * 1. Saves and mutes STREAM_MUSIC to 0 while locked (restored cleanly on unlock) so zero audio leaks.
 * 2. Holds AUDIOFOCUS_GAIN and re-claims it whenever another player steals focus.
 * 3. Registers AudioPlaybackCallback + a 750ms watchdog to fire delayed PAUSE/STOP + MediaSession stops.
 */
@Singleton
class MediaVolumeController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val shizukuManager: ShizukuManager,
    private val shizukuPlayerFader: ShizukuPlayerFader,
) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mediaSessionManager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var originalVolume: Int = -1
    private var lockedSavedVolume: Int = -1

    // True while the Shizuku player fade (instead of the stream volume) is applied.
    private var playerFadeActive = false

    // Active Bluetooth Media Lock guard state.
    @Volatile private var lockGuardActive = false
    private var lockFocusRequest: AudioFocusRequest? = null
    private var lockPlaybackCallback: AudioManager.AudioPlaybackCallback? = null
    private var lockWatchdogJob: Job? = null
    private var lockBurstJob: Job? = null
    private var lastAttemptCountedAt: Long = 0L
    private var blockedAttempts: Int = 0
    private var onAttemptBlocked: ((Int) -> Unit)? = null

    /** Gets [method] ready, so the fade at timer expiry doesn't wait for Shizuku to bind. */
    suspend fun prepare(method: FadeOutMethod) {
        if (method == FadeOutMethod.Shizuku && shizukuManager.isReady()) shizukuPlayerFader.prepare()
    }

    suspend fun fadeOutAndPause(durationSeconds: Int, method: FadeOutMethod) {
        if (method == FadeOutMethod.Shizuku && durationSeconds > 0 && shizukuManager.isReady()) {
            playerFadeActive = true
            if (shizukuPlayerFader.fadeOut(durationSeconds * 1000L)) {
                pauseMedia()
                awaitPlaybackStopped()
                restoreVolume()
                return
            }
            playerFadeActive = false
        }
        fadeOutStreamAndPause(durationSeconds)
    }

    private suspend fun fadeOutStreamAndPause(durationSeconds: Int) {
        originalVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)

        if (originalVolume <= 0 || durationSeconds <= 0) {
            pauseMedia()
            return
        }

        val steps = originalVolume
        val intervalMs = (durationSeconds * 1000L) / steps

        for (i in originalVolume - 1 downTo 0) {
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, i, 0)
            delay(intervalMs)
        }

        pauseMedia()
        awaitPlaybackStopped()
        restoreVolume()
    }

    private suspend fun awaitPlaybackStopped() {
        withTimeoutOrNull(PAUSE_TIMEOUT_MILLIS) {
            while (audioManager.isMusicActive) delay(PAUSE_POLL_MILLIS)
        }
        delay(PAUSE_SETTLE_MILLIS)
    }

    suspend fun fadeInToOriginal(durationSeconds: Int) {
        if (playerFadeActive) {
            shizukuPlayerFader.fadeIn(durationSeconds * 1000L)
            playerFadeActive = false
            return
        }
        val target = originalVolume
        if (target < 0) return
        val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        if (current >= target || durationSeconds <= 0) {
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
            originalVolume = -1
            return
        }
        val steps = target - current
        val intervalMs = (durationSeconds * 1000L) / steps
        for (i in current + 1..target) {
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, i, 0)
            delay(intervalMs)
        }
        originalVolume = -1
    }

    fun pauseMedia() {
        val focusRequest = buildMediaFocusRequest(scope = null)
        runCatching { audioManager.requestAudioFocus(focusRequest) }
        dispatchStopAndPauseKeys()
        stopActiveMediaSessions()
        runCatching { audioManager.abandonAudioFocusRequest(focusRequest) }
    }

    fun startMediaLockGuard(
        scope: CoroutineScope,
        onBlocked: (Int) -> Unit,
    ) {
        stopMediaLockGuard(restoreMutedVolume = false)
        lockGuardActive = true
        blockedAttempts = 0
        lastAttemptCountedAt = 0L
        onAttemptBlocked = onBlocked

        // Save current media volume (if non-zero) and mute STREAM_MUSIC while locked so
        // an accidental Bluetooth earbud play tap cannot leak even a split second of sound.
        val currentVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        if (lockedSavedVolume < 0 && currentVol > 0) {
            lockedSavedVolume = currentVol
        }
        muteMediaStream()

        val focusReq = buildMediaFocusRequest(scope)
        lockFocusRequest = focusReq
        runCatching { audioManager.requestAudioFocus(focusReq) }

        val callback = object : AudioManager.AudioPlaybackCallback() {
            override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>) {
                if (!lockGuardActive) return
                val hasMediaPlayback = configs.any { cfg ->
                    val usage = cfg.audioAttributes.usage
                    usage == AudioAttributes.USAGE_MEDIA ||
                        usage == AudioAttributes.USAGE_GAME ||
                        usage == AudioAttributes.USAGE_UNKNOWN
                }
                if (hasMediaPlayback || audioManager.isMusicActive) {
                    triggerLockedStopBurst(scope, countAsAttempt = true)
                }
            }
        }
        lockPlaybackCallback = callback
        runCatching { audioManager.registerAudioPlaybackCallback(callback, mainHandler) }

        // Initial stop burst (not counted as a user bypass attempt).
        triggerLockedStopBurst(scope, countAsAttempt = false)

        lockWatchdogJob = scope.launch {
            while (isActive && lockGuardActive) {
                delay(LOCK_WATCHDOG_MILLIS)
                if (!lockGuardActive) break
                if (audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) > 0) {
                    muteMediaStream()
                }
                if (audioManager.isMusicActive) {
                    triggerLockedStopBurst(scope, countAsAttempt = true)
                }
            }
        }
    }

    fun stopMediaLockGuard(restoreMutedVolume: Boolean = true) {
        lockGuardActive = false
        onAttemptBlocked = null
        lockBurstJob?.cancel()
        lockBurstJob = null
        lockWatchdogJob?.cancel()
        lockWatchdogJob = null
        lockPlaybackCallback?.let { cb ->
            runCatching { audioManager.unregisterAudioPlaybackCallback(cb) }
        }
        lockPlaybackCallback = null
        lockFocusRequest?.let { req ->
            runCatching { audioManager.abandonAudioFocusRequest(req) }
        }
        lockFocusRequest = null

        if (restoreMutedVolume && lockedSavedVolume >= 0) {
            runCatching {
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, lockedSavedVolume, 0)
            }
            lockedSavedVolume = -1
        }
    }

    private fun triggerLockedStopBurst(scope: CoroutineScope, countAsAttempt: Boolean) {
        if (!lockGuardActive) return
        if (countAsAttempt) {
            val now = SystemClock.elapsedRealtime()
            if (now - lastAttemptCountedAt >= ATTEMPT_DEBOUNCE_MILLIS) {
                lastAttemptCountedAt = now
                blockedAttempts++
                onAttemptBlocked?.invoke(blockedAttempts)
            }
        }
        muteMediaStream()
        enforceLockedStopOnce()

        // Many players ignore a key event that lands 10ms after PLAY starts; follow up at 250ms.
        lockBurstJob?.cancel()
        lockBurstJob = scope.launch {
            delay(250L)
            if (lockGuardActive && audioManager.isMusicActive) {
                muteMediaStream()
                enforceLockedStopOnce()
            }
        }
    }

    private fun muteMediaStream() {
        runCatching {
            if (audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) > 0) {
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
            }
        }
    }

    private fun enforceLockedStopOnce() {
        lockFocusRequest?.let { req ->
            runCatching { audioManager.requestAudioFocus(req) }
        }
        dispatchStopAndPauseKeys()
        stopActiveMediaSessions()
    }

    private fun buildMediaFocusRequest(scope: CoroutineScope?): AudioFocusRequest =
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            .setOnAudioFocusChangeListener { change ->
                if (lockGuardActive && scope != null && (
                        change == AudioManager.AUDIOFOCUS_LOSS ||
                            change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
                        )
                ) {
                    triggerLockedStopBurst(scope, countAsAttempt = true)
                }
            }
            .build()

    private fun dispatchStopAndPauseKeys() {
        audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE))
        audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE))
        audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_STOP))
        audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_STOP))
    }

    private fun stopActiveMediaSessions() {
        val manager = mediaSessionManager ?: return
        val listenerComponent = ComponentName(context, MediaNotificationListener::class.java)
        val controllers = runCatching { manager.getActiveSessions(listenerComponent) }.getOrNull() ?: return
        for (controller in controllers) {
            val state = controller.playbackState?.state
            if (state == null || state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING) {
                runCatching { controller.transportControls.pause() }
                runCatching { controller.transportControls.stop() }
            }
        }
    }

    suspend fun restoreVolume() {
        if (playerFadeActive) {
            shizukuPlayerFader.reset()
            playerFadeActive = false
        }
        if (originalVolume >= 0) {
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, originalVolume, 0)
            originalVolume = -1
        }
    }

    private companion object {
        const val PAUSE_TIMEOUT_MILLIS = 3_000L
        const val PAUSE_POLL_MILLIS = 100L
        const val PAUSE_SETTLE_MILLIS = 500L
        const val LOCK_WATCHDOG_MILLIS = 750L
        const val ATTEMPT_DEBOUNCE_MILLIS = 1_500L
    }
}
