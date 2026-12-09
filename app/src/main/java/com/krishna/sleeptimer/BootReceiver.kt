package com.krishna.sleeptimer

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == Intent.ACTION_BOOT_COMPLETED) {
            val prefs = SleepPrefs(context)
            if (prefs.isActive()) {
                SleepTimerService.startServiceSafe(context)
            }
        }
    }
}
