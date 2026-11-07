package com.zeshan.securesnap

import android.Manifest
import android.content.Intent
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.border
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.TextButton
import android.content.ContentUris
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.graphics.Bitmap
import android.util.Size
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku

class MainActivity : ComponentActivity() {

    private var refresh by mutableStateOf(0)
    private var theme by mutableStateOf(ThemeMode.MaterialYou)
    private val permissionListener = Shizuku.OnRequestPermissionResultListener { _, _ -> refresh++ }
    private val binderReceived = Shizuku.OnBinderReceivedListener { runOnUiThread { refresh++ } }
    private val binderDead = Shizuku.OnBinderDeadListener { runOnUiThread { refresh++ } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        theme = ThemePrefs.get(this)
        ThemePrefs.apply(this, theme)
        enableEdgeToEdge()
        Shizuku.addRequestPermissionResultListener(permissionListener)
        Shizuku.addBinderReceivedListener(binderReceived)
        Shizuku.addBinderDeadListener(binderDead)

        val perms = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                perms.add(Manifest.permission.POST_NOTIFICATIONS)
            if (checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) != PackageManager.PERMISSION_GRANTED)
                perms.add(Manifest.permission.READ_MEDIA_IMAGES)
        }
        if (perms.isNotEmpty()) requestPermissions(perms.toTypedArray(), 1)

        setContent {
            SecureSnapTheme(theme) {
                App(refresh, theme, onTheme = { theme = it; ThemePrefs.set(this, it) }) { refresh++ }
            }
        }
    }

    override fun onResume() { super.onResume(); refresh++ }
    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(permissionListener)
        Shizuku.removeBinderReceivedListener(binderReceived)
        Shizuku.removeBinderDeadListener(binderDead)
        super.onDestroy()
    }
}

private enum class Screen { Home, Settings }

@Composable
private fun App(refreshKey: Int, theme: ThemeMode, onTheme: (ThemeMode) -> Unit, onChanged: () -> Unit) {
    // Saveable: picking Light/Dark recreates the activity, and we want to stay on Settings.
    var screen by rememberSaveable { mutableStateOf(Screen.Home) }
    Crossfade(targetState = screen, label = "screen") { s ->
        when (s) {
            Screen.Home -> HomeScreen(refreshKey, onChanged, onSettings = { screen = Screen.Settings })
            Screen.Settings -> SettingsScreen(refreshKey, theme, onTheme, onChanged, onBack = { screen = Screen.Home })
        }
    }
}

// ── Home Screen ──────────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeScreen(refreshKey: Int, onChanged: () -> Unit, onSettings: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    @Suppress("UNUSED_EXPRESSION") refreshKey
    val status = SnapClient.status()
    val watcher = LogcatWatcher.state
    val enabled = LogcatWatcher.isEnabled(context)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Secure Snap", fontWeight = FontWeight.SemiBold) },
                actions = {
                    IconButton(onClick = onSettings) {
                        Icon(Icons.Default.Settings, "Settings")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            StatusCard(status, watcher, setupStepsLeft = setupSteps(context, onChanged).count { !it.done }, onSettings = onSettings)

            WatcherToggle(enabled, watcher) {
                if (enabled) LogcatWatcher.stop(context) else LogcatWatcher.start(context)
                scope.launch { delay(300); onChanged() }
            }

            RecentCaptures()

            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun StatusCard(status: SnapClient.Status, watcher: LogcatWatcher.State, setupStepsLeft: Int, onSettings: () -> Unit) {
    val context = LocalContext.current
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Status", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            StatusRow("Shizuku", status == SnapClient.Status.Ready, when (status) {
                SnapClient.Status.Ready -> "Connected"
                SnapClient.Status.NeedsPermission -> "Permission needed"
                SnapClient.Status.ShizukuMissing -> "Not running"
            })
            StatusRow("Watcher", watcher == LogcatWatcher.State.Active, when (watcher) {
                LogcatWatcher.State.Active -> "Active"
                LogcatWatcher.State.Waiting -> "Waiting for Shizuku"
                LogcatWatcher.State.Off -> "Off"
            })
            // Only the one fix that's needed right now; the full checklist lives in Settings.
            if (status != SnapClient.Status.Ready || setupStepsLeft > 0) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    when (status) {
                        SnapClient.Status.ShizukuMissing -> FilledTonalButton(
                            onClick = { runCatching { context.startActivity(SnapClient.shizukuIntent(context).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } },
                            shape = RoundedCornerShape(12.dp),
                        ) { Text("Open Shizuku") }
                        SnapClient.Status.NeedsPermission -> FilledTonalButton(
                            onClick = { Shizuku.requestPermission(0) },
                            shape = RoundedCornerShape(12.dp),
                        ) { Text("Allow") }
                        SnapClient.Status.Ready -> Unit
                    }
                    // While Shizuku isn't ready the button above is the next step, so the link would repeat it.
                    if (setupStepsLeft > 0 && status == SnapClient.Status.Ready) {
                        TextButton(onClick = onSettings) {
                            Text(if (setupStepsLeft == 1) "Finish setup (1 step left)" else "Finish setup ($setupStepsLeft steps left)")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusRow(label: String, ok: Boolean, value: String) {
    val success = LocalSuccessColor.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(if (ok) success else MaterialTheme.colorScheme.outline)
        )
        Spacer(Modifier.width(10.dp))
        Text(label, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
        Text(value, color = if (ok) success else MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
    }
}

@Composable
private fun WatcherToggle(enabled: Boolean, watcher: LogcatWatcher.State, onToggle: () -> Unit) {
    Button(
        onClick = onToggle,
        modifier = Modifier.fillMaxWidth().height(56.dp),
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (enabled) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        ),
    ) {
        Text(
            if (enabled) "Stop Watching" else "Start Watching",
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }

    val hint = when {
        !enabled -> "You can also turn watching on from the Quick Settings tile or the home-screen widget."
        watcher == LogcatWatcher.State.Active -> "Take a screenshot normally. If the app blocks screenshots, Secure Snap captures it automatically."
        else -> "Watching starts by itself once Shizuku is running."
    }
    Text(
        hint,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
    )
}

private class SetupStep(
    val title: String,
    val detail: String,
    val done: Boolean,
    /** False when an earlier step must be done first; its buttons are disabled. */
    val ready: Boolean = true,
    val actions: List<Pair<String, () -> Unit>>,
)

/** The one-time setup steps, with shortcuts. Read fresh each time, so ticks follow the real state. */
private fun setupSteps(context: android.content.Context, onChanged: () -> Unit): List<SetupStep> {
    val prefs = context.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE)
    val power = context.getSystemService(PowerManager::class.java)
    // Official app or a fork; null with Sui (root), which has no app and starts at boot by itself.
    val shizuku = SnapClient.shizukuManager(context)
    fun open(intent: Intent) {
        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    val installed = SnapClient.shizukuInstalled(context)
    val running = Shizuku.pingBinder()
    return listOf(
        SetupStep(
            "Install Shizuku", "Secure Snap uses Shizuku to capture protected screens.",
            done = installed,
            actions = listOf("Get Shizuku" to { open(SnapClient.shizukuIntent(context)) }),
        ),
        SetupStep(
            "Start Shizuku", "Open Shizuku and start it with Wireless debugging.",
            done = running, ready = installed,
            actions = listOf("Open Shizuku" to { open(SnapClient.shizukuIntent(context)) }),
        ),
        SetupStep(
            "Allow Secure Snap in Shizuku", "Lets Secure Snap ask Shizuku to take the capture.",
            done = running && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED, ready = running,
            actions = listOf("Allow" to { Shizuku.requestPermission(0) }),
        ),
        SetupStep(
            "Start Shizuku on boot",
            "In Shizuku, turn on \"Start on boot\" so it comes back after a restart. Secure Snap can't check this setting, so tap Done once it's on.",
            done = prefs.getBoolean("shizuku_boot_confirmed", false) || (running && shizuku == null), ready = installed,
            actions = listOf(
                "Open Shizuku" to { open(SnapClient.shizukuIntent(context)) },
                "Done" to { prefs.edit().putBoolean("shizuku_boot_confirmed", true).apply(); onChanged() },
            ),
        ),
        SetupStep(
            "Let Secure Snap run in the background", "Stops the phone from closing the watcher to save battery.",
            done = power.isIgnoringBatteryOptimizations(context.packageName),
            actions = listOf("Allow" to {
                open(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}")))
            }),
        ),
        SetupStep(
            "Let Shizuku run in the background", "In Shizuku's app info, open Battery and allow background activity.",
            done = if (shizuku == null) running else power.isIgnoringBatteryOptimizations(shizuku),
            ready = shizuku != null,
            actions = listOf("Open app info" to {
                open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$shizuku")))
            }),
        ),
    )
}

/** All setup steps with their ticks; the next step to do is highlighted. */
@Composable
private fun SetupList(steps: List<SetupStep>) {
    val next = steps.indexOfFirst { !it.done }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(
            if (next == -1) "All done" else "${steps.count { it.done }} of ${steps.size} done",
            fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        steps.forEachIndexed { i, step -> SetupRow(i + 1, step, highlighted = i == next) }
    }
}

@Composable
private fun SetupRow(number: Int, step: SetupStep, highlighted: Boolean) {
    val success = LocalSuccessColor.current
    Row(verticalAlignment = Alignment.Top) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            if (step.done) {
                Icon(Icons.Filled.CheckCircle, contentDescription = "Done", tint = success, modifier = Modifier.size(24.dp))
            } else {
                Box(
                    Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .border(1.5.dp, if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "$number", fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                        color = if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                step.title,
                fontWeight = FontWeight.Medium,
                color = if (step.done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            )
            if (!step.done) {
                Text(step.detail, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
                    step.actions.forEachIndexed { i, (label, action) ->
                        if (i == 0) {
                            FilledTonalButton(onClick = action, enabled = step.ready, shape = RoundedCornerShape(12.dp)) { Text(label) }
                        } else {
                            TextButton(onClick = action, enabled = step.ready) { Text(label) }
                        }
                    }
                }
            }
        }
    }
}

private data class CaptureItem(val uri: Uri, val thumbnail: Bitmap?)

@Composable
private fun RecentCaptures() {
    val context = LocalContext.current
    var captures by remember { mutableStateOf<List<CaptureItem>>(emptyList()) }

    LaunchedEffect(Unit) {
        while (true) {
            val list = withContext(Dispatchers.IO) {
                val items = mutableListOf<CaptureItem>()
                try {
                    val projection = arrayOf(MediaStore.Images.Media._ID)
                    val selection = "${MediaStore.Images.Media.DISPLAY_NAME} LIKE ?"
                    val args = arrayOf("Secure_%")
                    val sort = "${MediaStore.Images.Media.DATE_ADDED} DESC"
                    context.contentResolver.query(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI, projection, selection, args, sort,
                    )?.use { cursor ->
                        val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                        var count = 0
                        while (cursor.moveToNext() && count < 6) {
                            val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cursor.getLong(idCol))
                            val thumb = runCatching { context.contentResolver.loadThumbnail(uri, Size(300, 600), null) }.getOrNull()
                            items.add(CaptureItem(uri, thumb))
                            count++
                        }
                    }
                } catch (_: Exception) {}
                items
            }
            captures = list
            delay(5000)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Recent Captures", style = MaterialTheme.typography.titleMedium)
        if (captures.isEmpty()) {
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                shape = RoundedCornerShape(16.dp),
            ) {
                Text(
                    "No captures yet. Start watching and take a screenshot on a protected app.",
                    Modifier.padding(24.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    fontSize = 14.sp,
                )
            }
        } else {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                captures.take(3).forEach { item ->
                    val thumb = item.thumbnail
                    Box(
                        Modifier
                            .weight(1f)
                            .aspectRatio(9f / 16f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .clickable {
                                val view = android.content.Intent(android.content.Intent.ACTION_VIEW)
                                    .setDataAndType(item.uri, "image/png")
                                    .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                context.startActivity(view)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (thumb != null) {
                            androidx.compose.foundation.Image(
                                bitmap = thumb.asImageBitmap(),
                                contentDescription = "Captured screenshot",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
            }
            if (captures.size > 3) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    captures.drop(3).take(3).forEach { item ->
                        val thumb = item.thumbnail
                        Box(
                            Modifier
                                .weight(1f)
                                .aspectRatio(9f / 16f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .clickable {
                                    val view = android.content.Intent(android.content.Intent.ACTION_VIEW)
                                        .setDataAndType(item.uri, "image/png")
                                        .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                    context.startActivity(view)
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (thumb != null) {
                                androidx.compose.foundation.Image(
                                    bitmap = thumb.asImageBitmap(),
                                    contentDescription = "Captured screenshot",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

// ── Settings Screen ──────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsScreen(refreshKey: Int, theme: ThemeMode, onTheme: (ThemeMode) -> Unit, onChanged: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    @Suppress("UNUSED_EXPRESSION") refreshKey
    BackHandler(onBack = onBack)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            SettingsSection("Setup") {
                SetupList(setupSteps(context, onChanged))
            }

            SettingsSection("Appearance") {
                Column(Modifier.selectableGroup()) {
                    ThemeMode.entries.forEach { mode ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .selectable(
                                    selected = mode == theme,
                                    onClick = { if (mode != theme) onTheme(mode) },
                                    role = Role.RadioButton,
                                ),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = mode == theme, onClick = null)
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(mode.label, fontWeight = FontWeight.Medium)
                                Text(mode.description, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }

            SettingsSection("How it works") {
                val steps = listOf(
                    "1. Start Shizuku (needs Wireless debugging in Developer options)",
                    "2. Grant Secure Snap permission in this app",
                    "3. Tap \"Start Watching\", or use the Quick Settings tile or home-screen widget",
                    "4. Use your phone normally — take screenshots with your regular buttons",
                    "5. When a protected app is detected, Secure Snap captures it automatically",
                )
                steps.forEach { step ->
                    Text(step, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            SettingsSection("Triggers") {
                Text(
                    "The watcher detects your normal screenshot action (power + volume down, three-finger swipe, etc.) and checks if the foreground app blocks screenshots. Only then does it capture.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 14.sp,
                )
            }

            SettingsSection("About") {
                Row {
                    Text("Version", Modifier.weight(1f), fontSize = 14.sp)
                    Text("0.1.0", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(4.dp))
                Row {
                    Text("Min Android", Modifier.weight(1f), fontSize = 14.sp)
                    Text("12 (API 31)", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun SettingsSection(title: String, content: @Composable () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            content()
        }
    }
}
