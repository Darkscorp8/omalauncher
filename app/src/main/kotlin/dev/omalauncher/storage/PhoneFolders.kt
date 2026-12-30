package dev.omalauncher.storage

import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.annotation.WorkerThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * For Android's pickers: the phone's own storage among their places from the start. Android 10 otherwise shows only
 * Downloads and the like, with the storage behind "show internal storage" in the picker's menu.
 */
internal fun Intent.showingStorage(): Intent = putExtra("android.provider.extra.SHOW_ADVANCED", true).putExtra("android.content.extra.SHOW_ADVANCED", true)

/** Android's storage provider names a document "primary:Pictures/Trips". Linux has no path to a memory card. */
internal fun storagePathOf(
    authority: String?,
    id: String,
): String? = id.takeIf { authority == "com.android.externalstorage.documents" && it.startsWith("primary:") }?.removePrefix("primary:")?.trim('/')

/**
 * Android keeps a folder picker's grant across restarts and updates until it's taken back here, or the app is
 * uninstalled. proot can't mount a content uri, so Linux reaches them through `omalauncher`.
 *
 * The grants themselves are the list: nothing is saved.
 */
class PhoneFolders(
    private val context: Context,
) {
    class Folder(
        val name: String,
        val tree: Uri,
        val root: Doc,
        val storagePath: String?,
    )

    class Doc(
        val tree: Uri,
        val id: String,
        val name: String,
        val path: String,
        val isDir: Boolean,
        val size: Long,
        val modified: Long,
    ) {
        val uri: Uri get() = DocumentsContract.buildDocumentUriUsingTree(tree, id)
    }

    private val resolver get() = context.contentResolver

    var changes by mutableIntStateOf(0)
        private set

    @WorkerThread
    fun folders(): List<Folder> {
        val seen = HashMap<String, Int>()
        return resolver.persistedUriPermissions
            .filter { it.isReadPermission && it.isWritePermission && DocumentsContract.isTreeUri(it.uri) }
            .sortedBy { it.persistedTime }
            .mapNotNull { grant ->
                val tree = grant.uri
                val id = DocumentsContract.getTreeDocumentId(tree)
                val root = runCatching { doc(tree, id, "") }.getOrNull() ?: return@mapNotNull null
                val n = (seen[root.name] ?: 0) + 1
                seen[root.name] = n
                val name = if (n == 1) root.name else "${root.name} $n"
                Folder(name, tree, root.copyAs(name), storagePathOf(tree.authority, id))
            }
    }

    fun add(tree: Uri) {
        resolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        changes++
    }

    fun remove(folder: Folder) {
        runCatching { resolver.releasePersistableUriPermission(folder.tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        changes++
    }

    fun find(
        path: String,
        folders: List<Folder> = folders(),
    ): Doc? {
        val parts = path.split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.isEmpty() || ".." in parts) return null
        var doc = folders.firstOrNull { it.name == parts[0] }?.root ?: return null
        for (part in parts.drop(1)) doc = child(doc, part) ?: return null
        return doc
    }

    fun list(dir: Doc): List<Doc> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(dir.tree, dir.id)
        val docs = ArrayList<Doc>()
        query(uri)?.use { c -> while (c.moveToNext()) docs += c.doc(dir.tree, dir.path) }
        return docs.sortedWith(compareBy<Doc>({ !it.isDir }, { it.name.lowercase() }))
    }

    fun child(
        dir: Doc,
        name: String,
    ): Doc? {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(dir.tree, dir.id)
        return selectPhoneChild(query(uri), name, { it.doc(dir.tree, dir.path) }, Doc::name, Doc::isDir)
    }

    fun mkdir(
        dir: Doc,
        name: String,
    ): Doc = create(dir, name, Document.MIME_TYPE_DIR)

    fun createFile(
        dir: Doc,
        name: String,
    ): Doc = create(dir, name, mimeOf(name) ?: "application/octet-stream")

    /** Providers rename a new file whose name is taken. */
    private fun create(
        dir: Doc,
        name: String,
        mime: String,
    ): Doc {
        checkName(name)
        if (child(dir, name) != null) throw IOException("$name already exists")
        val uri = DocumentsContract.createDocument(resolver, dir.uri, mime, name) ?: throw IOException("cannot create $name")
        val doc = doc(dir.tree, DocumentsContract.getDocumentId(uri), dir.path)
        // Some providers give a new file the extension of its type (notes → notes.txt): it keeps the name it was given.
        return if (doc.name != name && !doc.isDir) rename(doc, name) else doc
    }

    fun rename(
        doc: Doc,
        name: String,
    ): Doc {
        checkName(name)
        if (doc.name == name) return doc
        val parent = doc.path.substringBeforeLast('/')
        val uri = DocumentsContract.renameDocument(resolver, doc.uri, name) ?: doc.uri
        return doc(doc.tree, DocumentsContract.getDocumentId(uri), parent)
    }

    fun delete(doc: Doc) {
        if (!DocumentsContract.deleteDocument(resolver, doc.uri)) throw IOException("cannot delete ${doc.name}")
    }

    fun openRead(doc: Doc): InputStream = resolver.openInputStream(doc.uri) ?: throw FileNotFoundException(doc.path)

    fun openWrite(doc: Doc): OutputStream = resolver.openOutputStream(doc.uri, "wt") ?: throw FileNotFoundException(doc.path)

    fun incoming(uri: Uri): IncomingFile {
        var name: String? = null
        var size = 0L
        var modified = 0L
        query(uri, arrayOf(Document.COLUMN_DISPLAY_NAME, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED))?.use { c ->
            if (c.moveToFirst()) {
                name = c.getString(0)
                size = if (c.isNull(1)) 0 else c.getLong(1)
                modified = if (c.isNull(2)) 0 else c.getLong(2)
            }
        }
        val shown = name?.substringAfterLast('/')?.takeIf { it.isNotBlank() && it != "." && it != ".." } ?: "file"
        return IncomingFile(shown, size, modified) { resolver.openInputStream(uri) ?: throw FileNotFoundException(shown) }
    }

    private fun doc(
        tree: Uri,
        id: String,
        parent: String,
    ): Doc = query(DocumentsContract.buildDocumentUriUsingTree(tree, id))?.use { c -> if (c.moveToFirst()) c.doc(tree, parent) else null } ?: throw FileNotFoundException(id)

    private fun query(
        uri: Uri,
        columns: Array<String> = COLUMNS,
    ): Cursor? = resolver.query(uri, columns, null, null, null)

    private fun Cursor.doc(
        tree: Uri,
        parent: String,
    ): Doc = readPhoneDoc(this, parent) { id, name, path, isDir, size, modified ->
        Doc(tree, id, name, path, isDir, size, modified)
    }

    private fun Doc.copyAs(name: String) = Doc(tree, id, name, name, isDir, size, modified)

    private companion object {
        val COLUMNS =
            arrayOf(
                Document.COLUMN_DOCUMENT_ID,
                Document.COLUMN_DISPLAY_NAME,
                Document.COLUMN_MIME_TYPE,
                Document.COLUMN_SIZE,
                Document.COLUMN_LAST_MODIFIED,
            )

        fun checkName(name: String) {
            if (name.isBlank() || '/' in name || name == "." || name == "..") throw IOException("invalid name")
        }
    }
}


internal inline fun <T : Any> selectPhoneChild(
    cursor: Cursor?,
    name: String,
    read: (Cursor) -> T,
    nameOf: (T) -> String,
    isDir: (T) -> Boolean,
): T? = cursor?.use { c ->
    var selected: T? = null
    while (c.moveToNext()) {
        val row = read(c)
        if (nameOf(row) == name && (selected == null || !isDir(selected) && isDir(row))) selected = row
    }
    selected
}

internal inline fun <T> readPhoneDoc(
    cursor: Cursor,
    parent: String,
    make: (String, String, String, Boolean, Long, Long) -> T,
): T {
    val name = cursor.getString(1).orEmpty()
    return make(
        cursor.getString(0),
        name,
        if (parent.isEmpty()) name else "$parent/$name",
        cursor.getString(2) == Document.MIME_TYPE_DIR,
        // A folder's is the provider's own business (4096 for a directory's inode).
        if (cursor.isNull(3) || cursor.getString(2) == Document.MIME_TYPE_DIR) 0 else cursor.getLong(3),
        if (cursor.isNull(4)) 0 else cursor.getLong(4),
    )
}
