package dev.omalauncher.widgets.lang

import java.io.File

class ResolvedModule(
    val name: String,
    val path: String,
    val text: String,
    val digest: String = sha256Hex(text.toByteArray()),
    val fromLauncher: Boolean = false,
)

fun interface ModuleResolver {
    fun resolve(name: String): ResolvedModule?

    companion object {
        fun validateName(name: String): String? {
            if (name.isBlank()) return "module name can't be empty"
            if (name.contains("://") || name.contains(':')) return "module name can't be a URL or drive path ('$name')"
            if (name.startsWith('/') || name.startsWith('\\') || name.contains('\\')) return "module name '$name' must be a relative path inside components/"
            val parts = name.split('/')
            if (parts.any { it.isEmpty() || it == "." || it == ".." }) return "module name '$name' can't contain '.', '..' or empty segments"
            return null
        }
    }
}

class FileModuleResolver(
    private val root: File,
    private val readBytes: (File) -> ByteArray = File::readBytes,
) : ModuleResolver {
    override fun resolve(name: String): ResolvedModule? {
        if (ModuleResolver.validateName(name) != null) return null
        val rel = if (name.endsWith(".owl")) name else "$name.owl"
        val candidate = File(root, rel)
        if (!candidate.isFile) return null
        val rootCanonical = runCatching { root.canonicalFile }.getOrNull() ?: return null
        val fileCanonical = runCatching { candidate.canonicalFile }.getOrNull() ?: return null
        val rootPath = rootCanonical.toPath().normalize()
        val filePath = fileCanonical.toPath().normalize()
        if (!filePath.startsWith(rootPath) || filePath == rootPath) return null
        val bytes = runCatching { readBytes(candidate) }.getOrNull() ?: return null
        return ResolvedModule(name, "components/$rel", String(bytes), sha256Hex(bytes))
    }
}
