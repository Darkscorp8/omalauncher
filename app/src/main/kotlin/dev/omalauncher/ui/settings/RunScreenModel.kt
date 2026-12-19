package dev.omalauncher.ui.settings

import dev.omalauncher.jobs.DiffUnavailable
import dev.omalauncher.jobs.LineEdit
import dev.omalauncher.jobs.LineEditKind
import dev.omalauncher.jobs.RunChangedFile
import dev.omalauncher.jobs.RunRecord
import dev.omalauncher.jobs.RunStagingStatus
import dev.omalauncher.jobs.RunStatus
import dev.omalauncher.jobs.RunTimelineEvent
import dev.omalauncher.jobs.StagingDiff

internal const val INSTRUCTION_EVENT = "instruction"
internal const val WAITING_EVENT = "waiting"

internal enum class RunSection(
    val startsOpen: Boolean,
) {
    WAITING(startsOpen = true),
    PROMPT(startsOpen = false),
    STEPS(startsOpen = true),
    ANSWER(startsOpen = true),
    CHANGED_FILES(startsOpen = true),
    PROCESSES(startsOpen = true),
    LOG(startsOpen = false),
}

internal data class RunSectionContent(
    val waiting: Boolean,
    val prompt: Boolean,
    val steps: Boolean,
    val answer: Boolean,
    val changedFiles: Boolean,
    val processes: Boolean,
    val log: Boolean,
)

internal fun visibleRunSections(content: RunSectionContent): List<RunSection> =
    buildList {
        if (content.waiting) add(RunSection.WAITING)
        if (content.prompt) add(RunSection.PROMPT)
        if (content.steps) add(RunSection.STEPS)
        if (content.answer) add(RunSection.ANSWER)
        if (content.changedFiles) add(RunSection.CHANGED_FILES)
        if (content.processes) add(RunSection.PROCESSES)
        if (content.log) add(RunSection.LOG)
    }

internal fun runChain(
    run: RunRecord,
    earlier: (String) -> RunRecord?,
): List<RunRecord> {
    val chain = ArrayList<RunRecord>()
    var current: RunRecord? = run
    while (current != null) {
        chain += current
        current = current.resumedFromRunId?.let(earlier)
    }
    return chain.asReversed()
}

internal fun instructionsOf(chain: List<RunRecord>): List<RunTimelineEvent> = chain.flatMap { run -> run.timeline.filter { it.kind == INSTRUCTION_EVENT } }

internal fun runTitle(
    taskTitle: String?,
    prompt: String?,
    fallback: String,
): String =
    taskTitle?.trim()?.takeIf { it.isNotEmpty() }
        ?: prompt?.lineSequence()?.map { it.trim() }?.firstOrNull { it.isNotEmpty() }
        ?: fallback

internal fun joinStatusParts(parts: List<String?>): String =
    parts
        .mapNotNull { it?.trim()?.takeIf { text -> text.isNotEmpty() } }
        .joinToString(" · ")

internal sealed interface RunTimeMark {
    data class Since(
        val sinceMs: Long,
    ) : RunTimeMark

    data class At(
        val atMs: Long,
    ) : RunTimeMark
}

internal fun RunRecord.timeMark(): RunTimeMark =
    when (status) {
        RunStatus.WAITING_FOR_USER -> RunTimeMark.Since(timeline.lastOrNull { it.kind == WAITING_EVENT }?.atMs ?: startedAtMs)
        RunStatus.QUEUED -> RunTimeMark.Since(queuedAtMs ?: startedAtMs)
        RunStatus.RUNNING -> RunTimeMark.Since(startedAtMs)
        else -> RunTimeMark.At(finishedAtMs ?: startedAtMs)
    }

internal sealed interface RunAge {
    data object UnderMinute : RunAge

    data class Minutes(
        val minutes: Long,
    ) : RunAge

    data class Hours(
        val hours: Long,
    ) : RunAge
}

internal fun runAge(ageMs: Long): RunAge {
    val minutes = ageMs.coerceAtLeast(0L) / MINUTE_MS
    return when {
        minutes < 1 -> RunAge.UnderMinute
        minutes < 60 -> RunAge.Minutes(minutes)
        else -> RunAge.Hours(minutes / 60)
    }
}

private const val MINUTE_MS = 60_000L
private const val DIFF_CONTEXT_LINES = 3

internal data class ChangedFilesSection(
    val direct: Boolean,
    val staged: StagingDiff?,
    val files: List<RunChangedFile>,
) {
    val visible: Boolean get() = direct || staged != null || files.isNotEmpty()
}

internal fun changedFilesSection(
    stagingStatus: RunStagingStatus,
    files: List<RunChangedFile>?,
    staged: StagingDiff?,
): ChangedFilesSection = ChangedFilesSection(stagingStatus == RunStagingStatus.DIRECT_WRITE, staged, files.orEmpty())

internal fun diffUnavailableFor(status: RunStagingStatus): DiffUnavailable? =
    when (status) {
        RunStagingStatus.STAGED, RunStagingStatus.CONFLICT -> null
        RunStagingStatus.APPLIED -> DiffUnavailable.APPLIED
        RunStagingStatus.DISCARDED -> DiffUnavailable.DISCARDED
        RunStagingStatus.NONE, RunStagingStatus.DIRECT_WRITE -> DiffUnavailable.NO_COPY
    }

internal sealed interface DiffRow {
    data class Line(
        val kind: LineEditKind,
        val text: String,
    ) : DiffRow

    data class Skipped(
        val lines: Int,
    ) : DiffRow
}

internal fun diffRows(
    edits: List<LineEdit>,
    context: Int = DIFF_CONTEXT_LINES,
): List<DiffRow> {
    val shown = BooleanArray(edits.size)
    edits.forEachIndexed { index, edit ->
        if (edit.kind != LineEditKind.SAME) {
            for (i in maxOf(0, index - context)..minOf(edits.lastIndex, index + context)) shown[i] = true
        }
    }
    val rows = ArrayList<DiffRow>()
    var skipped = 0
    edits.forEachIndexed { index, edit ->
        if (shown[index]) {
            if (skipped > 0) rows += DiffRow.Skipped(skipped)
            skipped = 0
            rows += DiffRow.Line(edit.kind, edit.text)
        } else {
            skipped++
        }
    }
    if (skipped > 0) rows += DiffRow.Skipped(skipped)
    return rows
}

internal fun middleEllipsis(
    text: String,
    maxChars: Int,
): String {
    if (text.length <= maxChars) return text
    val kept = maxChars - 1
    return text.take((kept + 1) / 2) + "…" + text.takeLast(kept / 2)
}
