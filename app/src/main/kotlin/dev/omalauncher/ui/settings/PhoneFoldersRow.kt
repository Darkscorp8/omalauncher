package dev.omalauncher.ui.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.omalauncher.storage.PhoneFolders
import dev.omalauncher.storage.PhoneStorage
import dev.omalauncher.R
import dev.omalauncher.storage.showingStorage
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.Group
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import dev.omalauncher.ui.ActionsRow
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.card

@Composable
internal fun rememberAddPhoneFolder(folders: PhoneFolders): () -> Unit {
    val context = LocalContext.current
    val resources = LocalResources.current
    val pick =
        rememberLauncherForActivityResult(
            object : ActivityResultContracts.OpenDocumentTree() {
                override fun createIntent(
                    context: Context,
                    input: Uri?,
                ) = super.createIntent(context, input).showingStorage()
            },
        ) { tree ->
            if (tree != null) {
                runCatching { folders.add(tree) }.onFailure {
                    Toast.makeText(context, resources.getString(R.string.permissions_folders_cant_keep), Toast.LENGTH_SHORT).show()
                }
            }
        }
    return {
        try {
            pick.launch(null)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(context, resources.getString(R.string.permissions_folders_no_picker), Toast.LENGTH_SHORT).show()
        }
    }
}

@Composable
internal fun PhoneFoldersRow(folders: PhoneFolders) {
    val add = rememberAddPhoneFolder(folders)
    val list by produceState(emptyList<PhoneFolders.Folder>(), folders.changes) {
        value = withContext(Dispatchers.IO) { runCatching { folders.folders() }.getOrDefault(emptyList()) }
    }
    Group(card = true) {
        Text(stringResource(R.string.permissions_folders_title), size = TextSize.Item)
        Text(stringResource(R.string.permissions_folders_about), tone = TextTone.Muted, size = TextSize.Small)
        if (PhoneStorage.supported()) {
            Spacer(Modifier.height(4.dp))
            Text(stringResource(R.string.permissions_folders_sdcard, PhoneStorage.GUEST), tone = TextTone.Muted, size = TextSize.Small, verbatim = true)
        }
        for (folder in list) {
            Spacer(Modifier.height(6.dp))
            ActionsRow(actions = { Button(stringResource(R.string.permissions_folders_remove), { folders.remove(folder) }, variant = ButtonVariant.Danger) }) {
                Text(folder.name, tone = TextTone.Accent, maxLines = 1, overflow = TextOverflow.Ellipsis, verbatim = true)
            }
        }
        Spacer(Modifier.height(4.dp))
        Button(stringResource(R.string.permissions_folders_add), add, variant = ButtonVariant.Primary)
    }
}
