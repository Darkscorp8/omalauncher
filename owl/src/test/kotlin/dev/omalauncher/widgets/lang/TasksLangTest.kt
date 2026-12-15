package dev.omalauncher.widgets.lang

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Test

class TasksLangTest {
    @Test
    fun androidTasksSourceRequiresLevel31() {
        val src =
            """
            widget "Tasks" {
                meta { owl: 31 }
                source tasks = android.tasks
                Column {
                    Text { text: len(tasks) }
                }
            }
            """.trimIndent()
        val ok = Compiler.compile(src)
        assertNotNull(ok)

        assertThrows(CompileError::class.java) {
            Compiler.compile(src.replace("owl: 31", "owl: 30"))
        }
        assertEquals(31, SINCE["android.tasks"])
    }
}
