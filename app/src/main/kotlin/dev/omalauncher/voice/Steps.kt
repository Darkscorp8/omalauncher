package dev.omalauncher.voice

import org.json.JSONArray
import org.json.JSONObject

data class Act(
    val verb: Verb,
    val what: String = "",
) {
    enum class Verb { Run, Read, Write, Edit, Delete, Search, SearchWeb, Subtask, Plan, Tool }
}

object Steps {
    fun label(
        name: String,
        input: JSONObject,
    ): Act =
        when (name) {
            "Bash" -> Act(Act.Verb.Run, input.optString("description").ifEmpty { input.optString("command") }.take(60))
            "Read" -> Act(Act.Verb.Read, fileName(input.optString("file_path")))
            "Write" -> Act(Act.Verb.Write, fileName(input.optString("file_path")))
            "Edit", "NotebookEdit" -> Act(Act.Verb.Edit, fileName(input.optString("file_path")))
            "Glob", "Grep" -> Act(Act.Verb.Search, input.optString("pattern").take(50))
            "WebSearch" -> Act(Act.Verb.SearchWeb, input.optString("query").take(50))
            "WebFetch" -> Act(Act.Verb.Read, input.optString("url").substringAfter("://").substringBefore('/'))
            "Agent", "Task" -> Act(Act.Verb.Subtask, input.optString("description").take(50))
            "TodoWrite" -> Act(Act.Verb.Plan)
            else -> Act(Act.Verb.Tool, name.lowercase())
        }

    /** Hermes names an edit only in its diffs. */
    fun acpPaths(u: JSONObject): List<String> {
        val raw = u.optJSONObject("rawInput") ?: JSONObject()
        val locations = u.optJSONArray("locations")?.objects()?.mapNotNull { it.optString("path").takeIf(String::isNotEmpty) } ?: emptyList()
        val diffs = u.optJSONArray("content")?.objects()?.filter { it.optString("type") == "diff" }?.mapNotNull { it.optString("path").takeIf(String::isNotEmpty) } ?: emptyList()
        return locations + listOf("path", "file_path", "target_file", "target_directory").mapNotNull { k -> raw.optString(k).takeIf(String::isNotEmpty) } + diffs
    }

    fun acpLabel(u: JSONObject): Act {
        val grok = u.optJSONObject("_meta")?.optJSONObject("x.ai/tool")
        val kind = u.optString("kind").ifEmpty { grok?.optString("kind").orEmpty() }
        val title = u.optString("title").trim()
        val raw = u.optJSONObject("rawInput") ?: JSONObject()
        val path = acpPaths(u).firstOrNull()
        return when {
            grok != null && kind == "execute" -> Act(Act.Verb.Run, raw.firstString("description", "command").ifEmpty { title }.take(60))
            grok != null && kind == "search" && raw.optString("pattern").isNotEmpty() -> Act(Act.Verb.Search, raw.optString("pattern").take(50))
            grok != null && kind == "list" && path != null -> Act(Act.Verb.Read, fileName(path))
            // omp's title is the command as typed: "$ ls".
            kind == "execute" -> Act(Act.Verb.Run, raw.optString("description").ifEmpty { commandTitle(title.removePrefix("$ "), raw.optString("command")) }.take(60))
            kind.isEmpty() && raw.optString("command").isNotEmpty() -> Act(Act.Verb.Run, raw.optString("command").take(60))
            kind in setOf("read", "edit", "delete") && path != null ->
                Act(mapOf("read" to Act.Verb.Read, "edit" to Act.Verb.Edit, "delete" to Act.Verb.Delete).getValue(kind), fileName(path))
            else -> Act(Act.Verb.Tool, title.ifEmpty { kind }.take(60))
        }
    }

    /** Kimi titles a command's permission request with the tool's name. */
    private fun commandTitle(
        title: String,
        command: String,
    ) = if (title.isEmpty() || (command.isNotEmpty() && ' ' !in title && !command.startsWith(title))) command else title

    fun acpText(u: JSONObject): String =
        u
            .optJSONArray("content")
            ?.objects()
            .orEmpty()
            .mapNotNull { it.optJSONObject("content")?.optString("text")?.takeIf(String::isNotBlank) }
            .joinToString("\n")

    fun acpDetail(u: JSONObject): String {
        val raw = u.optJSONObject("rawInput") ?: JSONObject()
        val title = u.optString("title").trim().takeIf { it.length > 60 }.orEmpty()
        return raw
            .firstString("command", "path", "file_path", "url")
            .ifEmpty { acpPaths(u).firstOrNull().orEmpty() }
            .ifEmpty { listOf(title, acpText(u)).filter { it.isNotEmpty() }.joinToString("\n") }
    }

    private val KINDS = setOf("read", "list", "edit", "delete", "move", "search", "fetch")

    fun acpAlwaysKey(u: JSONObject): String? {
        val grok = u.optJSONObject("_meta")?.optJSONObject("x.ai/tool")
        val kind = u.optString("kind").ifEmpty { grok?.optString("kind").orEmpty() }
        val command = u.optJSONObject("rawInput")?.optString("command").orEmpty()
        val tool = u.optJSONObject("_meta")?.optString("toolName").orEmpty()
        return when {
            kind == "execute" || (kind.isEmpty() && command.isNotEmpty()) -> commandKey(command).takeIf { programs(command).isNotEmpty() }
            kind in KINDS -> "acp:$kind"
            tool.isNotEmpty() && command.isEmpty() -> "acp:tool:$tool"
            else -> null
        }
    }

    fun programs(command: String): Set<String> = simplePrograms(command) ?: emptySet()

    fun commandKey(command: String): String {
        val programs = simplePrograms(command)
        return if (programs.isNullOrEmpty()) EXACT_COMMAND + command.trim() else ANY_ARGUMENTS + programs.sorted().joinToString(" ")
    }

    fun alwaysKey(
        name: String,
        command: String,
    ) = if (name == "Bash") commandKey(command) else name

    fun covered(
        key: String?,
        always: Set<String>,
    ): Boolean {
        if (key == null) return false
        if (!key.startsWith(ANY_ARGUMENTS)) return key in always
        val allowed =
            always
                .filter { it.startsWith(ANY_ARGUMENTS) }
                .flatMap { it.removePrefix(ANY_ARGUMENTS).split(' ') }
                .filterNot { it in RUNS_OTHERS || it in SHELL_WORDS }
                .toSet()
        val progs = key.removePrefix(ANY_ARGUMENTS).split(' ').filter { it.isNotEmpty() }.toSet()
        return progs.isNotEmpty() && allowed.containsAll(progs)
    }

    private fun simplePrograms(command: String): Set<String>? {
        if (command.contains("<<")) return null
        val programs = LinkedHashSet<String>()
        for (part in command.split(SEGMENT_BREAKS)) {
            val words = part.trim().split(WHITESPACE).filter { it.isNotEmpty() }.dropWhile { ASSIGNMENT.containsMatchIn(it) }
            val first = words.firstOrNull() ?: continue
            if (first in SHELL_WORDS || first.first() in GROUPING) return null
            if (QUOTES.any { quote -> first.count { it == quote } % 2 != 0 }) return null
            val program = first.trimEnd(')').filterNot { it in QUOTING }
            if (program.isEmpty() || program.any { it in EXPANDING } || program.substringAfterLast('/') in RUNS_OTHERS) return null
            programs += program
        }
        return programs
    }

    const val ANY_ARGUMENTS = "Bash:"
    const val EXACT_COMMAND = "Bash="

    private val SEGMENT_BREAKS = Regex("&&|\\|\\||[;|&\\n]|\\$\\(|[<>]\\(|`")
    private val WHITESPACE = Regex("\\s+")
    private val ASSIGNMENT = Regex("^\\w+=")
    private const val GROUPING = "({)}!["
    private const val QUOTING = "\"'\\"
    private const val QUOTES = "\"'"
    private const val EXPANDING = "$*?~[{"

    private val SHELL_WORDS =
        setOf("if", "then", "else", "elif", "fi", "for", "while", "until", "do", "done", "case", "esac", "select", "function", "coproc", "time", "[[", "]]")

    private val RUNS_OTHERS =
        setOf(
            "env", "xargs", "sudo", "doas", "su", "nice", "ionice", "nohup", "timeout", "command", "builtin", "exec", "eval",
            "source", ".", "sh", "bash", "zsh", "dash", "ksh", "fish", "busybox", "setsid", "stdbuf", "chroot", "proot",
            "flock", "watch", "parallel", "ssh", "find", "python", "python3", "perl", "ruby", "node", "awk", "gawk",
            "script", "strace", "unbuffer", "trap",
        )
}

fun isImage(path: String?) = path != null && Regex("\\.(png|jpe?g|webp|gif)$", RegexOption.IGNORE_CASE).containsMatchIn(path)

internal fun fileName(path: String) = path.trimEnd('/').substringAfterLast('/').ifEmpty { path }

internal fun JSONObject.firstString(vararg keys: String) = keys.firstNotNullOfOrNull { k -> optString(k).takeIf { it.isNotEmpty() } } ?: ""

internal fun json(vararg fields: Pair<String, Any?>) = JSONObject().apply { for ((k, v) in fields) put(k, v) }

internal fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }
