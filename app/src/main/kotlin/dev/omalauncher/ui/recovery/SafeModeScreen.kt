package dev.omalauncher.ui.recovery

import android.content.Context
import android.content.Intent
import android.content.pm.ResolveInfo
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.recovery.Recovery
import dev.omalauncher.recovery.SourceRevisions
import dev.omalauncher.recovery.compilerIdentity
import dev.omalauncher.ui.LauncherDirection
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.ui.kit.screenBackground
import dev.omalauncher.widgets.WidgetEngine
import dev.omalauncher.widgets.lang.sha256Hex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private class WidgetRow(
    val file: File,
    val error: String?,
    val quarantined: Boolean,
    val restorable: Boolean,
)

private enum class Outcome { RESTORED, CHANGED, NOTHING_TO_RESTORE }

@Composable
fun SafeModeScreen(
    recovery: Recovery,
    widgetsDir: File,
    crashes: Int,
    onStart: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var version by remember { mutableIntStateOf(0) }
    var outcome by remember { mutableStateOf<Outcome?>(null) }
    val rows by produceState(emptyList<WidgetRow>(), version) {
        value = withContext(Dispatchers.IO) { widgetRows(recovery, widgetsDir) }
    }
    val apps by produceState(emptyList<ResolveInfo>()) {
        value = withContext(Dispatchers.IO) { launchableApps(context) }
    }
    LauncherDirection {
        LazyColumn(
            Modifier.fillMaxSize().screenBackground().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item { Text(stringResource(R.string.recovery_title)) }
            item {
                Text(stringResource(R.string.recovery_intro), tone = TextTone.Muted)
            }
            if (crashes > 0) {
                item { Text(stringResource(R.string.recovery_crashes, crashes), tone = TextTone.Danger) }
            }
            item { Button(stringResource(R.string.recovery_start), onStart, variant = ButtonVariant.Primary) }
            item { Text(stringResource(R.string.recovery_widgets)) }
            if (rows.isEmpty()) {
                item { Text(stringResource(R.string.recovery_widgets_none), tone = TextTone.Muted) }
            }
            items(rows, key = { it.file.name }) { row ->
                Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(row.file.nameWithoutExtension, verbatim = true)
                    row.error?.let { Text(it, tone = TextTone.Danger, size = TextSize.Small, maxLines = 2, verbatim = true) }
                    if (row.quarantined) {
                        Text(stringResource(R.string.home_widget_stopped), tone = TextTone.Muted, size = TextSize.Small)
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (row.restorable) {
                            Button(stringResource(R.string.home_widget_restore), variant = ButtonVariant.Primary, onClick = {
                                scope.launch {
                                    outcome = withContext(Dispatchers.IO) { restoreLastWorking(recovery, row.file) }
                                    version++
                                }
                            })
                        }
                        if (row.quarantined) {
                            Button(stringResource(R.string.home_widget_try), variant = ButtonVariant.Primary, onClick = {
                                scope.launch {
                                    withContext(Dispatchers.IO) { recovery.startup.trial(row.file.name) }
                                    version++
                                }
                            })
                        } else {
                            Button(stringResource(R.string.home_widget_disable), variant = ButtonVariant.Text, onClick = {
                                scope.launch {
                                    withContext(Dispatchers.IO) { recovery.startup.quarantine(row.file.name) }
                                    version++
                                }
                            })
                        }
                    }
                }
            }
            outcome?.let { result ->
                item {
                    Text(
                        stringResource(
                            when (result) {
                                Outcome.RESTORED -> R.string.recovery_restored
                                Outcome.CHANGED -> R.string.recovery_changed
                                Outcome.NOTHING_TO_RESTORE -> R.string.recovery_nothing_to_restore
                            },
                        ),
                        tone = TextTone.Muted,
                        size = TextSize.Small,
                    )
                }
            }
            item { Text(stringResource(R.string.recovery_apps)) }
            items(apps, key = { it.activityInfo.packageName }) { app ->
                Text(
                    app.loadLabel(context.packageManager).toString(),
                    Modifier.fillMaxWidth().clickable {
                        context.packageManager.getLaunchIntentForPackage(app.activityInfo.packageName)?.let(context::startActivity)
                    }.padding(vertical = 6.dp),
                    verbatim = true,
                )
            }
        }
    }
}

private fun widgetRows(
    recovery: Recovery,
    dir: File,
): List<WidgetRow> =
    dir.listFiles { f -> WidgetEngine.isWidgetFile(f) }.orEmpty().sortedBy { it.name }.mapNotNull { file ->
        val error = File(dir, ".errors/${file.name}.txt").takeIf { it.isFile }?.readLines()?.firstOrNull()
        val quarantined = recovery.startup.isQuarantined(file.name)
        if (error == null && !quarantined) return@mapNotNull null
        WidgetRow(file, error, quarantined, restorable = isRestorable(recovery, file))
    }

private fun isRestorable(
    recovery: Recovery,
    file: File,
): Boolean {
    val current = runCatching { sha256Hex(file.readBytes()) }.getOrNull() ?: return false
    val id = recovery.identity.linkedId(file.name) ?: return false
    return recovery.revisions.latestUsable(id)?.let { it.digest != current } == true
}

private fun restoreLastWorking(
    recovery: Recovery,
    file: File,
): Outcome {
    val id = recovery.identity.linkedId(file.name) ?: return Outcome.NOTHING_TO_RESTORE
    val revision = recovery.revisions.latestUsable(id) ?: return Outcome.NOTHING_TO_RESTORE
    val seen = runCatching { sha256Hex(file.readBytes()) }.getOrNull() ?: return Outcome.NOTHING_TO_RESTORE
    return when (recovery.revisions.restore(id, file, revision, seen, compilerIdentity)) {
        is SourceRevisions.Restore.Done -> Outcome.RESTORED
        SourceRevisions.Restore.Changed -> Outcome.CHANGED
        SourceRevisions.Restore.Unavailable -> Outcome.NOTHING_TO_RESTORE
    }
}

private fun launchableApps(context: Context): List<ResolveInfo> {
    val pm = context.packageManager
    return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        .filter { it.activityInfo.packageName != context.packageName }
        .sortedBy { it.loadLabel(pm).toString().lowercase() }
}
