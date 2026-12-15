package dev.omalauncher.linux

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class McpConnector(
    private val guestHome: File,
    private val installedBins: () -> Set<String>,
) {
    fun connectInstalled(): List<String> {
        val bins = installedBins()
        val connected = ArrayList<String>()
        if ("claude" in bins && connectClaude()) connected += "claude"
        if ("codex" in bins && connectCodex()) connected += "codex"
        if ("opencode" in bins && connectOpencode()) connected += "opencode"
        return connected
    }

    fun connectClaude(): Boolean {
        val file = File(guestHome, ".claude.json")
        val root = runCatching { if (file.isFile) JSONObject(file.readText()) else JSONObject() }.getOrElse { JSONObject() }
        val servers = root.optJSONObject("mcpServers") ?: JSONObject().also { root.put("mcpServers", it) }
        servers.put(
            SERVER_NAME,
            JSONObject()
                .put("type", "stdio")
                .put("command", "omalauncher")
                .put("args", JSONArray().put("mcp")),
        )
        file.parentFile?.mkdirs()
        file.writeText(root.toString(2) + "\n")
        return true
    }

    fun connectCodex(): Boolean {
        val file = File(guestHome, ".codex/config.toml")
        file.parentFile?.mkdirs()
        val existing = if (file.isFile) file.readText() else ""
        val header = "[mcp_servers.$SERVER_NAME]"
        val block =
            """
            $header
            command = "omalauncher"
            args = ["mcp"]
            """.trimIndent()
        val updated =
            if (header in existing) {
                existing.replace(Regex("""\[mcp_servers\.omalauncher\][^\[]*""", RegexOption.DOT_MATCHES_ALL), block + "\n\n")
            } else {
                (existing.trimEnd() + "\n\n" + block + "\n").trimStart()
            }
        file.writeText(updated)
        return true
    }

    fun connectOpencode(): Boolean {
        val file = File(guestHome, ".config/opencode/opencode.json")
        val root = runCatching { if (file.isFile) JSONObject(file.readText()) else JSONObject() }.getOrElse { JSONObject() }
        val mcp = root.optJSONObject("mcp") ?: JSONObject().also { root.put("mcp", it) }
        val servers = mcp.optJSONObject("servers") ?: JSONObject().also { mcp.put("servers", it) }
        servers.put(
            SERVER_NAME,
            JSONObject()
                .put("type", "local")
                .put("command", JSONArray().put("omalauncher").put("mcp")),
        )
        file.parentFile?.mkdirs()
        file.writeText(root.toString(2) + "\n")
        return true
    }

    companion object {
        const val SERVER_NAME = "omalauncher"
    }
}
