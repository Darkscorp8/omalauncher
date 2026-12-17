package dev.omalauncher.voice

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

class AgentRunTest {
    private class FakeProcess(
        stdout: String,
        stderr: String = "",
        private val exitCode: Int = 0,
    ) : Process() {
        val written = ByteArrayOutputStream()
        private val inStream = ByteArrayInputStream(stdout.toByteArray())
        private val errStream = ByteArrayInputStream(stderr.toByteArray())
        var alive = true
        var destroyed = false

        override fun getOutputStream(): OutputStream = written

        override fun getInputStream(): InputStream = inStream

        override fun getErrorStream(): InputStream = errStream

        override fun waitFor(): Int {
            alive = false
            return exitCode
        }

        override fun exitValue(): Int = exitCode

        override fun destroy() {
            alive = false
            destroyed = true
        }

        override fun isAlive(): Boolean = alive
    }

    private class FakeLink(
        write: (String) -> Unit,
    ) : AgentLink(write) {
        override fun command(resume: String?) = "fake-agent" + (resume?.let { " --resume $it" } ?: "")

        override fun open(resume: String?) = listOf(LinkEvent.Ready)

        override fun prompt(text: String) = write("prompt:$text")

        override fun cancel() = write("cancel")

        override fun answer(
            id: String,
            allow: Boolean,
            always: Boolean,
            instead: String?,
        ): Boolean {
            write("answer:$id:$allow:$always:${instead.orEmpty()}")
            return true
        }

        override fun read(ev: JSONObject): List<LinkEvent> =
            when {
                ev.has("text") -> listOf(LinkEvent.Text(ev.getString("text")))
                ev.optBoolean("done") -> listOf(LinkEvent.Done())
                else -> emptyList()
            }
    }

    @Test
    fun streamsEventsErrorsAndWritesPrompts() {
        val process = FakeProcess("{\"text\":\"hello\"}\n{\"done\":true}\n", stderr = "warn\n", exitCode = 7)
        val events = Collections.synchronizedList(mutableListOf<LinkEvent>())
        val errors = Collections.synchronizedList(mutableListOf<String>())
        val errorLatch = CountDownLatch(1)
        val exitLatch = CountDownLatch(1)
        var exitCode = -1
        val direct = Executor { it.run() }

        val run =
            AgentRun.start(
                linkFactory = ::FakeLink,
                resume = "s1",
                startProcess = { cmd ->
                    assertEquals("fake-agent --resume s1", cmd)
                    process
                },
                writer = direct,
                dispatch = { it() },
                onEvents = { events += it },
                onErrorLine = {
                    errors += it
                    errorLatch.countDown()
                },
                onExit = { code ->
                    exitCode = code
                    exitLatch.countDown()
                },
                kill = { it.destroy() },
            )

        assertTrue(exitLatch.await(5, TimeUnit.SECONDS))
        assertTrue(errorLatch.await(5, TimeUnit.SECONDS))
        assertEquals(7, exitCode)
        assertEquals(listOf(LinkEvent.Ready, LinkEvent.Text("hello"), LinkEvent.Done()), events)
        assertEquals(listOf("warn"), errors)

        run.prompt("hi")
        run.answer("a1", allow = true, always = false, instead = null)
        run.cancel()
        assertEquals("prompt:hi\nanswer:a1:true:false:\ncancel\n", process.written.toString())
        assertFalse(run.isAlive)
    }

    @Test
    fun stopKillsProcessAndSuppressesFurtherCallbacks() {
        val process = FakeProcess("")
        val direct = Executor { it.run() }
        var killed = false
        val run =
            AgentRun.start(
                linkFactory = ::FakeLink,
                resume = null,
                startProcess = { process },
                writer = direct,
                dispatch = { it() },
                onEvents = {},
                kill = {
                    killed = true
                    it.destroy()
                },
            )
        run.stop()
        assertTrue(killed)
        assertTrue(process.destroyed)
        assertFalse(run.isAlive)
    }
}
