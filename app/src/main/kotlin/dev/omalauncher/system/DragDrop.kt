package dev.omalauncher.system

import android.app.Activity
import android.content.ClipData
import android.content.ClipDescription
import android.content.ContentResolver
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.view.DragAndDropPermissions
import android.view.DragEvent
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.atomic.AtomicBoolean

enum class DropSourceKind {
    LOCAL_TILE,
    EXTERNAL_TEXT,
    EXTERNAL_URI,
    APP_ICON,
    LINUX_FILE,
}

enum class DropTargetKind {
    SEARCH,
    TERMINAL,
    AGENT_PROJECT,
    WIDGET,
    EDITOR,
    FOLDER,
    LINUX_WINDOW,
    ANDROID_APP,
}

enum class DropActionKind {
    FILL_SEARCH,
    PASTE_TEXT,
    INSERT_QUOTED_PATH,
    ATTACH_TO_AGENT,
    DELIVER_TO_WIDGET,
    INSERT_INTO_EDITOR,
    OPEN_IN_EDITOR,
    ADD_TO_FOLDER,
    DROP_TO_LINUX_WINDOW,
    OPEN_WITH_LINUX_APP,
    SHARE_TO_ANDROID,
}

sealed interface DropItem {
    val mime: String?

    data class Text(
        val text: String,
        override val mime: String = "text/plain",
    ) : DropItem

    data class UriItem(
        val uriString: String,
        val displayName: String? = null,
        override val mime: String? = null,
        val reportedBytes: Long? = null,
    ) : DropItem

    data class AppIcon(
        val packageName: String,
        val label: String,
        val componentName: String? = null,
        val userId: Int = 0,
        val profile: Long? = userId.takeIf { it != 0 }?.toLong(),
        override val mime: String = MIME_APP_ICON,
    ) : DropItem

    data class LinuxFile(
        val guestPath: String,
        val name: String,
        override val mime: String? = null,
        val bytes: Long? = null,
    ) : DropItem

    companion object {
        const val MIME_APP_ICON = "application/x-omalauncher-app"
    }
}

object DropLimits {
    const val MAX_ITEMS = 20
    const val MAX_TEXT_BYTES = 256 * 1024
    const val MAX_FILE_BYTES = 50L * 1024L * 1024L
    const val MAX_TOTAL_BYTES = 100L * 1024L * 1024L
    const val MAX_NAME_LENGTH = 96
}

data class LocalTileDrag(
    val key: String,
)

data class LocalAppDrag(
    val packageName: String,
    val label: String,
    val componentName: String? = null,
    val userId: Int = 0,
    val profile: Long? = userId.takeIf { it != 0 }?.toLong(),
)

data class DropTargetSpec(
    val id: String,
    val kind: DropTargetKind,
    val acceptedMimes: List<String> = emptyList(),
    val readOnly: Boolean = false,
)

data class DropProposal(
    val targetId: String,
    val targetKind: DropTargetKind,
    val accepted: Boolean,
    val action: DropActionKind? = null,
    val summary: String = "",
    val hasNewlines: Boolean = false,
    val reason: String? = null,
)

object DropNameSanitizer {
    fun sanitize(
        raw: String?,
        fallback: String = "dropped-file",
    ): String {
        if (raw.isNullOrBlank()) return fallback
        val noCtrl = raw.map { if (it.code < 32 || it.code == 127) '_' else it }.joinToString("")
        val base = noCtrl.substringAfterLast('/').substringAfterLast('\\').trim()
        val cleaned = base.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('.')
        if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") return fallback
        return cleaned.take(DropLimits.MAX_NAME_LENGTH)
    }
}

object DragDropValidator {
    fun mimeMatches(
        accepted: List<String>,
        actual: String?,
    ): Boolean {
        if (accepted.isEmpty()) return false
        val normActual = actual?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        for (patternRaw in accepted) {
            val pattern = patternRaw.substringBefore(';').trim().lowercase()
            if (pattern.isEmpty()) continue
            when {
                pattern == "*/*" -> return true
                pattern == "app" && normActual == DropItem.MIME_APP_ICON -> return true
                pattern == "text" && (normActual.startsWith("text/") || normActual.isEmpty()) -> return true
                pattern == "image" && normActual.startsWith("image/") -> return true
                pattern == "file" && normActual != DropItem.MIME_APP_ICON -> return true
                pattern.endsWith("/*") -> {
                    val prefix = pattern.removeSuffix("*")
                    if (normActual.startsWith(prefix)) return true
                }
                normActual == pattern -> return true
            }
        }
        return false
    }

    fun propose(
        sourceKind: DropSourceKind,
        items: List<DropItem>,
        target: DropTargetSpec,
    ): DropProposal {
        if (sourceKind == DropSourceKind.LOCAL_TILE) {
            return DropProposal(target.id, target.kind, accepted = false, reason = "internal tile move")
        }
        if (items.isEmpty()) {
            return DropProposal(target.id, target.kind, accepted = false, reason = "empty drop")
        }
        if (items.size > DropLimits.MAX_ITEMS) {
            return DropProposal(target.id, target.kind, accepted = false, reason = "too many items")
        }
        if (target.readOnly) {
            return DropProposal(target.id, target.kind, accepted = false, reason = "target is read-only")
        }

        val totalReported = items.sumOf {
            when (it) {
                is DropItem.Text -> it.text.toByteArray().size.toLong()
                is DropItem.UriItem -> (it.reportedBytes ?: 0L).coerceAtLeast(0L)
                is DropItem.LinuxFile -> (it.bytes ?: 0L).coerceAtLeast(0L)
                is DropItem.AppIcon -> 0L
            }
        }
        if (totalReported > DropLimits.MAX_TOTAL_BYTES) {
            return DropProposal(target.id, target.kind, accepted = false, reason = "total size exceeds limit")
        }
        for (item in items) {
            when (item) {
                is DropItem.Text -> {
                    if (item.text.isEmpty()) {
                        return DropProposal(target.id, target.kind, accepted = false, reason = "empty text")
                    }
                    if (item.text.toByteArray().size > DropLimits.MAX_TEXT_BYTES) {
                        return DropProposal(target.id, target.kind, accepted = false, reason = "text exceeds limit")
                    }
                }
                is DropItem.UriItem -> {
                    val rep = item.reportedBytes
                    if (rep != null && rep > DropLimits.MAX_FILE_BYTES) {
                        return DropProposal(target.id, target.kind, accepted = false, reason = "file exceeds limit")
                    }
                }
                is DropItem.LinuxFile -> {
                    val rep = item.bytes
                    if (rep != null && rep > DropLimits.MAX_FILE_BYTES) {
                        return DropProposal(target.id, target.kind, accepted = false, reason = "file exceeds limit")
                    }
                }
                is DropItem.AppIcon -> Unit
            }
        }

        val first = items.first()
        val hasNewlines = items.any { it is DropItem.Text && (it.text.contains('\n') || it.text.contains('\r')) }
        val summary = buildSummary(items)

        return when (target.kind) {
            DropTargetKind.SEARCH -> {
                if (first is DropItem.Text && items.size == 1) {
                    DropProposal(target.id, target.kind, accepted = true, action = DropActionKind.FILL_SEARCH, summary = summary, hasNewlines = hasNewlines)
                } else {
                    DropProposal(target.id, target.kind, accepted = false, reason = "search accepts text only")
                }
            }
            DropTargetKind.TERMINAL -> {
                when {
                    items.all { it is DropItem.Text } ->
                        DropProposal(target.id, target.kind, accepted = true, action = DropActionKind.PASTE_TEXT, summary = summary, hasNewlines = hasNewlines)
                    items.all { it is DropItem.UriItem || it is DropItem.LinuxFile } ->
                        DropProposal(target.id, target.kind, accepted = true, action = DropActionKind.INSERT_QUOTED_PATH, summary = summary)
                    else ->
                        DropProposal(target.id, target.kind, accepted = false, reason = "unsupported item for terminal")
                }
            }
            DropTargetKind.AGENT_PROJECT -> {
                if (items.all { it is DropItem.UriItem || it is DropItem.Text || it is DropItem.LinuxFile }) {
                    DropProposal(target.id, target.kind, accepted = true, action = DropActionKind.ATTACH_TO_AGENT, summary = summary, hasNewlines = hasNewlines)
                } else {
                    DropProposal(target.id, target.kind, accepted = false, reason = "unsupported attachment")
                }
            }
            DropTargetKind.WIDGET -> {
                if (target.acceptedMimes.isEmpty()) {
                    return DropProposal(target.id, target.kind, accepted = false, reason = "widget does not accept drops")
                }
                val allMatch = items.all { item -> mimeMatches(target.acceptedMimes, item.mime ?: guessMime(item)) }
                if (allMatch) {
                    DropProposal(target.id, target.kind, accepted = true, action = DropActionKind.DELIVER_TO_WIDGET, summary = summary, hasNewlines = hasNewlines)
                } else {
                    DropProposal(target.id, target.kind, accepted = false, reason = "type not accepted by widget")
                }
            }
            DropTargetKind.EDITOR -> {
                when {
                    items.all { it is DropItem.Text } ->
                        DropProposal(target.id, target.kind, accepted = true, action = DropActionKind.INSERT_INTO_EDITOR, summary = summary, hasNewlines = hasNewlines)
                    items.size == 1 && (first is DropItem.UriItem || first is DropItem.LinuxFile) ->
                        DropProposal(target.id, target.kind, accepted = true, action = DropActionKind.OPEN_IN_EDITOR, summary = summary)
                    else ->
                        DropProposal(target.id, target.kind, accepted = false, reason = "editor accepts text or a single file")
                }
            }
            DropTargetKind.FOLDER -> {
                if (items.size == 1 && first is DropItem.AppIcon) {
                    DropProposal(target.id, target.kind, accepted = true, action = DropActionKind.ADD_TO_FOLDER, summary = first.label)
                } else {
                    DropProposal(target.id, target.kind, accepted = false, reason = "folders accept app icons only")
                }
            }
            DropTargetKind.LINUX_WINDOW -> {
                if (items.all { it is DropItem.Text || it is DropItem.UriItem }) {
                    DropProposal(target.id, target.kind, accepted = true, action = DropActionKind.DROP_TO_LINUX_WINDOW, summary = summary, hasNewlines = hasNewlines)
                } else {
                    DropProposal(target.id, target.kind, accepted = false, reason = "unsupported item for Linux window")
                }
            }
            DropTargetKind.ANDROID_APP -> {
                if (items.all { it is DropItem.LinuxFile }) {
                    DropProposal(target.id, target.kind, accepted = true, action = DropActionKind.SHARE_TO_ANDROID, summary = summary)
                } else {
                    DropProposal(target.id, target.kind, accepted = false, reason = "only Linux files can be shared out")
                }
            }
        }
    }

    private fun guessMime(item: DropItem): String? =
        when (item) {
            is DropItem.Text -> item.mime
            is DropItem.AppIcon -> DropItem.MIME_APP_ICON
            is DropItem.UriItem -> item.mime ?: "application/octet-stream"
            is DropItem.LinuxFile -> item.mime ?: "application/octet-stream"
        }

    private fun buildSummary(items: List<DropItem>): String {
        if (items.size == 1) {
            return when (val item = items.first()) {
                is DropItem.Text -> item.text.trim().replace('\n', ' ').take(48)
                is DropItem.UriItem -> DropNameSanitizer.sanitize(item.displayName)
                is DropItem.AppIcon -> item.label
                is DropItem.LinuxFile -> DropNameSanitizer.sanitize(item.name)
            }
        }
        return "${items.size} items"
    }
}

interface DragGrantHandle {
    fun release()
}

class AndroidDragGrantHandle(
    private val permissions: DragAndDropPermissions,
) : DragGrantHandle {
    private val released = AtomicBoolean(false)

    override fun release() {
        if (released.compareAndSet(false, true)) {
            runCatching { permissions.release() }
        }
    }
}

inline fun <T> withDragGrant(
    grant: DragGrantHandle?,
    block: () -> T,
): T {
    try {
        return block()
    } finally {
        grant?.release()
    }
}

object DragDropStaging {
    private const val STAGING_DIR = "drag-staging"
    private const val DEFAULT_MAX_AGE_MS = 60L * 60L * 1000L

    fun stagingRoot(cacheDir: File): File = File(cacheDir, STAGING_DIR)

    fun createSessionDir(
        root: File,
        sessionId: String,
    ): File {
        val safe = DropNameSanitizer.sanitize(sessionId, "session")
        return File(root, safe).apply { mkdirs() }
    }

    fun cleanSession(dir: File) {
        if (!dir.exists()) return
        dir.deleteRecursively()
    }

    fun cleanupStale(
        root: File,
        maxAgeMs: Long = DEFAULT_MAX_AGE_MS,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        if (!root.isDirectory) return
        val children = root.listFiles() ?: return
        for (child in children) {
            if (nowMs - child.lastModified() >= maxAgeMs) {
                child.deleteRecursively()
            }
        }
    }

    fun copyBounded(
        input: InputStream,
        dest: File,
        maxFileBytes: Long = DropLimits.MAX_FILE_BYTES,
        totalWrittenBefore: Long = 0L,
        maxTotalBytes: Long = DropLimits.MAX_TOTAL_BYTES,
        isCancelled: () -> Boolean = { false },
    ): Long {
        dest.parentFile?.mkdirs()
        var written = 0L
        val buf = ByteArray(16 * 1024)
        try {
            dest.outputStream().use { out ->
                while (true) {
                    if (isCancelled()) throw IOException("cancelled")
                    val n = input.read(buf)
                    if (n < 0) break
                    written += n
                    if (written > maxFileBytes) {
                        throw IOException("file exceeds limit of $maxFileBytes bytes")
                    }
                    if (totalWrittenBefore + written > maxTotalBytes) {
                        throw IOException("total exceeds limit of $maxTotalBytes bytes")
                    }
                    out.write(buf, 0, n)
                }
            }
            return written
        } catch (t: Throwable) {
            dest.delete()
            throw t
        }
    }

    fun uniqueFile(
        dir: File,
        rawName: String?,
    ): File {
        val base = DropNameSanitizer.sanitize(rawName)
        var candidate = File(dir, base)
        var idx = 2
        while (candidate.exists()) {
            val dot = base.lastIndexOf('.')
            val next =
                if (dot > 0) {
                    "${base.substring(0, dot)}-$idx${base.substring(dot)}"
                } else {
                    "$base-$idx"
                }
            candidate = File(dir, next)
            idx++
        }
        return candidate
    }
}

object DragEventExtractor {
    fun isInternalTileMove(event: DragEvent): Boolean = event.localState is LocalTileDrag

    fun sourceKind(event: DragEvent): DropSourceKind {
        val local = event.localState
        if (local is LocalTileDrag) return DropSourceKind.LOCAL_TILE
        if (local is LocalAppDrag) return DropSourceKind.APP_ICON
        val desc = event.clipDescription
        if (desc != null && (desc.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) || desc.hasMimeType("text/*"))) {
            val clip = event.clipData
            val hasUri = clip != null && (0 until clip.itemCount).any { clip.getItemAt(it)?.uri != null }
            if (!hasUri) return DropSourceKind.EXTERNAL_TEXT
        }
        return DropSourceKind.EXTERNAL_URI
    }

    fun extractItems(
        event: DragEvent,
        resolver: ContentResolver,
    ): List<DropItem> {
        val local = event.localState
        if (local is LocalTileDrag) return emptyList()
        if (local is LocalAppDrag) {
            return listOf(DropItem.AppIcon(local.packageName, local.label, local.componentName, local.userId, local.profile))
        }
        val clip = event.clipData ?: return emptyList()
        return extractFromClip(clip, resolver)
    }

    fun extractFromClip(
        clip: ClipData,
        resolver: ContentResolver,
    ): List<DropItem> {
        val out = ArrayList<DropItem>(clip.itemCount.coerceAtMost(DropLimits.MAX_ITEMS))
        val limit = clip.itemCount.coerceAtMost(DropLimits.MAX_ITEMS)
        for (i in 0 until limit) {
            val item = clip.getItemAt(i) ?: continue
            val uri = item.uri
            if (uri != null && uri.scheme == "content") {
                val (name, size) = queryMeta(resolver, uri)
                val mime = runCatching { resolver.getType(uri) }.getOrNull()
                out += DropItem.UriItem(uri.toString(), name, mime, size)
            } else {
                val text = item.text?.toString()?.takeIf { it.isNotEmpty() }
                if (text != null) {
                    val mime = clip.description?.getMimeType(0) ?: "text/plain"
                    out += DropItem.Text(text, mime)
                }
            }
        }
        return out
    }

    fun acquireGrant(
        activity: Activity?,
        event: DragEvent,
    ): DragGrantHandle? {
        if (activity == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return null
        val perms = runCatching { activity.requestDragAndDropPermissions(event) }.getOrNull() ?: return null
        return AndroidDragGrantHandle(perms)
    }

    private fun queryMeta(
        resolver: ContentResolver,
        uri: Uri,
    ): Pair<String?, Long?> {
        var name: String? = null
        var size: Long? = null
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0 && !c.isNull(nameIdx)) name = c.getString(nameIdx)
                    if (sizeIdx >= 0 && !c.isNull(sizeIdx)) size = c.getLong(sizeIdx)
                }
            }
        }
        return name to size
    }
}
