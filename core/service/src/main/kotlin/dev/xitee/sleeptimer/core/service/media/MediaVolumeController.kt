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
 * the system media volume, or a smooth per-player fade via Shizuku. The Shizuku
 * method falls back to the volume steps while Shizuku is not ready.
 *
 * Also provides a persistent post-expiry Bluetooth Media Lock guard that blocks
 * accidental Bluetooth earbud/headset play gestures until explicitly unlocked.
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

    // True while the Shizuku player fade (instead of the stream volume) is applied.
    private var playerFadeActive = false

    // Active Bluetooth Media Lock guard state.
    private var lockGuardActive = false
    private var lockFocusRequest: AudioFocusRequest? = null
    private var lockPlaybackCallback: AudioManager.AudioPlaybackCallback? = null
    private var lockWatchdogJob: Job? = null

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
        val focusRequest = buildMediaFocusRequest()
        runCatching { audioManager.requestAudioFocus(focusRequest) }
        dispatchStopAndPauseKeys()
        stopActiveMediaSessions()
        runCatching { audioManager.abandonAudioFocusRequest(focusRequest) }
    }

    /**
     * Engages persistent 3-layer Bluetooth Media Lock:
     * 1. Holds AUDIOFOCUS_GAIN so players drop audio focus.
     * 2. Registers AudioPlaybackCallback to stop any playback the instant a Bluetooth gesture resumes it.
     * 3. Runs a 1-second watchdog polling isMusicActive as a fallback for players that bypass callbacks.
     */
    fun startMediaLockGuard(scope: CoroutineScope) {
        stopMediaLockGuard()
        lockGuardActive = true
        val focusReq = buildMediaFocusRequest()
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
                    enforceLockedStop()
                }
            }
        }
        lockPlaybackCallback = callback
        runCatching { audioManager.registerAudioPlaybackCallback(callback, mainHandler) }

        enforceLockedStop()

        lockWatchdogJob = scope.launch {
            while (isActive && lockGuardActive) {
                delay(LOCK_WATCHDOG_MILLIS)
                if (lockGuardActive && audioManager.isMusicActive) {
                    enforceLockedStop()
                }
            }
        }
    }

    fun stopMediaLockGuard() {
        lockGuardActive = false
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
    }

    private fun enforceLockedStop() {
        lockFocusRequest?.let { req ->
            runCatching { audioManager.requestAudioFocus(req) }
        }
        dispatchStopAndPauseKeys()
        stopActiveMediaSessions()
    }

    private fun buildMediaFocusRequest(): AudioFocusRequest =
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            .setOnAudioFocusChangeListener { change ->
                if (lockGuardActive && (
                        change == AudioManager.AUDIOFOCUS_LOSS ||
                            change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
                        )
                ) {
                    enforceLockedStop()
                }
            }
            .build()

    private fun dispatchStopAndPauseKeys() {
        audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_STOP))
        audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_STOP))
        audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE))
        audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE))
    }

    private fun stopActiveMediaSessions() {
        val manager = mediaSessionManager ?: return
        val listenerComponent = ComponentName(context, MediaNotificationListener::class.java)
        val controllers = runCatching { manager.getActiveSessions(listenerComponent) }.getOrNull() ?: return
        for (controller in controllers) {
            val state = controller.playbackState?.state
            if (state == null || state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING) {
                runCatching { controller.transportControls.stop() }
                runCatching { controller.transportControls.pause() }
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
        const val LOCK_WATCHDOG_MILLIS = 1_000L
    }
}
