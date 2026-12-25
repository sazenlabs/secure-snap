package com.zeshan.securesnap

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/** Sets up and starts our own helper: Wireless debugging on, pair once, start. */
class ConnectActivity : ComponentActivity() {

    private var refresh by mutableStateOf(0)
    private val changed: () -> Unit = { refresh++ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        OwnAccess.addListener(changed)
        setContent {
            SecureSnapTheme(ThemePrefs.get(this)) { ConnectScreen(refresh, onBack = ::finish) }
        }
    }

    override fun onResume() {
        super.onResume()
        refresh++
    }

    override fun onDestroy() {
        OwnAccess.removeListener(changed)
        super.onDestroy()
    }
}

/** Null when Android does not say. */
private fun wirelessDebuggingOn(context: Context): Boolean? =
    runCatching { Settings.Global.getInt(context.contentResolver, "adb_wifi_enabled") == 1 }.getOrNull()

private fun developerOptionsOn(context: Context): Boolean =
    Settings.Global.getInt(context.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1

/** Developer options, scrolled to Wireless debugging; "About phone" while they are still hidden. */
private fun openDebuggingSettings(context: Context) {
    val intent = if (developerOptionsOn(context)) {
        Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).putExtra(":settings:fragment_args_key", "toggle_adb_wireless")
    } else {
        Intent(Settings.ACTION_DEVICE_INFO_SETTINGS)
    }
    runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) }
}

@Composable
private fun ConnectScreen(refresh: Int, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Read again on every change: Compose skips this function when nothing in it uses [refresh].
    val running = remember(refresh) { OwnAccess.running() }
    val paired = remember(refresh) { OwnAccess.paired(context) }
    val developer = remember(refresh) { developerOptionsOn(context) }
    val wireless = remember(refresh) { wirelessDebuggingOn(context) }
    val notifications = remember(refresh) {
        context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
                Text(
                    stringResource(R.string.access_screen_title),
                    fontSize = 22.sp,
                    modifier = Modifier.padding(start = 8.dp).semantics { heading() },
                )
            }

            val problem = Connector.problem
            val state = when {
                running -> R.string.access_state_running
                Connector.working -> R.string.access_starting
                problem != null -> problem.text
                else -> R.string.access_state_stopped
            }
            val attention = LocalAttentionColors.current
            Card(
                Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (running) MaterialTheme.colorScheme.secondaryContainer else attention.container,
                    contentColor = if (running) MaterialTheme.colorScheme.onSecondaryContainer else attention.content,
                ),
            ) { Text(stringResource(state), Modifier.padding(18.dp), fontSize = 15.sp, lineHeight = 21.sp) }

            if (running) {
                Button(onClick = onBack, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(stringResource(R.string.action_done)) }
            } else {
                Step(
                    stringResource(R.string.access_step_debugging),
                    stringResource(
                        when {
                            !developer -> R.string.access_step_developer_detail
                            wireless == true -> R.string.access_step_debugging_on
                            else -> R.string.access_step_debugging_detail
                        },
                    ),
                ) {
                    OutlinedButton(onClick = { openDebuggingSettings(context) }, Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.access_open_settings))
                    }
                }
                Step(
                    stringResource(R.string.access_step_pair),
                    stringResource(
                        when {
                            !notifications -> R.string.access_step_notifications
                            paired -> R.string.access_step_pair_done
                            else -> R.string.access_step_pair_detail
                        },
                    ),
                ) {
                    val pair = {
                        PairingService.start(context)
                        openDebuggingSettings(context)
                    }
                    if (paired) {
                        OutlinedButton(onClick = pair, Modifier.heightIn(min = 48.dp), enabled = notifications && developer) {
                            Text(stringResource(R.string.access_pair_again))
                        }
                    } else {
                        Button(onClick = pair, Modifier.heightIn(min = 48.dp), enabled = notifications && developer) {
                            Text(stringResource(R.string.access_pair))
                        }
                    }
                }
                Step(stringResource(R.string.access_step_start), stringResource(R.string.access_step_start_detail)) {
                    Button(
                        onClick = { scope.launch { Connector.start(context) } },
                        Modifier.heightIn(min = 48.dp),
                        enabled = paired && !Connector.working,
                    ) { Text(stringResource(R.string.access_start)) }
                }
            }
            Text(
                stringResource(R.string.access_privacy),
                fontSize = 13.sp,
                lineHeight = 18.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 20.dp),
            )
        }
    }
}

@Composable
private fun Step(title: String, detail: String, action: @Composable () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
            Text(detail, fontSize = 14.sp, lineHeight = 20.sp)
            action()
        }
    }
}
