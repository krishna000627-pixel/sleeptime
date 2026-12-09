package com.krishna.sleeptimer

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import java.util.Locale

private val BgDark = Color(0xFF0B0E14)
private val CardDark = Color(0xFF141923)
private val SurfaceHigh = Color(0xFF1E2636)
private val AccentBlue = Color(0xFF7AA2F7)
private val AccentGold = Color(0xFFE0AF68)
private val DangerRed = Color(0xFFF7768E)
private val TextMain = Color(0xFFE6EDF7)
private val TextMuted = Color(0xFF8C98AD)

private val PRESETS = listOf(10, 15, 20, 30, 45, 60, 90)

class MainActivity : ComponentActivity() {
    private val notifPermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = BgDark,
                    surface = CardDark,
                    primary = AccentBlue,
                    secondary = AccentGold,
                    error = DangerRed,
                    onBackground = TextMain,
                    onSurface = TextMain,
                )
            ) {
                Surface(Modifier.fillMaxSize(), color = BgDark) {
                    SleepTimerScreen()
                }
            }
        }
    }
}

@Composable
private fun SleepTimerScreen() {
    val ctx = LocalContext.current
    val prefs = remember { SleepPrefs(ctx) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var rev by remember { mutableIntStateOf(0) }
    var pickMin by remember { mutableIntStateOf(prefs.lastMinutes.coerceIn(5, 180)) }

    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(500L)
        }
    }

    val locked = remember(now, rev) { prefs.mediaLocked }
    val until = remember(now, rev) { prefs.timerUntil }
    val totalMs = remember(now, rev) { prefs.timerTotalMs }
    val blockedCount = remember(now, rev) { prefs.blockedCount }
    val hasNotifAccess = remember(now, rev) { MediaKiller.hasNotificationAccess(ctx) }
    val running = !locked && until > now
    val leftMs = (until - now).coerceAtLeast(0L)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        // Header
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text("SleepTimer", fontSize = 26.sp, fontWeight = FontWeight.Black, color = TextMain)
                Text(
                    "Bluetooth-gesture-proof media lock",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextMuted,
                )
            }
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(
                        when {
                            locked -> DangerRed.copy(0.18f)
                            running -> AccentBlue.copy(0.18f)
                            else -> SurfaceHigh
                        }
                    )
                    .border(
                        1.dp,
                        when {
                            locked -> DangerRed
                            running -> AccentBlue
                            else -> Color.Transparent
                        },
                        RoundedCornerShape(50),
                    )
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(
                    when {
                        locked -> "LOCKED"
                        running -> "ARMED"
                        else -> "IDLE"
                    },
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    color = when {
                        locked -> DangerRed
                        running -> AccentBlue
                        else -> TextMuted
                    },
                )
            }
        }

        // Main circular dial
        val frac = when {
            locked -> 1f
            running -> (leftMs.toFloat() / totalMs.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
            else -> (pickMin / 120f).coerceIn(0.05f, 1f)
        }
        val ringColors = if (locked) listOf(DangerRed, AccentGold, DangerRed) else listOf(AccentBlue, AccentGold, AccentBlue)

        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(240.dp)) {
            Canvas(Modifier.fillMaxSize()) {
                val stroke = Stroke(width = 14.dp.toPx(), cap = StrokeCap.Round)
                drawArc(SurfaceHigh, -90f, 360f, false, style = stroke)
                drawArc(Brush.sweepGradient(ringColors), -90f, 360f * frac, false, style = stroke)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                when {
                    locked -> {
                        Text("MEDIA", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = DangerRed, letterSpacing = 2.sp)
                        Text("LOCKED", fontSize = 36.sp, fontWeight = FontWeight.Black, color = TextMain)
                        Text(
                            if (blockedCount > 0) "$blockedCount play gesture${if (blockedCount == 1) "" else "s"} blocked"
                            else "Bluetooth play blocked",
                            style = MaterialTheme.typography.labelMedium,
                            color = TextMuted,
                        )
                    }
                    running -> {
                        val secs = ((leftMs + 999L) / 1000L).toInt()
                        val h = secs / 3600
                        val m = (secs % 3600) / 60
                        val s = secs % 60
                        val clock = if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
                        else String.format(Locale.US, "%02d:%02d", m, s)
                        Text(clock, fontSize = 46.sp, fontWeight = FontWeight.Black, color = TextMain)
                        Text("until media locks off", style = MaterialTheme.typography.labelMedium, color = TextMuted)
                    }
                    else -> {
                        Text("$pickMin", fontSize = 58.sp, fontWeight = FontWeight.Black, color = TextMain)
                        Text("minutes", style = MaterialTheme.typography.labelMedium, color = TextMuted)
                    }
                }
            }
        }

        // State-specific controls
        when {
            locked -> {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = CardDark,
                    modifier = Modifier.fillMaxWidth().border(1.dp, DangerRed.copy(0.45f), RoundedCornerShape(16.dp)),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            "SleepTimer ended and locked media off. Any accidental Bluetooth earbud tap or resume signal is stopped instantly until you turn the timer off below.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextMuted,
                        )
                        Button(
                            onClick = {
                                SleepTimerService.turnOffAndUnlock(ctx)
                                rev++
                            },
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = DangerRed, contentColor = BgDark),
                        ) {
                            Text("Turn Off & Unlock Media", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        }
                    }
                }
            }

            running -> {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = CardDark,
                    modifier = Modifier.fillMaxWidth().border(1.dp, AccentBlue.copy(0.35f), RoundedCornerShape(16.dp)),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            "At 00:00 SleepTimer sends MEDIA_STOP and locks playback off so Bluetooth gestures cannot restart music until you open this app and turn it off.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextMuted,
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(
                                onClick = {
                                    SleepTimerService.addMinutes(ctx, 5)
                                    rev++
                                },
                                modifier = Modifier.weight(1f).height(48.dp),
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Text("+5 min", fontWeight = FontWeight.Bold, color = AccentBlue)
                            }
                            Button(
                                onClick = {
                                    SleepTimerService.turnOffAndUnlock(ctx)
                                    rev++
                                },
                                modifier = Modifier.weight(1f).height(48.dp),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = BgDark),
                            ) {
                                Text("Turn Off Timer", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            else -> {
                // Preset chips
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PRESETS.forEach { m ->
                        val sel = pickMin == m
                        Box(
                            Modifier
                                .weight(1f)
                                .height(38.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (sel) AccentBlue else CardDark)
                                .clickable { pickMin = m },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                "${m}m",
                                color = if (sel) BgDark else TextMuted,
                                fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                                fontSize = 12.sp,
                            )
                        }
                    }
                }

                // Stepper + Start button
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    StepCircle("−", enabled = pickMin > 5) { pickMin = (pickMin - 5).coerceAtLeast(5) }
                    Button(
                        onClick = {
                            SleepTimerService.startTimer(ctx, pickMin)
                            rev++
                        },
                        modifier = Modifier.weight(1f).height(52.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = BgDark),
                    ) {
                        Text("Start ${pickMin}m Timer", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    }
                    StepCircle("+", enabled = pickMin < 240) { pickMin = (pickMin + 5).coerceAtMost(240) }
                }

                OutlinedButton(
                    onClick = {
                        SleepTimerService.lockMediaNow(ctx)
                        rev++
                    },
                    modifier = Modifier.fillMaxWidth().height(46.dp),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text("Lock Media Off Now", color = AccentGold, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        // Optional Notification Access helper for MediaSession direct stop
        if (!hasNotifAccess) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = CardDark,
                modifier = Modifier.fillMaxWidth().border(1.dp, AccentGold.copy(0.35f), RoundedCornerShape(14.dp)),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Stronger player stop (optional)", fontWeight = FontWeight.SemiBold, color = TextMain, fontSize = 13.sp)
                        Text(
                            "Grant Notification Access so SleepTimer can directly stop active MediaSessions in addition to MEDIA_STOP and audio focus.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextMuted,
                        )
                    }
                    TextButton(onClick = {
                        runCatching { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                    }) {
                        Text("Enable", color = AccentGold, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        Text(
            "Music stays locked off after 00:00 until you open SleepTimer and turn it off.",
            style = MaterialTheme.typography.bodySmall,
            color = TextMuted,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

@Composable
private fun StepCircle(symbol: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(if (enabled) CardDark else CardDark.copy(0.4f))
            .border(1.dp, if (enabled) AccentBlue.copy(0.4f) else SurfaceHigh, CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(symbol, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = if (enabled) TextMain else TextMuted)
    }
}
