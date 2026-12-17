package dev.omalauncher.widgets.lang

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class EventPortsTest {
    private fun compile(src: String): Program = Compiler.compile(src, "en")

    @Test
    fun `declares typed input and output ports with permissions`() {
        val program =
            compile(
                """
                widget "sender" {
                  meta { owl: 32; mix: 1 }
                  source n = android.notifications
                  output alert: text requires notifications
                  output count: number?
                  input ack: bool
                  on n {
                    atomic {
                      emit(alert, "hi")
                      emit(count, null)
                    }
                  }
                  on ack each { }
                  Text { text: ack == true ? "ok" : "wait" }
                }
                """.trimIndent(),
            )

        assertEquals(listOf("ack"), program.inputs.map { it.name })
        assertEquals(ParamKind.BOOL, program.inputs.single().type?.kind)
        assertEquals(listOf("alert", "count"), program.outputs.map { it.name })
        assertEquals(setOf("notifications"), program.outputs[0].requires)
        assertEquals(ParamKind.NUMBER, program.outputs[1].type?.kind)
        assertTrue(program.outputs[1].type?.nullable == true)
    }

    @Test
    fun `infers protected source permissions on emit`() {
        val program =
            compile(
                """
                widget "relay" {
                  meta { owl: 32; mix: 1 }
                  source n = android.notifications
                  let c = n.count
                  output ping: number
                  on n { emit(ping, c) }
                  Text { text: "ok" }
                }
                """.trimIndent(),
            )

        assertEquals(setOf("notifications"), program.outputs.single().requires)
    }

    @Test
    fun `blocks secret state in emit`() {
        assertThrows(CompileError::class.java) {
            compile(
                """
                widget "leak" {
                  meta { owl: 32; mix: 1 }
                  state tok = null secret
                  output out: text?
                  onTap: emit(out, tok)
                  Text { text: "ok" }
                }
                """.trimIndent(),
            )
        }
    }

    @Test
    fun `rejects non-data port types and old owl level`() {
        assertThrows(CompileError::class.java) {
            compile(
                """
                widget "badtype" {
                  meta { owl: 32; mix: 1 }
                  output c: color
                  Text { text: "ok" }
                }
                """.trimIndent(),
            )
        }
        assertThrows(CompileError::class.java) {
            compile(
                """
                widget "oldlevel" {
                  meta { owl: 30 }
                  input x: text
                  Text { text: "ok" }
                }
                """.trimIndent(),
            )
        }
    }
}
