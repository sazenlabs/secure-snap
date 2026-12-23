package com.zeshan.securesnap

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.delay

/** Each problem with the steps that show it best. */
private val PROBLEMS = listOf(
    R.string.report_problem_black to R.string.report_steps_black,
    R.string.report_problem_nothing to R.string.report_steps_nothing,
    R.string.report_problem_error to R.string.report_steps_error,
    R.string.report_problem_unwanted to R.string.report_steps_unwanted,
    R.string.report_problem_other to R.string.report_steps_other,
)

/** Asks what went wrong, shows the exact text, and shares it only when the user taps Share or Copy. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ReportScreen(onDismiss: () -> Unit) {
    val context = LocalContext.current
    // Stored while logging, because the user leaves this page to repeat the problem.
    var problem by rememberSaveable { mutableIntStateOf(Diagnostics.problem(context)) }
    var note by rememberSaveable { mutableStateOf("") }
    var includeNames by rememberSaveable { mutableStateOf(false) }
    var logging by remember { mutableStateOf(Diagnostics.isOn(context)) }
    var hasLog by remember { mutableStateOf(Diagnostics.hasLog(context)) }
    var details by remember { mutableStateOf<String?>(null) }
    // Coming back after the tests must show the new events.
    var resumes by remember { mutableIntStateOf(0) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) resumes++ }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(includeNames, logging, hasLog, resumes) { details = null }
    LaunchedEffect(includeNames, logging, hasLog, resumes, Diagnostics.changes) {
        // One screenshot writes several events; wait until they are all there.
        if (details != null) delay(700)
        details = Diagnostics.report(context, includeNames)
    }
    val problemText = if (problem >= 0) stringResource(PROBLEMS[problem].first) else null
    val report = details?.let { body ->
        listOfNotNull(
            problemText?.let { "Problem: $it" },
            note.trim().takeIf { it.isNotEmpty() }?.let { "Note: $it" },
            body,
        ).joinToString("\n")
    }

    BackHandler(onBack = onDismiss)
    Scaffold(
        Modifier.fillMaxSize().imePadding(),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.report_title)) },
                navigationIcon = {
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                    }
                },
            )
        },
        bottomBar = {
            Row(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val padding = PaddingValues(horizontal = 8.dp)
                OutlinedButton(
                    onClick = { report?.let { copyReport(context, it) } },
                    enabled = report != null,
                    modifier = Modifier.weight(1f),
                    contentPadding = padding,
                ) { Text(stringResource(R.string.report_copy)) }
                OutlinedButton(
                    onClick = { report?.let { shareReport(context, it) } },
                    enabled = report != null,
                    modifier = Modifier.weight(1f),
                    contentPadding = padding,
                ) { Text(stringResource(R.string.action_share)) }
                Button(
                    onClick = { report?.let { emailReport(context, it) } },
                    enabled = report != null,
                    modifier = Modifier.weight(1f),
                    contentPadding = padding,
                ) { Text(stringResource(R.string.report_email)) }
            }
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.report_intro), fontSize = 14.sp)
            Text(stringResource(R.string.report_question), fontWeight = FontWeight.SemiBold)
            Column(Modifier.selectableGroup()) {
                PROBLEMS.forEachIndexed { index, (label, steps) ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .selectable(
                                selected = problem == index,
                                onClick = {
                                    problem = index
                                    Diagnostics.setProblem(context, index)
                                },
                                role = Role.RadioButton,
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioMark(selected = problem == index)
                        Spacer(Modifier.width(12.dp))
                        Text(stringResource(label))
                    }
                    if (problem == index) {
                        Text(
                            stringResource(steps),
                            Modifier.padding(start = 32.dp, bottom = 12.dp),
                            fontSize = 14.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    stringResource(
                        when {
                            logging -> R.string.logging_on_title
                            hasLog -> R.string.logging_stopped_title
                            else -> R.string.logging_off_title
                        },
                    ),
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    stringResource(
                        when {
                            logging -> R.string.logging_on_body
                            hasLog -> R.string.logging_stopped_body
                            else -> R.string.logging_off_body
                        },
                    ),
                    fontSize = 14.sp,
                )
                // Side by side; wraps on narrow screens or with large text.
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (logging) {
                        // Here as well as on Home, so the test needs no trip out of this page.
                        val left = SnapClient.countdown
                        Button(onClick = {
                            if (left == null) {
                                SnapClient.snapLater(context, CAPTURE_DELAY_SECONDS)
                            } else {
                                SnapClient.cancelSnapLater()
                            }
                        }) {
                            Text(
                                if (left == null) {
                                    stringResource(R.string.action_capture_delayed, CAPTURE_DELAY_SECONDS)
                                } else {
                                    stringResource(R.string.capture_countdown, left)
                                },
                            )
                        }
                        OutlinedButton(onClick = {
                            Diagnostics.stop(context)
                            logging = false
                        }) { Text(stringResource(R.string.action_stop_logging)) }
                    } else {
                        Button(onClick = {
                            Diagnostics.start(context)
                            Diagnostics.setProblem(context, problem)
                            logging = true
                            hasLog = true
                        }) { Text(stringResource(if (hasLog) R.string.action_restart_logging else R.string.action_start_logging)) }
                        if (hasLog) {
                            OutlinedButton(onClick = {
                                Diagnostics.deleteLog(context)
                                hasLog = false
                            }) { Text(stringResource(R.string.action_delete_log)) }
                        }
                    }
                }
            }
            OutlinedTextField(
                value = note,
                onValueChange = { note = it.take(500) },
                label = { Text(stringResource(R.string.report_note)) },
                modifier = Modifier.fillMaxWidth(),
                maxLines = 4,
            )
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .toggleable(includeNames, role = Role.Switch) { includeNames = it },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.report_names_title), fontWeight = FontWeight.Medium)
                    Text(
                        stringResource(R.string.report_names_detail),
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (problem == 0 && !includeNames) {
                        Text(
                            stringResource(R.string.report_names_hint),
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Switch(checked = includeNames, onCheckedChange = null)
            }
            Text(stringResource(R.string.report_preview), fontWeight = FontWeight.SemiBold)
            Text(
                report ?: stringResource(R.string.report_loading),
                Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
                    .padding(12.dp),
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                lineHeight = 16.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun copyReport(context: Context, report: String) {
    context.getSystemService(ClipboardManager::class.java)
        .setPrimaryClip(ClipData.newPlainText(context.getString(R.string.report_title), report))
    // Android 13+ shows its own confirmation.
    if (Build.VERSION.SDK_INT < 33) {
        Toast.makeText(context, R.string.report_copied, Toast.LENGTH_SHORT).show()
    }
}

/** Opens the user's own email app with the report filled in; the user still has to press send there. */
private fun emailReport(context: Context, report: String) {
    val address = context.getString(R.string.feedback_email)
    val subject = context.getString(R.string.report_title)
    // Email apps differ in whether they read the extras or the address, so give both.
    val uri = Uri.parse("mailto:$address?subject=${Uri.encode(subject)}&body=${Uri.encode(report)}")
    val send = Intent(Intent.ACTION_SENDTO, uri)
        .putExtra(Intent.EXTRA_SUBJECT, subject)
        .putExtra(Intent.EXTRA_TEXT, report)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(send) }.onFailure {
        Toast.makeText(context, R.string.report_no_email, Toast.LENGTH_LONG).show()
    }
}

private fun shareReport(context: Context, report: String) {
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_SUBJECT, context.getString(R.string.report_title))
        .putExtra(Intent.EXTRA_TEXT, report)
    runCatching {
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
