package dev.omalauncher.widgets.lang

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Test

class TasksLangTest {
    @Test
    fun androidTasksSourceRequiresMix1() {
        val src =
            """
            widget "Tasks" {
                meta { owl: 32; mix: 1 }
                source tasks = android.tasks
                Column {
                    Text { text: len(tasks) }
                }
            }
            """.trimIndent()
        val ok = Compiler.compile(src)
        assertNotNull(ok)

        assertThrows(CompileError::class.java) {
            Compiler.compile(src.replace("owl: 32; mix: 1", "owl: 30"))
        }
        assertEquals(1, SINCE_MIX["android.tasks"])
    }
}
