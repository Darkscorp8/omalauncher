package dev.omalauncher.widgets.lang

import java.io.File
import java.util.concurrent.CancellationException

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

class PreparedSourceBytes(bytes: ByteArray) {
    private val snapshot = bytes.copyOf()

    val size: Int get() = snapshot.size
    val text: String by lazy { String(snapshot) }
    internal val utf8Text: String by lazy {
        if (java.nio.charset.Charset.defaultCharset() == Charsets.UTF_8) text else snapshot.decodeToString()
    }
    val digest: String by lazy { sha256Hex(snapshot) }

    fun copyBytes(): ByteArray = snapshot.copyOf()

    fun contentEquals(other: ByteArray): Boolean = snapshot.contentEquals(other)
}

internal fun Throwable.rethrowCompileCancellation() {
    when (this) {
        is InterruptedException -> {
            Thread.currentThread().interrupt()
            throw this
        }
        is CancellationException, is CompileCancelledException -> throw this
    }
}

class FileModuleResolver private constructor(
    private val root: File,
    private val readBytes: ((File) -> ByteArray)?,
    private val readPrepared: ((File) -> PreparedSourceBytes)?,
) : ModuleResolver {
    constructor(root: File, readBytes: (File) -> ByteArray = File::readBytes) : this(root, readBytes, null)

    companion object {
        fun fromPrepared(root: File, read: (File) -> PreparedSourceBytes) = FileModuleResolver(root, null, read)
    }

    private fun relative(name: String) = if (name.endsWith(".owl")) name else "$name.owl"

    private fun authorizedFile(name: String): File? {
        if (ModuleResolver.validateName(name) != null) return null
        val candidate = File(root, relative(name))
        if (!candidate.isFile) return null
        val rootCanonical = runCatching { root.canonicalFile }.getOrNull() ?: return null
        val fileCanonical = runCatching { candidate.canonicalFile }.getOrNull() ?: return null
        val rootPath = rootCanonical.toPath().normalize()
        val filePath = fileCanonical.toPath().normalize()
        if (!filePath.startsWith(rootPath) || filePath == rootPath) return null
        return candidate
    }

    internal fun authorized(name: String): Boolean = authorizedFile(name) != null

    override fun resolve(name: String): ResolvedModule? {
        val candidate = authorizedFile(name) ?: return null
        val path = "components/${relative(name)}"
        return runCatching {
            if (readPrepared != null) {
                val source = readPrepared(candidate)
                ResolvedModule(name, path, source.text, source.digest)
            } else {
                val bytes = checkNotNull(readBytes)(candidate)
                ResolvedModule(name, path, String(bytes), sha256Hex(bytes))
            }
        }.onFailure { it.rethrowCompileCancellation() }.getOrNull()
    }
}
