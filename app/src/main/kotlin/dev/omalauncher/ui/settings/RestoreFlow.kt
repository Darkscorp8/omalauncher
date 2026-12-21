package dev.omalauncher.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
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
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.FieldFrame
import dev.omalauncher.ui.kit.Group
import dev.omalauncher.ui.kit.SecureField
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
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
    val passphrase = remember { TextFieldState() }
    LaunchedEffect(Unit) { run.refresh() }
    Column(Modifier.fillMaxWidth()) {
        when (val s = state) {
            RestoreState.Idle -> {
                Text(stringResource(R.string.backup_restore_intro), tone = TextTone.Muted, size = TextSize.Small)
                Spacer(Modifier.height(12.dp))
                PrimaryButton(stringResource(R.string.backup_restore_choose)) { pick.launch(arrayOf("*/*")) }
            }
            RestoreState.Reading -> Text(stringResource(R.string.backup_restore_reading))
            is RestoreState.NeedsPassphrase -> {
                Text(stringResource(R.string.backup_restore_passphrase))
                Spacer(Modifier.height(6.dp))
                Group(card = true) { SecureField(passphrase, framing = FieldFrame.Bare) }
                if (s.wrong) {
                    Spacer(Modifier.height(6.dp))
                    Text(stringResource(R.string.backup_restore_passphrase_wrong), tone = TextTone.Danger, size = TextSize.Small)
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
                Text(stringResource(R.string.backup_restore_warning), tone = TextTone.Muted, size = TextSize.Small)
                Spacer(Modifier.height(8.dp))
                PrimaryButton(stringResource(R.string.backup_restore_confirm)) { run.confirm() }
                Button(stringResource(R.string.backup_cancel), { run.dismiss() }, variant = ButtonVariant.Danger)
            }
            RestoreState.Working -> Text(stringResource(R.string.backup_restore_working))
            is RestoreState.Done -> {
                Report(s.report)
                Spacer(Modifier.height(8.dp))
                Button(stringResource(closeLabel), {
                    run.dismiss()
                    onClose()
                }, variant = ButtonVariant.Primary)
            }
            is RestoreState.Undone -> {
                Text(stringResource(R.string.backup_restore_undone))
                Spacer(Modifier.height(8.dp))
                Button(stringResource(R.string.backup_restore_close), { run.dismiss() }, variant = ButtonVariant.Primary)
            }
            is RestoreState.Failed -> {
                Text(stringResource(failure(s.failure)), tone = TextTone.Danger)
                Text(s.failure.code, tone = TextTone.Muted, size = TextSize.Small, verbatim = true)
                Button(stringResource(R.string.files_copy), {
                    context.copyText(s.failure.code, "Omalauncher ${BuildConfig.VERSION_NAME}\n${s.failure.diagnostic}")
                }, variant = ButtonVariant.Primary)
                Spacer(Modifier.height(8.dp))
                Button(stringResource(R.string.backup_restore_close), { run.dismiss() }, variant = ButtonVariant.Primary)
            }
        }
    }
}

@Composable
fun RestoreStatusCard(run: RestoreRun) {
    val status by run.status.collectAsState()
    val packages by run.packages.collectAsState()
    val s = status ?: return
    Group(card = true) {
        Column(Modifier.fillMaxWidth()) {
            if (s.interrupted) Text(stringResource(R.string.backup_restore_interrupted), tone = TextTone.Muted, size = TextSize.Small)
            if (s.waiting.isNotEmpty()) Text(stringResource(R.string.backup_restore_waiting, parts(s.waiting)), tone = TextTone.Muted, size = TextSize.Small)
            if (s.packages.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                PrimaryButton(stringResource(R.string.backup_restore_packages, s.packages.size)) { run.reinstallPackages() }
                Text(stringResource(R.string.backup_restore_packages_hint), tone = TextTone.Muted, size = TextSize.Small)
            }
            when (val job = packages) {
                is JobState.Working -> Text(stringResource(job.action), tone = TextTone.Muted, size = TextSize.Small)
                is JobState.Failed -> Text(job.log.takeLast(6).joinToString("\n"), tone = TextTone.Danger, size = TextSize.Small, verbatim = true)
                JobState.Idle -> Unit
            }
            if (s.undoable) {
                Spacer(Modifier.height(6.dp))
                Text(stringResource(R.string.backup_restore_undo_ready), tone = TextTone.Muted, size = TextSize.Small)
                Button(stringResource(R.string.backup_restore_undo), { run.undo() }, variant = ButtonVariant.Primary)
            }
        }
    }
}

@Composable
private fun Preview(preview: RestorePreview) {
    val date = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(preview.created))
    val made = preview.appVersionCode?.let { stringResource(R.string.backup_restore_made_build, date, it) } ?: stringResource(R.string.backup_restore_made, date)
    Text(made, tone = TextTone.Muted, size = TextSize.Small)
    Spacer(Modifier.height(8.dp))
    Text(stringResource(R.string.backup_restore_will))
    for (area in preview.areas.sortedBy { it.ordinal }) {
        Text(stringResource(area.label()), Modifier.padding(start = 8.dp), tone = TextTone.Muted, size = TextSize.Small)
    }
    if (preview.linuxParts) {
        Spacer(Modifier.height(4.dp))
        Text(stringResource(R.string.backup_restore_linux_later), tone = TextTone.Muted, size = TextSize.Small)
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
        for (line in lines) Text(line, tone = TextTone.Muted, size = TextSize.Small, verbatim = true)
    }
    if (preview.lost.isNotEmpty()) {
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.backup_restore_lost_title))
        for (line in preview.lost) {
            Text(line, Modifier.padding(start = 8.dp), tone = TextTone.Muted, size = TextSize.Small, verbatim = true)
        }
    }
}

@Composable
private fun Report(report: RestoreReport) {
    Text(stringResource(if (report.failed.isEmpty()) R.string.backup_restore_done else R.string.backup_restore_partial), tone = TextTone.Accent, size = TextSize.Item)
    if (report.replaced) Text(stringResource(R.string.backup_restore_replaced), tone = TextTone.Muted, size = TextSize.Small)
    if (report.applied.isNotEmpty()) {
        Spacer(Modifier.height(6.dp))
        Text(stringResource(R.string.backup_restore_applied, areaNames(report.applied)))
        Text(stringResource(R.string.backup_restore_restart), tone = TextTone.Muted, size = TextSize.Small)
    }
    if (report.waiting.isNotEmpty()) Text(stringResource(R.string.backup_restore_waiting, parts(report.waiting)), tone = TextTone.Muted, size = TextSize.Small)
    for (line in report.failed) {
        val id = line.substringBefore(':')
        Text(stringResource(R.string.backup_restore_failed_line, label(id), id), tone = TextTone.Danger, size = TextSize.Small, verbatim = true)
    }
    for (line in report.skipped) Text(stringResource(R.string.backup_restore_skipped_line, line), tone = TextTone.Muted, size = TextSize.Small, verbatim = true)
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
