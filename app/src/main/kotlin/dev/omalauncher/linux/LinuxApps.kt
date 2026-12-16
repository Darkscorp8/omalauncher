package dev.omalauncher.linux

import java.io.File

data class LinuxApp(
    val name: String,
    val exec: String,
    val terminal: Boolean,
    /** Desktop file id (foot.desktop -> "foot"); GUI apps usually use it as their Wayland app_id. */
    val id: String,
    val wmClass: String?,
    val icon: String? = null,
    val mimeTypes: List<String> = emptyList(),
    val rawExec: String = exec,
    val execArgv: List<String> = emptyList(),
) {
    val schemes: List<String>
        get() = mimeTypes.mapNotNull { if (it.startsWith(SCHEME_PREFIX)) it.removePrefix(SCHEME_PREFIX).takeIf(String::isNotEmpty) else null }

    val hasFileMimeTypes: Boolean
        get() = mimeTypes.any { !it.startsWith(SCHEME_PREFIX) }
}

private const val SCHEME_PREFIX = "x-scheme-handler/"

fun LinuxApp.matches(appId: String): Boolean {
    val id = appId.lowercase()
    return this.id.lowercase() == id || wmClass?.lowercase() == id || this.id.substringAfterLast('.').lowercase() == id
}

fun LinuxApp.supportsMime(mime: String): Boolean {
    val clean = mime.substringBefore(';').trim().lowercase()
    if (clean.isEmpty() || clean == "*/*") return hasFileMimeTypes
    val type = clean.substringBefore('/')
    return mimeTypes.any { !it.startsWith(SCHEME_PREFIX) && (it == clean || it == "$type/*" || it == "*/*") }
}

fun LinuxApp.supportsScheme(scheme: String): Boolean {
    val clean = scheme.trim().lowercase()
    if (clean.isEmpty()) return false
    return "$SCHEME_PREFIX$clean" in mimeTypes
}

fun appsForMime(
    apps: List<LinuxApp>,
    mime: String?,
): List<LinuxApp> {
    val clean = mime?.substringBefore(';')?.trim()?.lowercase().orEmpty()
    if (clean.isEmpty() || clean == "*/*") return apps.filter { it.hasFileMimeTypes }
    return apps.filter { it.supportsMime(clean) }
}

fun appsForScheme(
    apps: List<LinuxApp>,
    scheme: String?,
): List<LinuxApp> {
    val clean = scheme?.trim()?.lowercase().orEmpty()
    if (clean.isEmpty()) return emptyList()
    return apps.filter { it.supportsScheme(clean) }
}

fun parseDesktopExec(rawExec: String): List<String>? {
    val tokens = ArrayList<String>()
    val current = StringBuilder()
    var inToken = false
    var inQuotes = false
    var i = 0
    while (i < rawExec.length) {
        val c = rawExec[i]
        if (inQuotes) {
            when (c) {
                '"' -> inQuotes = false
                '\\' -> {
                    if (i + 1 >= rawExec.length) return null
                    val next = rawExec[i + 1]
                    if (next == '"' || next == '`' || next == '$' || next == '\\') {
                        current.append(next)
                        i++
                    } else {
                        current.append(c)
                    }
                }
                else -> current.append(c)
            }
            inToken = true
        } else {
            when {
                c.isWhitespace() -> {
                    if (inToken) {
                        tokens += current.toString()
                        current.setLength(0)
                        inToken = false
                    }
                }
                c == '"' -> {
                    inQuotes = true
                    inToken = true
                }
                c == '\\' -> {
                    if (i + 1 >= rawExec.length) return null
                    current.append(rawExec[i + 1])
                    i++
                    inToken = true
                }
                else -> {
                    current.append(c)
                    inToken = true
                }
            }
        }
        i++
    }
    if (inQuotes) return null
    if (inToken) tokens += current.toString()
    if (tokens.isEmpty()) return null
    var argPlaceholders = 0
    for (token in tokens) {
        var j = 0
        while (j < token.length) {
            if (token[j] == '%') {
                if (j + 1 >= token.length) return null
                val code = token[j + 1]
                when (code) {
                    '%' -> j += 2
                    'f', 'u' -> {
                        argPlaceholders++
                        j += 2
                    }
                    'F', 'U' -> {
                        if (token != "%$code") return null
                        argPlaceholders++
                        j += 2
                    }
                    'd', 'D', 'n', 'N', 'i', 'c', 'k', 'v', 'm' -> j += 2
                    else -> return null
                }
            } else {
                j++
            }
        }
    }
    if (argPlaceholders > 1) return null
    return tokens
}

fun isValidExternalArgument(
    arg: String,
    isUri: Boolean,
): Boolean {
    if (arg.isEmpty()) return false
    for (c in arg) {
        if (c == '\u0000' || c.code < 0x20 || c.code == 0x7f) return false
    }
    return if (isUri) {
        val colon = arg.indexOf(':')
        colon > 0 && arg.substring(0, colon).all { it.isLetterOrDigit() || it == '+' || it == '-' || it == '.' }
    } else {
        arg.startsWith("/")
    }
}

fun buildExecArgv(
    app: LinuxApp,
    args: List<String>,
    isUri: Boolean = false,
): List<String>? {
    if (args.any { !isValidExternalArgument(it, isUri) }) return null
    val tokens = app.execArgv.ifEmpty { parseDesktopExec(app.rawExec) } ?: return null
    if (args.isNotEmpty() && isShellWrapper(tokens)) return null
    val out = ArrayList<String>(tokens.size + args.size)
    var consumedArgs = false
    for (token in tokens) {
        when (token) {
            "%F", "%U" -> {
                consumedArgs = true
                out += args
            }
            "%f", "%u" -> {
                consumedArgs = true
                if (args.isNotEmpty()) out += args.first()
            }
            "%i" -> {
                if (!app.icon.isNullOrBlank()) {
                    out += "--icon"
                    out += app.icon
                }
            }
            "%d", "%D", "%n", "%N", "%k", "%v", "%m" -> Unit
            else -> {
                var hadArgCode = false
                val expanded = StringBuilder()
                var j = 0
                while (j < token.length) {
                    if (token[j] == '%' && j + 1 < token.length) {
                        val code = token[j + 1]
                        when (code) {
                            '%' -> expanded.append('%')
                            'c' -> expanded.append(app.name)
                            'f', 'u' -> {
                                hadArgCode = true
                                consumedArgs = true
                                if (args.isNotEmpty()) expanded.append(args.first())
                            }
                            'd', 'D', 'n', 'N', 'i', 'k', 'v', 'm' -> Unit
                            else -> return null
                        }
                        j += 2
                    } else {
                        expanded.append(token[j])
                        j++
                    }
                }
                if (!hadArgCode || args.isNotEmpty()) {
                    val value = expanded.toString()
                    if (value.isNotEmpty()) out += value
                }
            }
        }
    }
    if (args.isNotEmpty() && !consumedArgs) out += args
    return out.takeIf { it.isNotEmpty() }
}

private fun isShellWrapper(tokens: List<String>): Boolean {
    val bin = tokens.firstOrNull()?.substringAfterLast('/') ?: return false
    return bin in SHELL_BINS && "-c" in tokens
}

private val SHELL_BINS = setOf("sh", "bash", "dash", "zsh", "ash")

fun buildExecCommand(
    app: LinuxApp,
    guestPaths: List<String>,
): String {
    if (guestPaths.isEmpty()) return app.exec
    val argv = buildExecArgv(app, guestPaths, isUri = false) ?: return ""
    return argv.mapIndexed { index, arg ->
        if (index == 0 && arg.isNotEmpty() && arg.all { it.isLetterOrDigit() || it in "._-" }) arg else shellQuote(arg)
    }.joinToString(" ")
}

private val FIELD_CODE = Regex("%[fFuUdDnNickvm]")
private val MULTI_SPACE = Regex("\\s+")

/** A user entry replaces the system one with the same file name (XDG), so a NoDisplay=true file in ~/.local/share/applications hides a package's entry. */
fun loadLinuxApps(
    rootfs: File,
    applications: File,
): List<LinuxApp> {
    val files =
        listOf(applications, File(rootfs, "usr/share/applications"))
            .flatMap { it.listFiles { f -> f.extension == "desktop" }.orEmpty().toList() }
            .distinctBy { it.name }
    val entries =
        // An entry may be a link to an absolute guest path (AUR packages link from /opt), which the host can't open.
        files.mapNotNull { runCatching { parseDesktopEntry(it) }.getOrNull() }
    return withCliApps(entries, files.mapTo(HashSet()) { it.nameWithoutExtension }, rootfs)
        .distinctBy { it.name }
        .sortedWith(compareBy<LinuxApp>({ it.name.lowercase() }, { it.id.lowercase() }))
}

private fun parseDesktopEntry(file: File): LinuxApp? {
    var inEntry = false
    val fields = mutableMapOf<String, String>()
    file.forEachLine { raw ->
        val line = raw.trim()
        if (line.startsWith("[")) {
            inEntry = line == "[Desktop Entry]"
        } else if (inEntry && '=' in line) {
            val key = line.substringBefore('=')
            fields.putIfAbsent(key, line.substringAfter('='))
        }
    }
    if (fields["Type"] != "Application") return null
    if (fields["NoDisplay"] == "true" || fields["Hidden"] == "true") return null
    val name = fields["Name"] ?: return null
    val rawExec = fields["Exec"]?.trim() ?: return null
    val execArgv = parseDesktopExec(rawExec) ?: return null
    val exec = rawExec.replace(FIELD_CODE, "").replace(MULTI_SPACE, " ").trim()
    val mimeTypes =
        fields["MimeType"]
            ?.split(';')
            ?.map { it.trim().lowercase() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()
    return LinuxApp(
        name = name,
        exec = exec,
        terminal = fields["Terminal"] == "true",
        id = file.nameWithoutExtension,
        wmClass = fields["StartupWMClass"],
        icon = fields["Icon"],
        mimeTypes = mimeTypes,
        rawExec = rawExec,
        execArgv = execArgv,
    )
}

private val ICON_SIZES = listOf("256x256", "192x192", "128x128", "96x96", "72x72", "64x64", "48x48")

fun resolveLinuxIcon(
    rootfs: File,
    icon: String,
): File? {
    if (icon.startsWith("/")) return File(rootfs, icon.removePrefix("/")).takeIf { it.isFile && it.extension in ICON_TYPES }
    val candidates =
        ICON_SIZES.map { "usr/share/icons/hicolor/$it/apps/$icon.png" } +
            "usr/share/pixmaps/$icon.png" +
            "root/.local/share/icons/hicolor/256x256/apps/$icon.png" +
            "usr/share/icons/hicolor/scalable/apps/$icon.svg" +
            "usr/share/pixmaps/$icon.svg" +
            "root/.local/share/icons/hicolor/scalable/apps/$icon.svg"
    return candidates.map { File(rootfs, it) }.firstOrNull { it.isFile }
}

private val ICON_TYPES = setOf("png", "svg")
