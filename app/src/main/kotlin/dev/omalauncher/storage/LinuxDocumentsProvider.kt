package dev.omalauncher.storage

import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.Handler
import android.os.HandlerThread
import android.os.OperationCanceledException
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import android.system.Os
import dev.omalauncher.R
import dev.omalauncher.ui.files.mimeOf
import java.io.FileNotFoundException
import java.io.IOException

class LinuxDocumentsProvider : DocumentsProvider() {
    private lateinit var store: LinuxDocuments
    private lateinit var closeThread: HandlerThread
    private lateinit var closeHandler: Handler

    private val authority: String
        get() = authorityOf(requireNotNull(context))

    override fun onCreate(): Boolean {
        val ctx = context ?: return false
        store = LinuxDocuments(ctx.filesDir)
        closeThread = HandlerThread("linux-docs-close").apply { start() }
        closeHandler = Handler(closeThread.looper)
        return true
    }

    override fun queryRoots(projection: Array<String>?): Cursor {
        val cursor = MatrixCursor(projection ?: DEFAULT_ROOT_PROJECTION)
        if (!store.isLinuxAvailable()) return cursor
        val ctx = context ?: return cursor
        val title = ctx.getString(R.string.linux_documents_root_title)
        for (folder in store.enabledFolders()) {
            val docId = store.rootDocumentId(folder)
            if (runCatching { store.resolve(docId) }.isFailure) continue
            val flags =
                Root.FLAG_SUPPORTS_IS_CHILD or
                    if (folder.writable) Root.FLAG_SUPPORTS_CREATE else 0
            cursor.newRow().apply {
                add(Root.COLUMN_ROOT_ID, store.rootId(folder))
                add(Root.COLUMN_DOCUMENT_ID, docId)
                add(Root.COLUMN_TITLE, title)
                add(Root.COLUMN_SUMMARY, folder.name)
                add(Root.COLUMN_ICON, R.drawable.files)
                add(Root.COLUMN_FLAGS, flags)
                add(Root.COLUMN_MIME_TYPES, "*/*")
            }
        }
        return cursor
    }

    override fun queryDocument(
        documentId: String,
        projection: Array<String>?,
    ): Cursor {
        val entry = store.resolve(documentId)
        val cursor = MatrixCursor(projection ?: DEFAULT_DOCUMENT_PROJECTION)
        addDocumentRow(cursor, entry)
        return cursor
    }

    override fun queryChildDocuments(
        parentDocumentId: String,
        projection: Array<String>?,
        sortOrder: String?,
    ): Cursor {
        val children =
            try {
                store.listChildren(parentDocumentId)
            } catch (_: LinuxDocuments.CancelledException) {
                throw OperationCanceledException()
            }
        val cursor = MatrixCursor(projection ?: DEFAULT_DOCUMENT_PROJECTION)
        for (child in children) addDocumentRow(cursor, child)
        context?.let { ctx ->
            cursor.setNotificationUri(
                ctx.contentResolver,
                DocumentsContract.buildChildDocumentsUri(authority, parentDocumentId),
            )
        }
        return cursor
    }

    override fun isChildDocument(
        parentDocumentId: String,
        documentId: String,
    ): Boolean = store.isChildDocument(parentDocumentId, documentId)

    override fun getDocumentType(documentId: String): String {
        val entry = store.resolve(documentId)
        return mimeFor(entry)
    }

    override fun openDocument(
        documentId: String,
        mode: String,
        signal: CancellationSignal?,
    ): ParcelFileDescriptor {
        signal?.throwIfCanceled()
        if (mode == "r") {
            val fd = store.openReadFd(documentId, signal)
            return try {
                ParcelFileDescriptor.dup(fd)
            } finally {
                runCatching { Os.close(fd) }
            }
        }
        if (mode !in WRITE_MODES) {
            throw IllegalArgumentException("unsupported mode: $mode")
        }
        val truncate = 't' in mode || mode == "w"
        val staged = store.prepareStagedWrite(documentId, truncate = truncate)
        return try {
            val pfdMode = ParcelFileDescriptor.parseMode(mode)
            ParcelFileDescriptor.open(staged.stageFile, pfdMode, closeHandler) { err ->
                if (err != null) {
                    store.discardStagedWrite(staged)
                } else {
                    val committed = runCatching { store.commitStagedWrite(staged) }.getOrDefault(false)
                    if (committed) {
                        context?.let { ctx ->
                            ctx.contentResolver.notifyChange(
                                DocumentsContract.buildDocumentUri(authority, staged.docId),
                                null,
                            )
                            val parentId = parentDocumentIdOf(staged.docId)
                            if (parentId != null) {
                                ctx.contentResolver.notifyChange(
                                    DocumentsContract.buildChildDocumentsUri(authority, parentId),
                                    null,
                                )
                            }
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            store.discardStagedWrite(staged)
            throw t
        }
    }

    override fun createDocument(
        parentDocumentId: String,
        mimeType: String,
        displayName: String,
    ): String {
        val isDir = mimeType == Document.MIME_TYPE_DIR
        val created =
            try {
                store.createDocument(parentDocumentId, isDir, displayName)
            } catch (e: IOException) {
                throw FileNotFoundException(e.message)
            }
        notifyChildren(parentDocumentId)
        return created.encodedId
    }

    override fun renameDocument(
        documentId: String,
        displayName: String,
    ): String {
        val parentId = parentDocumentIdOf(documentId)
        val renamed =
            try {
                store.renameDocument(documentId, displayName)
            } catch (e: IOException) {
                throw FileNotFoundException(e.message)
            }
        if (parentId != null) notifyChildren(parentId)
        return renamed.encodedId
    }

    override fun deleteDocument(documentId: String) {
        val parentId = parentDocumentIdOf(documentId)
        try {
            store.deleteDocument(documentId)
        } catch (e: IOException) {
            throw FileNotFoundException(e.message)
        }
        if (parentId != null) notifyChildren(parentId)
    }

    private fun addDocumentRow(
        cursor: MatrixCursor,
        entry: LinuxDocuments.ResolvedEntry,
    ) {
        val flags =
            when {
                !entry.folder.writable -> 0
                entry.isRoot -> Document.FLAG_DIR_SUPPORTS_CREATE
                entry.stat.isDirectory ->
                    Document.FLAG_DIR_SUPPORTS_CREATE or
                        Document.FLAG_SUPPORTS_DELETE or
                        Document.FLAG_SUPPORTS_RENAME
                else ->
                    Document.FLAG_SUPPORTS_WRITE or
                        Document.FLAG_SUPPORTS_DELETE or
                        Document.FLAG_SUPPORTS_RENAME
            }
        val displayName = if (entry.isRoot) entry.folder.name else entry.file.name
        cursor.newRow().apply {
            add(Document.COLUMN_DOCUMENT_ID, entry.encodedId)
            add(Document.COLUMN_DISPLAY_NAME, displayName)
            add(Document.COLUMN_MIME_TYPE, mimeFor(entry))
            add(Document.COLUMN_SIZE, if (entry.stat.isDirectory) 0L else entry.stat.size)
            add(Document.COLUMN_LAST_MODIFIED, entry.stat.lastModified)
            add(Document.COLUMN_FLAGS, flags)
        }
    }

    private fun mimeFor(entry: LinuxDocuments.ResolvedEntry): String =
        if (entry.stat.isDirectory) Document.MIME_TYPE_DIR else mimeOf(entry.file.name) ?: "application/octet-stream"

    private fun parentDocumentIdOf(docId: String): String? {
        val decoded = store.decodeDocumentId(docId) ?: return null
        if (decoded.relPath.isEmpty()) return null
        val parentRel = decoded.relPath.substringBeforeLast('/', "")
        val folder = store.folders().firstOrNull { it.name == decoded.folder } ?: return null
        return LinuxDocuments.encodeDocumentId(decoded.installGeneration, folder, parentRel)
    }

    private fun notifyChildren(parentDocumentId: String) {
        val ctx = context ?: return
        ctx.contentResolver.notifyChange(
            DocumentsContract.buildChildDocumentsUri(authority, parentDocumentId),
            null,
        )
    }

    companion object {
        private val WRITE_MODES = setOf("w", "wt", "wa", "rw", "rwt")

        private val DEFAULT_ROOT_PROJECTION =
            arrayOf(
                Root.COLUMN_ROOT_ID,
                Root.COLUMN_MIME_TYPES,
                Root.COLUMN_FLAGS,
                Root.COLUMN_ICON,
                Root.COLUMN_TITLE,
                Root.COLUMN_SUMMARY,
                Root.COLUMN_DOCUMENT_ID,
            )

        private val DEFAULT_DOCUMENT_PROJECTION =
            arrayOf(
                Document.COLUMN_DOCUMENT_ID,
                Document.COLUMN_MIME_TYPE,
                Document.COLUMN_DISPLAY_NAME,
                Document.COLUMN_LAST_MODIFIED,
                Document.COLUMN_FLAGS,
                Document.COLUMN_SIZE,
            )

        fun authorityOf(context: Context): String = "${context.packageName}.documents"

        fun notifyRootsAndRevoke(
            context: Context,
            oldDocIds: List<String>,
        ) {
            val auth = authorityOf(context)
            context.contentResolver.notifyChange(DocumentsContract.buildRootsUri(auth), null)
            val perms = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            for (docId in oldDocIds) {
                runCatching {
                    context.revokeUriPermission(DocumentsContract.buildDocumentUri(auth, docId), perms)
                    context.revokeUriPermission(DocumentsContract.buildTreeDocumentUri(auth, docId), perms)
                }
                context.contentResolver.notifyChange(DocumentsContract.buildChildDocumentsUri(auth, docId), null)
            }
        }
    }
}
