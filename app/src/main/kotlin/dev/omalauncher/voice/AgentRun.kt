package dev.omalauncher.voice

import android.util.Log
import dev.omalauncher.linux.killTree
import java.util.concurrent.Executor

class AgentRun private constructor(
    val link: AgentLink,
    private val process: Process,
    private val writer: Executor,
    private val dispatch: (() -> Unit) -> Unit,
    private val onEvents: (List<LinkEvent>) -> Unit,
    private val onErrorLine: (String) -> Unit,
    private val onExit: (Int) -> Unit,
    private val onTrace: (Char, String) -> Unit,
    private val kill: (Process) -> Unit,
    private val stopExecutor: Executor,
) {
    @Volatile
    private var stopped = false

    @Volatile
    private var exited = false

    val isAlive: Boolean
        get() = !stopped && !exited && process.isAlive

    fun prompt(text: String) = link.prompt(text)

    fun cancel() = link.cancel()

    fun answer(
        id: String,
        allow: Boolean,
        always: Boolean = false,
        instead: String? = null,
    ): Boolean = link.answer(id, allow, always, instead)

    fun answerQuestion(
        id: String,
        answer: String?,
    ) = link.answerQuestion(id, answer)

    fun stop() {
        if (stopped) return
        stopped = true
        stopExecutor.execute { kill(process) }
    }

    private fun writeLine(line: String) {
        if (stopped) return
        writer.execute {
            if (stopped) return@execute
            onTrace('>', line)
            runCatching {
                process.outputStream.write((line + "\n").toByteArray())
                process.outputStream.flush()
            }.onFailure { Log.w(TAG, "couldn't write to the agent", it) }
        }
    }

    private fun begin(resume: String?) {
        val opening = link.open(resume)
        // Stopping the agent closes its pipes under these readers: that ends them, it isn't an error.
        Thread({
            runCatching {
                process.inputStream.bufferedReader().forEachLine { line ->
                    onTrace('<', line)
                    dispatch {
                        if (!stopped) {
                            runCatching { onEvents(link.read(line)) }.onFailure { Log.w(TAG, "couldn't handle the agent's line", it) }
                        }
                    }
                }
            }
            val code = runCatching { process.waitFor() }.getOrDefault(-1)
            dispatch {
                if (!stopped) {
                    exited = true
                    onExit(code)
                }
            }
        }, "agent-run-read").apply { isDaemon = true }.start()
        Thread({
            runCatching {
                process.errorStream.bufferedReader().forEachLine { line ->
                    onTrace('!', line)
                    dispatch {
                        if (!stopped) onErrorLine(line)
                    }
                }
            }
        }, "agent-run-err").apply { isDaemon = true }.start()
        if (opening.isNotEmpty()) {
            onEvents(opening)
        }
    }

    companion object {
        private const val TAG = "AgentRun"

        fun start(
            linkFactory: ((String) -> Unit) -> AgentLink,
            resume: String?,
            startProcess: (String) -> Process,
            writer: Executor,
            dispatch: (() -> Unit) -> Unit,
            onEvents: (List<LinkEvent>) -> Unit,
            onErrorLine: (String) -> Unit = {},
            onExit: (Int) -> Unit = {},
            onTrace: (Char, String) -> Unit = { _, _ -> },
            kill: (Process) -> Unit = ::killTree,
            stopExecutor: Executor = writer,
        ): AgentRun {
            var ref: AgentRun? = null
            val link = linkFactory { line -> ref?.writeLine(line) }
            val process = startProcess(link.command(resume))
            val run =
                AgentRun(
                    link = link,
                    process = process,
                    writer = writer,
                    dispatch = dispatch,
                    onEvents = onEvents,
                    onErrorLine = onErrorLine,
                    onExit = onExit,
                    onTrace = onTrace,
                    kill = kill,
                    stopExecutor = stopExecutor,
                )
            ref = run
            run.begin(resume)
            return run
        }
    }
}
