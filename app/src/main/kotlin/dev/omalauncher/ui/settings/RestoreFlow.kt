package dev.omalauncher.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.BuildConfig
import dev.omalauncher.R
import dev.omalauncher.backup.BackupException
import dev.omalauncher.backup.BackupSections
import dev.omalauncher.backup.RestoreFailure
import dev.omalauncher.backup.RestorePhase
import dev.omalauncher.backup.RestorePreview
import dev.omalauncher.backup.RestoreReport
import dev.omalauncher.backup.RestoreRun
import dev.omalauncher.backup.RestoreState
import dev.omalauncher.backup.BackupRestore
import dev.omalauncher.linux.JobState
import dev.omalauncher.system.copyText
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.Mono
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.card
import java.text.DateFormat
import java.util.Date

@Composable
fun RestoreFlow(
    run: RestoreRun,
    @StringRes closeLabel: Int,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val state by run.state.collectAsState()
    val pick =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(run::pick) }
    val passphrase = rememberTextFieldState()
    val body = Mono.copy(color = Palette.foreground, fontSize = TextSize.Body)
    val small = Mono.copy(color = Palette.muted, fontSize = TextSize.Small)
    LaunchedEffect(Unit) { run.refresh() }
    Column(Modifier.fillMaxWidth()) {
        when (val s = state) {
            RestoreState.Idle -> {
                BasicText(stringResource(R.string.backup_restore_intro), style = small)
                Spacer(Modifier.height(12.dp))
                PrimaryButton(stringResource(R.string.backup_restore_choose)) { pick.launch(arrayOf("*/*")) }
            }
            RestoreState.Reading -> BasicText(stringResource(R.string.backup_restore_reading), style = body)
            is RestoreState.NeedsPassphrase -> {
                BasicText(stringResource(R.string.backup_restore_passphrase), style = body)
                Spacer(Modifier.height(6.dp))
                PassphraseField(passphrase)
                if (s.wrong) {
                    Spacer(Modifier.height(6.dp))
                    BasicText(stringResource(R.string.backup_restore_passphrase_wrong), style = small.copy(color = Palette.red))
                }
                Spacer(Modifier.height(12.dp))
                PrimaryButton(stringResource(R.string.backup_restore_unlock)) {
                    run.unlock(passphrase.text.toString().toCharArray())
                    passphrase.clearText()
                }
            }
            is RestoreState.Ready -> {
                Preview(s.preview)
                Spacer(Modifier.height(12.dp))
                BasicText(stringResource(R.string.backup_restore_warning), style = small)
                Spacer(Modifier.height(8.dp))
                PrimaryButton(stringResource(R.string.backup_restore_confirm)) { run.confirm() }
                BracketAction(stringResource(R.string.backup_cancel), Palette.red) { run.dismiss() }
            }
            RestoreState.Working -> BasicText(stringResource(R.string.backup_restore_working), style = body)
            is RestoreState.Done -> {
                Report(s.report)
                Spacer(Modifier.height(8.dp))
                BracketAction(stringResource(closeLabel), Palette.accent) {
                    run.dismiss()
                    onClose()
                }
            }
            is RestoreState.Undone -> {
                BasicText(stringResource(R.string.backup_restore_undone), style = body)
                Spacer(Modifier.height(8.dp))
                BracketAction(stringResource(R.string.backup_restore_close), Palette.accent) { run.dismiss() }
            }
            is RestoreState.Failed -> {
                BasicText(stringResource(failure(s.failure)), style = body.copy(color = Palette.red))
                BasicText(s.failure.code, style = small)
                BracketAction(stringResource(R.string.files_copy), Palette.accent) {
                    context.copyText(s.failure.code, "Omalauncher ${BuildConfig.VERSION_NAME}\n${s.failure.diagnostic}")
                }
                Spacer(Modifier.height(8.dp))
                BracketAction(stringResource(R.string.backup_restore_close), Palette.accent) { run.dismiss() }
            }
        }
    }
}

@Composable
fun RestoreStatusCard(run: RestoreRun) {
    val status by run.status.collectAsState()
    val packages by run.packages.collectAsState()
    val s = status ?: return
    val small = Mono.copy(color = Palette.muted, fontSize = TextSize.Small)
    Column(Modifier.card()) {
        if (s.interrupted) BasicText(stringResource(R.string.backup_restore_interrupted), style = small)
        if (s.waiting.isNotEmpty()) BasicText(stringResource(R.string.backup_restore_waiting, parts(s.waiting)), style = small)
        if (s.packages.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            PrimaryButton(stringResource(R.string.backup_restore_packages, s.packages.size)) { run.reinstallPackages() }
            BasicText(stringResource(R.string.backup_restore_packages_hint), style = small)
        }
        when (val job = packages) {
            is JobState.Working -> BasicText(stringResource(job.action), style = small)
            is JobState.Failed -> BasicText(job.log.takeLast(6).joinToString("\n"), style = small.copy(color = Palette.red))
            JobState.Idle -> Unit
        }
        if (s.undoable) {
            Spacer(Modifier.height(6.dp))
            BasicText(stringResource(R.string.backup_restore_undo_ready), style = small)
            BracketAction(stringResource(R.string.backup_restore_undo), Palette.accent) { run.undo() }
        }
    }
}

@Composable
private fun Preview(preview: RestorePreview) {
    val body = Mono.copy(color = Palette.foreground, fontSize = TextSize.Body)
    val small = Mono.copy(color = Palette.muted, fontSize = TextSize.Small)
    val date = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(preview.created))
    val made = preview.appVersionCode?.let { stringResource(R.string.backup_restore_made_build, date, it) } ?: stringResource(R.string.backup_restore_made, date)
    BasicText(made, style = small)
    Spacer(Modifier.height(8.dp))
    BasicText(stringResource(R.string.backup_restore_will), style = body)
    for (area in preview.areas.sortedBy { it.ordinal }) {
        BasicText(stringResource(area.label()), style = small, modifier = Modifier.padding(start = 8.dp))
    }
    if (preview.linuxParts) {
        Spacer(Modifier.height(4.dp))
        BasicText(stringResource(R.string.backup_restore_linux_later), style = small)
    }
    val lines = ArrayList<String>()
    if (preview.secretWidgets.isNotEmpty()) lines += stringResource(R.string.backup_restore_secrets, preview.secretWidgets.joinToString())
    if (preview.missingApps.isNotEmpty()) lines += stringResource(R.string.backup_restore_missing_apps, preview.missingApps.joinToString())
    if (preview.unreadable.isNotEmpty()) lines += stringResource(R.string.backup_restore_unreadable, preview.unreadable.joinToString())
    if (preview.unknownSections.isNotEmpty()) lines += stringResource(R.string.backup_restore_unknown_sections, preview.unknownSections.joinToString())
    for ((omission, count) in preview.refused) {
        val why = omission?.let { stringResource(it.label()) } ?: stringResource(R.string.backup_omit_unknown)
        lines += stringResource(R.string.backup_restore_refused_line, count, why)
    }
    if (lines.isNotEmpty()) {
        Spacer(Modifier.height(8.dp))
        for (line in lines) BasicText(line, style = small)
    }
    if (preview.lost.isNotEmpty()) {
        Spacer(Modifier.height(8.dp))
        BasicText(stringResource(R.string.backup_restore_lost_title), style = body)
        for (line in preview.lost) BasicText(line, style = small, modifier = Modifier.padding(start = 8.dp))
    }
}

@Composable
private fun Report(report: RestoreReport) {
    val body = Mono.copy(color = Palette.foreground, fontSize = TextSize.Body)
    val small = Mono.copy(color = Palette.muted, fontSize = TextSize.Small)
    val red = small.copy(color = Palette.red)
    BasicText(stringResource(if (report.failed.isEmpty()) R.string.backup_restore_done else R.string.backup_restore_partial), style = Mono.copy(color = Palette.accent, fontSize = TextSize.Item))
    if (report.replaced) BasicText(stringResource(R.string.backup_restore_replaced), style = small)
    if (report.applied.isNotEmpty()) {
        Spacer(Modifier.height(6.dp))
        BasicText(stringResource(R.string.backup_restore_applied, areaNames(report.applied)), style = body)
        BasicText(stringResource(R.string.backup_restore_restart), style = small)
    }
    if (report.waiting.isNotEmpty()) BasicText(stringResource(R.string.backup_restore_waiting, parts(report.waiting)), style = small)
    for (line in report.failed) {
        val id = line.substringBefore(':')
        BasicText(stringResource(R.string.backup_restore_failed_line, label(id), id), style = red)
    }
    for (line in report.skipped) BasicText(stringResource(R.string.backup_restore_skipped_line, line), style = small)
}

private fun failure(state: RestoreFailure): Int {
    if (state.reason == BackupException.Reason.CHANGED) return R.string.backup_restore_changed
    if (state.reason == BackupException.Reason.LIMIT) return R.string.backup_restore_failed_limit
    if (state.phase != RestorePhase.READ && state.phase != RestorePhase.STAGE) return R.string.backup_restore_incomplete
    return when (state.reason) {
        BackupException.Reason.NEWER_FORMAT -> R.string.backup_restore_failed_newer
        BackupException.Reason.NOT_A_BACKUP -> R.string.backup_restore_failed_not_backup
        BackupException.Reason.DAMAGED, BackupException.Reason.CHECKSUM -> R.string.backup_restore_failed_damaged
        BackupException.Reason.UNSAFE_ENTRY -> R.string.backup_restore_failed_unsafe
        else -> if (state.phase == RestorePhase.READ) R.string.backup_restore_failed else R.string.backup_restore_incomplete
    }
}

@Composable
private fun parts(ids: List<String>): String = ids.map { stringResource(partLabel(it)) }.joinToString()

@StringRes
private fun partLabel(id: String): Int =
    when (id) {
        BackupRestore.SYSTEM_PART -> R.string.backup_area_linux_setup
        BackupRestore.PACKAGES -> R.string.backup_area_linux_packages
        else -> R.string.backup_area_linux_home
    }

@Composable
private fun areaNames(ids: List<String>): String =
    ids.mapNotNull(BackupSections::byId).map { it.area }.distinct().map { stringResource(it.label()) }.joinToString()

@Composable
private fun label(id: String): String {
    val section = BackupSections.byId(id) ?: return id
    return stringResource(section.area.label())
}
