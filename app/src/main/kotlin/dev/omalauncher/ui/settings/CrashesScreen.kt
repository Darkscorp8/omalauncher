package dev.omalauncher.ui.settings

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import dev.omalauncher.App
import dev.omalauncher.R
import dev.omalauncher.system.CrashJournal
import dev.omalauncher.system.ShareableDiagnosticsReport
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.LocalPanelScrollEnd
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.card
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.Group
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date

@Composable
fun CrashesScreen(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val journal = (context.applicationContext as App).crashes
    val scope = rememberCoroutineScope()
    var revision by remember { mutableIntStateOf(0) }
    val reports by produceState(emptyList<CrashJournal.Report>(), revision) { value = withContext(Dispatchers.IO) { journal.reports() } }
    var open by remember { mutableStateOf<File?>(null) }
    val small = Mono.copy(color = Palette.muted, fontSize = TextSize.Small)
    OverlayPanel(stringResource(R.string.crashes_title), onDismiss, contentWidth = ReadingWidth, scrollsUnderBars = true) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(LocalPanelScrollEnd.current), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.crashes_intro), tone = TextTone.Muted, size = TextSize.Small)
            if (reports.isEmpty()) Text(stringResource(R.string.crashes_none), tone = TextTone.Muted, size = TextSize.Small)
            for (report in reports) {
                val expanded = open == report.file
                Group(modifier = Modifier.clickable { open = if (expanded) null else report.file }, card = true) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(crashTime(report.atMs) + " · " + stringResource(report.kind.label()), size = TextSize.Item)
                        BasicText(report.headline, style = small, maxLines = if (expanded) Int.MAX_VALUE else 2)
                        if (expanded) {
                            val text by produceState("", report.file) { value = withContext(Dispatchers.IO) { journal.text(report) } }
                            BasicText(text, style = small)
                            Row { Button(stringResource(R.string.crashes_share), onClick = { scope.launch { share(context, text) } }, variant = ButtonVariant.Primary) }
                        }
                    }
                }
            }
            if (reports.isNotEmpty()) {
                Button(stringResource(R.string.crashes_clear), onClick = {
                    scope.launch {
                        withContext(Dispatchers.IO) { journal.clear() }
                        open = null
                        revision++
                    }
                }, variant = ButtonVariant.Danger)
            }
        }
    }
}

@Composable
private fun crashTime(atMs: Long): String {
    val locale = LocalResources.current.configuration.locales[0]
    return DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale).format(Date(atMs))
}

@Composable
internal fun crashesSummary(): String {
    val context = LocalContext.current
    val reports by produceState<List<CrashJournal.Report>?>(null) { value = withContext(Dispatchers.IO) { (context.applicationContext as App).crashes.reports() } }
    val list = reports.orEmpty()
    return if (list.isEmpty()) stringResource(R.string.crashes_none) else stringResource(R.string.crashes_summary, list.size, crashTime(list.first().atMs))
}

private suspend fun share(
    context: android.content.Context,
    text: String,
) {
    val file = withContext(Dispatchers.IO) { ShareableDiagnosticsReport.writeTempExport(File(context.cacheDir, "share"), text) }
    val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
    val send =
        Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        ShareableDiagnosticsReport.deleteExportFile(file)
    }
}

@StringRes
private fun CrashJournal.Kind.label(): Int =
    when (this) {
        CrashJournal.Kind.CRASH -> R.string.crashes_kind_crash
        CrashJournal.Kind.ANR -> R.string.crashes_kind_anr
        CrashJournal.Kind.NATIVE -> R.string.crashes_kind_native
        CrashJournal.Kind.LOW_MEMORY -> R.string.crashes_kind_low_memory
        CrashJournal.Kind.RESOURCES -> R.string.crashes_kind_resources
        CrashJournal.Kind.START_FAILED -> R.string.crashes_kind_start_failed
    }
