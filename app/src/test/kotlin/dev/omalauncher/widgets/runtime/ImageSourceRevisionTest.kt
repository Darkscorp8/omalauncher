package dev.omalauncher.widgets.runtime

import dev.omalauncher.graphics.ChangedImageSource
import dev.omalauncher.graphics.Dimensions
import dev.omalauncher.graphics.ImageFileRevision
import dev.omalauncher.graphics.ImageFileSource
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.FileTime
import javax.imageio.ImageIO
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ImageSourceRevisionTest {
    @get:Rule val temp = TemporaryFolder()

    private fun stamp(file: File): ImageFileRevision? =
        runCatching {
            val v = Files.readAttributes(file.toPath(), "unix:dev,ino,size,ctime,lastModifiedTime,isRegularFile")
            if (v["isRegularFile"] != true) return null
            val changed = (v.getValue("ctime") as FileTime).toInstant()
            val modified = (v.getValue("lastModifiedTime") as FileTime).toInstant()
            ImageFileRevision(
                (v.getValue("dev") as Number).toLong(),
                (v.getValue("ino") as Number).toLong(),
                (v.getValue("size") as Number).toLong(),
                changed.epochSecond, changed.nano.toLong(), modified.epochSecond, modified.nano.toLong(),
            )
        }.getOrNull()

    private fun fileSource(file: File, pathStamp: (File) -> ImageFileRevision? = ::stamp): ImageFileSource =
        ImageFileSource(file, requireNotNull(pathStamp(file)), pathStamp, readOpened = { stamp(file) })

    private fun png(name: String): File =
        File(temp.root, name).also {
            ImageIO.write(BufferedImage(17, 23, BufferedImage.TYPE_INT_RGB), "png", it)
        }

    @Test
    fun unchangedFilesSkipHeaderAndDimensionsForRepeatedMetadataRequests() {
        val file = png("a.png")
        var metadata: ImageMetadata? = null
        var headers = 0
        var dimensions = 0
        repeat(1000) {
            val source = fileSource(file)
            metadata = ImageMetadata.resolve(source.identity, metadata) {
                source.inspect({
                    headers++
                    it.firstOrNull() == '<'.code.toByte()
                }) {
                    dimensions++
                    val image = ImageIO.read(it)
                    Dimensions(image.width, image.height)
                }
            }
            assertEquals(Dimensions(17, 23), (metadata!!.kind as ImageKind.Raster).size)
        }
        assertEquals(1, headers)
        assertEquals(1, dimensions)
    }

    @Test
    fun sameLengthAtomicReplacementAndRestoredMtimeChangeIdentity() {
        val file = File(temp.root, "a.svg").apply { writeText("<svg>first</svg>") }
        val replacement = File(temp.root, "b.svg").apply { writeText("<svg>other</svg>") }
        val modified = Files.getLastModifiedTime(file.toPath())
        Files.setLastModifiedTime(replacement.toPath(), modified)
        assertEquals(file.length(), replacement.length())
        val old = fileSource(file)
        Files.move(replacement.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        val next = fileSource(file)
        assertEquals(modified, Files.getLastModifiedTime(file.toPath()))
        assertNotEquals(old.identity, next.identity)
        assertFalse(old.current())
        var inspected = 0
        val previous = ImageMetadata(old.identity, ImageKind.Vector)
        assertEquals(next.identity, ImageMetadata.resolve(next.identity, previous) {
            inspected++
            ImageKind.Vector
        }!!.identity)
        assertEquals(1, inspected)
    }

    @Test
    fun sameLengthInPlaceEditAndRestoredMtimeChangeIdentity() {
        val file = File(temp.root, "a.svg").apply { writeText("<svg>first</svg>") }
        val old = fileSource(file)
        Thread.sleep(20)
        file.writeText("<svg>other</svg>")
        Files.setLastModifiedTime(file.toPath(), FileTime.from(java.time.Instant.ofEpochSecond(old.revision.modifiedSeconds, old.revision.modifiedNanos)))
        val next = fileSource(file)
        assertEquals(old.revision.inode, next.revision.inode)
        assertEquals(old.revision.size, next.revision.size)
        assertEquals(old.revision.modifiedSeconds, next.revision.modifiedSeconds)
        assertEquals(old.revision.modifiedNanos, next.revision.modifiedNanos)
        assertNotEquals(old.identity, next.identity)
        assertFalse(old.current())
    }

    @Test
    fun symlinkRetargetAndMissingFilesInvalidateIdentity() {
        val a = File(temp.root, "a.svg").apply { writeText("<svg>first</svg>") }
        val b = File(temp.root, "b.svg").apply { writeText("<svg>other</svg>") }
        val alias = File(temp.root, "alias")
        Files.createSymbolicLink(alias.toPath(), a.toPath())
        val old = fileSource(alias)
        Files.delete(alias.toPath())
        Files.createSymbolicLink(alias.toPath(), b.toPath())
        assertNotEquals(old.identity, fileSource(alias).identity)
        assertFalse(old.current())
        Files.delete(alias.toPath())
        assertNull(stamp(alias))
        var read = 0
        assertNull(old.read {
            read++
            it.readBytes()
        })
        assertEquals(0, read)
    }

    @Test
    fun scopeOrPermissionRevokedBeforeReadDoesNotInspectOrUseCachedMetadata() {
        val file = png("a.png")
        var allowed = true
        val source = fileSource(file) { if (allowed) stamp(it) else null }
        allowed = false
        var reads = 0
        assertNull(source.read {
            reads++
            it.readBytes()
        })
        assertFalse(source.current())
        assertEquals(0, reads)
    }

    @Test
    fun descriptorWithDifferentRevisionIsRejectedBeforeReading() {
        val file = png("a.png")
        val revision = requireNotNull(stamp(file))
        val source = ImageFileSource(file, revision, ::stamp, { revision.copy(inode = revision.inode + 1) })
        assertNull(source.read {
            error("metadata or payload must not be read")
        })
    }

    @Test
    fun replacementDuringReadRejectsPayloadAndDiscardsIt() {
        val file = File(temp.root, "a.svg").apply { writeText("<svg>first</svg>") }
        val revision = requireNotNull(stamp(file))
        val source = ImageFileSource(file, revision, ::stamp, { revision })
        val replacement = File(temp.root, "b.svg").apply { writeText("<svg>other</svg>") }
        var discarded = ""
        val got = source.read(discard = { discarded = it }) {
            Files.move(replacement.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            it.reader().readText()
        }
        assertNull(got)
        assertEquals("<svg>first</svg>", discarded)
    }

    @Test
    fun payloadChangingDuringReadWithoutPathChangeIsRejected() {
        val file = png("a.png")
        val original = requireNotNull(stamp(file))
        var opened = original
        val source = ImageFileSource(file, original, { original }, { opened })
        assertNull(source.read {
            opened = original.copy(changedNanos = original.changedNanos + 1)
            "payload"
        })
    }

    @Test
    fun temporarySourceChangeCanBeDistinguishedFromAnInvalidImage() {
        val file = png("a.png")
        val original = requireNotNull(stamp(file))
        var opened = original
        val source = ImageFileSource(file, original, { original }, { opened })
        assertThrows(ChangedImageSource::class.java) {
            source.read<String>(changed = { throw ChangedImageSource() }) {
                opened = original.copy(changedNanos = original.changedNanos + 1)
                null
            }
        }
        opened = original
        assertEquals("valid", source.read { "valid" })
        assertNull(source.read<String> { null })
    }

    @Test
    fun immutableAssetMetadataCanBeReusedAndFailedProbeIsNotCached() {
        val cached = ImageMetadata("sha256:one", ImageKind.Raster(Dimensions(720, 540)))
        assertSame(cached, ImageMetadata.resolve("sha256:one", cached) { error("no header") })
        assertNull(ImageMetadata.resolve("sha256:two", cached) { null })
        assertEquals("sha256:two", ImageMetadata.resolve("sha256:two", null) { ImageKind.Vector }!!.identity)
    }
}
