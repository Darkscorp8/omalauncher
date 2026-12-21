package dev.omalauncher.ui.settings.style

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.theme.LookChoice
import dev.omalauncher.theme.LookImports
import dev.omalauncher.theme.LookPresets
import dev.omalauncher.theme.LookReview
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.Confirm
import dev.omalauncher.ui.kit.DialogWindow
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone

@Composable
fun LookImportDialog(
    runtime: Runtime,
    review: LookReview,
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    val looks by produceState(emptyList<LookChoice>(), runtime.themes.picked) { LookPresets.listing(context, runtime.themes.picked).collect { value = it } }
    val file = review.file
    if (file == null) {
        DialogWindow(onDone) {
            Text(stringResource(R.string.look_import_refused_title), size = TextSize.Title)
            Column(Modifier.fillMaxWidth()) {
                review.problems.forEach { Text(it, tone = TextTone.Danger, size = TextSize.Small, verbatim = true) }
            }
            Button(stringResource(R.string.kit_close), onDone, variant = ButtonVariant.Primary)
        }
        return
    }
    val replaces = looks.any { it.choice == file }
    val lines =
        buildList {
            if (review.description.isNotBlank()) add(review.description)
            addAll(review.problems)
            add(stringResource(R.string.look_import_note))
            if (replaces) add(stringResource(R.string.look_import_replace))
        }
    Confirm(
        title = stringResource(R.string.look_import_title, review.name),
        message = lines.joinToString("\n"),
        onDismiss = onDone,
        onConfirm = {
            LookImports.save(runtime.style, review)
            onDone()
        },
        confirm = stringResource(if (replaces) R.string.style_replace else R.string.look_import_confirm),
        danger = replaces,
        verbatim = true,
    )
}
