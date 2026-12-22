package dev.omalauncher.ui.settings

import android.content.res.Resources
import androidx.annotation.StringRes
import dev.omalauncher.R
import dev.omalauncher.jobs.DeleteRefusal
import dev.omalauncher.jobs.DiffUnavailable
import dev.omalauncher.jobs.JobMode
import dev.omalauncher.jobs.ProjectProblem
import dev.omalauncher.jobs.RerunRefusal
import dev.omalauncher.jobs.ResumeRefusal
import dev.omalauncher.jobs.RunAction
import dev.omalauncher.jobs.RunFailure
import dev.omalauncher.jobs.RunFailureKind
import dev.omalauncher.jobs.RunRecord
import dev.omalauncher.jobs.RunSkip
import dev.omalauncher.jobs.RunSource
import dev.omalauncher.jobs.RunStatus
import dev.omalauncher.jobs.RunTimeline
import dev.omalauncher.jobs.RunTimelineEvent
import dev.omalauncher.jobs.RunUnavailable
import dev.omalauncher.linux.ConsentDecision
import dev.omalauncher.net.DeferReason
import dev.omalauncher.system.TaskState
import dev.omalauncher.voice.Act
import dev.omalauncher.voice.SubagentStatus

@StringRes
internal fun TaskState.label(): Int =
    when (this) {
        TaskState.QUEUED -> R.string.tasks_state_queued
        TaskState.RUNNING -> R.string.tasks_state_running
        TaskState.WAITING_FOR_USER -> R.string.tasks_state_waiting
        TaskState.DONE -> R.string.tasks_state_done
        TaskState.FAILED -> R.string.tasks_state_failed
        TaskState.CANCELLED -> R.string.tasks_state_cancelled
        TaskState.INTERRUPTED -> R.string.tasks_state_interrupted
    }

@StringRes
internal fun RunStatus.label(): Int =
    when (this) {
        RunStatus.QUEUED -> R.string.tasks_state_queued
        RunStatus.RUNNING -> R.string.tasks_state_running
        RunStatus.WAITING_FOR_USER -> R.string.tasks_state_waiting
        RunStatus.DONE -> R.string.tasks_state_done
        RunStatus.FAILED -> R.string.tasks_state_failed
        RunStatus.CANCELLED -> R.string.tasks_state_cancelled
        RunStatus.INTERRUPTED -> R.string.tasks_state_interrupted
        RunStatus.PAUSED -> R.string.tasks_state_paused
        RunStatus.SKIPPED -> R.string.tasks_state_skipped
    }

@StringRes
internal fun JobMode.label(): Int =
    when (this) {
        JobMode.READ_ONLY -> R.string.jobs_mode_read_only
        JobMode.ASK -> R.string.jobs_mode_ask
        JobMode.FULL -> R.string.jobs_mode_full
    }

@StringRes
internal fun RunSource.label(): Int =
    when (this) {
        RunSource.MANUAL -> R.string.run_source_manual
        RunSource.SCHEDULED -> R.string.run_source_scheduled
        RunSource.PROMPT -> R.string.run_source_prompt
        RunSource.VOICE -> R.string.run_source_voice
        RunSource.SHARE -> R.string.run_source_share
        RunSource.CLI -> R.string.run_source_cli
    }

@StringRes
internal fun ProjectProblem.label(): Int =
    when (this) {
        ProjectProblem.NAME_REQUIRED -> R.string.projects_error_name
        ProjectProblem.FOLDER_INVALID -> R.string.projects_error_folder
        ProjectProblem.FOLDER_MISSING -> R.string.projects_error_folder_missing
        ProjectProblem.NOT_FOUND -> R.string.projects_error_not_found
    }

@StringRes
internal fun approvalDecisionLabel(decision: String): Int? =
    when (decision) {
        "allow" -> R.string.run_approval_allow
        "always" -> R.string.run_approval_always
        "session" -> R.string.run_approval_session
        "deny" -> R.string.run_approval_deny
        "skip" -> R.string.run_approval_skip
        "timeout-deny" -> R.string.run_approval_timeout
        else -> null
    }

@StringRes
internal fun DeferReason.label(): Int =
    when (this) {
        DeferReason.OFFLINE -> R.string.traffic_state_none
        DeferReason.UNKNOWN_NETWORK -> R.string.traffic_reason_unknown_network
        DeferReason.METERED_NETWORK -> R.string.traffic_reason_metered
        DeferReason.NOT_WIFI -> R.string.traffic_reason_not_wifi
        DeferReason.CAP_REACHED -> R.string.traffic_reason_cap
    }

@StringRes
internal fun skipLabelRes(
    skip: RunSkip,
    args: List<String>,
): Int? =
    when (skip) {
        RunSkip.UNKNOWN_AGENT -> R.string.run_skipped_unknown_agent
        RunSkip.UNSUPPORTED_MODE -> R.string.jobs_skipped_unsupported_mode
        RunSkip.LINUX_STOPPED -> R.string.jobs_skipped_linux_stopped
        RunSkip.DAILY_LIMIT -> R.string.jobs_skipped_daily_limit
        RunSkip.PROJECT -> ProjectProblem.entries.firstOrNull { it.name == args.firstOrNull() }?.label()
        RunSkip.STAGING_FAILED -> R.string.run_skipped_staging_failed
        RunSkip.ATTACHMENTS_FAILED -> R.string.run_skipped_attachments_failed
        RunSkip.APPROVAL -> R.string.run_skipped_approval
        RunSkip.DEFERRED -> R.string.run_skipped_deferred
    }

private fun deferReasonOf(wire: String?): DeferReason? = DeferReason.entries.firstOrNull { it.wire == wire }

@StringRes
internal fun SubagentStatus.label(): Int =
    when (this) {
        SubagentStatus.RUNNING -> R.string.tasks_state_running
        SubagentStatus.NEEDS_ACTION -> R.string.tasks_state_waiting
        SubagentStatus.IDLE -> R.string.run_subagent_idle
        SubagentStatus.DONE -> R.string.tasks_state_done
        SubagentStatus.FAILED -> R.string.tasks_state_failed
        SubagentStatus.CANCELLED -> R.string.tasks_state_cancelled
        SubagentStatus.UNKNOWN -> R.string.run_subagent_unknown
    }

@StringRes
internal fun stepLabelRes(verb: Act.Verb): Int =
    when (verb) {
        Act.Verb.Run -> R.string.voice_step_run
        Act.Verb.Read -> R.string.voice_step_read
        Act.Verb.Write -> R.string.voice_step_write
        Act.Verb.Edit -> R.string.voice_step_edit
        Act.Verb.Delete -> R.string.voice_step_delete
        Act.Verb.Search -> R.string.voice_step_search
        Act.Verb.SearchWeb -> R.string.voice_step_web
        Act.Verb.Subtask -> R.string.voice_step_subtask
        Act.Verb.Plan -> R.string.voice_step_plan
        Act.Verb.Tool -> R.string.voice_step_tool
    }

private fun RunTimelineEvent.stepVerb(): Act.Verb? = Act.Verb.entries.firstOrNull { it.name == args.getOrNull(0) }

@StringRes
internal fun RunTimelineEvent.labelRes(): Int? =
    when {
        kind == "approval-answer" -> R.string.run_approval_answer
        kind.startsWith("approval-") -> approvalDecisionLabel(kind.removePrefix("approval-"))
        kind.startsWith("skipped-") -> RunSkip.parse(kind.removePrefix("skipped-"))?.let { skipLabelRes(it, args) }
        kind == RunTimeline.STEP -> stepVerb()?.let(::stepLabelRes)
        kind == RunTimeline.SUBAGENT -> R.string.run_event_subagent
        kind == RunTimeline.STEPS_OMITTED -> R.string.run_event_steps_omitted
        kind == RunTimeline.SUBAGENTS_OMITTED -> R.string.run_event_subagents_omitted
        else ->
            when (kind) {
                "deferred" -> R.string.run_event_deferred
                "cancelled-queued" -> R.string.run_event_cancelled_queued
                "dispatched" -> R.string.run_event_dispatched
                "waiting" -> R.string.run_event_waiting
                "resumed" -> R.string.run_event_resumed
                "instruction" -> R.string.run_event_instruction
                "instruction-not-sent" -> R.string.run_event_instruction_not_sent
                "resume-no-project" -> R.string.run_event_resume_no_project
                "resume-no-session" -> R.string.run_event_resume_no_session
                "resume-agent-cannot-resume" -> R.string.run_event_resume_agent_cannot_resume
                "resume-session-busy" -> R.string.run_event_resume_session_busy
                "staging-applied" -> if (args.isEmpty()) R.string.run_event_staging_applied else R.string.activity_staging_applied
                "staging-conflict" -> if (args.isEmpty()) R.string.run_event_staging_conflict else R.string.activity_staged_conflict
                "staging-discarded" -> R.string.run_event_staging_discarded
                "skipped" -> null
                else -> RunStatus.parse(kind)?.label()
            }
    }

private fun RunTimelineEvent.formatArgs(resources: Resources): Array<Any> {
    val deferText = deferReasonOf(args.firstOrNull())?.let { resources.getString(it.label()) }.orEmpty()
    return when (kind) {
        "approval-answer" -> arrayOf<Any>(args.firstOrNull().orEmpty())
        "instruction" -> arrayOf<Any>(args.firstOrNull().orEmpty())
        "staging-applied" -> arrayOf<Any>(args.firstOrNull()?.toIntOrNull() ?: 0)
        "staging-conflict" -> arrayOf<Any>(args.joinToString())
        "deferred", "skipped-deferred" -> arrayOf<Any>(deferText)
        RunTimeline.STEP -> arrayOf<Any>(args.getOrNull(1).orEmpty())
        RunTimeline.SUBAGENT ->
            arrayOf<Any>(
                args.getOrNull(0).orEmpty(),
                SubagentStatus.parse(args.getOrNull(1).orEmpty())?.let { resources.getString(it.label()) }.orEmpty(),
            )
        "skipped-unknown-agent" -> arrayOf<Any>(args.firstOrNull().orEmpty())
        "skipped-unsupported-mode" ->
            arrayOf<Any>(
                args.getOrNull(0).orEmpty(),
                args.getOrNull(1)?.let { JobMode.parse(it) }?.let { resources.getString(it.label()) }.orEmpty(),
            )
        else -> emptyArray()
    }
}

internal fun RunTimelineEvent.sentence(resources: Resources): String? {
    if (kind == RunTimeline.STEP && stepVerb() == Act.Verb.Tool) {
        return args.getOrNull(1)?.ifEmpty { null } ?: resources.getString(R.string.voice_step_tool)
    }
    val id = labelRes() ?: return null
    val formatArgs = formatArgs(resources)
    return if (formatArgs.isEmpty()) resources.getString(id) else resources.getString(id, *formatArgs)
}

@StringRes
internal fun RerunRefusal.label(): Int =
    when (this) {
        RerunRefusal.JOB_GONE -> R.string.activity_rerun_job_gone
        RerunRefusal.RUN_GONE -> R.string.activity_rerun_run_gone
        RerunRefusal.NOT_APPROVED -> R.string.activity_rerun_needs_approval
    }

@StringRes
internal fun ResumeRefusal.label(): Int =
    when (this) {
        ResumeRefusal.RUN_GONE -> R.string.run_refusal_run_gone
        ResumeRefusal.STILL_ACTIVE -> R.string.run_refusal_still_active
        ResumeRefusal.ALREADY_RESUMED -> R.string.run_unavailable_already_continued
        ResumeRefusal.NO_SESSION -> R.string.run_unavailable_no_session
        ResumeRefusal.AGENT_UNAVAILABLE -> R.string.run_refusal_agent_unavailable
        ResumeRefusal.RESUME_UNSUPPORTED -> R.string.run_unavailable_agent_cannot_resume
        ResumeRefusal.NOT_APPROVED -> R.string.run_refusal_not_approved
        ResumeRefusal.APPROVAL_CHANGED -> R.string.run_refusal_approval_changed
        ResumeRefusal.TERMINAL_INSTRUCTION -> R.string.run_refusal_terminal_instruction
    }

@StringRes
internal fun DeleteRefusal.label(): Int =
    when (this) {
        DeleteRefusal.RUN_GONE -> R.string.run_refusal_run_gone
        DeleteRefusal.STILL_ACTIVE -> R.string.run_refusal_still_active
        DeleteRefusal.UNAPPLIED_CHANGES -> R.string.run_refusal_unapplied_changes
    }

@StringRes
internal fun RunUnavailable.label(): Int =
    when (this) {
        RunUnavailable.NOT_RUNNING -> R.string.run_unavailable_not_running
        RunUnavailable.NO_INSTRUCTION -> R.string.run_unavailable_no_instruction
        RunUnavailable.NO_SESSION -> R.string.run_unavailable_no_session
        RunUnavailable.AGENT_CANNOT_RESUME -> R.string.run_unavailable_agent_cannot_resume
        RunUnavailable.ALREADY_CONTINUED -> R.string.run_unavailable_already_continued
        RunUnavailable.NOT_CONTROLLED_HERE -> R.string.run_unavailable_not_controlled_here
    }

@StringRes
internal fun DiffUnavailable.label(): Int =
    when (this) {
        DiffUnavailable.NO_COPY -> R.string.run_diff_unavailable_no_copy
        DiffUnavailable.APPLIED -> R.string.run_diff_unavailable_applied
        DiffUnavailable.DISCARDED -> R.string.run_diff_unavailable_discarded
        DiffUnavailable.CHANGED_SINCE_RUN -> R.string.run_diff_unavailable_changed
        DiffUnavailable.NOT_IN_RUN -> R.string.run_diff_unavailable_not_in_run
        DiffUnavailable.NOT_TEXT -> R.string.run_diff_unavailable_not_text
        DiffUnavailable.TOO_LONG -> R.string.run_diff_unavailable_too_long
    }

@StringRes
internal fun RunAction.label(pinned: Boolean): Int? =
    when (this) {
        RunAction.ANSWER -> null
        RunAction.PAUSE -> R.string.run_action_pause
        RunAction.CONTINUE -> R.string.run_action_continue
        RunAction.STOP -> R.string.tasks_stop
        RunAction.SEND_INSTRUCTION -> R.string.run_action_instruction
        RunAction.RUN_AGAIN -> R.string.activity_rerun
        RunAction.PIN -> if (pinned) R.string.activity_unpin else R.string.activity_pin
        RunAction.DELETE -> R.string.run_action_delete
        RunAction.OPEN_CONTINUATION -> R.string.run_action_open_continuation
        RunAction.OPEN_TERMINAL -> R.string.run_action_open_terminal
    }

internal fun RunFailure.text(resources: Resources): String {
    val arg = args.firstOrNull().orEmpty()
    return when (kind) {
        RunFailureKind.EXIT -> resources.getString(R.string.run_failure_exit, arg)
        RunFailureKind.TIMED_OUT -> resources.getString(R.string.run_failure_timed_out, arg)
        RunFailureKind.AGENT_ERROR -> arg
    }
}

internal fun runResultText(
    agent: String,
    status: RunStatus,
    failure: RunFailure?,
    resources: Resources,
): String =
    when {
        status == RunStatus.DONE -> resources.getString(R.string.jobs_result_done, agent)
        status == RunStatus.CANCELLED -> resources.getString(R.string.jobs_result_cancelled, agent)
        failure == null -> resources.getString(R.string.jobs_result_failed, agent)
        failure.kind == RunFailureKind.EXIT ->
            resources.getString(R.string.jobs_result_failed_exit, agent, failure.args.firstOrNull().orEmpty())
        else -> failure.text(resources)
    }

private val storedDeferReasons =
    mapOf(
        "offline" to DeferReason.OFFLINE,
        "unknown network" to DeferReason.UNKNOWN_NETWORK,
        "metered network" to DeferReason.METERED_NETWORK,
        "not on Wi-Fi" to DeferReason.NOT_WIFI,
        "traffic cap reached" to DeferReason.CAP_REACHED,
    )

private val storedExit = Regex("""exit (\d+)""")
private val storedTimedOut = Regex("""timed out after (\d+)m""")

internal fun storedFailure(text: String): RunFailure? =
    storedExit.matchEntire(text)?.groupValues?.get(1)?.toIntOrNull()?.let { RunFailure.exit(it) }
        ?: storedTimedOut.matchEntire(text)?.groupValues?.get(1)?.toIntOrNull()?.let { RunFailure.timedOut(it) }

internal fun storedText(
    text: String,
    resources: Resources,
): String {
    storedFailure(text)?.let { return it.text(resources) }
    return when {
        text == "Interrupted by app restart" -> resources.getString(R.string.jobs_interrupted)
        text == "Cancelled while queued" -> resources.getString(R.string.run_event_cancelled_queued)
        text.startsWith("unknown agent: ") ->
            resources.getString(R.string.run_skipped_unknown_agent, text.removePrefix("unknown agent: "))
        text.startsWith("deferred (") && text.endsWith(")") ->
            storedDeferReasons[text.removePrefix("deferred (").removeSuffix(")")]
                ?.let { resources.getString(R.string.run_event_deferred, resources.getString(it.label())) }
                ?: text
        else -> text
    }
}

internal fun RunTimelineEvent.text(resources: Resources): String = sentence(resources) ?: storedText(message, resources)

private fun RunTimelineEvent.isStopReason(): Boolean =
    kind.startsWith("skipped") || kind == "deferred" || kind == "cancelled-queued"

internal fun RunRecord.statusLine(resources: Resources): String? {
    failure?.let { return it.text(resources) }
    error?.let { return storedText(it, resources) }
    summary?.let { return storedText(it, resources) }
    return timeline.lastOrNull { it.isStopReason() }?.text(resources)
}

@StringRes
internal fun ConsentDecision.label(): Int =
    when (this) {
        ConsentDecision.ALLOW -> R.string.activity_decision_allow
        ConsentDecision.DENY -> R.string.activity_decision_deny
        ConsentDecision.TIMEOUT -> R.string.activity_decision_timeout
    }

@StringRes
internal fun consentOperationLabel(operation: String): Int? =
    when (operation) {
        "location" -> R.string.activity_op_location
        "calendar" -> R.string.activity_op_calendar
        "battery", "mcp.battery" -> R.string.activity_op_battery
        "environment" -> R.string.activity_op_environment
        "steps" -> R.string.activity_op_steps
        "share" -> R.string.activity_op_share
        "version" -> R.string.activity_op_version
        "notify", "mcp.notify" -> R.string.activity_op_notify
        "airpods" -> R.string.activity_op_airpods
        "capabilities", "mcp.capabilities" -> R.string.activity_op_capabilities
        "apps", "mcp.apps" -> R.string.activity_op_apps
        "folders" -> R.string.activity_op_folders
        "ls" -> R.string.activity_op_ls
        "get" -> R.string.activity_op_get
        "put" -> R.string.activity_op_put
        "pick" -> R.string.activity_op_pick
        "link" -> R.string.activity_op_link
        "devices" -> R.string.activity_op_devices
        "job" -> R.string.activity_op_job
        "ask" -> R.string.activity_op_ask
        "task.list" -> R.string.activity_op_task_list
        "task.show" -> R.string.activity_op_task_show
        "task.watch" -> R.string.activity_op_task_watch
        "task.stop" -> R.string.activity_op_task_stop
        "mcp.task_status" -> R.string.activity_op_task_status
        "mcp.ask_user" -> R.string.activity_op_ask_user
        "staging_apply" -> R.string.activity_op_staging_apply
        "staging_discard" -> R.string.activity_op_staging_discard
        else -> null
    }

@StringRes
internal fun consentReasonLabel(reason: String): Int? =
    when (reason) {
        "legacy" -> R.string.activity_reason_legacy
        "grant" -> R.string.activity_reason_grant
        "approved", "denied" -> R.string.activity_reason_asked
        else -> null
    }
