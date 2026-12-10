package dev.xitee.sleeptimer

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dagger.hilt.android.AndroidEntryPoint
import dev.xitee.sleeptimer.core.service.SleepTimerService
import dev.xitee.sleeptimer.navigation.SleepTimerNavHost
import dev.xitee.sleeptimer.theme.SleepTimerTheme

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        syncMediaLockState()
        setContent {
            SleepTimerTheme {
                SleepTimerNavHost()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        syncMediaLockState()
    }

    private fun syncMediaLockState() {
        val locked = getSharedPreferences("sleep_timer_lock", MODE_PRIVATE)
            .getBoolean("media_locked", false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(locked)
        }
        if (locked) {
            SleepTimerService.restoreMediaLock(this)
        }
    }
}
