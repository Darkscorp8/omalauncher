package dev.omalauncher.ui.store

import dev.omalauncher.ui.LocalPanelScrollEnd
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.widgets.WidgetEngine
import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.market.Paste
import dev.omalauncher.widgets.market.Share
import dev.omalauncher.widgets.market.ShareError
import dev.omalauncher.widgets.market.Shared
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.ui.CodeBlock
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.Mark
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.TextSize

/** Nobody reviewed a shared widget: only "add to page" (for an app, "add to app drawer") installs it. */
@Composable
fun SharedWidgetScreen(
    engine: WidgetEngine,
    link: String,
    page: Int,
    onReview: (path: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val result by produceState<Result<Shared>?>(null, link) {
        value =
            withContext(Dispatchers.IO) {
                runCatching { Shared(Share.pasteId(link)?.let { Share.received(Paste.download(it, userAgent())) } ?: Share.decode(link)) }
            }
    }
    var showSource by remember(link) { mutableStateOf(false) }
    val kind = result?.getOrNull()?.let { OwlKind.of(it.text) } ?: OwlKind.Widget
    val app = kind == OwlKind.App
    OverlayPanel(stringResource(R.string.store_shared_title, stringResource(kindName(kind))), onDismiss, contentWidth = ReadingWidth, scrollsUnderBars = true) {
        val result = result
        if (result == null) {
            if (Share.pasteId(link) != null) Text(stringResource(R.string.store_shared_fetching, Paste.HOST), tone = TextTone.Muted, size = TextSize.Body, verbatim = true)
            return@OverlayPanel
        }
        val shared = result.getOrNull()
        if (shared == null) {
            val why = (result.exceptionOrNull() as? ShareError)?.message ?: stringResource(R.string.store_shared_unreadable)
            Text(stringResource(R.string.store_shared_not_widget, why), tone = TextTone.Danger, size = TextSize.Body, verbatim = true)
            return@OverlayPanel
        }
        val p = shared.program
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(LocalPanelScrollEnd.current), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(shared.name.ifEmpty { stringResource(if (app) R.string.store_shared_unnamed_app else R.string.store_shared_unnamed_widget) }, size = TextSize.Title, verbatim = true)
            if (p != null) {
                val size = p.size?.let { " · ${it.first}x${it.second}" } ?: ""
                val version = shared.version.takeIf { it.isNotEmpty() }?.let { " · v$it" } ?: ""
                Text(stringResource(R.string.store_shared_info, version + size, shared.text.toByteArray(Charsets.UTF_8).size / 1024.0), tone = TextTone.Muted, size = TextSize.Small, verbatim = true)
                if (shared.description.isNotEmpty()) Text(shared.description, size = TextSize.Body, verbatim = true)
            }
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.store_shared_warning),
                Modifier.fillMaxWidth().background(Palette.red.copy(alpha = 0.12f)).padding(8.dp),
                tone = TextTone.Danger,
                size = TextSize.Small,
            )

            when {
                shared.error != null -> Text(shared.error.orEmpty(), tone = TextTone.Danger, size = TextSize.Small, verbatim = true)
                p != null && p.level > Compiler.LEVEL ->
                    Text(stringResource(R.string.store_shared_needs_newer, p.level), tone = TextTone.Danger, size = TextSize.Small)
                else -> {
                    val same = engine.sharedWidgetIsSame(shared)
                    when (same) {
                        true -> AddedMark(kind)
                        false ->
                            Button(stringResource(R.string.store_shared_replace, shared.name), onClick = {
                                scope.launch {
                                    engine.addSharedWidget(shared, page)
                                    onDismiss()
                                }
                            }, variant = ButtonVariant.Primary, verbatim = true)
                        null ->
                            Button(
                                when (kind) {
                                    OwlKind.App -> stringResource(R.string.store_add_to_drawer)
                                    OwlKind.Face -> stringResource(R.string.store_add_as_face)
                                    OwlKind.Widget -> stringResource(R.string.store_add_to_page, page)
                                    OwlKind.Panel -> stringResource(R.string.store_add_to_panels)
                                    OwlKind.Keybar, OwlKind.Strip, OwlKind.Wallpaper -> stringResource(R.string.store_add_to_widgets_folder)
                                },
                                onClick = {
                                    scope.launch {
                                        engine.addSharedWidget(shared, page)
                                        onDismiss()
                                    }
                                },
                                variant = ButtonVariant.Primary,
                            )
                    }
                    if (!engine.linux && p?.needsLinux == true) NeedsLinuxNote(app)
                }
            }

            if (p != null) {
                Spacer(Modifier.height(4.dp))
                for (risk in shared.risks) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Mark("⚠", "warning", Palette.red, fontSize = TextSize.Small)
                        Text(risk, tone = TextTone.Danger, size = TextSize.Small, verbatim = true)
                    }
                }
                InstallDisclosure(shared.requires, shared.commands)
            }

            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(if (showSource) R.string.store_hide_file else R.string.store_show_file),
                Modifier.clickable { showSource = !showSource }.padding(vertical = 6.dp),
                tone = TextTone.Accent,
                size = TextSize.Small,
            )
            if (showSource) {
                CodeBlock(shared.text)
            }
            Text(
                stringResource(R.string.store_review_with_agent),
                Modifier.clickable { scope.launch { onReview(engine.saveForReview(shared)) } }.padding(vertical = 6.dp),
                tone = TextTone.Accent,
                size = TextSize.Small,
            )
        }
    }
}
