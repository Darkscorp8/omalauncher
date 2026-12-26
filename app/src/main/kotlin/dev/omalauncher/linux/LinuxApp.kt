package dev.omalauncher.linux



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

fun LinuxApp.matches(appId: String): Boolean {
    val id = appId.lowercase()
    return this.id.lowercase() == id || wmClass?.lowercase() == id || this.id.substringAfterLast('.').lowercase() == id
}
