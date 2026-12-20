package dev.omalauncher.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HardcodedTextTest {
    private val call =
        Regex(
            """(?<![.\w])(BasicText|BracketAction|PrimaryButton|OverlayPanel|PanelTitle|Heading|TextDialog|ConfirmDialog|Button|PlainButton|BlockButton|Confirm|Input|Text|Tag)\(\s*"[A-Za-z]|""" +
                """\bmakeText\([^,]+,\s*"[A-Za-z]|""" +
                """\b(contentDescription|hint|placeholder|subtitle|confirmLabel)\s*=\s*"[A-Za-z]|""" +
                """\b(say|speak)\("[A-Za-z]|\bEntry\("note",\s*"[A-Za-z]|\bnotice\s*=\s*"[A-Za-z]""",
        )

    private val uiErrorText =
        Regex(
            """\b(error|errorMessage)\s*=\s*"[A-Za-z]|\b(error|errorMessage)\s*=[^=]*\?:\s*"[A-Za-z]""",
        )

    private val agentTitleLiteral =
        Regex(
            """\b(?:JobSpec|withAgent)\((?:[^()]|\([^()]*\))*?\btitle\s*=\s*(?:[^\n"]*?(?:\?:|\{)\s*)?"(?!")""" +
                """|\bwithAgent\(\s*[^,()\n]+,\s*"(?!")""" +
                """|\b(?:onAgent|agent)\(\s*"(?!")""",
        )

    private val wireWordTemplate = Regex("""\$\{[^}]*\.(wire|kind)\}""")

    private val englishRunText = Regex("""RunTimelineEvent\("[^"]*",\s*"|\b(summary|skipReason)\s*=\s*"""")

    private val pendingWireWords =
        setOf(
            "ui/home/GestureAction.kt",
        )

    @Test
    fun noErrorTextOrWireWordsInUi() {
        val hits =
            File("src/main/kotlin").walkTopDown()
                .filter { it.extension == "kt" && it.invariantSeparatorsPath.contains("/dev/omalauncher/ui/") }
                .flatMap { file ->
                    val name = file.invariantSeparatorsPath.substringAfter("/dev/omalauncher/")
                    file.readLines().withIndex().filter { (_, line) ->
                        uiErrorText.containsMatchIn(line) || (name !in pendingWireWords && wireWordTemplate.containsMatchIn(line))
                    }.map { (i, line) -> "${file.path}:${i + 1}: ${line.trim()}" }
                }.toList()
        assertTrue(
            "show these as text from res/values/strings_*.xml, not raw errors or wire words (or list the file in pendingWireWords):\n" +
                hits.joinToString("\n"),
            hits.isEmpty(),
        )
    }

    @Test
    fun runRecordsStoreKindsNotText() {
        val file = File("src/main/kotlin/dev/omalauncher/jobs/JobRunner.kt")
        val hits =
            file.readLines().withIndex().filter { (_, line) -> englishRunText.containsMatchIn(line) }
                .map { (i, line) -> "${file.path}:${i + 1}: ${line.trim()}" }
        assertTrue(
            "store a kind and args in the run record and render the sentence in ui/settings/TaskLabels.kt, not text:\n" +
                hits.joinToString("\n"),
            hits.isEmpty(),
        )
    }

    @Test
    fun noLiteralAgentOrTaskTitles() {
        val hits =
            File("src/main/kotlin").walkTopDown().filter { it.extension == "kt" }.flatMap { file ->
                val text = file.readText()
                val lines = text.lines()
                agentTitleLiteral.findAll(text).map { match ->
                    val line = text.substring(0, match.range.first).count { it == '\n' } + 1
                    "${file.path}:$line: ${lines[line - 1].trim()}"
                }.toList()
            }.toList()
        assertTrue(
            "agent window and task titles are shown to the user: take them from res/values/strings_*.xml " +
                "(stringResource or getString, with the name as a format argument), not from a literal:\n" +
                hits.joinToString("\n"),
            hits.isEmpty(),
        )
    }

    @Test
    fun noHardcodedText() {
        val hits =
            File("src/main/kotlin").walkTopDown().filter { it.extension == "kt" }.flatMap { file ->
                file.readLines().withIndex().filter { (_, line) -> call.containsMatchIn(line) }.map { (i, line) -> "${file.path}:${i + 1}: ${line.trim()}" }
            }.toList()
        assertTrue("move these into res/values/strings_*.xml:\n" + hits.joinToString("\n"), hits.isEmpty())
    }
}
