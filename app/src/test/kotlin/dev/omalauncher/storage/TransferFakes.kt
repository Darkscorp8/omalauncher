package dev.omalauncher.storage

import dev.omalauncher.storage.Entry.Kind
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.io.File

class Kill : Error("simulated kill")

class Killer(
    private val at: Int,
    private val before: Boolean,
) {
    var calls = 0
        private set

    fun <T> step(action: () -> T): T {
        calls++
        if (calls == at && before) throw Kill()
        val result = action()
        if (calls == at && !before) throw Kill()
        return result
    }
}

class KillingSide(
    private val inner: Side,
    private val killer: Killer,
) : Side by inner {
    override fun create(path: String) = killer.step { inner.create(path) }

    override fun write(path: String) = killer.step { inner.write(path) }

    override fun mkdir(path: String) = killer.step { inner.mkdir(path) }

    override fun link(
        path: String,
        target: String,
    ) = killer.step { inner.link(path, target) }

    override fun publish(
        staged: String,
        target: String,
    ) = killer.step { inner.publish(staged, target) }

    override fun replace(
        staged: String,
        target: String,
    ) = killer.step { inner.replace(staged, target) }

    override fun rename(
        path: String,
        to: String,
    ) = killer.step { inner.rename(path, to) }

    override fun move(
        path: String,
        to: String,
    ) = killer.step { inner.move(path, to) }

    override fun delete(path: String) = killer.step { inner.delete(path) }

    override fun copyAttributes(
        from: Entry,
        to: String,
    ) = killer.step { inner.copyAttributes(from, to) }
}

class FakeSide : Side {
    private class Node(
        val kind: Kind,
        var bytes: ByteArray = ByteArray(0),
        var modified: Long = 1_000,
        val link: String? = null,
    )

    private val nodes = java.util.TreeMap<String, Node>()
    private var clock = 2_000L

    var failWrites = false
    var corruptWrites = false
    var onFirstRead: ((String) -> Unit)? = null

    override val name = "phone"
    override val replacesAtomically = false
    override val holdsLinks = false
    override val conditionalReplace = false

    init {
        nodes["Pictures"] = Node(Kind.DIR)
    }

    fun dir(path: String) {
        nodes[path] = Node(Kind.DIR)
    }

    fun file(
        path: String,
        text: String,
    ) {
        nodes[path] = Node(Kind.FILE, text.toByteArray(), modified = clock++)
    }

    fun bytesOf(path: String): String? = nodes[path]?.takeIf { it.kind == Kind.FILE }?.bytes?.toString(Charsets.UTF_8)

    fun names(dir: String): Set<String> = children(dir).map { it.name }.toSet()

    fun touch(path: String) {
        nodes.getValue(path).modified = clock++
    }

    override fun entry(path: String): Entry? = nodes[path.trim('/')]?.let { toEntry(path.trim('/'), it) }

    private fun toEntry(
        path: String,
        node: Node,
    ) = Entry(path, path.substringAfterLast('/'), node.kind, if (node.kind == Kind.FILE) node.bytes.size.toLong() else 0, node.modified, node.link)

    override fun children(dir: String): List<Entry> {
        val d = dir.trim('/')
        if (nodes[d]?.kind != Kind.DIR) throw IOException("no $d")
        return nodes.filterKeys { it.substringBeforeLast('/', "") == d && it != d }.map { (k, v) -> toEntry(k, v) }.sortedBy { it.name }
    }

    override fun child(
        dir: String,
        name: String,
    ): String = "$dir/$name"

    override fun parent(path: String): String? = path.substringBeforeLast('/', "").takeIf { it.isNotEmpty() }

    override fun nameOf(path: String): String = path.substringAfterLast('/')

    override fun within(
        child: String,
        ancestor: String,
    ): Boolean = child.trim('/') == ancestor.trim('/') || child.trim('/').startsWith(ancestor.trim('/') + "/")

    override fun same(
        a: String,
        b: String,
    ): Boolean = a.trim('/') == b.trim('/')

    private fun node(path: String): Node = nodes[path.trim('/')] ?: throw IOException("no $path")

    override fun open(path: String): InputStream {
        val node = node(path)
        val data = ByteArrayInputStream(node.bytes)
        var reads = 0
        return object : InputStream() {
            override fun read(): Int = data.read()

            override fun read(
                b: ByteArray,
                off: Int,
                len: Int,
            ): Int {
                reads++
                val n = data.read(b, off, len)
                if (reads == 1) onFirstRead?.invoke(path)
                return n
            }
        }
    }

    override fun create(path: String): String {
        val p = path.trim('/')
        if (nodes.containsKey(p)) throw IOException("${p.substringAfterLast('/')} already exists")
        if (nodes[parent(p) ?: ""]?.kind != Kind.DIR) throw IOException("no folder for $p")
        nodes[p] = Node(Kind.FILE, modified = clock++)
        return p
    }

    override fun write(path: String): OutputStream {
        val node = node(path)
        val fake = this
        return object : ByteArrayOutputStream() {
            override fun write(
                b: ByteArray,
                off: Int,
                len: Int,
            ) {
                if (fake.failWrites) throw IOException("disk full")
                super.write(b, off, len)
            }

            override fun close() {
                super.close()
                node.bytes = if (fake.corruptWrites && size() > 0) toByteArray().also { it[0] = (it[0] + 1).toByte() } else toByteArray()
                node.modified = fake.clock++
            }
        }
    }

    override fun mkdir(path: String) {
        val p = path.trim('/')
        if (nodes.containsKey(p)) throw IOException("exists")
        nodes[p] = Node(Kind.DIR, modified = clock++)
    }

    override fun link(
        path: String,
        target: String,
    ): Unit = throw UnsupportedOperationException()

    override fun publish(
        staged: String,
        target: String,
    ): String {
        if (nodes.containsKey(target.trim('/'))) throw IOException("${target.substringAfterLast('/')} already exists")
        return rename(staged, target)
    }

    override fun replace(
        staged: String,
        target: String,
    ): Unit = throw UnsupportedOperationException()

    override fun rename(
        path: String,
        to: String,
    ): String {
        val node = nodes.remove(path.trim('/')) ?: throw IOException("no $path")
        if (nodes.containsKey(to.trim('/'))) {
            nodes[path.trim('/')] = node
            throw IOException("${to.substringAfterLast('/')} already exists")
        }
        nodes[to.trim('/')] = node
        return to.trim('/')
    }

    override fun move(
        path: String,
        to: String,
    ): String = throw UnsupportedOperationException()

    override fun delete(path: String) {
        val p = path.trim('/')
        if (nodes[p]?.kind == Kind.DIR && children(p).isNotEmpty()) throw IOException("folder not empty")
        nodes.remove(p) ?: throw IOException("no $path")
    }

    override fun sameObject(
        a: String,
        b: String,
    ): Boolean = false

    override fun volume(path: String): String? = null

    override fun copyAttributes(
        from: Entry,
        to: String,
    ) {}
}

fun symlinksAllowed(dir: File): Boolean =
    runCatching {
        val link = File(dir, "probe-link")
        Files.createSymbolicLink(link.toPath(), File("probe-target").toPath())
        link.delete()
    }.isSuccess

fun posixSupported(): Boolean = java.nio.file.FileSystems.getDefault().supportedFileAttributeViews().contains("posix")
