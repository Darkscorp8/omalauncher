package dev.omalauncher.ui.settings

import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.backup.Area
import dev.omalauncher.backup.BackupState
import dev.omalauncher.backup.Omission
import dev.omalauncher.ui.Mono
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.Group
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import java.time.LocalDate

@Composable
fun FullBackupSection(runtime: Runtime) {
    val context = LocalContext.current
    val run = runtime.backups
    val state by run.state.collectAsState()
    val passphrase = rememberTextFieldState()
    val again = rememberTextFieldState()
    val save =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ARCHIVE_TYPE)) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            run.start(uri, passphrase.text.toString().takeIf { it.isNotEmpty() }?.toCharArray())
            passphrase.clearText()
            again.clearText()
        }
    val busy = state is BackupState.Working
    val mismatch = passphrase.text.toString() != again.text.toString()
    Column {
        Text(stringResource(R.string.backup_full_title), size = TextSize.Item)
        Spacer(Modifier.height(6.dp))
        Text(stringResource(R.string.backup_intro), tone = TextTone.Muted, size = TextSize.Small)
        if (!busy) {
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.backup_passphrase_label))
            Spacer(Modifier.height(4.dp))
            PassphraseField(passphrase)
            Spacer(Modifier.height(6.dp))
            Text(stringResource(R.string.backup_passphrase_again))
            Spacer(Modifier.height(4.dp))
            PassphraseField(again)
            Spacer(Modifier.height(6.dp))
            Text(
                stringResource(if (mismatch) R.string.backup_passphrase_mismatch else R.string.backup_passphrase_hint),
                tone = if (mismatch) TextTone.Danger else TextTone.Muted,
                size = TextSize.Small,
            )
            Spacer(Modifier.height(12.dp))
            if (!mismatch) {
                PrimaryButton(stringResource(R.string.backup_start)) {
                    save.launch("omalauncher-${LocalDate.now()}.omabackup")
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        when (val s = state) {
            BackupState.Idle -> Unit
            is BackupState.Working -> {
                val stage =
                    when (s.stage) {
                        BackupState.Stage.COLLECTING -> stringResource(R.string.backup_stage_collecting)
                        BackupState.Stage.WRITING ->
                            stringResource(R.string.backup_stage_writing, Formatter.formatShortFileSize(context, s.done), Formatter.formatShortFileSize(context, s.total))
                        BackupState.Stage.CHECKING -> stringResource(R.string.backup_stage_checking)
                        BackupState.Stage.SAVING -> stringResource(R.string.backup_stage_saving)
                    }
                Text(stage, size = TextSize.Item)
                Spacer(Modifier.height(6.dp))
                Progress(if (s.total > 0) s.done.toFloat() / s.total else 0f)
                Button(stringResource(R.string.backup_cancel), { run.cancel() }, variant = ButtonVariant.Danger)
            }
            is BackupState.Done -> Summary(s)
            BackupState.Cancelled -> Text(stringResource(R.string.backup_cancelled), tone = TextTone.Muted, size = TextSize.Small)
            BackupState.Failed -> Text(stringResource(R.string.backup_failed), tone = TextTone.Danger)
        }
        Spacer(Modifier.height(18.dp))
        Text(stringResource(R.string.backup_restore_heading))
        Spacer(Modifier.height(6.dp))
        RestoreStatusCard(runtime.restore)
        Spacer(Modifier.height(6.dp))
        RestoreFlow(runtime.restore, closeLabel = R.string.backup_restore_close, onClose = {})
    }
}

private const val ARCHIVE_TYPE = "application/octet-stream"

@Composable
internal fun PassphraseField(state: TextFieldState) {
    Group(card = true) {
        BasicSecureTextField(
            state = state,
            textStyle = Mono.copy(color = Palette.foreground, fontSize = TextSize.Item),
            cursorBrush = SolidColor(Palette.accent),
            textObfuscationMode = TextObfuscationMode.Hidden,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
internal fun Progress(fraction: Float) {
    Box(Modifier.fillMaxWidth().height(4.dp).background(Palette.border)) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(4.dp).background(Palette.accent))
    }
}

@Composable
private fun Summary(done: BackupState.Done) {
    val context = LocalContext.current
    Group(card = true) {
        Column(Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.backup_done_title), tone = TextTone.Accent, size = TextSize.Item)
            Text(stringResource(R.string.backup_done_size, Formatter.formatShortFileSize(context, done.bytes)), tone = TextTone.Muted, size = TextSize.Small)
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.backup_included))
            for (area in done.areas.sortedBy { it.ordinal }) {
                Text(stringResource(area.label()), Modifier.padding(start = 8.dp), tone = TextTone.Muted, size = TextSize.Small)
            }
            val omitted = done.left.map { it.area to it.omission }.distinct()
            if (omitted.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.backup_full_left_out))
                for ((area, omission) in omitted) {
                    Text(
                        stringResource(R.string.backup_left_line, stringResource(area.label()), stringResource(omission.label())),
                        Modifier.padding(start = 8.dp),
                        tone = TextTone.Muted,
                        size = TextSize.Small,
                    )
                }
            }
        }
    }
}

@StringRes
internal fun Area.label(): Int =
    when (this) {
        Area.HOME -> R.string.backup_area_home
        Area.WIDGETS -> R.string.backup_area_widgets
        Area.THEMES -> R.string.backup_area_themes
        Area.SETTINGS -> R.string.backup_area_settings
        Area.VOICE -> R.string.backup_area_voice
        Area.LINKS -> R.string.backup_area_links
        Area.CALLS -> R.string.backup_area_calls
        Area.PERMISSIONS -> R.string.backup_area_permissions
        Area.LINUX_HOME -> R.string.backup_area_linux_home
        Area.LINUX_PACKAGES -> R.string.backup_area_linux_packages
        Area.LINUX_SETUP -> R.string.backup_area_linux_setup
    }

@StringRes
internal fun Omission.label(): Int =
    when (this) {
        Omission.DEVICE_BOUND -> R.string.backup_omit_device_bound
        Omission.PASSPHRASE -> R.string.backup_omit_passphrase
        Omission.REBUILT -> R.string.backup_omit_rebuilt
        Omission.CHANGED -> R.string.backup_omit_changed
        Omission.NOT_RUNNING -> R.string.backup_omit_not_running
        Omission.UNREADABLE -> R.string.backup_omit_unreadable
        Omission.NOT_ARCHIVED -> R.string.backup_omit_not_archived
        Omission.NOT_UPDATED -> R.string.backup_omit_not_updated
    }
