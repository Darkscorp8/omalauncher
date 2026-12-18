package dev.omalauncher.backup

import java.io.FileNotFoundException
import java.io.IOException
import java.nio.file.AccessDeniedException
import java.nio.file.NoSuchFileException

enum class RestorePhase { READ, RECOVER, STAGE, COPY, SNAPSHOT, JOURNAL, APPLY, STATUS }

class RestoreFailure(
    val phase: RestorePhase,
    error: Exception,
) {
    val reason: BackupException.Reason?
    val code: String

    init {
        val io = generateSequence<Throwable>(error) { it.cause }.take(8).filterIsInstance<IOException>().lastOrNull()
        val noSpace = io?.message?.contains("ENOSPC") == true
        val access = error is SecurityException || io is AccessDeniedException
        val missing = io is FileNotFoundException || io is NoSuchFileException
        reason =
            when {
                noSpace -> BackupException.Reason.LIMIT
                access || missing -> null
                else -> (error as? BackupException)?.reason
            }
        val cause =
            when {
                noSpace -> "SPACE"
                access -> "ACCESS"
                missing -> "FILE"
                reason != null -> reason.name
                io != null -> "IO"
                else -> "OTHER"
            }
        code = "${phase.name}-$cause"
    }
}
