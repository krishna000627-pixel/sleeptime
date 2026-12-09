package com.krishna.sleeptimer

import android.content.Context

class SleepPrefs(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("sleeptimer_prefs", Context.MODE_PRIVATE)

    /** Epoch ms when the countdown finishes (0 = no countdown running). */
    var timerUntil: Long
        get() = sp.getLong("timer_until", 0L)
        set(v) = sp.edit().putLong("timer_until", v).apply()

    /** Total duration of the current countdown (for the progress ring). */
    var timerTotalMs: Long
        get() = sp.getLong("timer_total_ms", 30 * 60_000L)
        set(v) = sp.edit().putLong("timer_total_ms", v.coerceAtLeast(60_000L)).apply()

    /** True once the timer ends (or Lock Media Now is pressed). Stays true until explicitly turned off. */
    var mediaLocked: Boolean
        get() = sp.getBoolean("media_locked", false)
        set(v) = sp.edit().putBoolean("media_locked", v).apply()

    /** Remembers last picked minutes for one-tap start. */
    var lastMinutes: Int
        get() = sp.getInt("last_minutes", 30)
        set(v) = sp.edit().putInt("last_minutes", v.coerceIn(1, 240)).apply()

    /** Number of accidental Bluetooth/media resume attempts blocked during the current lock. */
    var blockedCount: Int
        get() = sp.getInt("blocked_count", 0)
        set(v) = sp.edit().putInt("blocked_count", v.coerceAtLeast(0)).apply()

    /** Epoch ms when the media lock engaged. */
    var lockedSince: Long
        get() = sp.getLong("locked_since", 0L)
        set(v) = sp.edit().putLong("locked_since", v).apply()

    fun isActive(now: Long = System.currentTimeMillis()): Boolean = mediaLocked || timerUntil > now
}
