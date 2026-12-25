package com.zeshan.securesnap

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Settings > Updates. */
@Composable
internal fun UpdatesSection() {
    val context = LocalContext.current
    val result = Updates.result
    val checking = Updates.checking
    val automatic = Updates.automatic(context)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row {
            Text(stringResource(R.string.updates_installed), Modifier.weight(1f), fontSize = 14.sp)
            Text(
                UpdateChecker.installedVersion(context),
                fontSize = 14.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            stringResource(R.string.updates_privacy),
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FilledTonalButton(
            onClick = { Updates.checkNow(context) },
            enabled = !checking,
            modifier = Modifier.heightIn(min = 48.dp),
        ) { Text(stringResource(R.string.updates_check)) }

        if (checking) {
            Row(
                Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text(stringResource(R.string.updates_checking), fontSize = 14.sp)
            }
        } else {
            when (result) {
                null -> Unit
                is UpdateResult.Failed -> Status(stringResource(failureText(result.kind)))
                is UpdateResult.UpToDate -> {
                    Status(stringResource(R.string.updates_latest))
                    result.notes?.let {
                        NotesTitle(stringResource(R.string.updates_whats_new))
                        Notes(it.body)
                    }
                }
                is UpdateResult.Available -> {
                    Status(stringResource(R.string.updates_available, result.version))
                    Button(
                        onClick = { openPage(context, result.page) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text(stringResource(R.string.updates_open_page)) }
                    NotesTitle(stringResource(R.string.updates_notes))
                    AllNotes(result.notes)
                }
            }
        }

        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .toggleable(value = automatic, role = Role.Switch) { Updates.setAutomatic(context, it) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.updates_auto_title), fontWeight = FontWeight.Medium)
                Text(
                    stringResource(R.string.updates_auto_detail),
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(12.dp))
            Switch(checked = automatic, onCheckedChange = null)
        }
    }
}

/** Home: one small card when an automatic check found a newer version. */
@Composable
internal fun UpdateCard() {
    val context = LocalContext.current
    var showNotes by rememberSaveable { mutableStateOf(false) }
    val version = Updates.pendingVersion(context) ?: return

    Card(
        Modifier.fillMaxWidth().padding(bottom = 12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        shape = RoundedCornerShape(20.dp),
    ) {
        Column(Modifier.padding(start = 18.dp, end = 10.dp, top = 14.dp, bottom = 6.dp)) {
            Text(stringResource(R.string.updates_available, version), fontWeight = FontWeight.SemiBold)
            Row {
                TextButton(
                    onClick = {
                        // Notes are not stored, so after a restart they are fetched when asked for.
                        if (Updates.result !is UpdateResult.Available) Updates.checkNow(context)
                        showNotes = true
                    },
                ) { Text(stringResource(R.string.updates_see_notes)) }
                TextButton(onClick = { Updates.dismiss(context, version) }) {
                    Text(stringResource(R.string.action_dismiss))
                }
            }
        }
    }

    if (showNotes) {
        val result = Updates.result
        AlertDialog(
            onDismissRequest = { showNotes = false },
            title = { Text(stringResource(R.string.updates_notes)) },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    when {
                        Updates.checking -> Text(stringResource(R.string.updates_checking))
                        result is UpdateResult.Available -> AllNotes(result.notes)
                        result is UpdateResult.Failed -> Text(stringResource(failureText(result.kind)))
                        else -> Text(stringResource(R.string.updates_latest))
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        openPage(context, (result as? UpdateResult.Available)?.page ?: UpdateChecker.RELEASES_PAGE)
                    },
                ) { Text(stringResource(R.string.updates_open_page)) }
            },
            dismissButton = {
                TextButton(onClick = { showNotes = false }) { Text(stringResource(R.string.help_close_plain)) }
            },
        )
    }
}

private fun failureText(kind: UpdateResult.Kind): Int = when (kind) {
    UpdateResult.Kind.Offline -> R.string.updates_offline
    UpdateResult.Kind.RateLimited -> R.string.updates_rate_limited
    UpdateResult.Kind.Other -> R.string.updates_failed
}

@Composable
private fun Status(text: String) {
    Text(
        text,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
private fun NotesTitle(text: String) {
    Text(
        text,
        modifier = Modifier.padding(top = 6.dp).semantics { heading() },
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
private fun AllNotes(notes: List<ReleaseNotes>) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        notes.forEach {
            if (notes.size > 1) NotesTitle(stringResource(R.string.updates_version, it.version))
            Notes(it.body)
        }
    }
}

@Composable
private fun Notes(markdown: String) {
    val lines = ReleaseText.parse(markdown)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (lines.isEmpty()) Text(stringResource(R.string.updates_no_notes), fontSize = 14.sp)
        lines.forEach { line ->
            val heading = line.kind == ReleaseText.Kind.Heading
            val text = buildAnnotatedString {
                line.spans.forEach { span ->
                    if (span.bold) {
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(span.text) }
                    } else {
                        append(span.text)
                    }
                }
            }
            if (line.kind == ReleaseText.Kind.Bullet) {
                Row(Modifier.padding(start = (line.indent * 12).dp).semantics(mergeDescendants = true) {}) {
                    Text("•", fontSize = 14.sp)
                    Spacer(Modifier.width(8.dp))
                    Text(text, fontSize = 14.sp)
                }
            } else {
                Text(
                    text,
                    modifier = if (heading) Modifier.padding(top = 4.dp).semantics { heading() } else Modifier,
                    fontSize = if (heading) 15.sp else 14.sp,
                    fontWeight = if (heading) FontWeight.SemiBold else null,
                )
            }
        }
    }
}

private fun openPage(context: Context, url: String) {
    runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(UpdateChecker.trustedPage(url)))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }.onFailure {
        Toast.makeText(context, R.string.about_no_browser, Toast.LENGTH_SHORT).show()
    }
}
