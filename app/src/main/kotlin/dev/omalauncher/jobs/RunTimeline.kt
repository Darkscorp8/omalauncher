package dev.omalauncher.jobs

internal object RunTimeline {
    const val STEP = "step"
    const val SUBAGENT = "subagent"
    const val STEPS_OMITTED = "steps-omitted"
    const val SUBAGENTS_OMITTED = "subagents-omitted"
    const val MAX_STEPS = 200
    const val MAX_SUBAGENT_UPDATES = 300

    fun add(
        timeline: List<RunTimelineEvent>,
        event: RunTimelineEvent,
    ): List<RunTimelineEvent> {
        val (cap, omitted) =
            when (event.kind) {
                STEP -> MAX_STEPS to STEPS_OMITTED
                SUBAGENT -> MAX_SUBAGENT_UPDATES to SUBAGENTS_OMITTED
                else -> return timeline + event
            }
        if (timeline.count { it.kind == event.kind } < cap) return timeline + event
        if (timeline.any { it.kind == omitted }) return timeline
        return timeline + RunTimelineEvent(omitted, event.atMs)
    }
}
