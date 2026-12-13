package dev.omalauncher.linux

import dev.omalauncher.system.WorkPriority
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class GuestShellTest {
    private val started = AtomicInteger(0)
    private val starts = LinkedBlockingQueue<FakeProcess>()
    private val kills = AtomicInteger(0)

    private fun shell() =
        GuestShell(
            start = {
                started.incrementAndGet()
                FakeProcess().also { starts.put(it) }
            },
            kill = { process ->
                kills.incrementAndGet()
                (process as FakeProcess).end()
            },
        )

    private suspend fun nextStart(): FakeProcess =
        withContext(Dispatchers.IO) {
            starts.poll(BOUND_SECONDS, TimeUnit.SECONDS) ?: throw AssertionError("the shell was never started")
        }

    @Test fun aCancelledStalledCommandKillsItsShellAndTheNextCommandGetsANewOne() =
        runBlocking {
            val shell = shell()
            withTimeout(TEST_MS) {
                val stalled = launch { shell.run("sleep 999") }
                nextStart().nextCommand()
                stalled.cancelAndJoin()
                assertEquals(1, kills.get())
                val next = async { shell.run("echo hi") }
                nextStart().answer("hi")
                assertEquals("hi", next.await().out)
                assertEquals(2, started.get())
            }
        }

    @Test fun aCancelledStalledCommandFreesItsSlotAndItsShellInAPool() =
        runBlocking {
            val shell = shell()
            val pool = ShellPool(size = 1, reserved = 0, newShell = { shell })
            withTimeout(TEST_MS) {
                val stalled = launch { pool.run("sleep 999", WorkPriority.INTERACTIVE) }
                nextStart().nextCommand()
                stalled.cancelAndJoin()
                val next = async { pool.run("echo hi", WorkPriority.INTERACTIVE) }
                nextStart().answer("hi")
                assertEquals("hi", next.await().out)
                assertEquals(0, pool.stats().active)
                assertEquals(1, kills.get())
            }
        }

    @Test fun aShellThatDiesIsRestartedAndTheCommandRunsAgain() =
        runBlocking {
            val shell = shell()
            withTimeout(TEST_MS) {
                val run = async { shell.run("echo hi") }
                nextStart().dieAfterCommand()
                nextStart().answer("hi")
                assertEquals("hi", run.await().out)
                assertEquals(1, kills.get())
            }
        }

    @Test fun aShellThatDiesDuringACommandWithoutRetryFailsIt() =
        runBlocking {
            val shell = shell()
            withTimeout(TEST_MS) {
                supervisorScope {
                    val run = async { shell.run("rm -rf x", retry = false) }
                    nextStart().dieAfterCommand()
                    val failure = runCatching { run.await() }.exceptionOrNull()
                    assertEquals("guest shell exited", failure?.message)
                    assertEquals(1, started.get())
                }
            }
        }

    @Test fun aCommandWithSideEffectsRunsToItsEndWhenTheCallerIsCancelled() =
        runBlocking {
            val shell = shell()
            withTimeout(TEST_MS) {
                val caller = launch { shell.run("cp a b", interruptible = false) }
                val process = nextStart()
                val command = process.nextCommand()
                caller.cancel()
                process.reply(command, "copied")
                caller.join()
                assertEquals(0, kills.get())
                assertTrue(process.isAlive)
                val next = async { shell.run("echo next") }
                process.answer("next")
                assertEquals("next", next.await().out)
                assertEquals(1, started.get())
            }
        }

    private class FakeProcess : Process() {
        private val commands = LinkedBlockingQueue<String>()
        private val output = Pipe()
        @Volatile private var alive = true

        override fun getOutputStream(): OutputStream =
            object : OutputStream() {
                private val line = ByteArrayOutputStream()

                override fun write(b: Int) {
                    if (b == '\n'.code) {
                        commands.put(String(line.toByteArray(), Charsets.UTF_8))
                        line.reset()
                    } else {
                        line.write(b)
                    }
                }
            }

        override fun getInputStream(): InputStream = output

        override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))

        override fun waitFor(): Int = 0

        override fun exitValue(): Int = 0

        override fun destroy() = end()

        override fun isAlive(): Boolean = alive

        fun end() {
            alive = false
            output.end()
        }

        suspend fun nextCommand(): String =
            withContext(Dispatchers.IO) {
                fun next() = commands.poll(BOUND_SECONDS, TimeUnit.SECONDS) ?: throw AssertionError("the shell received no command")
                var line = next()
                while (line.startsWith("__err=")) line = next()
                line
            }

        fun reply(
            command: String,
            out: String,
            code: Int = 0,
        ) {
            val marker = MARKER.find(command)?.value ?: throw AssertionError("no marker in $command")
            output.write("$out\n$marker $code\n$marker\n")
        }

        suspend fun answer(
            out: String,
            code: Int = 0,
        ) = reply(nextCommand(), out, code)

        suspend fun dieAfterCommand() {
            nextCommand()
            end()
        }
    }

    private class Pipe : InputStream() {
        private val chunks = LinkedBlockingQueue<ByteArray>()
        private var current = ByteArray(0)
        private var pos = 0
        private var ended = false

        fun write(text: String) {
            chunks.put(text.toByteArray(Charsets.UTF_8))
        }

        fun end() {
            chunks.put(END)
        }

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) == -1) -1 else one[0].toInt() and 0xff
        }

        override fun read(
            b: ByteArray,
            off: Int,
            len: Int,
        ): Int {
            if (ended) return -1
            while (pos >= current.size) {
                current = chunks.poll(BOUND_SECONDS, TimeUnit.SECONDS) ?: throw IOException("the fake shell sent nothing")
                pos = 0
                if (current === END) {
                    ended = true
                    return -1
                }
            }
            val n = minOf(len, current.size - pos)
            current.copyInto(b, off, pos, pos + n)
            pos += n
            return n
        }

        private companion object {
            val END = ByteArray(0)
        }
    }

    private companion object {
        const val TEST_MS = 10_000L
        const val BOUND_SECONDS = 5L
        val MARKER = Regex("__omarchy_done_\\d+__")
    }
}
