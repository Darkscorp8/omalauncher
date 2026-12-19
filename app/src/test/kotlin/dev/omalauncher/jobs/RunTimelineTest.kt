package dev.omalauncher.jobs

import org.junit.Assert.assertEquals
import org.junit.Test

class RunTimelineTest {
    private fun step(i: Int) = RunTimelineEvent(RunTimeline.STEP, i.toLong(), listOf("Read", "f$i"))

    private fun update(i: Int) = RunTimelineEvent(RunTimeline.SUBAGENT, i.toLong(), listOf("job $i", "running"), node = "n$i")

    @Test fun stepsStopAtTheCapAndOneMarkerSaysSo() {
        var timeline = emptyList<RunTimelineEvent>()
        repeat(RunTimeline.MAX_STEPS + 5) { timeline = RunTimeline.add(timeline, step(it)) }
        assertEquals(RunTimeline.MAX_STEPS, timeline.count { it.kind == RunTimeline.STEP })
        assertEquals(1, timeline.count { it.kind == RunTimeline.STEPS_OMITTED })
        assertEquals(RunTimeline.MAX_STEPS + 1, timeline.size)
    }

    @Test fun subagentUpdatesHaveTheirOwnCapAndDoNotUseUpTheSteps() {
        var timeline = emptyList<RunTimelineEvent>()
        repeat(RunTimeline.MAX_SUBAGENT_UPDATES + 1) { timeline = RunTimeline.add(timeline, update(it)) }
        timeline = RunTimeline.add(timeline, step(0))
        assertEquals(RunTimeline.MAX_SUBAGENT_UPDATES, timeline.count { it.kind == RunTimeline.SUBAGENT })
        assertEquals(1, timeline.count { it.kind == RunTimeline.SUBAGENTS_OMITTED })
        assertEquals(1, timeline.count { it.kind == RunTimeline.STEP })
    }

    @Test fun otherEventsAreNeverCapped() {
        var timeline = emptyList<RunTimelineEvent>()
        repeat(500) { timeline = RunTimeline.add(timeline, RunTimelineEvent("waiting", it.toLong())) }
        assertEquals(500, timeline.size)
    }
}
