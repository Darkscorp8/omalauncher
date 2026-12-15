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
)

fun LinuxApp.matches(appId: String): Boolean {
    val id = appId.lowercase()
    return this.id.lowercase() == id || wmClass?.lowercase() == id || this.id.substringAfterLast('.').lowercase() == id
}

fun LinuxApp.supportsMime(mime: String): Boolean {
    val clean = mime.substringBefore(';').trim().lowercase()
    if (clean.isEmpty() || clean == "*/*") return mimeTypes.isNotEmpty()
    val type = clean.substringBefore('/')
    return mimeTypes.any { it == clean || it == "$type/*" || it == "*/*" }
}

fun appsForMime(
    apps: List<LinuxApp>,
    mime: String?,
): List<LinuxApp> {
    val clean = mime?.substringBefore(';')?.trim()?.lowercase().orEmpty()
    if (clean.isEmpty() || clean == "*/*") return apps.filter { it.mimeTypes.isNotEmpty() }
    return apps.filter { it.supportsMime(clean) }
}

fun buildExecCommand(
    app: LinuxApp,
    guestPaths: List<String>,
): String {
    if (guestPaths.isEmpty()) return app.exec
    val quotedAll = guestPaths.joinToString(" ") { shellQuote(it) }
    val quotedFirst = shellQuote(guestPaths.first())
    val hasMulti = "%F" in app.rawExec || "%U" in app.rawExec
    val hasSingle = "%f" in app.rawExec || "%u" in app.rawExec
    var cmd =
        app.rawExec
            .replace("%c", shellQuote(app.name))
            .replace(NON_FILE_FIELD_CODE, "")
    cmd =
        when {
            hasMulti -> cmd.replace("%F", quotedAll).replace("%U", quotedAll)
            hasSingle -> cmd.replace("%f", quotedFirst).replace("%u", quotedFirst)
            else -> "$cmd $quotedAll"
        }
    return cmd.replace(MULTI_SPACE, " ").trim()
}

private val FIELD_CODE = Regex("%[fFuUdDnNickvm]")
private val NON_FILE_FIELD_CODE = Regex("%[dDnNikvm]")
private val MULTI_SPACE = Regex("\\s+")

/** A user entry replaces the system one with the same file name (XDG), so a NoDisplay=true file in ~/.local/share/applications hides a package's entry. */
fun loadLinuxApps(proot: Proot): List<LinuxApp> {
    val dirs = listOf(proot.applications, File(proot.rootfs, "usr/share/applications"))
    return dirs
        .flatMap { it.listFiles { f -> f.extension == "desktop" }.orEmpty().toList() }
        .distinctBy { it.name }
        // An entry may be a link to an absolute guest path (AUR packages link from /opt), which the host can't open.
        .mapNotNull { runCatching { parseDesktopEntry(it) }.getOrNull() }
        .distinctBy { it.name }
        .sortedBy { it.name.lowercase() }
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
    val exec = rawExec.replace(FIELD_CODE, "").trim()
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
