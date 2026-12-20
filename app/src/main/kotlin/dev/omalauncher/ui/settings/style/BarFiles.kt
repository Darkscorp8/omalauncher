package dev.omalauncher.ui.settings.style

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.ui.kit.Confirm
import dev.omalauncher.ui.kit.MenuEntry
import dev.omalauncher.ui.kit.PickerRow
import dev.omalauncher.widgets.WidgetEngine
import dev.omalauncher.widgets.editWidgetPrompt
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

internal class BarTexts(
    val file: String,
    val stockFile: String,
    @StringRes val label: Int,
    @StringRes val removed: Int,
    @StringRes val stock: Int,
    @StringRes val edited: Int,
    @StringRes val backToStock: Int,
    @StringRes val gone: Int,
    @StringRes val restoreTitle: Int,
    @StringRes val restoreMessage: Int,
)

internal val KEYBAR_TEXTS =
    BarTexts(
        WidgetEngine.KEYBAR,
        WidgetEngine.STOCK_KEYBAR,
        R.string.style_keys,
        R.string.style_keybar_removed,
        R.string.style_keybar_stock,
        R.string.style_keybar_edited,
        R.string.style_keybar_back_to_stock,
        R.string.style_keybar_gone,
        R.string.style_keybar_restore_title,
        R.string.style_keybar_restore_message,
    )

internal val STRIP_TEXTS =
    BarTexts(
        WidgetEngine.STRIP,
        WidgetEngine.STOCK_STRIP,
        R.string.style_strip,
        R.string.style_strip_removed,
        R.string.style_strip_stock,
        R.string.style_strip_edited,
        R.string.style_strip_back_to_stock,
        R.string.style_strip_gone,
        R.string.style_strip_restore_title,
        R.string.style_strip_restore_message,
    )

private enum class BarAction {
    Edit,
    Stock,
}

internal fun barFileRow(texts: BarTexts): StyleRow =
    StyleRow(emptyList(), Always) { env -> BarFilePicker(env.runtime, env.onAgent, texts) }

@Composable
private fun BarFilePicker(
    runtime: Runtime,
    onAgent: AgentStart,
    texts: BarTexts,
) {
    val resources = LocalResources.current
    val spec = runtime.widgets.specs.firstOrNull { it.file.name == texts.file }
    val file = File(runtime.widgets.dir, texts.file)
    val stockFile = File(runtime.widgets.dir, texts.stockFile)
    val stock = remember(spec) { spec != null && runCatching { spec.file.readBytes().contentEquals(stockFile.readBytes()) }.getOrDefault(false) }
    val scope = rememberCoroutineScope()
    var restoring by remember { mutableStateOf(false) }
    val actions = listOfNotNull(BarAction.Edit.takeIf { spec != null }, BarAction.Stock.takeIf { !stock })
    val broken = spec != null && spec.program == null
    val labels = mapOf(BarAction.Edit to stringResource(R.string.style_keybar_edit), BarAction.Stock to stringResource(texts.backToStock))

    fun restore() {
        scope.launch(Dispatchers.IO) { runCatching { stockFile.copyTo(file, overwrite = true) } }
    }

    PickerRow(
        label = stringResource(texts.label),
        value =
            stringResource(
                when {
                    spec == null -> texts.removed
                    broken -> R.string.style_keybar_errors
                    stock -> texts.stock
                    else -> texts.edited
                },
            ),
        entries =
            actions.map { action ->
                MenuEntry.Item(
                    labels.getValue(action),
                    onClick = {
                        when (action) {
                            BarAction.Edit -> spec?.let { onAgent(resources.getString(R.string.agent_title_edit, it.name)) { editWidgetPrompt(it) } }
                            BarAction.Stock -> if (spec == null) restore() else restoring = true
                        }
                    },
                )
            },
        subtitle = if (spec == null) stringResource(texts.gone, file.name) else file.name,
        danger = broken,
        verbatim = true,
    )
    if (restoring) {
        Confirm(
            title = stringResource(texts.restoreTitle),
            message = stringResource(texts.restoreMessage),
            onDismiss = { restoring = false },
            onConfirm = {
                restoring = false
                restore()
            },
            confirm = stringResource(R.string.style_replace),
            danger = true,
        )
    }
}
