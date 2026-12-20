package dev.omalauncher.system

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import androidx.annotation.RequiresApi
import androidx.annotation.WorkerThread
import dev.omalauncher.widgets.render.isNativeCrash

@RequiresApi(30)
@WorkerThread
fun exitsOf(context: Context): List<CrashJournal.Exit> =
    context
        .getSystemService(ActivityManager::class.java)
        .getHistoricalProcessExitReasons(context.packageName, 0, 0)
        .mapNotNull { info ->
            val kind = crashKindOf(info.reason, info.status) ?: return@mapNotNull null
            CrashJournal.Exit(
                atMs = info.timestamp,
                kind = kind,
                process = info.processName,
                description = "${info.description.orEmpty()} (reason ${info.reason}, status ${info.status}, importance ${info.importance}, pss ${info.pss} kB, rss ${info.rss} kB)".trim(),
                trace = if (kind == CrashJournal.Kind.ANR) info.traceInputStream?.use { it.readBytes().decodeToString() } else null,
                version = info.processStateSummary?.decodeToString(),
            )
        }

@RequiresApi(30)
fun noteVersionForExits(
    context: Context,
    version: String,
) {
    context
        .getSystemService(ActivityManager::class.java)
        .setProcessStateSummary(version.encodeToByteArray().take(CrashJournal.MAX_VERSION_BYTES).toByteArray())
}

@RequiresApi(30)
fun crashKindOf(
    reason: Int,
    status: Int,
): CrashJournal.Kind? =
    when {
        reason == ApplicationExitInfo.REASON_ANR -> CrashJournal.Kind.ANR
        isNativeCrash(reason, status) -> CrashJournal.Kind.NATIVE
        reason == ApplicationExitInfo.REASON_CRASH -> CrashJournal.Kind.CRASH
        reason == ApplicationExitInfo.REASON_LOW_MEMORY -> CrashJournal.Kind.LOW_MEMORY
        reason == ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> CrashJournal.Kind.RESOURCES
        reason == ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> CrashJournal.Kind.START_FAILED
        else -> null
    }
