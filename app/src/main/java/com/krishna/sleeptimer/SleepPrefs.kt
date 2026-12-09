package com.krishna.sleeptimer

import android.content.Context

class SleepPrefs(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("sleeptimer_prefs", Context.MODE_PRIVATE)

    var timerUntil: Long
        get() = sp.getLong("timer_until", 0L)
        set(v) = sp.edit().putLong("timer_until", v).apply()

    var timerTotalMs: Long
        get() = sp.getLong("timer_total_ms", 30 * 60_000L)
        set(v) = sp.edit().putLong("timer_total_ms", v.coerceAtLeast(60_000L)).apply()

    var mediaLocked: Boolean
        get() = sp.getBoolean("media_locked", false)
        set(v) = sp.edit().putBoolean("media_locked", v).apply()

    var lastMinutes: Int
        get() = sp.getInt("last_minutes", 30)
        set(v) = sp.edit().putInt("last_minutes", v.coerceIn(1, 240)).apply()

    var blockedCount: Int
        get() = sp.getInt("blocked_count", 0)
        set(v) = sp.edit().putInt("blocked_count", v.coerceAtLeast(0)).apply()

    var lockedSince: Long
        get() = sp.getLong("locked_since", 0L)
        set(v) = sp.edit().putLong("locked_since", v).apply()

    /** 0 = System, 1 = Dark, 2 = Light */
    var themeMode: Int
        get() = sp.getInt("theme_mode", 0)
        set(v) = sp.edit().putInt("theme_mode", v.coerceIn(0, 2)).apply()

    fun isActive(now: Long = System.currentTimeMillis()): Boolean = mediaLocked || timerUntil > now
}
