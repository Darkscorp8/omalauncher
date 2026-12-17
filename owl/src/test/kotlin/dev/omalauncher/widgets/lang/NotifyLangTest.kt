package dev.omalauncher.widgets.lang

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NotifyLangTest {
    @Test
    fun legacyNotifyWorksAtLevel1() {
        val p =
            Compiler.compile(
                """
                widget "n" {
                  Column {
                    Text { text: "a"; onTap: notify("hello") }
                    Text { text: "b"; onTap: notify("hello", "world") }
                  }
                }
                """.trimIndent(),
            )
        assertEquals(1, p.level)
    }

    @Test
    fun objectNotifyCancelAndTriggerRequireMix1() {
        val src =
            """
            widget "n" {
              meta { owl: 30 }
              state res = null
              Column {
                Text { text: "go"; onTap: res = notify({ id: "dl", title: "DL", mode: "both", progress: 45, data: { speed: 10 } }) }
              }
            }
            """.trimIndent()
        val err = runCatching { Compiler.compile(src) }.exceptionOrNull()
        assertTrue(err is CompileError)

        val okSrc =
            """
            widget "n" {
              meta { owl: 32; mix: 1 }
              state res = null
              state last = null
              on notify each { last = value }
              Column {
                Text { text: "go"; onTap: res = notify({ id: "dl", title: "DL", mode: "both", progress: 45, data: { speed: 10 } }) }
                Text { text: "stop"; onTap: res = notifyCancel("dl") }
              }
            }
            """.trimIndent()
        val p = Compiler.compile(okSrc)
        assertEquals(1, p.mix)
        assertTrue(p.triggers.any { it.notify })
    }

    @Test
    fun secretStateCannotBePassedIntoNotifyData() {
        val src =
            """
            widget "n" {
              meta { owl: 32; mix: 1 }
              state tok = "abc" secret
              Column {
                Text { text: "go"; onTap: notify({ title: "Hi", data: { t: tok } }) }
              }
            }
            """.trimIndent()
        val err = runCatching { Compiler.compile(src) }.exceptionOrNull()
        assertTrue(err is CompileError)
    }
}
