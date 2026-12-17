package dev.omalauncher.storage

import dev.omalauncher.storage.Entry.Kind
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.DirectoryStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.NotDirectoryException
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.nio.file.attribute.PosixFileAttributes
import java.nio.file.attribute.PosixFilePermission

data class Entry(
    val path: String,
    val name: String,
    val kind: Kind,
    val size: Long,
    val modified: Long,
    val linkTarget: String? = null,
    val permissions: Set<PosixFilePermission>? = null,
) {
    enum class Kind { FILE, DIR, LINK, OTHER }
}

interface Side {
    val name: String
    val replacesAtomically: Boolean
    val holdsLinks: Boolean
    val conditionalReplace: Boolean

    fun entry(path: String): Entry?

    fun children(dir: String): List<Entry>

    fun child(
        dir: String,
        name: String,
    ): String

    fun parent(path: String): String?

    fun nameOf(path: String): String

    fun within(
        child: String,
        ancestor: String,
    ): Boolean

    fun same(
        a: String,
        b: String,
    ): Boolean

    fun open(path: String): InputStream

        fun create(path: String): String

        fun write(path: String): OutputStream

    fun mkdir(path: String)

    fun link(
        path: String,
        target: String,
    )

        fun publish(
        staged: String,
        target: String,
    ): String

        fun replace(
        staged: String,
        target: String,
    )

        fun rename(
        path: String,
        to: String,
    ): String

        fun move(
        path: String,
        to: String,
    ): String

    fun delete(path: String)

    fun sameObject(
        a: String,
        b: String,
    ): Boolean

        fun volume(path: String): String?

    fun copyAttributes(
        from: Entry,
        to: String,
    )
}

object LocalSide : Side {
    override val name = "local"
    override val replacesAtomically = true
    override val holdsLinks = true
    override val conditionalReplace = true

    override fun entry(path: String): Entry? {
        val p = Paths.get(path)
        val attrs =
            try {
                try {
                    Files.readAttributes(p, PosixFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
                } catch (e: UnsupportedOperationException) {
                    Files.readAttributes(p, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
                }
            } catch (e: NoSuchFileException) {
                return null
            } catch (e: NotDirectoryException) {
                return null
            }
        val kind =
            when {
                attrs.isSymbolicLink -> Kind.LINK
                attrs.isDirectory -> Kind.DIR
                attrs.isRegularFile -> Kind.FILE
                else -> Kind.OTHER
            }
        return Entry(
            path = path,
            name = p.fileName?.toString() ?: path,
            kind = kind,
            size = if (kind == Kind.FILE) attrs.size() else 0,
            modified = attrs.lastModifiedTime().toMillis(),
            linkTarget = if (kind == Kind.LINK) Files.readSymbolicLink(p).toString() else null,
            permissions = (attrs as? PosixFileAttributes)?.permissions(),
        )
    }

    override fun children(dir: String): List<Entry> =
        Files.newDirectoryStream(Paths.get(dir)).use { stream: DirectoryStream<Path> ->
            stream.mapNotNull { entry(it.toString()) }.sortedBy { it.name }
        }

    override fun child(
        dir: String,
        name: String,
    ): String = Paths.get(dir, name).toString()

    override fun parent(path: String): String? = Paths.get(path).parent?.toString()

    override fun nameOf(path: String): String = Paths.get(path).fileName?.toString() ?: path

    override fun within(
        child: String,
        ancestor: String,
    ): Boolean = Paths.get(child).normalize().startsWith(Paths.get(ancestor).normalize())

    override fun same(
        a: String,
        b: String,
    ): Boolean = Paths.get(a).normalize() == Paths.get(b).normalize()

    override fun open(path: String): InputStream = Files.newInputStream(Paths.get(path))

    override fun create(path: String): String = Files.createFile(Paths.get(path)).toString()

    override fun write(path: String): OutputStream =
        Files.newOutputStream(Paths.get(path), StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)

    override fun mkdir(path: String) {
        Files.createDirectory(Paths.get(path))
    }

    override fun link(
        path: String,
        target: String,
    ) {
        Files.createSymbolicLink(Paths.get(path), Paths.get(target))
    }

    override fun publish(
        staged: String,
        target: String,
    ): String {
        val s = Paths.get(staged)
        if (Files.isSymbolicLink(s)) {
            Files.move(s, Paths.get(target))
        } else {
            AtomicFiles.publishNew(s.toFile(), Paths.get(target).toFile())
        }
        return target
    }

    override fun replace(
        staged: String,
        target: String,
    ) {
        val s = Paths.get(staged)
        if (Files.isSymbolicLink(s)) {
            Files.move(s, Paths.get(target), ATOMIC_MOVE, REPLACE_EXISTING)
        } else {
            AtomicFiles.publish(s.toFile(), Paths.get(target).toFile())
        }
    }

    override fun rename(
        path: String,
        to: String,
    ): String {
        Files.move(Paths.get(path), Paths.get(to))
        return to
    }

    override fun move(
        path: String,
        to: String,
    ): String {
        val source = Paths.get(path)
        if (Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS)) {
            Files.createLink(Paths.get(to), source)
            Files.delete(source)
        } else {
            Files.move(source, Paths.get(to))
        }
        return to
    }

    override fun delete(path: String) {
        Files.delete(Paths.get(path))
    }

    override fun sameObject(
        a: String,
        b: String,
    ): Boolean = Files.isSameFile(Paths.get(a), Paths.get(b))

    override fun volume(path: String): String? =
        Files.getFileStore(Paths.get(path)).let { "${it.name()}|${it.type()}" }

    override fun copyAttributes(
        from: Entry,
        to: String,
    ) {
        val p = Paths.get(to)
        if (from.modified > 0) Files.setLastModifiedTime(p, FileTime.fromMillis(from.modified))
        from.permissions?.let { Files.setPosixFilePermissions(p, it) }
    }
}

class PhoneSide(
    private val phone: PhoneFolders,
) : Side {
    override val name = "phone"
    override val replacesAtomically = false
    override val holdsLinks = false
    override val conditionalReplace = false

    private fun doc(path: String): PhoneFolders.Doc = phone.find(path) ?: throw IOException("no $path")

    private fun PhoneFolders.Doc.entry() =
        Entry(path, name, if (isDir) Kind.DIR else Kind.FILE, if (isDir) 0 else size, modified)

    override fun entry(path: String): Entry? = phone.find(path)?.entry()

    override fun children(dir: String): List<Entry> = phone.list(doc(dir)).map { it.entry() }

    override fun child(
        dir: String,
        name: String,
    ): String = "$dir/$name"

    override fun parent(path: String): String? = path.substringBeforeLast('/', "").takeIf { it.isNotEmpty() }

    override fun nameOf(path: String): String = path.substringAfterLast('/')

    override fun within(
        child: String,
        ancestor: String,
    ): Boolean {
        val c = child.trim('/')
        val a = ancestor.trim('/')
        return c == a || c.startsWith("$a/")
    }

    override fun same(
        a: String,
        b: String,
    ): Boolean = a.trim('/') == b.trim('/')

    override fun open(path: String): InputStream = phone.openRead(doc(path))

    override fun create(path: String): String {
        val dir = doc(parent(path) ?: throw IOException("no folder for $path"))
        return phone.createFile(dir, path.substringAfterLast('/')).path
    }

    override fun write(path: String): OutputStream = phone.openWrite(doc(path))

    override fun mkdir(path: String) {
        phone.mkdir(doc(parent(path) ?: throw IOException("no folder for $path")), path.substringAfterLast('/'))
    }

    override fun link(
        path: String,
        target: String,
    ): Unit = throw UnsupportedOperationException("a phone folder can't hold links")

    override fun publish(
        staged: String,
        target: String,
    ): String {
        if (phone.find(target) != null) throw IOException("${target.substringAfterLast('/')} already exists")
        return rename(staged, target)
    }

    override fun replace(
        staged: String,
        target: String,
    ): Unit = throw UnsupportedOperationException("a phone folder can't replace a file in one step")

    override fun rename(
        path: String,
        to: String,
    ): String {
        if (phone.find(to) != null) throw IOException("${to.substringAfterLast('/')} already exists")
        return phone.rename(doc(path), to.substringAfterLast('/')).path
    }

    override fun move(
        path: String,
        to: String,
    ): String = throw UnsupportedOperationException("a phone folder can't move within the device")

    override fun delete(path: String) {
        phone.delete(doc(path))
    }

    override fun sameObject(
        a: String,
        b: String,
    ): Boolean = false

    override fun volume(path: String): String? = null

    override fun copyAttributes(
        from: Entry,
        to: String,
    ) {
    }
}

class IncomingFile(
    val name: String,
    val size: Long,
    val modified: Long,
    val open: () -> InputStream,
)

class IncomingSide(
    incoming: List<IncomingFile>,
) : Side {
    private val now = System.currentTimeMillis()
    private val files = incoming.mapIndexed { i, file -> i.toString() to file }.toMap()

    val picks: List<Pick> = files.keys.map { Pick(it) }

    override val name = "incoming"
    override val replacesAtomically = false
    override val holdsLinks = false
    override val conditionalReplace = false

    override fun entry(path: String): Entry? =
        files[path]?.let { Entry(path, it.name, Kind.FILE, it.size, it.modified.takeIf { m -> m > 0 } ?: now) }

    override fun open(path: String): InputStream = (files[path] ?: throw IOException("no $path")).open()

    override fun volume(path: String): String? = null

    override fun sameObject(
        a: String,
        b: String,
    ): Boolean = a == b

    override fun children(dir: String): List<Entry> = refuse()

    override fun child(
        dir: String,
        name: String,
    ): String = refuse()

    override fun parent(path: String): String? = refuse()

    override fun nameOf(path: String): String = files[path]?.name ?: path

    override fun within(
        child: String,
        ancestor: String,
    ): Boolean = refuse()

    override fun same(
        a: String,
        b: String,
    ): Boolean = refuse()

    override fun create(path: String): String = refuse()

    override fun write(path: String): OutputStream = refuse()

    override fun mkdir(path: String): Unit = refuse()

    override fun link(
        path: String,
        target: String,
    ): Unit = refuse()

    override fun publish(
        staged: String,
        target: String,
    ): String = refuse()

    override fun replace(
        staged: String,
        target: String,
    ): Unit = refuse()

    override fun rename(
        path: String,
        to: String,
    ): String = refuse()

    override fun move(
        path: String,
        to: String,
    ): String = refuse()

    override fun delete(path: String): Unit = refuse()

    override fun copyAttributes(
        from: Entry,
        to: String,
    ): Unit = refuse()

    private fun refuse(): Nothing = throw UnsupportedOperationException("$name files can only be read")
}
