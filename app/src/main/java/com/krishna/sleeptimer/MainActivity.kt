@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package com.krishna.sleeptimer

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.BluetoothDisabled
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.SettingsBrightness
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import java.util.Locale

private val PRESETS = listOf(10, 15, 20, 30, 45, 60, 90)

private val FallbackDarkScheme = darkColorScheme(
    primary = Color(0xFFA8C7FA),
    onPrimary = Color(0xFF062E6F),
    primaryContainer = Color(0xFF0842A0),
    onPrimaryContainer = Color(0xFFD3E3FD),
    secondary = Color(0xFFC2E7FF),
    onSecondary = Color(0xFF003355),
    secondaryContainer = Color(0xFF004A77),
    onSecondaryContainer = Color(0xFFC2E7FF),
    tertiary = Color(0xFFC4EED0),
    onTertiary = Color(0xFF072711),
    background = Color(0xFF111318),
    surface = Color(0xFF111318),
    surfaceContainerLowest = Color(0xFF0C0E13),
    surfaceContainerLow = Color(0xFF191C22),
    surfaceContainer = Color(0xFF1E222A),
    surfaceContainerHigh = Color(0xFF282C35),
    surfaceContainerHighest = Color(0xFF333842),
    error = Color(0xFFF2B8B5),
    onError = Color(0xFF601410),
    errorContainer = Color(0xFF8C1D18),
    onErrorContainer = Color(0xFFF9DEDC),
)

private val FallbackLightScheme = lightColorScheme(
    primary = Color(0xFF0B57D0),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD3E3FD),
    onPrimaryContainer = Color(0xFF041E49),
    secondary = Color(0xFF00639B),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFC2E7FF),
    onSecondaryContainer = Color(0xFF001D35),
    background = Color(0xFFF8F9FC),
    surface = Color(0xFFF8F9FC),
    surfaceContainerLow = Color(0xFFF0F4F9),
    surfaceContainer = Color(0xFFE9EEF6),
    surfaceContainerHigh = Color(0xFFE1E7F0),
    surfaceContainerHighest = Color(0xFFD8DFEA),
)

class MainActivity : ComponentActivity() {
    private val notifPermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val prefs = remember { SleepPrefs(this) }
            var themeMode by remember { mutableIntStateOf(prefs.themeMode) }
            val systemDark = isSystemInDarkTheme()
            val dark = when (themeMode) {
                1 -> true
                2 -> false
                else -> systemDark
            }
            val colorScheme = when {
                Build.VERSION.SDK_INT >= 31 && dark -> dynamicDarkColorScheme(this)
                Build.VERSION.SDK_INT >= 31 && !dark -> dynamicLightColorScheme(this)
                dark -> FallbackDarkScheme
                else -> FallbackLightScheme
            }

            MaterialTheme(colorScheme = colorScheme) {
                SleepTimerApp(
                    themeMode = themeMode,
                    onCycleTheme = {
                        themeMode = (themeMode + 1) % 3
                        prefs.themeMode = themeMode
                    },
                    onRequestNotifPerm = {
                        if (Build.VERSION.SDK_INT >= 33) {
                            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    },
                )
            }
        }
    }
}

@SuppressLint("BatteryLife")
@Composable
private fun SleepTimerApp(
    themeMode: Int,
    onCycleTheme: () -> Unit,
    onRequestNotifPerm: () -> Unit,
) {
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
    val running = !locked && until > now
    val leftMs = (until - now).coerceAtLeast(0L)

    val batteryOk = remember(now, rev) { MediaKiller.isIgnoringBatteryOptimizations(ctx) }
    val notifAccessOk = remember(now, rev) { MediaKiller.hasNotificationAccess(ctx) }
    val postNotifOk = remember(now, rev) {
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }
    val allPermsOk = batteryOk && notifAccessOk && postNotifOk

    val cs = MaterialTheme.colorScheme
    val targetFrac = when {
        locked -> 1f
        running -> (leftMs.toFloat() / totalMs.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
        else -> (pickMin / 120f).coerceIn(0.04f, 1f)
    }
    val animatedFrac by animateFloatAsState(
        targetValue = targetFrac,
        animationSpec = spring(stiffness = Spring.StiffnessLow),
        label = "dialProgress",
    )

    Scaffold(
        containerColor = cs.surface,
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(
                            Icons.Rounded.Bedtime,
                            contentDescription = null,
                            tint = if (locked) cs.error else cs.primary,
                            modifier = Modifier.size(22.dp),
                        )
                        Text("SleepTimer", fontWeight = FontWeight.SemiBold)
                    }
                },
                actions = {
                    IconButton(onClick = onCycleTheme) {
                        Icon(
                            when (themeMode) {
                                1 -> Icons.Rounded.DarkMode
                                2 -> Icons.Rounded.LightMode
                                else -> Icons.Rounded.SettingsBrightness
                            },
                            contentDescription = "Switch theme",
                        )
                    }
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = cs.surface),
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            // Expressive M3 hero dial surface
            Surface(
                shape = RoundedCornerShape(32.dp),
                color = if (locked) cs.errorContainer.copy(alpha = 0.35f) else cs.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp, horizontal = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    // Status pill
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = when {
                            locked -> cs.errorContainer
                            running -> cs.primaryContainer
                            else -> cs.surfaceContainerHigh
                        },
                    ) {
                        Row(
                            Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                when {
                                    locked -> Icons.Rounded.BluetoothDisabled
                                    running -> Icons.Rounded.Timer
                                    else -> Icons.Rounded.Shield
                                },
                                contentDescription = null,
                                modifier = Modifier.size(15.dp),
                                tint = when {
                                    locked -> cs.onErrorContainer
                                    running -> cs.onPrimaryContainer
                                    else -> cs.onSurfaceVariant
                                },
                            )
                            Text(
                                when {
                                    locked -> "Media Locked Off"
                                    running -> "Countdown Armed"
                                    else -> "Bluetooth Lock Ready"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = when {
                                    locked -> cs.onErrorContainer
                                    running -> cs.onPrimaryContainer
                                    else -> cs.onSurfaceVariant
                                },
                            )
                        }
                    }

                    // Circular progress dial
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(236.dp)) {
                        val trackColor = if (locked) cs.error.copy(alpha = 0.18f) else cs.surfaceContainerHighest
                        val arcColor = if (locked) cs.error else cs.primary
                        Canvas(Modifier.fillMaxSize().padding(8.dp)) {
                            val stroke = Stroke(width = 14.dp.toPx(), cap = StrokeCap.Round)
                            drawArc(trackColor, -90f, 360f, false, style = stroke)
                            drawArc(arcColor, -90f, 360f * animatedFrac, false, style = stroke)
                        }
                        AnimatedContent(targetState = if (locked) 2 else if (running) 1 else 0, label = "dialText") { state ->
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                when (state) {
                                    2 -> {
                                        Icon(
                                            Icons.Rounded.Lock,
                                            contentDescription = null,
                                            tint = cs.error,
                                            modifier = Modifier.size(34.dp),
                                        )
                                        Spacer(Modifier.height(6.dp))
                                        Text(
                                            "LOCKED",
                                            style = MaterialTheme.typography.headlineMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = cs.onSurface,
                                        )
                                        Text(
                                            if (blockedCount > 0) "$blockedCount play gesture${if (blockedCount == 1) "" else "s"} blocked"
                                            else "Bluetooth play blocked",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = cs.onSurfaceVariant,
                                        )
                                    }
                                    1 -> {
                                        val secs = ((leftMs + 999L) / 1000L).toInt()
                                        val h = secs / 3600
                                        val m = (secs % 3600) / 60
                                        val s = secs % 60
                                        val clock = if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
                                        else String.format(Locale.US, "%02d:%02d", m, s)
                                        Text(
                                            clock,
                                            style = TextStyle(
                                                fontSize = 48.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFeatureSettings = "tnum",
                                                color = cs.onSurface,
                                            ),
                                        )
                                        Text(
                                            "until media locks off",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = cs.onSurfaceVariant,
                                        )
                                    }
                                    else -> {
                                        Text(
                                            "$pickMin",
                                            style = TextStyle(
                                                fontSize = 62.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFeatureSettings = "tnum",
                                                color = cs.onSurface,
                                            ),
                                        )
                                        Text(
                                            "minutes",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = cs.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Action controls inside hero card
                    when {
                        locked -> {
                            Text(
                                "Timer finished and locked media off. Accidental Bluetooth taps are stopped automatically until you unlock below.",
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                            Button(
                                onClick = {
                                    SleepTimerService.turnOffAndUnlock(ctx)
                                    rev++
                                },
                                modifier = Modifier.fillMaxWidth().height(56.dp),
                                shape = RoundedCornerShape(28.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = cs.error, contentColor = cs.onError),
                            ) {
                                Icon(Icons.Rounded.LockOpen, contentDescription = null, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Turn Off & Unlock Media", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                            }
                        }
                        running -> {
                            Text(
                                "At 00:00 playback stops and stays locked off against Bluetooth gestures until you turn it off here.",
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                FilledTonalButton(
                                    onClick = {
                                        SleepTimerService.addMinutes(ctx, 5)
                                        rev++
                                    },
                                    modifier = Modifier.weight(1f).height(52.dp),
                                    shape = RoundedCornerShape(26.dp),
                                ) {
                                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("5 min", fontWeight = FontWeight.SemiBold)
                                }
                                Button(
                                    onClick = {
                                        SleepTimerService.turnOffAndUnlock(ctx)
                                        rev++
                                    },
                                    modifier = Modifier.weight(1f).height(52.dp),
                                    shape = RoundedCornerShape(26.dp),
                                ) {
                                    Text("Turn Off", fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                        else -> {
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                contentPadding = PaddingValues(horizontal = 4.dp),
                            ) {
                                items(PRESETS) { m ->
                                    FilterChip(
                                        selected = pickMin == m,
                                        onClick = { pickMin = m },
                                        label = { Text("${m}m", fontWeight = FontWeight.Medium) },
                                        shape = RoundedCornerShape(12.dp),
                                    )
                                }
                            }

                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                FilledTonalIconButton(
                                    onClick = { pickMin = (pickMin - 5).coerceAtLeast(5) },
                                    enabled = pickMin > 5,
                                    modifier = Modifier.size(52.dp),
                                ) {
                                    Icon(Icons.Rounded.Remove, contentDescription = "Decrease 5 minutes")
                                }
                                Button(
                                    onClick = {
                                        SleepTimerService.startTimer(ctx, pickMin)
                                        rev++
                                    },
                                    modifier = Modifier.weight(1f).height(56.dp),
                                    shape = RoundedCornerShape(28.dp),
                                ) {
                                    Icon(Icons.Rounded.Bedtime, contentDescription = null, modifier = Modifier.size(20.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Start ${pickMin}m Timer", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                                }
                                FilledTonalIconButton(
                                    onClick = { pickMin = (pickMin + 5).coerceAtMost(240) },
                                    enabled = pickMin < 240,
                                    modifier = Modifier.size(52.dp),
                                ) {
                                    Icon(Icons.Rounded.Add, contentDescription = "Increase 5 minutes")
                                }
                            }

                            FilledTonalButton(
                                onClick = {
                                    SleepTimerService.lockMediaNow(ctx)
                                    rev++
                                },
                                modifier = Modifier.fillMaxWidth().height(48.dp),
                                shape = RoundedCornerShape(24.dp),
                            ) {
                                Icon(Icons.Rounded.Lock, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Lock Media Off Now", fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
            }

            // Protection & Reliability card (Battery Optimization, Notification Access, Notifications)
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = cs.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            "Overnight reliability",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = cs.onSurface,
                        )
                        if (allPermsOk) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Icon(Icons.Rounded.CheckCircle, null, tint = cs.primary, modifier = Modifier.size(16.dp))
                                Text("All set", style = MaterialTheme.typography.labelMedium, color = cs.primary)
                            }
                        }
                    }

                    PermissionRow(
                        icon = Icons.Rounded.BatteryChargingFull,
                        title = "Unrestricted battery",
                        subtitle = "Stops Android Doze from delaying the timer overnight",
                        granted = batteryOk,
                        onEnable = {
                            val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                                data = Uri.parse("package:${ctx.packageName}")
                            }
                            runCatching { ctx.startActivity(direct) }.onFailure {
                                runCatching { ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                            }
                        },
                    )

                    HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.45f))

                    PermissionRow(
                        icon = Icons.Rounded.BluetoothDisabled,
                        title = "Notification access",
                        subtitle = "Lets SleepTimer stop active MediaSessions directly",
                        granted = notifAccessOk,
                        onEnable = {
                            runCatching { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                        },
                    )

                    if (Build.VERSION.SDK_INT >= 33) {
                        HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.45f))
                        PermissionRow(
                            icon = Icons.Rounded.NotificationsActive,
                            title = "Status notification",
                            subtitle = "Shows live countdown and keeps the lock alive",
                            granted = postNotifOk,
                            onEnable = onRequestNotifPerm,
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun PermissionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    granted: Boolean,
    onEnable: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(if (granted) cs.primaryContainer else cs.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = if (granted) cs.onPrimaryContainer else cs.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = cs.onSurface)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }
        if (granted) {
            Icon(Icons.Rounded.CheckCircle, contentDescription = "Enabled", tint = cs.primary, modifier = Modifier.size(22.dp))
        } else {
            FilledTonalButton(
                onClick = onEnable,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                shape = RoundedCornerShape(20.dp),
            ) {
                Text("Allow", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}
