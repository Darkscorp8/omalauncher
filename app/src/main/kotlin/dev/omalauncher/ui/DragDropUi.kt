package dev.omalauncher.ui

import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.Frame
import dev.omalauncher.ui.kit.FrameFill
import dev.omalauncher.ui.kit.FrameLine
import dev.omalauncher.ui.kit.Scrim
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.ui.kit.frameBorder

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.ContextWrapper
import android.view.DragEvent
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import dev.omalauncher.R
import dev.omalauncher.system.DragDropStaging
import dev.omalauncher.system.DragDropValidator
import dev.omalauncher.system.DragEventExtractor
import dev.omalauncher.system.DragGrantHandle
import dev.omalauncher.system.DropActionKind
import dev.omalauncher.system.DropItem
import dev.omalauncher.system.DropProposal
import dev.omalauncher.system.DropTargetSpec
import java.io.File
import java.util.UUID

private tailrec fun Context.findActivity(): Activity? =
    when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }

@Composable
fun Modifier.androidDropTarget(
    spec: DropTargetSpec,
    enabled: Boolean = true,
    onHover: (DropProposal?) -> Unit,
    onDropAccepted: (DropProposal, List<DropItem>, DragGrantHandle?) -> Unit,
): Modifier {
    if (!enabled) return this
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val target =
        remember(spec, context, activity) {
            object : DragAndDropTarget {
                private fun evaluate(event: DragEvent): Pair<DropProposal, List<DropItem>> {
                    val kind = DragEventExtractor.sourceKind(event)
                    val items = DragEventExtractor.extractItems(event, context.contentResolver)
                    val proposal = DragDropValidator.propose(kind, items, spec)
                    return proposal to items
                }

                override fun onEntered(event: DragAndDropEvent) {
                    val (proposal, _) = evaluate(event.toAndroidDragEvent())
                    onHover(proposal)
                }

                override fun onMoved(event: DragAndDropEvent) {
                    val (proposal, _) = evaluate(event.toAndroidDragEvent())
                    onHover(proposal)
                }

                override fun onExited(event: DragAndDropEvent) {
                    onHover(null)
                }

                override fun onEnded(event: DragAndDropEvent) {
                    onHover(null)
                }

                override fun onDrop(event: DragAndDropEvent): Boolean {
                    onHover(null)
                    val androidEvent = event.toAndroidDragEvent()
                    val (proposal, items) = evaluate(androidEvent)
                    if (!proposal.accepted) return false
                    val grant = DragEventExtractor.acquireGrant(activity, androidEvent)
                    onDropAccepted(proposal, items, grant)
                    return true
                }
            }
        }
    return this.dragAndDropTarget(
        shouldStartDragAndDrop = { event -> !DragEventExtractor.isInternalTileMove(event.toAndroidDragEvent()) },
        target = target,
    )
}

@Composable
fun DropActionLabel(action: DropActionKind): String =
    when (action) {
        DropActionKind.FILL_SEARCH -> stringResource(R.string.drop_fill_search)
        DropActionKind.PASTE_TEXT -> stringResource(R.string.drop_paste_terminal)
        DropActionKind.INSERT_QUOTED_PATH -> stringResource(R.string.drop_insert_path)
        DropActionKind.ATTACH_TO_AGENT -> stringResource(R.string.drop_attach_agent)
        DropActionKind.DELIVER_TO_WIDGET -> stringResource(R.string.drop_deliver_widget)
        DropActionKind.INSERT_INTO_EDITOR -> stringResource(R.string.drop_insert_editor)
        DropActionKind.OPEN_IN_EDITOR -> stringResource(R.string.drop_open_editor)
        DropActionKind.ADD_TO_FOLDER -> stringResource(R.string.drop_add_folder)
        DropActionKind.DROP_TO_LINUX_WINDOW -> stringResource(R.string.drop_linux_window)
        DropActionKind.OPEN_WITH_LINUX_APP -> stringResource(R.string.share_in_open_with)
        DropActionKind.SHARE_TO_ANDROID -> stringResource(R.string.drop_confirm)
    }

@Composable
fun Modifier.dropTargetHighlight(proposal: DropProposal?): Modifier {
    if (proposal == null) return this
    val color = if (proposal.accepted) FrameLine.Accent else FrameLine.Muted
    val desc = proposal.action?.let { DropActionLabel(it) } ?: proposal.reason.orEmpty()
    return this
        .frameBorder(color, 1.5.dp, 10.dp)
        .semantics { contentDescription = desc }
}

@Composable
fun DropPreviewDialog(
    proposal: DropProposal,
    detail: String? = null,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    BackHandler(onBack = onCancel)
    val actionTitle = proposal.action?.let { DropActionLabel(it) } ?: stringResource(R.string.drop_confirm)
    Scrim(dim = 0.6f) {
        Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
            Frame(
                Modifier.widthIn(max = 360.dp).fillMaxWidth(),
                radius = 12.dp,
                line = FrameLine.None,
                fill = FrameFill.Overlay,
            ) {
                Column(
                    Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(actionTitle, tone = TextTone.Accent, size = TextSize.Item)
                    if (proposal.summary.isNotEmpty()) {
                        Text(proposal.summary, size = TextSize.Small, verbatim = true)
                    }
                    if (!detail.isNullOrBlank()) {
                        Text(detail, tone = TextTone.Muted, size = TextSize.Small)
                    }
                    if (proposal.hasNewlines) {
                        Text(stringResource(R.string.drop_newlines_warning), tone = TextTone.Accent, size = TextSize.Small)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(stringResource(R.string.drop_confirm), onConfirm, variant = ButtonVariant.Primary)
                        Button(stringResource(R.string.drop_cancel), onCancel, variant = ButtonVariant.Text)
                    }
                }
            }
        }
    }
}

fun startLinuxFileDrag(
    view: View,
    file: File,
    mime: String? = null,
): Boolean {
    if (!file.isFile) return false
    val context = view.context
    val authority = "${context.packageName}.files"
    val uri =
        runCatching { FileProvider.getUriForFile(context, authority, file) }.getOrNull()
            ?: runCatching {
                val root = DragDropStaging.stagingRoot(context.cacheDir)
                val sessionDir = DragDropStaging.createSessionDir(root, "out-${UUID.randomUUID()}")
                val copy = DragDropStaging.uniqueFile(sessionDir, file.name)
                file.inputStream().use { input -> DragDropStaging.copyBounded(input, copy) }
                FileProvider.getUriForFile(context, authority, copy)
            }.getOrNull()
            ?: return false
    val clip = ClipData.newUri(context.contentResolver, file.name, uri)
    val shadow = View.DragShadowBuilder(view)
    return view.startDragAndDrop(
        clip,
        shadow,
        null,
        View.DRAG_FLAG_GLOBAL or View.DRAG_FLAG_GLOBAL_URI_READ,
    )
}

fun startAppIconDrag(
    view: View,
    drag: dev.omalauncher.system.LocalAppDrag,
): Boolean {
    val clip = ClipData.newPlainText(drag.label, drag.packageName)
    val shadow = View.DragShadowBuilder(view)
    return view.startDragAndDrop(clip, shadow, drag, 0)
}
