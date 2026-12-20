package dev.omalauncher.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.linux.GuestEntry
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.DialogWindow
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun TaskFolderPicker(
    runtime: Runtime,
    start: String,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var dir by remember { mutableStateOf(start) }
    val listing by produceState<Result<List<GuestEntry>>?>(null, dir) {
        value = withContext(Dispatchers.IO) { runCatching { runtime.proot.guestFs.list(dir, showHidden = false).filter { it.isDir } } }
    }
    val folders = listing?.getOrNull()
    DialogWindow(onDismiss) {
        Text(stringResource(R.string.tasks_folder_title), size = TextSize.Item)
        Text(dir, tone = TextTone.Accent, size = TextSize.Small, verbatim = true)
        if (listing?.isFailure == true) {
            Text(stringResource(R.string.tasks_folder_unreadable), tone = TextTone.Danger, size = TextSize.Small)
        }
        folders?.let { children ->
            Column(
                Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (dir != "/") {
                    Button(stringResource(R.string.tasks_folder_up), { dir = parentDir(dir) }, variant = ButtonVariant.Text)
                }
                for (child in children) {
                    Button(child.name, { dir = child.path }, verbatim = true)
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(stringResource(R.string.tasks_folder_use), { onPick(dir) }, variant = ButtonVariant.Positive)
            Button(stringResource(R.string.jobs_cancel), onDismiss, variant = ButtonVariant.Text)
        }
    }
}

private fun parentDir(dir: String): String = dir.substringBeforeLast('/', "").ifEmpty { "/" }
