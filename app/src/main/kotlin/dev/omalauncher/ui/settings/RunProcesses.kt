package dev.omalauncher.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import dev.omalauncher.Runtime
import dev.omalauncher.jobs.RunRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal data class RunProcesses(
    val rows: List<ProcessRow>,
    val endedWithRun: Boolean,
) {
    companion object {
        val NONE = RunProcesses(rows = emptyList(), endedWithRun = false)
    }
}

@Composable
internal fun rememberRunProcesses(
    runtime: Runtime,
    rec: RunRecord,
    watch: Boolean,
): RunProcesses {
    val sawLive = remember(rec.runId) { mutableStateOf(false) }
    val active = rec.status.isActive
    return produceState(RunProcesses.NONE, rec.runId, rec.terminalSessionId, active, watch) {
        while (true) {
            val rows =
                withContext(Dispatchers.IO) {
                    val reading = readProcesses(runtime.proot.guestProcesses)
                    forRun(rec.runId, rec.terminalSessionId, reading.snapshot)
                        .flatMap { group -> processRows(group, reading.uptimeTicks, reading.ticksPerSecond) }
                }
            if (rows.isNotEmpty()) sawLive.value = true
            value = RunProcesses(rows, endedWithRun = sawLive.value && rows.isEmpty() && !active)
            if (!watch || (!active && rows.isEmpty())) break
            delay(PROCESS_REFRESH_MS)
        }
    }.value
}
