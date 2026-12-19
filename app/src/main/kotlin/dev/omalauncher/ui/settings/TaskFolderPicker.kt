package dev.omalauncher.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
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
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.DialogFrame
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.TextSize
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
    DialogFrame(onDismiss) {
        BasicText(stringResource(R.string.tasks_folder_title), style = Mono.copy(fontSize = TextSize.Item))
        BasicText(dir, style = Mono.copy(color = Palette.accent, fontSize = TextSize.Small))
        if (listing?.isFailure == true) {
            BasicText(stringResource(R.string.tasks_folder_unreadable), style = Mono.copy(color = Palette.red, fontSize = TextSize.Small))
        }
        folders?.let { children ->
            Column(
                Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (dir != "/") {
                    BracketAction(stringResource(R.string.tasks_folder_up), Palette.muted) { dir = parentDir(dir) }
                }
                for (child in children) {
                    BracketAction(child.name, Palette.foreground) { dir = child.path }
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            BracketAction(stringResource(R.string.tasks_folder_use), Palette.green) { onPick(dir) }
            BracketAction(stringResource(R.string.jobs_cancel), Palette.muted, onClick = onDismiss)
        }
    }
}

private fun parentDir(dir: String): String = dir.substringBeforeLast('/', "").ifEmpty { "/" }
