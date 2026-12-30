package dev.omalauncher.storage

import android.database.Cursor
import android.provider.DocumentsContract.Document
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.lang.reflect.Proxy
import kotlin.random.Random

internal data class ChildRow(
    val id: String,
    val name: String,
    val path: String,
    val isDir: Boolean,
    val size: Long,
    val modified: Long,
)

internal class ChildCursor(
    private val rows: List<Array<Any?>>,
    private val reads: MutableList<String>? = null,
    private val failAt: Pair<Int, Int>? = null,
    private val failClose: Boolean = false,
) {
    private var row = -1
    var next = 0
        private set
    var getters = 0
        private set
    var closed = 0
        private set

    val cursor: Cursor = Proxy.newProxyInstance(Cursor::class.java.classLoader, arrayOf(Cursor::class.java)) { _, method, args ->
        when (method.name) {
            "moveToNext" -> {
                row++
                next++
                reads?.add("next:$row")
                row < rows.size
            }
            "getString", "getLong", "isNull" -> {
                val field = args[0] as Int
                getters++
                reads?.add("${method.name}:$row:$field")
                if (failAt == row to field) throw SecurityException("grant revoked")
                val value = rows[row][field]
                if (method.name == "isNull") value == null else value
            }
            "close" -> {
                closed++
                reads?.add("close")
                if (failClose) throw IllegalStateException("close failure")
                null
            }
            else -> error("unexpected Cursor.${method.name}")
        }
    } as Cursor
}

internal fun oldChild(cursor: Cursor?, parent: String, name: String): ChildRow? {
    val docs = ArrayList<ChildRow>()
    cursor?.use { c ->
        while (c.moveToNext()) {
            val label = c.getString(1).orEmpty()
            docs += ChildRow(
                c.getString(0),
                label,
                if (parent.isEmpty()) label else "$parent/$label",
                c.getString(2) == Document.MIME_TYPE_DIR,
                if (c.isNull(3) || c.getString(2) == Document.MIME_TYPE_DIR) 0 else c.getLong(3),
                if (c.isNull(4)) 0 else c.getLong(4),
            )
        }
    }
    return docs.sortedWith(compareBy<ChildRow>({ !it.isDir }, { it.name.lowercase() })).firstOrNull { it.name == name }
}

internal fun newChild(cursor: Cursor?, parent: String, name: String): ChildRow? =
    selectPhoneChild(cursor, name, { readPhoneDoc(it, parent, ::ChildRow) }, ChildRow::name, ChildRow::isDir)

class PhoneChildSelectionTest {
    private fun compare(rows: List<Array<Any?>>, parent: String, name: String) {
        val a = ArrayList<String>()
        val b = ArrayList<String>()
        val old = ChildCursor(rows, a)
        val new = ChildCursor(rows, b)
        assertEquals(oldChild(old.cursor, parent, name), newChild(new.cursor, parent, name))
        assertEquals(a, b)
        assertEquals(rows.size + 1, old.next)
        assertEquals(old.next, new.next)
        assertEquals(old.getters, new.getters)
        assertEquals(1, old.closed)
        assertEquals(old.closed, new.closed)
    }

    @Test
    fun exactSelectionAndGetterOrderAcrossRandomDuplicates() {
        val random = Random(5038)
        val names = listOf(null, "", "a", "A", "ß", "ẞ", "İ", "i", "file", "folder", "Ω", "𐐀")
        repeat(300) {
            val rows = List(random.nextInt(70)) { i ->
                arrayOf<Any?>("id-$i", names.random(random), listOf(Document.MIME_TYPE_DIR, "text/plain", null).random(random),
                    if (i % 3 == 0) null else random.nextLong(), if (i % 7 == 0) null else random.nextLong())
            }
            for (name in names.filterNotNull() + "absent") compare(rows, if (it % 2 == 0) "" else "root/parent", name)
        }
        assertNull(oldChild(null, "", "x"))
        assertNull(newChild(null, "", "x"))
        compare(emptyList(), "", "")
    }

    @Test
    fun firstDirectoryWinsAndThenFirstFile() {
        val rows = listOf(
            arrayOf<Any?>("file1", "x", "text/plain", 1L, 2L),
            arrayOf<Any?>("folder1", "x", Document.MIME_TYPE_DIR, 3L, 4L),
            arrayOf<Any?>("folder2", "x", Document.MIME_TYPE_DIR, null, 5L),
            arrayOf<Any?>("uppercase", "X", Document.MIME_TYPE_DIR, 1L, 2L),
            arrayOf<Any?>("file2", "x", "text/plain", null, null),
        )
        compare(rows, "root", "x")
        assertEquals("folder1", newChild(ChildCursor(rows).cursor, "root", "x")?.id)
        val onlyFiles = rows.filter { it[2] != Document.MIME_TYPE_DIR }
        compare(onlyFiles, "root", "x")
        assertEquals("file1", newChild(ChildCursor(onlyFiles).cursor, "root", "x")?.id)
    }

    @Test
    fun nullDocumentIdStillFailsAtSameGetterAndKeepsCloseFailure() {
        val valid = arrayOf<Any?>("target", "x", Document.MIME_TYPE_DIR, null, 2L)
        val malformed = arrayOf<Any?>(null, "different", null, null, null)
        for (rows in listOf(listOf(valid, malformed), listOf(malformed, valid))) {
            val a = ArrayList<String>()
            val b = ArrayList<String>()
            val old = ChildCursor(rows, a, failClose = true)
            val new = ChildCursor(rows, b, failClose = true)
            val x = assertThrows(NullPointerException::class.java) { oldChild(old.cursor, "", "x") }
            val y = assertThrows(NullPointerException::class.java) { newChild(new.cursor, "", "x") }
            assertEquals(x.javaClass, y.javaClass)
            assertEquals(x.message, y.message)
            assertEquals(x.suppressed.map { it.message }, y.suppressed.map { it.message })
            assertEquals(a, b)
            assertEquals(1, new.closed)
        }
    }

    @Test
    fun lateProviderFailureAfterMatchAndCloseFailureAreNotHidden() {
        val rows = listOf(
            arrayOf<Any?>("target", "x", Document.MIME_TYPE_DIR, 1L, 2L),
            arrayOf<Any?>("other", "y", "text/plain", 5L, 6L),
        )
        val a = ArrayList<String>()
        val b = ArrayList<String>()
        val old = ChildCursor(rows, a, 1 to 4, true)
        val new = ChildCursor(rows, b, 1 to 4, true)
        val x = assertThrows(SecurityException::class.java) { oldChild(old.cursor, "", "x") }
        val y = assertThrows(SecurityException::class.java) { newChild(new.cursor, "", "x") }
        assertEquals(x.message, y.message)
        assertEquals(x.suppressed.map { it.message }, y.suppressed.map { it.message })
        assertEquals(a, b)
        assertEquals(old.closed, new.closed)
        assertEquals(1, new.closed)
        assertThrows(IllegalStateException::class.java) { oldChild(ChildCursor(rows, failClose = true).cursor, "", "x") }
        assertThrows(IllegalStateException::class.java) { newChild(ChildCursor(rows, failClose = true).cursor, "", "x") }
    }
}
