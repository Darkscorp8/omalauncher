package dev.omalauncher.linux

import android.content.Context
import android.os.FileObserver
import android.util.Log
import androidx.annotation.AnyThread
import dev.omalauncher.BuildConfig
import dev.omalauncher.storage.AtomicFiles
import dev.omalauncher.storage.DirectoryWatcher
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.runtime.battery
import dev.omalauncher.upgrade.Managed
import dev.omalauncher.upgrade.Policy
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private const val TAG = "phone"

/**
 * Only what the launcher was already allowed: nothing here asks for a permission; a widget's tap does that. A
 * request is a file in the runtime dir's phone/ (<id>.req, the command and its arguments, each ended by a NUL, so a
 * text can span lines), the answer <id>.done: `ok` and then the JSON, or `usage: ...`, `denied: ...` or `error: ...`,
 * which the script tells apart by exit code; like owl-send's inbox. <id>.ack, made as soon as a request is seen,
 * tells the script it is listening; <id>.wait (stamped while waiting for the user) lifts the time limit.
 */
class PhoneBridge(
    private val context: Context,
    private val proot: Proot,
    private val consent: BridgeConsent,
    private val scope: CoroutineScope,
    private val commands: (request: String) -> Map<String, PhoneCommand>,
) {
    private val inbox = phoneInbox(proot)
    private var observer: AutoCloseable? = null

    fun managed(): List<Managed> {
        val bin = File(proot.rootfs, "usr/local/bin")
        return listOf(
            Managed.asset(context, SCRIPT, File(bin, COMMAND), Policy.Owned, executable = true),
            // Agents told about `phone` in 0.20, and AGENTS.md files edited since, still call it that.
            Managed.text(File(bin, OLD_COMMAND), Policy.Owned, executable = true) {
                "#!/bin/sh\n# omalauncher: phone was the name of omalauncher until 0.20\nexec $COMMAND \"$@\"\n"
            },
        )
    }

    @AnyThread
    fun start() {
        if (observer != null) return
        inbox.mkdirs()
        inbox.listFiles()?.forEach { it.delete() }
        observer =
            DirectoryWatcher.shared.watch(inbox, FileObserver.CLOSE_WRITE or FileObserver.MOVED_TO) { _, path ->
                if (path == null || !path.endsWith(".req") || '/' in path) return@watch
                val id = path.removeSuffix(".req")
                runCatching { File(inbox, "$id.ack").createNewFile() }
                scope.launch { receive(id) }
            }
    }

    private suspend fun receive(id: String) {
        val request = File(inbox, "$id.req")
        val args = withContext(Dispatchers.IO) { runCatching { request.readText() }.getOrNull().also { request.delete() } }?.removeSuffix("\u0000")?.split('\u0000') ?: return
        val cmd = args[0]
        val reply =
            try {
                if (cmd in LEGACY_COMMANDS) consent.allowLegacy(BridgeConsent.GUEST_PRINCIPAL, cmd)
                val known = commands(id)
                when (cmd) {
                    VERSION -> version(known.keys)
                    else -> known[cmd]?.invoke(args.drop(1)) ?: PhoneAnswer.Usage("unknown command '$cmd'")
                }
            } catch (e: Exception) {
                Log.w(TAG, "phone $cmd failed", e)
                PhoneAnswer.Error("$cmd failed: ${e.message}")
            }
        withContext(Dispatchers.IO) {
            val ack = File(inbox, "$id.ack")
            if (reply is PhoneAnswer.Withdrawn) {
                ack.delete()
            } else if (ack.exists()) {
                runCatching { AtomicFiles.write(File(inbox, "$id.done"), (reply.text + "\n").toByteArray()) }
            }
        }
    }

    private fun version(known: Set<String>) =
        PhoneAnswer.Ok(
            Obj(mapOf("version" to Str(BuildConfig.VERSION_NAME), "versionCode" to Num(BuildConfig.VERSION_CODE.toDouble()), "commands" to Lst((known - LauncherCommands.UNLISTED + VERSION).map(::Str)))),
        )

    private companion object {
        const val COMMAND = "omalauncher"
        const val OLD_COMMAND = "phone"
        const val SCRIPT = "$COMMAND.sh"
        const val VERSION = "version"
        val LEGACY_COMMANDS = setOf("location", "calendar", "battery", "environment", "steps", "share", "version", "notify", "airpods", "capabilities", "apps", "folders", "ls", "get", "put", "pick", "link", "devices", "job", "ask", "screen")
    }
}

internal fun phoneInbox(proot: Proot) = File(proot.runtimeDir, "phone")

internal const val WAIT_BEAT_MS = 10_000L
internal const val WAIT_CHECK_MS = 1_000L

internal suspend fun <T> awaitingUser(
    inbox: File,
    request: String,
    gone: () -> Boolean,
    wait: suspend () -> T,
): T? {
    val marker = File(inbox, "$request.wait")
    return coroutineScope {
        val answer = CompletableDeferred<T?>()
        val beat =
            launch(Dispatchers.IO) {
                while (true) {
                    AtomicFiles.write(marker, "${System.currentTimeMillis()}\n".toByteArray())
                    delay(WAIT_BEAT_MS)
                }
            }
        val answering = launch { answer.complete(wait()) }
        val withdrawing =
            launch(Dispatchers.IO) {
                while (!gone()) delay(WAIT_CHECK_MS)
                answer.complete(null)
            }
        try {
            answer.await()
        } finally {
            withContext(NonCancellable) {
                answering.cancelAndJoin()
                withdrawing.cancelAndJoin()
                beat.cancelAndJoin()
                marker.delete()
            }
        }
    }
}
