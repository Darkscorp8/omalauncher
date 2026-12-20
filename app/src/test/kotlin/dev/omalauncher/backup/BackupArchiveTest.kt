package dev.omalauncher.backup

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.Random

class BackupArchiveTest {
    @get:Rule val tmp = TemporaryFolder()

    private val manifest =
        Manifest(
            source = Manifest.Source.APP,
            created = 1_700_000_000L,
            sections = listOf("home-layout", "prefs-launcher"),
            appVersionCode = 42,
            lost = listOf("voice transcripts"),
            notes = listOf("ünïcode note"),
        )

    private fun items(): List<Item> {
        val source = File(tmp.root, "source.txt").apply { writeText("hello") }
        return listOf(
            Item.Directory("launcher"),
            Item.Regular.of("launcher/source.txt", source),
            Item.Regular("prefs/launcher.json", 2) { "{}".byteInputStream() },
            Item.Directory("guest/home"),
            Item.Link("guest/home/link", "/root/target"),
            Item.Regular("guest/home/ünïcode name.bin", 3) { ByteArrayInputStream(byteArrayOf(1, 2, 3)) },
        )
    }

    private fun contents(backup: BackupArchive): Map<String, ByteArray> {
        val seen = LinkedHashMap<String, ByteArray>()
        backup.read { member, input -> seen[member.path] = input.readBytes() }
        return seen
    }

    @Test
    fun plainRoundTripKeepsManifestMembersAndContent() {
        val file = File(tmp.root, "plain.omabackup")
        BackupWriter.write(file, manifest, items())

        val backup = BackupReader.open(file)

        assertFalse(backup.encrypted)
        assertEquals(manifest, backup.manifest)
        assertEquals(
            listOf("launcher", "launcher/source.txt", "prefs/launcher.json", "guest/home", "guest/home/link", "guest/home/ünïcode name.bin"),
            backup.members.map { it.path },
        )
        assertEquals(Member.Type.DIRECTORY, backup.members.single { it.path == "launcher" }.type)
        val link = backup.members.single { it.path == "guest/home/link" }
        assertEquals(Member.Type.LINK, link.type)
        assertEquals("/root/target", link.target)
        val content = contents(backup)
        assertEquals("hello", String(content.getValue("launcher/source.txt")))
        assertArrayEquals(byteArrayOf(1, 2, 3), content.getValue("guest/home/ünïcode name.bin"))
    }

    @Test
    fun encryptedRoundTripNeedsThePassphraseAndHidesTheNames() {
        val file = File(tmp.root, "secret.omabackup")
        BackupWriter.write(file, manifest, items(), "correct horse".toCharArray(), iterations = 1_000)

        val backup = BackupReader.open(file, "correct horse".toCharArray())

        assertTrue(backup.encrypted)
        assertEquals(manifest, backup.manifest)
        assertEquals("hello", String(contents(backup).getValue("launcher/source.txt")))
        assertFalse(String(file.readBytes(), Charsets.ISO_8859_1).contains("source.txt"))
    }

    @Test
    fun encryptedPayloadsOfEveryChunkSizeRoundTrip() {
        val chunk = BackupFormat.CHUNK_BYTES
        for (size in listOf(0, 1, chunk - 1, chunk, chunk + 1, 2 * chunk, 2 * chunk + 5)) {
            val data = ByteArray(size).also { Random(size.toLong()).nextBytes(it) }
            val file = File(tmp.root, "size-$size.omabackup")
            BackupWriter.write(
                file,
                manifest,
                listOf(Item.Regular("guest/data.bin", size.toLong()) { ByteArrayInputStream(data) }),
                "pass".toCharArray(),
                iterations = 1_000,
            )
            val backup = BackupReader.open(file, "pass".toCharArray())
            assertArrayEquals("size $size", data, contents(backup).getValue("guest/data.bin"))
        }
    }

    @Test
    fun emptyEncryptedArchiveRoundTrips() {
        val file = File(tmp.root, "empty.omabackup")
        BackupWriter.write(file, manifest, emptyList(), "pass".toCharArray(), iterations = 1_000)
        val backup = BackupReader.open(file, "pass".toCharArray())
        assertEquals(emptyList<Member>(), backup.members)
        assertEquals(manifest, backup.manifest)
    }

    @Test
    fun defaultIterationsRoundTrip() {
        val file = File(tmp.root, "default.omabackup")
        BackupWriter.write(file, manifest, items(), "pass".toCharArray())
        assertEquals("hello", String(contents(BackupReader.open(file, "pass".toCharArray())).getValue("launcher/source.txt")))
    }

    @Test
    fun writerRefusesUnsafePathsDuplicatesAndEmptyPassphrases() {
        val file = File(tmp.root, "refused.omabackup")
        for (path in listOf("../x", "/launcher/x", "launcher/../x", "omabackup.json", "other/x", "launcher/a\\b", "launcher/")) {
            assertThrows(path, IllegalArgumentException::class.java) { BackupWriter.write(file, manifest, listOf(Item.Directory(path))) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            BackupWriter.write(file, manifest, listOf(Item.Directory("launcher"), Item.Directory("launcher")))
        }
        assertThrows(IllegalArgumentException::class.java) { BackupWriter.write(file, manifest, emptyList(), CharArray(0)) }
        assertFalse(file.exists())
    }

    @Test
    fun aFailedWriteLeavesNoArchiveUnderTheRealNameAndKeepsTheOldOne() {
        val file = File(tmp.root, "a.omabackup")
        BackupWriter.write(file, manifest, items())
        val before = file.readBytes()

        val broken = Item.Regular("launcher/broken.bin", 1000) { failsAfter(100) }
        assertThrows(IOException::class.java) { BackupWriter.write(file, manifest, listOf(broken)) }

        assertArrayEquals(before, file.readBytes())
        assertEquals(setOf("a.omabackup", "source.txt"), tmp.root.list().orEmpty().toSet())
    }

    @Test
    fun aFailedFirstWriteLeavesNothing() {
        val file = File(tmp.root, "new.omabackup")
        val broken = Item.Regular("launcher/broken.bin", 1000) { failsAfter(100) }
        assertThrows(IOException::class.java) { BackupWriter.write(file, manifest, listOf(broken), "pass".toCharArray(), 1_000) }
        assertFalse(file.exists())
        assertEquals(emptyList<String>(), tmp.root.list().orEmpty().toList())
    }

    @Test
    fun aFileThatChangedDuringBackupFailsTheWrite() {
        val file = File(tmp.root, "changed.omabackup")
        val shrank = Item.Regular("launcher/x.bin", 10) { ByteArrayInputStream(ByteArray(4)) }
        assertThrows(IOException::class.java) { BackupWriter.write(file, manifest, listOf(shrank)) }
        val grew = Item.Regular("launcher/x.bin", 4) { ByteArrayInputStream(ByteArray(10)) }
        assertThrows(IOException::class.java) { BackupWriter.write(file, manifest, listOf(grew)) }
        assertFalse(file.exists())
    }

    private fun failsAfter(bytes: Int): InputStream =
        object : InputStream() {
            var count = 0

            override fun read(): Int = if (count++ < bytes) 7 else throw IOException("disk gone")
        }
}
