package dev.omalauncher.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.jobs.ChangeStaging
import dev.omalauncher.jobs.DiffUnavailable
import dev.omalauncher.jobs.FileDiff
import dev.omalauncher.jobs.LineEdit
import dev.omalauncher.jobs.LineEditKind
import dev.omalauncher.jobs.RunChangedFile
import dev.omalauncher.jobs.RunRecord
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.DialogWindow
import dev.omalauncher.ui.kit.Note
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val PATH_CHARS = 40
private val DIFF_MAX_HEIGHT = 480.dp

@Composable
internal fun ChangedFilesContent(
    section: ChangedFilesSection,
    stagingMessage: String?,
    onApply: () -> Unit,
    onDiscard: () -> Unit,
    onShowDiff: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (section.direct) {
            Note(stringResource(R.string.activity_direct_write))
        }
        section.staged?.let { staged ->
            Text(
                stringResource(R.string.activity_staged_ready, staged.changes.size) + " (${staged.baseRevision})",
                tone = TextTone.Accent,
                size = TextSize.Small,
                verbatim = true,
            )
            if (staged.conflicts.isNotEmpty()) {
                Note(stringResource(R.string.activity_staged_conflict, staged.conflicts.joinToString()), tone = TextTone.Danger, verbatim = true)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(stringResource(R.string.activity_apply_changes), onApply, variant = ButtonVariant.Positive)
                Button(stringResource(R.string.activity_discard_changes), onDiscard, variant = ButtonVariant.Danger)
            }
        }
        stagingMessage?.let { Note(it, verbatim = true) }
        if (section.files.isNotEmpty()) {
            Text(
                stringResource(R.string.run_changed_count, section.files.size),
                tone = TextTone.Muted,
                size = TextSize.Small,
            )
            section.files.forEach { file -> ChangedFileRow(file, onShowDiff) }
        }
    }
}

@Composable
private fun ChangedFileRow(
    file: RunChangedFile,
    onShowDiff: (String) -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().clickable { onShowDiff(file.path) },
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        BasicText(
            middleEllipsis(file.path, PATH_CHARS),
            style = Mono.copy(fontSize = TextSize.Small),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            BasicText(countsOf(file), style = Mono.copy(fontSize = TextSize.Small))
            Button(stringResource(R.string.run_changed_show_diff), { onShowDiff(file.path) }, variant = ButtonVariant.Primary)
        }
    }
}

@Composable
private fun countsOf(file: RunChangedFile): AnnotatedString {
    val added = file.added
    val removed = file.removed
    if (added == null || removed == null) return AnnotatedString(stringResource(R.string.run_changed_binary))
    return buildAnnotatedString {
        withStyle(SpanStyle(color = Palette.green)) { append("+$added") }
        append(" ")
        withStyle(SpanStyle(color = Palette.red)) { append("-$removed") }
    }
}

@Composable
internal fun RunDiffDialog(
    runtime: Runtime,
    rec: RunRecord,
    path: String,
    onDismiss: () -> Unit,
) {
    val shown by produceState<FileDiff?>(null, rec.runId, path) {
        value = withContext(Dispatchers.IO) { fileDiffOf(runtime, rec, path) }
    }
    DialogWindow(onDismiss) {
        BasicText(
            middleEllipsis(path, PATH_CHARS),
            style = Mono.copy(fontSize = TextSize.Title),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        when (val result = shown) {
            null -> Unit
            is FileDiff.Unavailable ->
                Note(stringResource(result.reason.label()))
            is FileDiff.Lines -> DiffLines(result.edits)
        }
        Button(stringResource(R.string.run_diff_close), onDismiss, variant = ButtonVariant.Text)
    }
}

@Composable
private fun DiffLines(edits: List<LineEdit>) {
    if (edits.isEmpty()) {
        Note(stringResource(R.string.run_diff_empty))
        return
    }
    val rows = remember(edits) { diffRows(edits) }
    val vertical = rememberScrollState()
    val horizontal = rememberScrollState()
    Column(Modifier.fillMaxWidth().heightIn(max = DIFF_MAX_HEIGHT).verticalScroll(vertical)) {
        Column(Modifier.horizontalScroll(horizontal)) {
            rows.forEach { row ->
                when (row) {
                    is DiffRow.Line ->
                        BasicText(
                            linePrefix(row.kind) + row.text,
                            style = Mono.copy(color = lineColor(row.kind), fontSize = TextSize.Small),
                            softWrap = false,
                        )
                    is DiffRow.Skipped ->
                        Text(
                            stringResource(R.string.run_diff_skipped, row.lines),
                            tone = TextTone.Muted,
                            size = TextSize.Small,
                        )
                }
            }
        }
    }
}

private fun linePrefix(kind: LineEditKind): String =
    when (kind) {
        LineEditKind.SAME -> "  "
        LineEditKind.ADDED -> "+ "
        LineEditKind.REMOVED -> "- "
    }

private fun lineColor(kind: LineEditKind): Color =
    when (kind) {
        LineEditKind.SAME -> Palette.muted
        LineEditKind.ADDED -> Palette.green
        LineEditKind.REMOVED -> Palette.red
    }

private fun fileDiffOf(
    runtime: Runtime,
    rec: RunRecord,
    path: String,
): FileDiff {
    diffUnavailableFor(rec.stagingStatus)?.let { return FileDiff.Unavailable(it) }
    val workdir = rec.workdir ?: return FileDiff.Unavailable(DiffUnavailable.NOT_IN_RUN)
    return ChangeStaging.fileDiff(runtime.jobStore.runDir(rec.jobId, rec.runId), hostWorkdirOf(runtime, workdir), path)
}

internal fun hostWorkdirOf(
    runtime: Runtime,
    workdir: String,
): File = runtime.proot.guestFile(workdir) ?: File(workdir)
