package com.zeshan.securesnap

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.provider.Settings
import android.text.format.DateUtils
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.FileObserver
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.Window
import android.view.WindowManager
import java.io.File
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
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku

/** Owner-facing privacy choices for the app's own window. */
object AppPrivacy {
    private const val PREFS = "settings"
    private const val KEY_ALLOW_SCREENSHOTS = "allow_own_screenshots"

    fun allowsOwnScreenshots(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_ALLOW_SCREENSHOTS, false)

    fun setAllowOwnScreenshots(context: Context, allow: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ALLOW_SCREENSHOTS, allow).apply()
    }

    fun applyWindowFlags(window: Window, allow: Boolean) {
        if (allow) {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
}

class MainActivity : ComponentActivity() {

    private var refresh by mutableStateOf(0)
    private var theme by mutableStateOf(ThemeMode.MaterialYou)
    private val permissionListener = Shizuku.OnRequestPermissionResultListener { _, _ -> refresh++ }
    private val binderReceived = Shizuku.OnBinderReceivedListener { runOnUiThread { refresh++ } }
    private val binderDead = Shizuku.OnBinderDeadListener { runOnUiThread { refresh++ } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The app shows thumbnails of protected captures; keep them out of recents and casting
        // unless the owner explicitly allows screenshots of Secure Snap itself.
        AppPrivacy.applyWindowFlags(window, AppPrivacy.allowsOwnScreenshots(this))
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
    val snackbar = remember { SnackbarHostState() }
    var capturing by remember { mutableStateOf(false) }
    var showHelp by remember { mutableStateOf(false) }
    var viewerStart by remember { mutableStateOf<Int?>(null) }
    val captures = rememberCaptureItems(context)
    @Suppress("UNUSED_EXPRESSION") refreshKey

    val status = SnapClient.status()
    val watcher = LogcatWatcher.state
    val enabled = LogcatWatcher.isEnabled(context)
    val failure = CaptureStatus.failure(context)
    val unsupported = Build.VERSION.SDK_INT < 34
    val compatibilityDismissed = CaptureStatus.compatibilityDismissed(context)
    val openLabel = stringResource(R.string.viewer_open)
    val startedLabel = stringResource(R.string.watcher_started)
    val stoppedLabel = stringResource(R.string.watcher_stopped)

    fun toggleWatcher() {
        // Read the stored choice at tap time. Compose treats every ::toggleWatcher reference as equal
        // and keeps the first one, so a value captured during composition goes stale.
        val wasEnabled = LogcatWatcher.isEnabled(context)
        if (wasEnabled) LogcatWatcher.stop(context) else LogcatWatcher.start(context)
        onChanged()
        scope.launch {
            delay(300)
            onChanged()
            snackbar.showSnackbar(if (wasEnabled) stoppedLabel else startedLabel)
        }
    }

    fun captureNow() {
        if (capturing) return
        scope.launch {
            capturing = true
            val result = try {
                SnapClient.snap(context)
            } finally {
                capturing = false
            }
            onChanged()
            val response = snackbar.showSnackbar(
                message = result.message,
                actionLabel = if (result.uri != null) openLabel else null,
                duration = SnackbarDuration.Long,
            )
            if (response == SnackbarResult.ActionPerformed && result.uri != null) {
                openCapture(context, result.uri)
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbar) },
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(R.string.app_name), fontWeight = FontWeight.SemiBold) },
                    actions = {
                        IconButton(onClick = onSettings) {
                            Icon(Icons.Default.Settings, stringResource(R.string.settings))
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
                if (failure != null || (unsupported && !compatibilityDismissed)) {
                    CaptureProblemCard(
                        failure = failure,
                        onHowToFix = { showHelp = true },
                        onDismiss = {
                            CaptureStatus.dismiss(context)
                            onChanged()
                        },
                    )
                }

                WatcherCard(
                    status = status,
                    watcher = watcher,
                    enabled = enabled,
                    setupStepsLeft = setupSteps(context, onChanged).count { !it.done },
                    capturing = capturing,
                    onToggle = ::toggleWatcher,
                    onCapture = ::captureNow,
                    onHelp = { showHelp = true },
                    onSetup = onSettings,
                    onOpenShizuku = {
                        runCatching {
                            context.startActivity(
                                SnapClient.shizukuIntent(context).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }
                    },
                    onAllow = { Shizuku.requestPermission(0) },
                )

                RecentCaptures(
                    captures = captures,
                    onOpen = { viewerStart = it },
                    onHelp = { showHelp = true },
                    onMessage = { message -> scope.launch { snackbar.showSnackbar(message) } },
                )

                Spacer(Modifier.height(20.dp))
            }
        }

        val start = viewerStart
        if (start != null && captures.isNotEmpty()) {
            CaptureViewer(
                captures = captures,
                initialIndex = start.coerceIn(0, captures.lastIndex),
                onDismiss = { viewerStart = null },
                onDeleted = { message ->
                    viewerStart = null
                    scope.launch { snackbar.showSnackbar(message) }
                },
            )
        }
    }

    if (showHelp) HelpDialog(unsupported = unsupported, onDismiss = { showHelp = false })
}

@Composable
private fun CaptureProblemCard(
    failure: CaptureStatus.Failure?,
    onHowToFix: () -> Unit,
    onDismiss: () -> Unit,
) {
    val content = MaterialTheme.colorScheme.onErrorContainer
    Card(
        Modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Assertive },
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
        shape = RoundedCornerShape(20.dp),
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(if (failure != null) R.string.capture_failed_title else R.string.compat_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = content,
            )
            Text(
                failure?.message ?: stringResource(R.string.compat_body),
                fontSize = 13.sp,
                color = content,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    onClick = onHowToFix,
                    colors = ButtonDefaults.textButtonColors(contentColor = content),
                ) { Text(stringResource(R.string.action_how_to_fix)) }
                TextButton(
                    onClick = onDismiss,
                    colors = ButtonDefaults.textButtonColors(contentColor = content),
                ) { Text(stringResource(R.string.action_dismiss)) }
            }
        }
    }
}

@Composable
private fun WatcherCard(
    status: SnapClient.Status,
    watcher: LogcatWatcher.State,
    enabled: Boolean,
    setupStepsLeft: Int,
    capturing: Boolean,
    onToggle: () -> Unit,
    onCapture: () -> Unit,
    onHelp: () -> Unit,
    onSetup: () -> Unit,
    onOpenShizuku: () -> Unit,
    onAllow: () -> Unit,
) {
    val active = enabled && watcher == LogcatWatcher.State.Active
    val waiting = enabled && !active
    val title = when {
        !enabled -> stringResource(R.string.watcher_title_paused)
        watcher == LogcatWatcher.State.Active -> stringResource(R.string.watcher_title_active)
        else -> stringResource(R.string.watcher_title_waiting)
    }
    val chip = when {
        !enabled -> stringResource(R.string.status_paused)
        watcher == LogcatWatcher.State.Active -> stringResource(R.string.status_active)
        else -> stringResource(R.string.status_waiting_chip)
    }
    val loop = when {
        !enabled -> stringResource(R.string.home_loop_paused)
        watcher == LogcatWatcher.State.Active -> stringResource(R.string.home_loop)
        else -> stringResource(R.string.hint_watching_waiting)
    }
    val switchDetail = when {
        !enabled -> stringResource(R.string.watcher_switch_off)
        active -> stringResource(R.string.watcher_switch_on)
        else -> stringResource(R.string.watcher_switch_waiting)
    }
    val unsupported = Build.VERSION.SDK_INT < 34
    val hint = when {
        status == SnapClient.Status.ShizukuMissing -> stringResource(R.string.capture_hint_needs_shizuku)
        status == SnapClient.Status.NeedsPermission -> stringResource(R.string.capture_hint_needs_permission)
        unsupported -> stringResource(R.string.capture_hint_unsupported)
        else -> stringResource(R.string.capture_hint_ready)
    }

    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        shape = RoundedCornerShape(24.dp),
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title,
                    modifier = Modifier.weight(1f),
                    fontSize = 29.sp,
                    lineHeight = 32.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.4).sp,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                StatusChip(chip, active = active, waiting = waiting)
            }
            Text(loop, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            StatusRow(
                label = stringResource(R.string.status_shizuku),
                detail = stringResource(R.string.shizuku_detail),
                ok = status == SnapClient.Status.Ready,
                value = when (status) {
                    SnapClient.Status.Ready -> stringResource(R.string.status_connected)
                    SnapClient.Status.NeedsPermission -> stringResource(R.string.status_permission_needed)
                    SnapClient.Status.ShizukuMissing -> stringResource(R.string.status_not_running)
                },
            )
            StatusRow(
                label = stringResource(R.string.status_protected_capture),
                detail = if (unsupported) stringResource(R.string.protected_detail_unsupported) else null,
                ok = !unsupported,
                value = stringResource(
                    if (unsupported) R.string.value_android14_needed else R.string.status_on,
                ),
            )

            Row(
                Modifier
                    .fillMaxWidth()
                    .toggleable(value = enabled, role = Role.Switch, onValueChange = { onToggle() })
                    .semantics(mergeDescendants = true) {}
                    .heightIn(min = 56.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(stringResource(R.string.watcher_switch_title), fontWeight = FontWeight.Medium)
                    Text(switchDetail, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.width(12.dp))
                Switch(
                    checked = enabled,
                    onCheckedChange = null,
                    modifier = Modifier.clearAndSetSemantics {},
                )
            }

            when (status) {
                SnapClient.Status.ShizukuMissing -> OutlinedButton(
                    onClick = onOpenShizuku,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    shape = RoundedCornerShape(14.dp),
                ) { Text(stringResource(R.string.action_open_shizuku)) }
                SnapClient.Status.NeedsPermission -> OutlinedButton(
                    onClick = onAllow,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    shape = RoundedCornerShape(14.dp),
                ) { Text(stringResource(R.string.action_allow)) }
                SnapClient.Status.Ready -> Unit
            }

            Button(
                onClick = onCapture,
                enabled = status == SnapClient.Status.Ready && !unsupported && !capturing,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                shape = RoundedCornerShape(16.dp),
            ) {
                Text(
                    if (capturing) stringResource(R.string.capturing) else stringResource(R.string.action_capture_now),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            if (status != SnapClient.Status.Ready || unsupported) {
                Text(
                    hint,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onHelp) { Text(stringResource(R.string.settings_how_it_works)) }
                if (setupStepsLeft > 0) {
                    TextButton(onClick = onSetup) {
                        Text(
                            if (setupStepsLeft == 1) {
                                stringResource(R.string.finish_setup_one)
                            } else {
                                stringResource(R.string.finish_setup_many, setupStepsLeft)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusChip(text: String, active: Boolean, waiting: Boolean) {
    val background = when {
        active -> MaterialTheme.colorScheme.primaryContainer
        waiting -> MaterialTheme.colorScheme.secondaryContainer
        else -> MaterialTheme.colorScheme.surface
    }
    val foreground = when {
        active -> MaterialTheme.colorScheme.onPrimaryContainer
        waiting -> MaterialTheme.colorScheme.onSecondaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(
        Modifier
            .clip(CircleShape)
            .background(background)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(foreground))
        Spacer(Modifier.width(6.dp))
        Text(text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = foreground)
    }
}

@Composable
private fun StatusRow(label: String, detail: String?, ok: Boolean, value: String) {
    val success = LocalSuccessColor.current
    Row(verticalAlignment = Alignment.Top) {
        Box(
            Modifier
                .padding(top = 5.dp)
                .size(9.dp)
                .clip(CircleShape)
                .background(if (ok) success else MaterialTheme.colorScheme.error),
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, fontWeight = FontWeight.Medium, fontSize = 14.sp)
            if (!detail.isNullOrBlank()) {
                Text(detail, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text(
            value,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.End,
            color = if (ok) success else MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
private fun RadioMark(selected: Boolean) {
    Box(
        Modifier
            .size(20.dp)
            .clip(CircleShape)
            .border(
                width = 2.dp,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                shape = CircleShape,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
        }
    }
}

@Composable
private fun HelpDialog(unsupported: Boolean, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.help_title)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(stringResource(R.string.help_step_1), fontSize = 14.sp)
                Text(stringResource(R.string.help_step_2), fontSize = 14.sp)
                Text(stringResource(R.string.help_step_3), fontSize = 14.sp)
                Text(
                    stringResource(R.string.triggers_detail),
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (unsupported) {
                    Text(
                        stringResource(R.string.about_android12_note),
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.help_close)) }
        },
    )
}

@Composable
private fun rememberCaptureItems(context: Context): List<CaptureStore.Item> {
    var items by remember { mutableStateOf<List<CaptureStore.Item>>(emptyList()) }
    val scope = rememberCoroutineScope()
    DisposableEffect(context) {
        fun refresh() {
            scope.launch {
                items = withContext(Dispatchers.IO) { CaptureStore.list(context) }
            }
        }

        val galleryObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) = refresh()
        }
        context.contentResolver.registerContentObserver(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            true,
            galleryObserver,
        )

        val capturesDir = File(context.filesDir, "captures").apply { mkdirs() }
        val fileObserver = object : FileObserver(
            capturesDir.absolutePath,
            FileObserver.CREATE or FileObserver.DELETE or FileObserver.MOVED_FROM or FileObserver.MOVED_TO,
        ) {
            override fun onEvent(event: Int, path: String?) = refresh()
        }.also { it.startWatching() }

        refresh()
        onDispose {
            context.contentResolver.unregisterContentObserver(galleryObserver)
            fileObserver.stopWatching()
        }
    }
    return items
}

@Composable
private fun RecentCaptures(
    captures: List<CaptureStore.Item>,
    onOpen: (Int) -> Unit,
    onHelp: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selecting by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var confirmDelete by remember { mutableStateOf(false) }

    LaunchedEffect(captures) {
        val live = captures.map { it.uri.toString() }.toSet()
        selected = selected.intersect(live)
    }

    // Read through state, not a captured list: the ::saveSelected/::deleteSelected references
    // handed to the buttons outlive the composition that created them.
    val currentCaptures by rememberUpdatedState(captures)
    fun selectedItems() = currentCaptures.filter { selected.contains(it.uri.toString()) }
    val canSave = selectedItems().any { !CaptureStore.isGallery(it.uri) }

    fun toggle(uri: String) {
        selected = if (selected.contains(uri)) selected - uri else selected + uri
    }

    fun saveSelected() {
        val items = selectedItems().filter { !CaptureStore.isGallery(it.uri) }
        if (items.isEmpty()) return
        scope.launch {
            var moved = 0
            withContext(Dispatchers.IO) {
                items.forEach { if (CaptureStore.moveToGallery(context, it)) moved++ }
            }
            selecting = false
            selected = emptySet()
            onMessage(
                context.getString(
                    if (moved > 0) R.string.moved_to_gallery else R.string.move_failed,
                    moved,
                ),
            )
        }
    }

    fun deleteSelected() {
        val items = selectedItems()
        if (items.isEmpty()) return
        scope.launch {
            var deleted = 0
            withContext(Dispatchers.IO) {
                items.forEach { if (CaptureStore.delete(context, it.uri)) deleted++ }
            }
            confirmDelete = false
            selecting = false
            selected = emptySet()
            onMessage(
                if (deleted > 0) {
                    context.getString(R.string.deleted_captures, deleted)
                } else {
                    context.getString(R.string.screenshot_delete_failed)
                },
            )
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(R.string.recent_captures), style = MaterialTheme.typography.titleMedium)
                Text(
                    stringResource(R.string.recent_captures_detail),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (selecting) {
                Text(
                    stringResource(R.string.selected_count, selected.size),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = { selecting = false; selected = emptySet() }) {
                    Text(stringResource(R.string.cancel))
                }
            } else {
                Text(
                    captures.size.toString(),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (captures.isNotEmpty()) {
                    TextButton(onClick = { selecting = true }) {
                        Text(stringResource(R.string.select))
                    }
                }
            }
        }

        if (selecting) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(
                    onClick = ::saveSelected,
                    enabled = canSave,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.save_to_gallery)) }
                OutlinedButton(
                    onClick = { confirmDelete = true },
                    enabled = selected.isNotEmpty(),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.delete_selected)) }
            }
        }

        if (captures.isEmpty()) {
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                shape = RoundedCornerShape(20.dp),
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        stringResource(R.string.no_captures_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        stringResource(R.string.no_captures_body),
                        fontSize = 14.sp,
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = onHelp) { Text(stringResource(R.string.settings_how_it_works)) }
                }
            }
        } else {
            val shown = captures.take(6)
            shown.chunked(2).forEach { row ->
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    row.forEach { item ->
                        val id = item.uri.toString()
                        CaptureCard(
                            item = item,
                            modifier = Modifier.weight(1f),
                            selecting = selecting,
                            selected = selected.contains(id),
                            onClick = {
                                if (selecting) toggle(id) else onOpen(shown.indexOf(item))
                            },
                            onLongClick = {
                                if (!selecting) {
                                    selecting = true
                                    selected = setOf(id)
                                }
                            },
                        )
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.delete_selected_title, selected.size)) },
            text = { Text(stringResource(R.string.delete_selected_body)) },
            confirmButton = {
                TextButton(onClick = ::deleteSelected) {
                    Text(
                        stringResource(R.string.delete_selected),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CaptureCard(
    item: CaptureStore.Item,
    modifier: Modifier,
    selecting: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val context = LocalContext.current
    var thumb by remember(item.uri) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(item.uri) {
        thumb = withContext(Dispatchers.IO) { CaptureStore.thumbnail(context, item.uri, 700, 1000) }
    }
    val relative = relativeTime(item.date)

    Card(
        modifier = modifier.combinedClickable(
            onClick = onClick,
            onLongClick = onLongClick,
            role = Role.Button,
        ),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        shape = RoundedCornerShape(16.dp),
    ) {
        Box {
            Column {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(3f / 4f)
                        .background(MaterialTheme.colorScheme.surface),
                ) {
                    val bitmap = thumb
                    if (bitmap != null) {
                        androidx.compose.foundation.Image(
                            bitmap = bitmap.asImageBitmap(),
                            contentDescription = stringResource(R.string.capture_content_description, relative),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.capture_protected_badge),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        relative,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (selecting) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(
                            if (selected) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.surface.copy(alpha = .92f),
                        )
                        .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (selected) {
                        Icon(
                            Icons.Filled.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CaptureViewer(
    captures: List<CaptureStore.Item>,
    initialIndex: Int,
    onDismiss: () -> Unit,
    onDeleted: (String) -> Unit,
) {
    val context = LocalContext.current
    val pager = rememberPagerState(initialPage = initialIndex, pageCount = { captures.size })
    var confirm by remember { mutableStateOf(false) }
    val current = captures.getOrNull(pager.currentPage)
    val location = if (current?.uri?.authority == MediaStore.AUTHORITY) {
        stringResource(R.string.location_gallery)
    } else {
        stringResource(R.string.location_app)
    }
    val deletedMessage = stringResource(R.string.screenshot_deleted)
    val deleteFailedMessage = stringResource(R.string.screenshot_delete_failed)

    // The viewer is a separate window, so the Activity's FLAG_SECURE does not follow it.
    val dialogView = LocalView.current
    val allowOwnScreenshots = AppPrivacy.allowsOwnScreenshots(context)
    SideEffect {
        (dialogView.parent as? DialogWindowProvider)?.window?.let { window ->
            AppPrivacy.applyWindowFlags(window, allowOwnScreenshots)
        }
    }

    BackHandler(onBack = onDismiss)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = true),
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize(),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        stringResource(R.string.viewer_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        current?.let { stringResource(R.string.viewer_metadata, relativeTime(it.date), location) } ?: "",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    stringResource(R.string.viewer_page, pager.currentPage + 1, captures.size),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            HorizontalPager(
                state = pager,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) { page ->
                ZoomableCapture(captures[page])
            }

            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 56.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(
                    onClick = { current?.let { shareCapture(context, it.uri) } },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.viewer_share)) }
                OutlinedButton(
                    onClick = { confirm = true },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.action_delete)) }
            }
        }
    }
    }

    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(stringResource(R.string.viewer_delete_title)) },
            text = { Text(stringResource(R.string.viewer_delete_body, location)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirm = false
                        val item = captures.getOrNull(pager.currentPage)
                        if (item != null) {
                            val deleted = CaptureStore.delete(context, item.uri)
                            onDeleted(if (deleted) deletedMessage else deleteFailedMessage)
                        }
                    },
                ) {
                    Text(
                        stringResource(R.string.viewer_delete_confirm),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { confirm = false }) {
                    Text(stringResource(R.string.viewer_cancel))
                }
            },
        )
    }
}

@Composable
private fun ZoomableCapture(item: CaptureStore.Item) {
    val context = LocalContext.current
    var bitmap by remember(item.uri) { mutableStateOf<Bitmap?>(null) }
    var scale by remember(item.uri) { mutableStateOf(1f) }
    var offset by remember(item.uri) { mutableStateOf(Offset.Zero) }
    var zoomed by remember(item.uri) { mutableStateOf(false) }
    LaunchedEffect(item.uri) {
        bitmap = withContext(Dispatchers.IO) { CaptureStore.fullImage(context, item.uri) }
    }
    Box(
        Modifier.fillMaxSize().background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        val image = bitmap
        if (image != null) {
            val transform = if (zoomed) {
                Modifier.pointerInput(item.uri) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        scale = (scale * zoom).coerceIn(1f, 4f)
                        offset += pan
                    }
                }
            } else {
                Modifier
            }
            androidx.compose.foundation.Image(
                bitmap = image.asImageBitmap(),
                contentDescription = stringResource(R.string.capture_content_description, relativeTime(item.date)),
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(item.uri) {
                        detectTapGestures(
                            onDoubleTap = {
                                zoomed = !zoomed
                                scale = if (zoomed) 2f else 1f
                                offset = Offset.Zero
                            },
                        )
                    }
                    .then(transform)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offset.x
                        translationY = offset.y
                    },
            )
        } else {
            CircularProgressIndicator(color = Color.White)
        }
    }
}

private fun relativeTime(time: Long): String =
    if (time <= 0) "" else DateUtils.getRelativeTimeSpanString(
        time,
        System.currentTimeMillis(),
        DateUtils.MINUTE_IN_MILLIS,
    ).toString()

private fun openCapture(context: Context, uri: Uri) {
    val view = Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, "image/png")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(view) }
}

private fun shareCapture(context: Context, uri: Uri) {
    val send = Intent(Intent.ACTION_SEND)
        .setType("image/png")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .apply { clipData = ClipData.newRawUri(null, uri) }
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    runCatching {
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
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
            context.getString(R.string.setup_install_title),
            context.getString(R.string.setup_install_detail),
            done = installed,
            actions = listOf(context.getString(R.string.action_get_shizuku) to { open(SnapClient.shizukuIntent(context)) }),
        ),
        SetupStep(
            context.getString(R.string.setup_start_title),
            context.getString(R.string.setup_start_detail),
            done = running, ready = installed,
            actions = listOf(context.getString(R.string.action_open_shizuku) to { open(SnapClient.shizukuIntent(context)) }),
        ),
        SetupStep(
            context.getString(R.string.setup_allow_title),
            context.getString(R.string.setup_allow_detail),
            done = running && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED, ready = running,
            actions = listOf(context.getString(R.string.action_allow) to { Shizuku.requestPermission(0) }),
        ),
        SetupStep(
            context.getString(R.string.setup_boot_title),
            context.getString(R.string.setup_boot_detail),
            done = prefs.getBoolean("shizuku_boot_confirmed", false) || (running && shizuku == null), ready = installed,
            actions = listOf(
                context.getString(R.string.action_open_shizuku) to { open(SnapClient.shizukuIntent(context)) },
                context.getString(R.string.action_done) to {
                    prefs.edit().putBoolean("shizuku_boot_confirmed", true).apply()
                    onChanged()
                },
            ),
        ),
        SetupStep(
            context.getString(R.string.setup_battery_title),
            context.getString(R.string.setup_battery_detail),
            done = power.isIgnoringBatteryOptimizations(context.packageName),
            actions = listOf(context.getString(R.string.action_allow) to {
                open(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}")))
            }),
        ),
        SetupStep(
            context.getString(R.string.setup_battery_shizuku_title),
            context.getString(R.string.setup_battery_shizuku_detail),
            done = if (shizuku == null) running else power.isIgnoringBatteryOptimizations(shizuku),
            ready = shizuku != null,
            actions = listOf(context.getString(R.string.action_open_app_info) to {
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
            if (next == -1) {
                stringResource(R.string.setup_all_done)
            } else {
                stringResource(R.string.setup_progress, steps.count { it.done }, steps.size)
            },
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
                Icon(Icons.Filled.CheckCircle, contentDescription = stringResource(R.string.done_description), tint = success, modifier = Modifier.size(24.dp))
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

// ── Settings Screen ──────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsScreen(refreshKey: Int, theme: ThemeMode, onTheme: (ThemeMode) -> Unit, onChanged: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    var storageMode by remember { mutableStateOf(CaptureStore.mode(context)) }
    var allowScreenshots by remember { mutableStateOf(AppPrivacy.allowsOwnScreenshots(context)) }
    fun setAllowScreenshots(allow: Boolean) {
        allowScreenshots = allow
        AppPrivacy.setAllowOwnScreenshots(context, allow)
        (context as? Activity)?.let { AppPrivacy.applyWindowFlags(it.window, allow) }
    }
    @Suppress("UNUSED_EXPRESSION") refreshKey
    BackHandler(onBack = onBack)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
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
            SettingsSection(stringResource(R.string.settings_setup)) {
                SetupList(setupSteps(context, onChanged))
            }

            SettingsSection(stringResource(R.string.settings_captures)) {
                Text(
                    stringResource(R.string.settings_captures_detail),
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Column(Modifier.selectableGroup()) {
                    CaptureStore.Mode.entries.forEach { mode ->
                        val selected = storageMode == mode
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .selectable(
                                    selected = selected,
                                    onClick = {
                                        if (!selected) {
                                            CaptureStore.setMode(context, mode)
                                            storageMode = mode
                                        }
                                    },
                                    role = Role.RadioButton,
                                )
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            RadioMark(selected = selected)
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(
                                    when (mode) {
                                        CaptureStore.Mode.Gallery -> stringResource(R.string.storage_gallery)
                                        CaptureStore.Mode.App -> stringResource(R.string.storage_app)
                                    },
                                    fontWeight = FontWeight.Medium,
                                )
                                Text(
                                    when (mode) {
                                        CaptureStore.Mode.Gallery -> stringResource(R.string.storage_gallery_detail)
                                        CaptureStore.Mode.App -> stringResource(R.string.storage_app_detail)
                                    },
                                    fontSize = 13.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }

            SettingsSection(stringResource(R.string.settings_privacy)) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .clickable { setAllowScreenshots(!allowScreenshots) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.allow_screenshots_title),
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            stringResource(R.string.allow_screenshots_detail),
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Switch(
                        checked = allowScreenshots,
                        onCheckedChange = { setAllowScreenshots(it) },
                    )
                }
            }

            SettingsSection(stringResource(R.string.settings_appearance)) {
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
                                )
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            RadioMark(selected = mode == theme)
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(stringResource(mode.labelRes), fontWeight = FontWeight.Medium)
                                Text(stringResource(mode.descriptionRes), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }

            SettingsSection(stringResource(R.string.settings_how_it_works)) {
                val steps = listOf(
                    stringResource(R.string.how_it_works_1),
                    stringResource(R.string.how_it_works_2),
                    stringResource(R.string.how_it_works_3),
                    stringResource(R.string.how_it_works_4),
                    stringResource(R.string.how_it_works_5),
                )
                steps.forEach { step ->
                    Text(step, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            SettingsSection(stringResource(R.string.settings_triggers)) {
                Text(
                    stringResource(R.string.triggers_detail),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 14.sp,
                )
            }

            SettingsSection(stringResource(R.string.settings_about)) {
                val versionName = remember {
                    runCatching {
                        context.packageManager.getPackageInfo(context.packageName, 0).versionName
                    }.getOrNull() ?: ""
                }
                Row {
                    Text(stringResource(R.string.about_version), Modifier.weight(1f), fontSize = 14.sp)
                    Text(versionName, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(4.dp))
                Row {
                    Text(stringResource(R.string.about_min_android), Modifier.weight(1f), fontSize = 14.sp)
                    Text(stringResource(R.string.about_min_android_value), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(4.dp))
                Row {
                    Text(stringResource(R.string.status_protected_capture), Modifier.weight(1f), fontSize = 14.sp)
                    Text(
                        if (Build.VERSION.SDK_INT >= 34) {
                            stringResource(R.string.about_supported)
                        } else {
                            stringResource(R.string.value_android14_needed)
                        },
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (Build.VERSION.SDK_INT < 34) {
                    Text(
                        stringResource(R.string.about_android12_note),
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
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
