package dev.omalauncher.linux

import dev.omalauncher.storage.Conflict
import dev.omalauncher.storage.Entry.Kind
import dev.omalauncher.storage.Pick
import dev.omalauncher.storage.Report
import dev.omalauncher.storage.Side
import dev.omalauncher.storage.Transfer
import java.io.IOException

internal class Writing(
    val conflict: Conflict,
    val was: Long?,
) {
    companion object {
        fun parse(args: List<String>): Pair<Writing, List<String>>? {
            val end = args.indexOf("--")
            if (end < 0) return null
            var replace = false
            var was: Long? = null
            for (option in args.subList(0, end)) {
                when {
                    option == "--replace" -> replace = true
                    option.startsWith("--was=") -> was = option.removePrefix("--was=").toLongOrNull() ?: return null
                    else -> return null
                }
            }
            val conflict = if (replace || was != null) Conflict.REPLACE else Conflict.FAIL
            return Writing(conflict, was) to args.drop(end + 1)
        }
    }
}

internal object PhoneCopy {
    suspend fun run(
        transfer: Transfer,
        source: Side,
        sources: List<String>,
        dest: Side,
        destPath: String,
        writing: Writing,
    ): Report {
        if (dest.entry(destPath)?.kind == Kind.DIR) {
            return transfer.runAndReport(source, sources.map { Pick(it) }, dest, destPath, move = false, conflict = writing.conflict, was = writing.was)
        }
        val name = dest.nameOf(destPath)
        if (sources.size > 1) throw IOException("$name isn't a folder")
        val parent = dest.parent(destPath)?.takeIf { dest.entry(it)?.kind == Kind.DIR } ?: throw IOException("no folder for $name")
        return transfer.runAndReport(source, listOf(Pick(sources.single(), name)), dest, parent, move = false, conflict = writing.conflict, was = writing.was)
    }
}
