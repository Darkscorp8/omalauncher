package dev.omalauncher.storage

import dev.omalauncher.storage.Entry.Kind
import dev.omalauncher.upgrade.Versioned
import org.json.JSONObject
import java.io.File

internal enum class Step { PLANNED, STAGED, VERIFIED, PUBLISHING, PUBLISHED, SOURCE_REMOVED }

internal data class Record(
    val move: Boolean,
    val fast: Boolean,
    val step: Step,
    val sourceSide: String,
    val source: Entry,
    val targetSide: String,
    val target: String,
    val staged: String?,
    val backup: Entry?,
    val digest: String?,
)

class TransferJournal(
    private val dir: File,
) {
    internal fun write(
        id: String,
        record: Record,
    ) = Versioned.writeFile(File(dir, "$id.json"), VERSION, record.toJson())

    internal fun remove(id: String) {
        File(dir, "$id.json").delete()
    }

    internal fun entries(): List<Pair<String, Record?>> =
        dir
            .listFiles()
            .orEmpty()
            .filter { it.name.endsWith(".json") }
            .sortedBy { it.name }
            .map { file ->
                val data = Versioned.readFile(file, VERSION)
                file.name.removeSuffix(".json") to data?.let { runCatching { it.toRecord() }.getOrNull() }
            }

    private fun Record.toJson(): JSONObject =
        JSONObject()
            .put("move", move)
            .put("fast", fast)
            .put("step", step.name)
            .put("sourceSide", sourceSide)
            .put("source", source.toJson())
            .put("targetSide", targetSide)
            .put("target", target)
            .putOpt("staged", staged)
            .putOpt("backup", backup?.toJson())
            .putOpt("digest", digest)

    private fun JSONObject.toRecord(): Record =
        Record(
            move = getBoolean("move"),
            fast = getBoolean("fast"),
            step = Step.valueOf(getString("step")),
            sourceSide = getString("sourceSide"),
            source = getJSONObject("source").toEntry(),
            targetSide = getString("targetSide"),
            target = getString("target"),
            staged = optString("staged").takeIf { has("staged") },
            backup = optJSONObject("backup")?.toEntry(),
            digest = optString("digest").takeIf { has("digest") },
        )

    private fun Entry.toJson(): JSONObject =
        JSONObject()
            .put("path", path)
            .put("name", name)
            .put("kind", kind.name)
            .put("size", size)
            .put("modified", modified)
            .putOpt("linkTarget", linkTarget)

    private fun JSONObject.toEntry(): Entry =
        Entry(
            path = getString("path"),
            name = getString("name"),
            kind = Kind.valueOf(getString("kind")),
            size = getLong("size"),
            modified = getLong("modified"),
            linkTarget = optString("linkTarget").takeIf { has("linkTarget") },
        )

    private companion object {
        const val VERSION = 1
    }
}
