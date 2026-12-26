package dev.omalauncher.linux

import android.content.Context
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
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Value
import dev.omalauncher.widgets.lang.bool
import dev.omalauncher.widgets.runtime.PhoneCalendar
import dev.omalauncher.widgets.runtime.PhoneLocation
import kotlinx.coroutines.Dispatchers
import dev.omalauncher.apps.AndroidApp
import dev.omalauncher.apps.AppLinks
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

class PhoneCommands(
    private val context: Context,
    private val proot: Proot,
    private val location: PhoneLocation,
    private val calendar: PhoneCalendar,
    private val folders: PhoneFolders,
    private val transfer: Transfer,
    private val capabilities: Capabilities,
    private val androidApps: () -> List<AndroidApp>,
    private val screen: () -> ScreenCommands,
) {
    val all: Map<String, PhoneCommand> =
        linkedMapOf(
            "location" to { _ -> location() },
            "calendar" to { args -> calendar(args.getOrNull(0)) },
            "battery" to { _ -> battery() },
            "capabilities" to { args -> capabilityAnswer(args) },
            "apps" to { args -> appsAnswer(args.getOrNull(0)?.takeIf { it.isNotEmpty() }) },
            "notify" to { args -> notify(args.getOrNull(0).orEmpty(), args.getOrNull(1)?.takeIf { it.isNotEmpty() }) },
            "share" to { args -> share(args.filter { it.isNotEmpty() }) },
            "folders" to { _ -> withContext(Dispatchers.IO) { folders() } },
            "ls" to { args -> withContext(Dispatchers.IO) { ls(args.getOrNull(0).orEmpty()) } },
            "get" to { args -> withContext(Dispatchers.IO) { get(args) } },
            "put" to { args -> withContext(Dispatchers.IO) { put(args) } },
            "pick" to { args -> pick(args.getOrNull(0)?.takeIf { it.isNotEmpty() } ?: Proot.GUEST_DOWNLOADS) },
            "screen" to { args -> withContext(Dispatchers.Default) { screen().run(args) } },
        )

    private suspend fun location(): PhoneAnswer {
        location.recheck()
        val v = location.updates().settle(LOCATION_MS) { !it.flag("granted") || it.flag("available") }
        return when {
            v == null || !v.flag("granted") -> PhoneAnswer.Denied(NOT_ALLOWED.format("location"))
            !v.flag("available") -> PhoneAnswer.Error("no location yet; is location on, and the launcher in front?")
            else -> PhoneAnswer.Ok(v.without("granted", "available"))
        }
    }

    private suspend fun calendar(days: String?): PhoneAnswer {
        val n = if (days.isNullOrEmpty()) DAYS else days.toIntOrNull()?.takeIf { it in 1..MAX_DAYS } ?: return PhoneAnswer.Usage("days: 1 to $MAX_DAYS")
        val events = calendar.read(n, MAX_EVENTS) ?: return PhoneAnswer.Denied(NOT_ALLOWED.format("calendar"))
        return PhoneAnswer.Ok(Lst(events))
    }

    fun notify(
        title: String,
        text: String?,
    ): PhoneAnswer {
        if (title.isBlank()) return PhoneAnswer.Usage("notify: a title")
        val posted = context.postLinuxNotification(title, text)
        return if (posted) PhoneAnswer.Ok(null) else PhoneAnswer.Denied(NO_NOTIFICATIONS)
    }

    fun battery(): PhoneAnswer {
        val saver = context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
        val v = battery(context) as Obj
        return PhoneAnswer.Ok(Obj(v.fields + ("saver" to bool(saver))))
    }

    /** Only files Linux sees, through the launcher's FileProvider, which can't reach the launcher's own. */
    private suspend fun share(paths: List<String>): PhoneAnswer {
        if (paths.isEmpty()) return PhoneAnswer.Usage("share: one or more files")
        val uris = ArrayList<Uri>()
        val mimes = HashSet<String>()
        for (path in paths) {
            val file = withContext(Dispatchers.IO) { proot.guestFile(path)?.takeIf { it.isFile } }
            val uri = file?.let { runCatching { FileProvider.getUriForFile(context, context.packageName + ".files", it) }.getOrNull() } ?: return PhoneAnswer.Error("share: $path can't be handed to Android")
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
            PhoneAnswer.Ok(null)
        } catch (e: ActivityNotFoundException) {
            PhoneAnswer.Error("share: no app to share with")
        }
    }

    private fun folders(): PhoneAnswer = PhoneAnswer.Ok(Lst(folders.folders().map { Obj(mapOf("name" to Str(it.name))) }))

    private fun ls(path: String): PhoneAnswer {
        if (path.isEmpty()) return folders()
        val doc = folders.find(path) ?: return noSuch(path)
        val docs = if (doc.isDir) folders.list(doc) else listOf(doc)
        return PhoneAnswer.Ok(
            Lst(
                docs.map {
                    Obj(mapOf("name" to Str(it.name), "dir" to bool(it.isDir), "size" to Num(it.size.toDouble()), "modified" to Num((it.modified / 1000).toDouble())))
                },
            ),
        )
    }

    private suspend fun get(args: List<String>): PhoneAnswer {
        val (writing, words) = Writing.parse(args) ?: return PhoneAnswer.Usage(GET_USAGE)
        if (words.size < 2) return PhoneAnswer.Usage("get: <folder>/<path>... <linux path>")
        val phone = PhoneSide(folders)
        val sources = words.dropLast(1)
        sources.firstOrNull { phone.entry(it) == null }?.let { return noSuch(it) }
        val dest = proot.guestFs.normalize(words.last())
        val destFile = proot.guestFile(dest) ?: return PhoneAnswer.Error("get: $dest is out of Linux")
        if (sources.size > 1 && !destFile.isDirectory) return PhoneAnswer.Usage("get: $dest isn't a folder")
        return copying(writing) {
            copied(PhoneCopy.run(transfer, phone, sources, LocalSide, destFile.path, writing), writtenLocal = true)
        }
    }

    private suspend fun put(args: List<String>): PhoneAnswer {
        val (writing, words) = Writing.parse(args) ?: return PhoneAnswer.Usage(PUT_USAGE)
        if (words.size < 2) return PhoneAnswer.Usage("put: <linux path>... <folder>[/path]")
        val sources = words.dropLast(1).map { p -> proot.guestFile(p)?.takeIf { it.exists() }?.path ?: return PhoneAnswer.Error("put: $p can't be read from Linux") }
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

    private suspend fun pick(dir: String): PhoneAnswer {
        val into = withContext(Dispatchers.IO) { proot.guestFile(dir)?.takeIf { it.isDirectory || (dir == Proot.GUEST_DOWNLOADS && it.mkdirs()) } } ?: return PhoneAnswer.Usage("pick: $dir isn't a folder")
        val picked = PickActivity.picked()
        try {
            context.startActivity(Intent(context, PickActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: ActivityNotFoundException) {
            return PhoneAnswer.Error("pick: no file picker")
        }
        val uris = withTimeoutOrNull(PICK_MS) { picked.await() } ?: emptyList()
        if (uris.isEmpty()) return PhoneAnswer.Error("nothing picked")
        val incoming = IncomingSide(withContext(Dispatchers.IO) { uris.map(folders::incoming) })
        val report = transfer.runAndReport(incoming, incoming.picks, LocalSide, into.path, move = false, conflict = Conflict.RENAME)
        return PhoneAnswer.Ok(Lst(report.written.map { Str(guestOf(it)) }))
    }

    private suspend fun copying(
        writing: Writing,
        copy: suspend () -> PhoneAnswer,
    ): PhoneAnswer =
        try {
            copy()
        } catch (e: TransferConflict) {
            when (e.reason) {
                ConflictCause.EXISTS -> PhoneAnswer.Error("${e.name} is already there; --replace writes over it")
                ConflictCause.CHANGED -> PhoneAnswer.Error("${e.name} isn't the version --was=${writing.was} names; nothing was written")
                ConflictCause.MISSING -> PhoneAnswer.Error("${e.name} isn't there to replace for --was=${writing.was}")
            }
        } catch (e: TransferUnsupported) {
            PhoneAnswer.Usage("--was: ${e.message}")
        }

    private fun copied(
        report: Report,
        writtenLocal: Boolean,
    ): PhoneAnswer.Ok {
        val written = report.written.map { if (writtenLocal) guestOf(it) else it }
        val kept = report.kept.map { k -> Obj(mapOf("path" to Str(if (writtenLocal) k.path else guestOf(k.path)), "why" to Str(k.why.name.lowercase()))) }
        return PhoneAnswer.Ok(Obj(mapOf("written" to Lst(written.map(::Str)), "kept" to Lst(kept))))
    }

    private fun guestOf(host: String): String = proot.guestPath(File(host)) ?: host

    private fun noSuch(path: String): PhoneAnswer {
        val name = path.trim('/').substringBefore('/')
        return if (folders.folders().none { it.name == name }) {
            PhoneAnswer.Denied("no phone folder '$name'; `omalauncher folders` lists them, and the launcher's settings (permissions) add one")
        } else {
            PhoneAnswer.Error("no $path")
        }
    }

    fun capabilityAnswer(names: List<String>): PhoneAnswer {
        val asked =
            if (names.isEmpty()) {
                Capability.entries
            } else {
                names.map { Capability.named(it) ?: return PhoneAnswer.Usage("capabilities: no capability '$it'; `omalauncher capabilities` lists them") }
            }
        val facts: Map<Capability, CapabilityFact> = asked.associateWith(capabilities::read)
        return PhoneAnswer.Ok(Obj(mapOf("version" to Num(CAPABILITIES_VERSION.toDouble()), "capabilities" to capabilitiesValue(facts))))
    }

    suspend fun appsAnswer(asked: String?): PhoneAnswer {
        val apps = androidApps().filter { it.profile == null }.distinctBy { it.component.packageName }
        val links = AppLinks(context)

        fun named(app: AndroidApp) = mapOf("name" to Str(app.label), "package" to Str(app.component.packageName))
        return withContext(Dispatchers.IO) {
            when {
                asked == null -> PhoneAnswer.Ok(Lst(apps.sortedBy { it.label.lowercase() }.map { Obj(named(it)) }))
                ':' in asked -> PhoneAnswer.Ok(Lst(apps.filter { links.opens(it.component.packageName, asked) }.map { Obj(named(it)) }))
                else -> {
                    val app = apps.firstOrNull { it.component.packageName == asked } ?: return@withContext PhoneAnswer.Error("no app with the package '$asked'; `omalauncher apps` lists them")
                    val declared = links.links(asked).map { link -> Obj(mapOf("schemes" to words(link.schemes), "hosts" to words(link.hosts), "paths" to words(link.paths))) }
                    PhoneAnswer.Ok(Obj(named(app) + mapOf("takes" to words(links.takes(asked).map { it.wire }), "links" to Lst(declared))))
                }
            }
        }
    }

    private fun words(list: List<String>): Value = Lst(list.map(::Str))

    private companion object {
        const val GET_USAGE = "get: [--replace] [--was=<mtime>] <folder/path>... <linux path>"
        const val PUT_USAGE = "put: [--replace] [--was=<mtime>] <linux path>... <folder>[/path]"
        const val CAPABILITIES_VERSION = 1
        const val NO_NOTIFICATIONS = "the launcher may not post notifications; turn them on in its settings (permissions), or the \"agents and scripts\" ones in Android's"
        const val LOCATION_MS = 10_000L

        /** Under the script's 2 minutes, so a picker left open says nothing was picked. */
        const val PICK_MS = 110_000L
        const val DAYS = 14
        const val MAX_DAYS = 366
        const val MAX_EVENTS = 1000
    }
}
