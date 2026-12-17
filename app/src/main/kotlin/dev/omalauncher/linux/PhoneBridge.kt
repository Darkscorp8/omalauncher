package dev.omalauncher.linux

import android.content.Context
import android.os.FileObserver
import android.util.Log
import androidx.annotation.AnyThread
import dev.omalauncher.BuildConfig
import dev.omalauncher.storage.AtomicFiles
import dev.omalauncher.storage.Conflict
import dev.omalauncher.storage.ConflictCause
import dev.omalauncher.storage.IncomingSide
import dev.omalauncher.storage.LocalSide
import dev.omalauncher.storage.PhoneFolders
import dev.omalauncher.storage.PhoneSide
import dev.omalauncher.storage.Report
import dev.omalauncher.storage.Transfer
import dev.omalauncher.system.Capabilities
import dev.omalauncher.system.Capability
import dev.omalauncher.system.CapabilityFact
import dev.omalauncher.system.capabilitiesValue
import dev.omalauncher.storage.TransferConflict
import dev.omalauncher.storage.TransferUnsupported
import dev.omalauncher.storage.Entry.Kind
import dev.omalauncher.PickActivity
import dev.omalauncher.R
import dev.omalauncher.storage.mimeOf
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.runtime.battery
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import androidx.core.content.FileProvider
import dev.omalauncher.system.postLinuxNotification
import dev.omalauncher.upgrade.Managed
import dev.omalauncher.upgrade.Policy
import dev.omalauncher.widgets.lang.Bool
import dev.omalauncher.widgets.lang.Json
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Value
import dev.omalauncher.widgets.lang.bool
import dev.omalauncher.widgets.runtime.Aap
import dev.omalauncher.widgets.runtime.AirPods
import dev.omalauncher.widgets.runtime.PhoneCalendar
import dev.omalauncher.widgets.runtime.PhoneLocation
import dev.omalauncher.widgets.runtime.StepCounter
import dev.omalauncher.widgets.runtime.Surroundings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

private const val TAG = "phone"

/**
 * Only what the launcher was already allowed: nothing here asks for a permission; a widget's tap does that. A
 * request is a file in the runtime dir's phone/ (<id>.req, the command and its arguments, each ended by a NUL, so a
 * text can span lines), the answer <id>.done: `ok` and then the JSON, or `usage: ...`, `denied: ...` or `error: ...`,
 * which the script tells apart by exit code; like owl-send's inbox. <id>.ack, made as soon as a request is seen,
 * tells the script the launcher is listening, so it waits longer for a slow answer.
 */
class PhoneBridge(
    private val context: Context,
    private val proot: Proot,
    private val location: PhoneLocation,
    private val calendar: PhoneCalendar,
    private val steps: StepCounter,
    private val airpods: () -> AirPods,
    private val surroundings: () -> Surroundings,
    private val folders: PhoneFolders,
    private val transfer: Transfer,
    private val capabilities: Capabilities,
    private val link: () -> ComputerLink,
    private val deviceSync: () -> DeviceSync,
    private val scope: CoroutineScope,
    private val tasks: dev.omalauncher.system.TaskCenter? = null,
    private val consent: BridgeConsent? = null,
    private val jobStore: (() -> dev.omalauncher.jobs.JobStore)? = null,
    private val jobRunner: (() -> dev.omalauncher.jobs.JobRunner)? = null,
    private val jobCoordinator: (() -> dev.omalauncher.jobs.JobCoordinator)? = null,
) {
    private val inbox = File(proot.runtimeDir, "phone")
    private var observer: FileObserver? = null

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
            object : FileObserver(inbox, CLOSE_WRITE or MOVED_TO) {
                override fun onEvent(
                    event: Int,
                    path: String?,
                ) {
                    if (path == null || !path.endsWith(".req") || '/' in path) return
                    val id = path.removeSuffix(".req")
                    runCatching { File(inbox, "$id.ack").createNewFile() }
                    scope.launch { receive(id) }
                }
            }.also { it.startWatching() }
    }

    private suspend fun receive(id: String) {
        val request = File(inbox, "$id.req")
        val args = withContext(Dispatchers.IO) { runCatching { request.readText() }.getOrNull().also { request.delete() } }?.removeSuffix("\u0000")?.split('\u0000') ?: return
        val cmd = args[0]
        val reply =
            try {
                val interactiveLegacy =
                    cmd in
                        setOf(
                            "location",
                            "calendar",
                            "battery",
                            "environment",
                            "steps",
                            "share",
                            "version",
                            "notify",
                            "airpods",
                            "capabilities",
                            "folders",
                            "ls",
                            "get",
                            "put",
                            "pick",
                            "link",
                            "devices",
                            "job",
                            "ask",
                        )
                val decision =
                    if (consent != null && cmd !in setOf("task", "mcp")) {
                        consent.authorize(BridgeConsent.GUEST_PRINCIPAL, cmd, "*", interactiveLegacy = interactiveLegacy)
                    } else {
                        ConsentDecision.ALLOW
                    }
                if (decision != ConsentDecision.ALLOW) {
                    Answer.Denied("consent ${decision.wire} for $cmd")
                } else {
                    when (cmd) {
                        "location" -> location()
                        "calendar" -> calendar(args.getOrNull(1))
                        "battery" -> battery()
                        "environment" -> environment()
                        "steps" -> steps()
                        "share" -> share(args.drop(1).filter { it.isNotEmpty() })
                        "version" -> Answer.Ok(Obj(mapOf("version" to Str(BuildConfig.VERSION_NAME), "versionCode" to Num(BuildConfig.VERSION_CODE.toDouble()), "commands" to Lst(COMMANDS.map(::Str)))))
                        "notify" -> notify(args.getOrNull(1).orEmpty(), args.getOrNull(2)?.takeIf { it.isNotEmpty() })
                        "airpods" -> airpods(args.getOrNull(1)?.takeIf { it.isNotEmpty() }, args.getOrNull(2))
                        "capabilities" -> capabilityAnswer(args.drop(1))
                        "folders" -> withContext(Dispatchers.IO) { folders() }
                        "ls" -> withContext(Dispatchers.IO) { ls(args.getOrNull(1).orEmpty()) }
                        "get" -> withContext(Dispatchers.IO) { get(args.drop(1)) }
                        "put" -> withContext(Dispatchers.IO) { put(args.drop(1)) }
                        "pick" -> pick(args.getOrNull(1)?.takeIf { it.isNotEmpty() } ?: Proot.GUEST_DOWNLOADS)
                        "link" -> link().handle(args.drop(1), deviceSync())
                        "devices" -> link().devices(args.drop(1), deviceSync())
                        "task" -> taskCommand(args.drop(1))
                        "job" -> jobCommand(args.drop(1))
                        "ask" -> askCommand(args.drop(1))
                        "mcp" -> mcpCommand(args.drop(1))
                        else -> Answer.Usage("unknown command '$cmd'")
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "phone $cmd failed", e)
                Answer.Error("$cmd failed: ${e.message}")
            }
        val text = reply.text
        withContext(Dispatchers.IO) {
            if (File(inbox, "$id.ack").exists()) runCatching { AtomicFiles.write(File(inbox, "$id.done"), (text + "\n").toByteArray()) }
        }
    }

    private suspend fun location(): Answer {
        location.recheck()
        val v = location.updates().settle(LOCATION_MS) { !it.flag("granted") || it.flag("available") }
        return when {
            v == null || !v.flag("granted") -> Answer.Denied(NOT_ALLOWED.format("location"))
            !v.flag("available") -> Answer.Error("no location yet; is location on, and the launcher in front?")
            else -> Answer.Ok(v.without("granted", "available"))
        }
    }

    private suspend fun calendar(days: String?): Answer {
        val n = if (days.isNullOrEmpty()) DAYS else days.toIntOrNull()?.takeIf { it in 1..MAX_DAYS } ?: return Answer.Usage("days: 1 to $MAX_DAYS")
        val events = calendar.read(n, MAX_EVENTS) ?: return Answer.Denied(NOT_ALLOWED.format("calendar"))
        return Answer.Ok(Lst(events))
    }

    private fun notify(
        title: String,
        text: String?,
    ): Answer {
        if (title.isBlank()) return Answer.Usage("notify: a title")
        val posted = context.postLinuxNotification(title, text)
        return if (posted) Answer.Ok(null) else Answer.Denied(NO_NOTIFICATIONS)
    }

    private suspend fun environment(): Answer {
        val v = withTimeoutOrNull(ENVIRONMENT_MS) { surroundings().updates().first() } ?: return Answer.Error("the sensors didn't answer")
        if ((v as Obj).fields.values.all { it == Null }) return Answer.Error("this phone has no air pressure, light, temperature or humidity sensor")
        return Answer.Ok(v)
    }

    private fun steps(): Answer {
        steps.recheck()
        val v = steps.now() as Obj
        return when {
            v.fields["available"] != bool(true) -> Answer.Error("no step counter: this phone has none, or this is the launcher from Google Play")
            v.fields["granted"] != bool(true) -> Answer.Denied(NOT_ALLOWED.format("physical activity"))
            v.fields["since"] == Null -> Answer.Error("no steps counted yet; the launcher counts from when it was allowed")
            else -> Answer.Ok(v.without("granted", "available"))
        }
    }

    private fun battery(): Answer {
        val saver = context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
        val v = battery(context) as Obj
        return Answer.Ok(Obj(v.fields + ("saver" to bool(saver))))
    }

    /** Only files Linux sees, through the launcher's FileProvider, which can't reach the launcher's own. */
    private suspend fun share(paths: List<String>): Answer {
        if (paths.isEmpty()) return Answer.Usage("share: one or more files")
        val uris = ArrayList<Uri>()
        val mimes = HashSet<String>()
        for (path in paths) {
            val file = withContext(Dispatchers.IO) { proot.guestFile(path)?.takeIf { it.isFile } }
            val uri = file?.let { runCatching { FileProvider.getUriForFile(context, context.packageName + ".files", it) }.getOrNull() } ?: return Answer.Error("share: $path can't be handed to Android")
            uris += uri
            mimes += mimeOf(file.name) ?: "*/*"
        }
        val mime = mimes.singleOrNull() ?: mimes.map { it.substringBefore('/') }.toSet().singleOrNull()?.let { "$it/*" } ?: "*/*"
        val send =
            if (uris.size == 1) {
                Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
            } else {
                Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            }.setType(mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                // The apps in the sheet read the uris through the clip, which the chooser passes on.
                .apply { clipData = ClipData.newUri(context.contentResolver, "", uris[0]).also { c -> uris.drop(1).forEach { c.addItem(ClipData.Item(it)) } } }
        return try {
            context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
            Answer.Ok(null)
        } catch (e: ActivityNotFoundException) {
            Answer.Error("share: no app to share with")
        }
    }

    private fun folders(): Answer = Answer.Ok(Lst(folders.folders().map { Obj(mapOf("name" to Str(it.name))) }))

    private fun ls(path: String): Answer {
        if (path.isEmpty()) return folders()
        val doc = folders.find(path) ?: return noSuch(path)
        val docs = if (doc.isDir) folders.list(doc) else listOf(doc)
        return Answer.Ok(
            Lst(
                docs.map {
                    Obj(mapOf("name" to Str(it.name), "dir" to bool(it.isDir), "size" to Num(it.size.toDouble()), "modified" to Num((it.modified / 1000).toDouble())))
                },
            ),
        )
    }

    private suspend fun get(args: List<String>): Answer {
        val (writing, words) = Writing.parse(args) ?: return Answer.Usage(GET_USAGE)
        if (words.size < 2) return Answer.Usage("get: <folder>/<path>... <linux path>")
        val phone = PhoneSide(folders)
        val sources = words.dropLast(1)
        sources.firstOrNull { phone.entry(it) == null }?.let { return noSuch(it) }
        val dest = proot.guestFs.normalize(words.last())
        val destFile = proot.guestFile(dest) ?: return Answer.Error("get: $dest is out of Linux")
        if (sources.size > 1 && !destFile.isDirectory) return Answer.Usage("get: $dest isn't a folder")
        return copying(writing) {
            copied(PhoneCopy.run(transfer, phone, sources, LocalSide, destFile.path, writing), writtenLocal = true)
        }
    }

    private suspend fun put(args: List<String>): Answer {
        val (writing, words) = Writing.parse(args) ?: return Answer.Usage(PUT_USAGE)
        if (words.size < 2) return Answer.Usage("put: <linux path>... <folder>[/path]")
        val sources = words.dropLast(1).map { p -> proot.guestFile(p)?.takeIf { it.exists() }?.path ?: return Answer.Error("put: $p can't be read from Linux") }
        val dest = words.last().trim('/')
        val phone = PhoneSide(folders)
        if (phone.entry(dest)?.kind != Kind.DIR) {
            val parent = phone.parent(dest)
            if (sources.size > 1 || parent == null || phone.entry(parent)?.kind != Kind.DIR) return noSuch(dest)
        }
        return copying(writing) {
            copied(PhoneCopy.run(transfer, LocalSide, sources, phone, dest, writing), writtenLocal = false)
        }
    }

    private suspend fun pick(dir: String): Answer {
        val into = withContext(Dispatchers.IO) { proot.guestFile(dir)?.takeIf { it.isDirectory || (dir == Proot.GUEST_DOWNLOADS && it.mkdirs()) } } ?: return Answer.Usage("pick: $dir isn't a folder")
        val picked = PickActivity.picked()
        try {
            context.startActivity(Intent(context, PickActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: ActivityNotFoundException) {
            return Answer.Error("pick: no file picker")
        }
        val uris = withTimeoutOrNull(PICK_MS) { picked.await() } ?: emptyList()
        if (uris.isEmpty()) return Answer.Error("nothing picked")
        val incoming = IncomingSide(withContext(Dispatchers.IO) { uris.map(folders::incoming) })
        val report = transfer.runAndReport(incoming, incoming.picks, LocalSide, into.path, move = false, conflict = Conflict.RENAME)
        return Answer.Ok(Lst(report.written.map { Str(guestOf(it)) }))
    }

    private suspend fun copying(
        writing: Writing,
        copy: suspend () -> Answer,
    ): Answer =
        try {
            copy()
        } catch (e: TransferConflict) {
            when (e.reason) {
                ConflictCause.EXISTS -> Answer.Error("${e.name} is already there; --replace writes over it")
                ConflictCause.CHANGED -> Answer.Error("${e.name} isn't the version --was=${writing.was} names; nothing was written")
                ConflictCause.MISSING -> Answer.Error("${e.name} isn't there to replace for --was=${writing.was}")
            }
        } catch (e: TransferUnsupported) {
            Answer.Usage("--was: ${e.message}")
        }

    private fun copied(
        report: Report,
        writtenLocal: Boolean,
    ): Answer.Ok {
        val written = report.written.map { if (writtenLocal) guestOf(it) else it }
        val kept = report.kept.map { k -> Obj(mapOf("path" to Str(if (writtenLocal) k.path else guestOf(k.path)), "why" to Str(k.why.name.lowercase()))) }
        return Answer.Ok(Obj(mapOf("written" to Lst(written.map(::Str)), "kept" to Lst(kept))))
    }

    private fun guestOf(host: String): String = proot.guestPath(File(host)) ?: host

    private fun noSuch(path: String): Answer {
        val name = path.trim('/').substringBefore('/')
        return if (folders.folders().none { it.name == name }) {
            Answer.Denied("no phone folder '$name'; `omalauncher folders` lists them, and the launcher's settings (permissions) add one")
        } else {
            Answer.Error("no $path")
        }
    }

    private fun capabilityAnswer(names: List<String>): Answer {
        val asked =
            if (names.isEmpty()) {
                Capability.entries
            } else {
                names.map { Capability.named(it) ?: return Answer.Usage("capabilities: no capability '$it'; `omalauncher capabilities` lists them") }
            }
        val facts: Map<Capability, CapabilityFact> = asked.associateWith(capabilities::read)
        return Answer.Ok(Obj(mapOf("version" to Num(CAPABILITIES_VERSION.toDouble()), "capabilities" to capabilitiesValue(facts))))
    }

    private suspend fun airpods(
        word: String?,
        arg: String?,
    ): Answer {
        if (word != null && word !in CONTROLS) return Answer.Usage("airpods: one of ${CONTROLS.joinToString(", ")}")
        val pods = airpods()
        pods.recheck()
        if (!pods.supported) return Answer.Error("this phone can't link to AirPods (Android 16 QPR3 or later)")
        if (!pods.granted) return Answer.Denied(NOT_ALLOWED.format("Bluetooth"))
        if (!pods.enabled) return Answer.Error("Bluetooth is off")
        val updates = pods.updates()
        val v = updates.settle(AIRPODS_MS) { it.flag("connected") && (it.has("left") || it.has("right") || it.has("headset")) }
        if (v == null || !v.flag("connected")) return Answer.Error("no AirPods connected")
        if (word == null) return Answer.Ok(v.without("supported", "granted"))
        pods.control(word, arg?.takeIf { it.isNotEmpty() }?.let(::argument))
        // A listening mode comes back from the AirPods; the other settings stand as sent at once.
        val after = updates.settle(CONTROL_MS) { it != v } ?: v
        return Answer.Ok(after.without("supported", "granted"))
    }

    private suspend fun jobCommand(args: List<String>): Answer {
        val store = jobStore?.invoke() ?: return Answer.Error("jobs unavailable")
        val runner = jobRunner?.invoke() ?: return Answer.Error("jobs unavailable")
        val coord = jobCoordinator?.invoke()
        val sub = args.getOrNull(0)?.takeIf { it.isNotEmpty() } ?: return Answer.Usage("job: list|add|run|pause|resume|rm|logs")
        return when (sub) {
            "list" -> {
                val items =
                    store.currentEntries().map { e ->
                        Obj(
                            buildMap {
                                put("id", Str(e.spec.id))
                                put("title", Str(e.spec.title))
                                put("agent", Str(e.spec.agent))
                                put("mode", Str(e.spec.mode.wire))
                                put("paused", Bool(e.paused))
                                put("approved", Bool(e.approved))
                                put("schedule", Str(e.spec.schedule))
                                e.nextRunAtMs?.let { put("nextRunAtMs", Num(it.toDouble())) }
                                e.lastRun?.let { put("lastStatus", Str(it.status.wire)) }
                            },
                        )
                    }
                Answer.Ok(Lst(items))
            }
            "add" -> {
                val rawId = args.getOrNull(1)?.takeIf { it.isNotEmpty() } ?: return Answer.Usage("job add <id> <agent> <schedule> <prompt>")
                val agent = args.getOrNull(2)?.takeIf { it.isNotEmpty() } ?: return Answer.Usage("job add <id> <agent> <schedule> <prompt>")
                val schedule = args.getOrNull(3) ?: return Answer.Usage("job add <id> <agent> <schedule> <prompt>")
                val prompt = args.drop(4).filter { it.isNotEmpty() }.joinToString(" ")
                if (prompt.isEmpty()) return Answer.Usage("job add <id> <agent> <schedule> <prompt>")
                dev.omalauncher.jobs.Schedule.parse(schedule).getOrElse {
                    return Answer.Usage("invalid schedule: ${it.message}")
                }
                val id = dev.omalauncher.jobs.JobSpec.sanitizeId(rawId)
                val spec =
                    dev.omalauncher.jobs.JobSpec(
                        id = id,
                        title = id,
                        agent = agent,
                        prompt = prompt,
                        schedule = schedule,
                        paused = true,
                    )
                withContext(Dispatchers.IO) { store.saveFromGuest(spec) }
                coord?.reconcile()
                Answer.Ok(Obj(mapOf("id" to Str(id), "paused" to Bool(true), "approved" to Bool(false))))
            }
            "run" -> {
                val id = args.getOrNull(1)?.takeIf { it.isNotEmpty() } ?: return Answer.Usage("job run <id>")
                val entry = store.find(id) ?: return Answer.Error("no such job: $id")
                if (!entry.approved) return Answer.Denied("job '$id' requires approval on the phone")
                val rec = runner.startJob(entry.spec) ?: return Answer.Denied("job '$id' cannot start")
                Answer.Ok(Obj(mapOf("runId" to Str(rec.runId), "status" to Str(rec.status.wire))))
            }
            "pause" -> {
                val id = args.getOrNull(1)?.takeIf { it.isNotEmpty() } ?: return Answer.Usage("job pause <id>")
                if (!store.setPaused(id, true)) return Answer.Error("no such job: $id")
                coord?.reconcile()
                Answer.Ok(Obj(mapOf("id" to Str(id), "paused" to Bool(true))))
            }
            "resume" -> {
                val id = args.getOrNull(1)?.takeIf { it.isNotEmpty() } ?: return Answer.Usage("job resume <id>")
                val entry = store.find(id) ?: return Answer.Error("no such job: $id")
                if (!entry.approved) return Answer.Denied("job '$id' requires approval on the phone")
                if (!store.setPaused(id, false)) return Answer.Error("no such job: $id")
                coord?.reconcile()
                Answer.Ok(Obj(mapOf("id" to Str(id), "paused" to Bool(false))))
            }
            "rm" -> {
                val id = args.getOrNull(1)?.takeIf { it.isNotEmpty() } ?: return Answer.Usage("job rm <id>")
                if (!store.delete(id)) return Answer.Error("no such job: $id")
                coord?.reconcile()
                Answer.Ok(Obj(mapOf("id" to Str(id), "deleted" to Bool(true))))
            }
            "logs" -> {
                val id = args.getOrNull(1)?.takeIf { it.isNotEmpty() } ?: return Answer.Usage("job logs <id>")
                val last = store.listRuns(id).firstOrNull() ?: return Answer.Error("no runs for job: $id")
                val log = withContext(Dispatchers.IO) { store.readRunLog(id, last.runId) }
                Answer.Ok(
                    Obj(
                        mapOf(
                            "runId" to Str(last.runId),
                            "status" to Str(last.status.wire),
                            "log" to Str(log),
                        ),
                    ),
                )
            }
            else -> Answer.Usage("job: list|add|run|pause|resume|rm|logs")
        }
    }

    private suspend fun askCommand(args: List<String>): Answer {
        val center = tasks ?: return Answer.Error("task center unavailable")
        val sep = args.indexOf("--")
        val optArgs = if (sep >= 0) args.subList(0, sep) else emptyList()
        val words = (if (sep >= 0) args.subList(sep + 1, args.size) else args).filter { it.isNotEmpty() }
        val question = words.joinToString(" ").trim()
        if (question.isEmpty()) return Answer.Usage("ask: <question> [--options=a,b]")
        val options =
            optArgs
                .firstOrNull { it.startsWith("--options=") }
                ?.removePrefix("--options=")
                ?.split(',')
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?: emptyList()

        val deferred = kotlinx.coroutines.CompletableDeferred<Answer>()
        val taskId = "ask:${System.nanoTime()}"
        val actions =
            if (options.isNotEmpty()) {
                listOf(
                    dev.omalauncher.system.TaskAction(
                        id = "reply",
                        label = context.getString(dev.omalauncher.R.string.voice_allow),
                        reply = true,
                        choices = options,
                    ),
                    dev.omalauncher.system.TaskAction(
                        id = "deny",
                        label = context.getString(dev.omalauncher.R.string.voice_deny),
                    ),
                )
            } else {
                listOf(
                    dev.omalauncher.system.TaskAction(
                        id = "allow",
                        label = context.getString(dev.omalauncher.R.string.voice_allow),
                    ),
                    dev.omalauncher.system.TaskAction(
                        id = "deny",
                        label = context.getString(dev.omalauncher.R.string.voice_deny),
                    ),
                )
            }
        center.upsert(
            dev.omalauncher.system.TaskRecord(
                id = taskId,
                kind = dev.omalauncher.system.TaskKind.AGENT_RUN,
                title = context.getString(dev.omalauncher.R.string.jobs_ask_title),
                state = dev.omalauncher.system.TaskState.WAITING_FOR_USER,
                detail = question,
                startedAtMs = System.currentTimeMillis(),
                actions = actions,
                canCancel = true,
            ),
            dev.omalauncher.system.TaskCallbacks(
                onAction = { actionId ->
                    when (actionId) {
                        "allow" -> deferred.complete(Answer.Ok(Str("yes")))
                        "deny" -> deferred.complete(Answer.Denied("denied"))
                    }
                },
                onReply = { _, text ->
                    deferred.complete(Answer.Ok(Str(text)))
                },
                onCancel = {
                    deferred.complete(Answer.Denied("cancelled"))
                },
            ),
        )
        val result = withTimeoutOrNull(PICK_MS) { deferred.await() } ?: Answer.Error("timed out")
        center.remove(taskId)
        return result
    }

    private suspend fun taskCommand(args: List<String>): Answer {
        val center = tasks ?: return Answer.Error("task center unavailable")
        val sub = args.getOrNull(0)?.takeIf { it.isNotEmpty() } ?: return Answer.Usage("task: list|show|watch|stop")
        return when (sub) {
            "list" -> {
                val dec = consent?.authorize(BridgeConsent.GUEST_PRINCIPAL, "task.list", "*", interactiveLegacy = true) ?: ConsentDecision.ALLOW
                if (dec != ConsentDecision.ALLOW) return Answer.Denied("consent ${dec.wire} for task.list")
                Answer.Ok(Lst(center.snapshot().map(::taskToValue)))
            }
            "show" -> {
                val id = args.getOrNull(1)?.takeIf { it.isNotEmpty() } ?: return Answer.Usage("task show <id>")
                val dec = consent?.authorize(BridgeConsent.GUEST_PRINCIPAL, "task.show", id, interactiveLegacy = true) ?: ConsentDecision.ALLOW
                if (dec != ConsentDecision.ALLOW) return Answer.Denied("consent ${dec.wire} for task.show")
                val rec = center.find(id) ?: return Answer.Error("no such task '$id'")
                Answer.Ok(taskToValue(rec, includeLog = true))
            }
            "watch" -> {
                val targetId = args.getOrNull(1)?.takeIf { it.isNotEmpty() && it.toIntOrNull() == null }
                val rawSec = (if (targetId == null) args.getOrNull(1) else args.getOrNull(2))?.toLongOrNull() ?: 15L
                val timeoutMs = rawSec.coerceIn(1L, 30L) * 1000L
                val dec = consent?.authorize(BridgeConsent.GUEST_PRINCIPAL, "task.watch", targetId ?: "*", interactiveLegacy = true) ?: ConsentDecision.ALLOW
                if (dec != ConsentDecision.ALLOW) return Answer.Denied("consent ${dec.wire} for task.watch")
                val initial = if (targetId != null) center.find(targetId) else null
                if (targetId != null && initial != null && initial.state.isTerminal) {
                    return Answer.Ok(taskToValue(initial, includeLog = true))
                }
                val initialSnap = center.snapshot()
                val changed =
                    withTimeoutOrNull(timeoutMs) {
                        center.tasks.first { list ->
                            if (targetId != null) {
                                val current = list.firstOrNull { it.id == targetId }
                                current != null && (current != initial || current.state.isTerminal)
                            } else {
                                list != initialSnap
                            }
                        }
                    }
                return if (targetId != null) {
                    val rec = (changed ?: center.tasks.value).firstOrNull { it.id == targetId } ?: return Answer.Error("no such task '$targetId'")
                    Answer.Ok(taskToValue(rec, includeLog = true))
                } else {
                    Answer.Ok(Lst((changed ?: center.tasks.value).map { taskToValue(it) }))
                }
            }
            "stop" -> {
                val id = args.getOrNull(1)?.takeIf { it.isNotEmpty() } ?: return Answer.Usage("task stop <id>")
                val dec = consent?.authorize(BridgeConsent.GUEST_PRINCIPAL, "task.stop", id, interactiveLegacy = false) ?: ConsentDecision.DENY
                if (dec != ConsentDecision.ALLOW) return Answer.Denied("consent ${dec.wire} for task.stop")
                if (!center.cancel(id)) return Answer.Error("cannot stop task '$id'")
                Answer.Ok(Obj(mapOf("stopped" to Str(id))))
            }
            else -> Answer.Usage("task: list|show|watch|stop")
        }
    }

    private suspend fun mcpCommand(args: List<String>): Answer {
        val sub = args.getOrNull(0)?.takeIf { it.isNotEmpty() } ?: return Answer.Usage("mcp: tools|call <name> [json]")
        return when (sub) {
            "tools" -> {
                val tools =
                    listOf(
                        "task_status" to "Read active and recent launcher tasks",
                        "notify" to "Post a notification on the phone",
                        "capabilities" to "Read phone capabilities",
                        "battery" to "Read phone battery state",
                        "ask_user" to "Request user confirmation in Activity",
                    ).map { (name, desc) -> Obj(mapOf("name" to Str(name), "description" to Str(desc))) }
                Answer.Ok(Lst(tools))
            }
            "call" -> {
                val tool = args.getOrNull(1)?.takeIf { it.isNotEmpty() } ?: return Answer.Usage("mcp call <name> [json]")
                val payload = args.getOrNull(2)?.takeIf { it.isNotEmpty() }?.let { Json.parseOrText(it) as? Obj }
                val readOnly = tool in setOf("task_status", "capabilities", "battery")
                val dec = consent?.authorize(BridgeConsent.GUEST_PRINCIPAL, "mcp.$tool", tool, interactiveLegacy = readOnly) ?: if (readOnly) ConsentDecision.ALLOW else ConsentDecision.DENY
                if (dec != ConsentDecision.ALLOW) return Answer.Denied("consent ${dec.wire} for mcp.$tool")
                when (tool) {
                    "task_status" -> {
                        val list = tasks?.snapshot().orEmpty().map { taskToValue(it) }
                        Answer.Ok(Lst(list))
                    }
                    "notify" -> {
                        val title = (payload?.fields?.get("title") as? Str)?.v.orEmpty()
                        val text = (payload?.fields?.get("text") as? Str)?.v
                        notify(title, text)
                    }
                    "capabilities" -> capabilityAnswer(emptyList())
                    "battery" -> battery()
                    "ask_user" -> {
                        val question = (payload?.fields?.get("question") as? Str)?.v ?: return Answer.Usage("ask_user requires question")
                        val center = tasks ?: return Answer.Error("task center unavailable")
                        val id = "mcp-ask-${System.currentTimeMillis()}"
                        val deferred = kotlinx.coroutines.CompletableDeferred<Boolean>()
                        center.upsert(
                            dev.omalauncher.system.TaskRecord(
                                id = id,
                                kind = dev.omalauncher.system.TaskKind.OTHER,
                                title = "Agent question",
                                state = dev.omalauncher.system.TaskState.WAITING_FOR_USER,
                                detail = question,
                                startedAtMs = System.currentTimeMillis(),
                                actions = listOf(
                                    dev.omalauncher.system.TaskAction("allow", "Allow"),
                                    dev.omalauncher.system.TaskAction("deny", "Deny"),
                                ),
                            ),
                            dev.omalauncher.system.TaskCallbacks(
                                onAction = { act ->
                                    val ok = act == "allow"
                                    center.update(id) {
                                        it.copy(
                                            state = if (ok) dev.omalauncher.system.TaskState.DONE else dev.omalauncher.system.TaskState.CANCELLED,
                                            result = if (ok) "Allowed" else "Denied",
                                        )
                                    }
                                    deferred.complete(ok)
                                },
                                onCancel = { deferred.complete(false) },
                            ),
                        )
                        val allowed = withTimeoutOrNull(30_000L) { deferred.await() } ?: false
                        Answer.Ok(Obj(mapOf("allowed" to bool(allowed))))
                    }
                    else -> Answer.Usage("unknown mcp tool '$tool'")
                }
            }
            else -> Answer.Usage("mcp: tools|call <name> [json]")
        }
    }

    private fun taskToValue(
        task: dev.omalauncher.system.TaskRecord,
        includeLog: Boolean = false,
    ): Value {
        val fields =
            mutableMapOf<String, Value>(
                "id" to Str(task.id),
                "kind" to Str(task.kind.wire),
                "title" to Str(task.title),
                "state" to Str(task.state.wire),
                "startedAt" to Num(task.startedAtMs.toDouble()),
                "canCancel" to bool(task.canCancel),
                "canResume" to bool(task.canResume),
                "runLate" to bool(task.runLate),
            )
        task.detail?.let { fields["detail"] = Str(it) }
        task.finishedAtMs?.let { fields["finishedAt"] = Num(it.toDouble()) }
        task.result?.let { fields["result"] = Str(it) }
        when (val p = task.progress) {
            is dev.omalauncher.system.TaskProgress.Fraction -> {
                fields["progress"] = Num(p.current.toDouble())
                fields["total"] = Num(p.total.toDouble())
            }
            dev.omalauncher.system.TaskProgress.Indeterminate -> fields["indeterminate"] = bool(true)
            dev.omalauncher.system.TaskProgress.None -> Unit
        }
        if (includeLog && task.log.isNotEmpty()) {
            fields["log"] = Lst(task.log.takeLast(40).map(::Str))
        }
        return Obj(fields)
    }

    internal sealed class Answer(
        val text: String,
    ) {
        class Ok(
            value: Value?,
        ) : Answer("ok" + (value?.let { "\n" + (Json.write(it) ?: "null") } ?: ""))

        /** Nothing to say: exit code 1. */
        class Error(
            message: String,
        ) : Answer("error: $message")

        /** Wrong arguments: exit code 2. */
        class Usage(
            message: String,
        ) : Answer("usage: $message")

        /** Not allowed: exit code 3. */
        class Denied(
            message: String,
        ) : Answer("denied: $message")
    }

    private companion object {
        const val COMMAND = "omalauncher"
        const val OLD_COMMAND = "phone"
        const val GET_USAGE = "get: [--replace] [--was=<mtime>] <folder/path>... <linux path>"
        const val PUT_USAGE = "put: [--replace] [--was=<mtime>] <linux path>... <folder>[/path]"
        const val SCRIPT = "$COMMAND.sh"
        const val CAPABILITIES_VERSION = 1
        val COMMANDS = listOf("location", "calendar", "airpods", "battery", "environment", "steps", "capabilities", "notify", "share", "folders", "ls", "get", "put", "pick", "devices", "task", "job", "ask", "mcp", "version")
        const val NO_NOTIFICATIONS = "the launcher may not post notifications; turn them on in its settings (permissions), or the \"agents and scripts\" ones in Android's"
        const val NOT_ALLOWED = "the launcher isn't allowed the %s; a widget that shows it asks, or Android's settings for the app"
        const val LOCATION_MS = 10_000L
        const val AIRPODS_MS = 12_000L
        const val CONTROL_MS = 2_000L
        const val ENVIRONMENT_MS = 3_000L
        /** Under the script's 2 minutes, so a picker left open says nothing was picked. */
        const val PICK_MS = 110_000L
        const val DAYS = 14
        const val MAX_DAYS = 366
        const val MAX_EVENTS = 1000
        val CONTROLS = Aap.MODES + listOf("next", "conversation", "oneBud", "earDetection", "adaptiveLevel")

        fun argument(text: String): Value =
            when (text) {
                "on" -> bool(true)
                "off" -> bool(false)
                else -> Json.parseOrText(text)
            }

        fun Value.flag(key: String) = ((this as? Obj)?.fields?.get(key) as? Bool)?.v == true

        fun Value.has(key: String) = (this as? Obj)?.fields?.get(key).let { it != null && it != Null && !(it is Num && it.v.isNaN()) }

        fun Value.without(vararg keys: String): Value = (this as? Obj)?.let { o -> Obj(o.fields - keys.toSet()) } ?: this

        suspend fun <T> Flow<T>.settle(
            ms: Long,
            done: (T) -> Boolean,
        ): T? {
            var last: T? = null
            return withTimeoutOrNull(ms) { onEach { last = it }.first(done) } ?: last
        }
    }
}
