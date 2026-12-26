package dev.omalauncher.ui.files

import android.content.ActivityNotFoundException
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import android.net.Uri
import androidx.core.content.FileProvider
import dev.omalauncher.storage.PhoneFolders
import dev.omalauncher.storage.Progress
import dev.omalauncher.storage.Report
import dev.omalauncher.storage.Why
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.linux.GuestEntry
import dev.omalauncher.linux.shellQuote
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import dev.omalauncher.ui.kit.Confirm
import dev.omalauncher.ui.Icons
import dev.omalauncher.ui.ImageViewer
import dev.omalauncher.ui.kit.Input
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.ui.kit.uiString
import dev.omalauncher.ui.kit.uiPlural
import dev.omalauncher.ui.PanelFrame
import dev.omalauncher.ui.PanelIcon
import dev.omalauncher.ui.PanelTitle
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.kit.FieldFrame
import dev.omalauncher.ui.kit.TextField
import dev.omalauncher.ui.settings.rememberAddPhoneFolder
import dev.omalauncher.storage.mimeOf
import java.util.UUID
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import dev.omalauncher.system.inTasks
import dev.omalauncher.ui.holdsKeys
import dev.omalauncher.ui.kit.screenBackground
import dev.omalauncher.ui.panelInsets
import dev.omalauncher.ui.passesKeys
import dev.omalauncher.ui.takesPassedKeys
import dev.omalauncher.terminal.WhenDone

@Composable
fun FilesScreen(
    runtime: Runtime,
    startPath: String,
    onExit: () -> Unit,
) {
    val context = LocalContext.current
    val view = androidx.compose.ui.platform.LocalView.current
    val resources = LocalResources.current
    val fs = remember(runtime) { FilesFs(runtime.proot.guestFs, runtime.phoneFolders, runtime.transfer) }
    val addFolder = rememberAddPhoneFolder(runtime.phoneFolders)
    val scope = rememberCoroutineScope()

    val phoneFolders by produceState(emptyList<PhoneFolders.Folder>(), runtime.phoneFolders.changes) {
        value = withContext(Dispatchers.IO) { runCatching { runtime.phoneFolders.folders() }.getOrDefault(emptyList()) }
    }
    var asked by rememberSaveable(startPath) { mutableStateOf(fs.normalize(startPath)) }
    // /sdcard's view of a granted folder has only what Linux saved there.
    val path = FilesFs.viaGrant(asked, phoneFolders.mapNotNull { f -> f.storagePath?.let { it to f.name } }) ?: asked
    val history = remember(startPath) { mutableStateListOf<String>() }
    var showHidden by rememberSaveable { mutableStateOf(true) }
    var query by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = remember { mutableStateListOf<String>() }
    var reload by remember { mutableIntStateOf(0) }
    var viewing by remember { mutableStateOf<File?>(null) }
    var dialog by remember { mutableStateOf<FileDialog?>(null) }
    var progress by remember { mutableStateOf<Progress?>(null) }
    var transferJob by remember { mutableStateOf<Job?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    var opening by remember { mutableStateOf<Job?>(null) }
    val dates = remember(context, LocalConfiguration.current) { FileDates(context) }
    val atPhoneFolders = path == FilesFs.PHONE + "/"

    val entries by produceState<List<GuestEntry>?>(null, path, showHidden, reload, runtime.phoneFolders.changes) {
        value = withContext(Dispatchers.IO) { runCatching { fs.list(path, showHidden) }.getOrDefault(emptyList()) }
    }
    val shown = remember(entries, query) { entries?.filter { e -> query.isNullOrBlank() || query!!.lowercase() in e.name.lowercase() } }
    val listState = rememberLazyListState()
    LaunchedEffect(path) { listState.scrollToItem(0) }
    var landing by remember { mutableStateOf<String?>(null) }
    var scrollTo by remember { mutableStateOf<String?>(null) }
    val land = remember { FocusRequester() }
    val rows = remember { FocusRequester() }
    LaunchedEffect(shown) {
        val i = shown?.indexOfFirst { it.path == scrollTo } ?: -1
        if (i < 0) return@LaunchedEffect
        scrollTo = null
        listState.scrollToItem(i)
    }

    fun toast(msg: String) = Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()

    fun landIn(
        to: String,
        from: String,
    ) {
        val dir = to.trimEnd('/') + "/"
        landing = if (from.startsWith(dir)) dir + from.removePrefix(dir).substringBefore('/') else null
        scrollTo = landing
    }

    fun navigate(to: String) {
        landIn(to, path)
        history += path
        asked = to
        query = null
        selected.clear()
    }

    var naming by remember { mutableStateOf(false) }

    fun operate(block: () -> Unit) {
        scope.launch {
            val error = withContext(Dispatchers.IO) { runCatching(block).exceptionOrNull() }
            if (error != null) toast(error.message ?: resources.getString(R.string.files_failed))
            selected.clear()
            reload++
        }
    }

    fun reportKept(report: Report) {
        val links = report.kept.count { it.why == Why.CANT_CARRY }
        if (links > 0) toast(resources.getString(R.string.files_transfer_kept_link, links))
        val changed = report.kept.filter { it.why == Why.CHANGED }
        if (changed.isNotEmpty()) toast(resources.getString(R.string.files_transfer_kept_other, changed.joinToString { it.name }))
    }

    fun pasteClipboard(clip: List<String>, cut: Boolean) {
        selected.clear()
        transferJob =
            scope.launch {
                try {
                    val title = resources.getString(if (cut) R.string.files_task_moving else R.string.files_task_copying)
                    val transfer = withContext(Dispatchers.IO) { fs.paste(clip, path, move = cut) }
                    transfer.inTasks(runtime.taskCenter, "files-transfer:${UUID.randomUUID()}", title, cancel = { transferJob?.cancel() }).collect { p ->
                        progress = p
                        p.report?.let { report -> reportKept(report) }
                    }
                    FileClipboard.paths = emptyList()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    toast(e.message ?: resources.getString(R.string.files_failed))
                } finally {
                    progress = null
                    transferJob = null
                    reload++
                }
            }
    }

    fun <T> nameIt(
        block: () -> T,
        done: (T) -> Unit = {},
    ) {
        if (naming) return
        naming = true
        val asked = dialog
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching(block) }
            naming = false
            result.onFailure { toast(it.message ?: resources.getString(R.string.files_failed)) }
            result.onSuccess {
                if (dialog === asked) dialog = null
                selected.clear()
                done(it)
            }
            reload++
        }
    }

    fun openUri(uri: Uri, name: String, share: Boolean) {
        val mime = mimeOf(name) ?: "*/*"
        val intent =
            if (share) {
                Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
            } else {
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, mime)
                    .putExtra(dev.omalauncher.system.EXTRA_FROM_LAUNCHER, true)
            }.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            context.startActivity(Intent.createChooser(intent, name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: ActivityNotFoundException) {
            toast(resources.getString(R.string.files_no_app, name))
        }
    }

    fun openWithAndroid(file: File, share: Boolean = false) {
        // A file outside the folders in file_paths.xml (a link out of them) has no uri.
        val uri =
            try {
                FileProvider.getUriForFile(context, context.packageName + ".files", file)
            } catch (e: IllegalArgumentException) {
                return toast(resources.getString(R.string.files_cant_hand_over, file.name))
            }
        openUri(uri, file.name, share)
    }

    fun edit(entry: GuestEntry) = runtime.edit(entry.path)

    /** Null for a link out of Linux, like one into /proc, which Linux sees and Files doesn't. */
    suspend fun hostFile(entry: GuestEntry): File? =
        try {
            withContext(Dispatchers.IO) { fs.host(entry.path).also { if (!it.exists()) throw IOException(resources.getString(R.string.files_leads_to_nothing)) } }
        } catch (e: IOException) {
            toast(resources.getString(R.string.files_cant_open, entry.name, e.message))
            null
        }

    fun handOver(entry: GuestEntry, share: Boolean) {
        scope.launch {
            if (!fs.isPhone(entry.path)) return@launch hostFile(entry)?.let { openWithAndroid(it, share) } ?: Unit
            val uri = withContext(Dispatchers.IO) { runCatching { fs.uri(entry.path) }.getOrNull() }
            if (uri == null) toast(resources.getString(R.string.files_cant_hand_over, entry.name)) else openUri(uri, entry.name, share)
        }
    }

    fun open(entry: GuestEntry) {
        if (fs.isPhone(entry.path)) return if (entry.isDir) navigate(fs.resolve(entry.path)) else handOver(entry, share = false)
        if (opening?.isActive == true) return
        opening =
            scope.launch {
                if (entry.isDir) return@launch navigate(withContext(Dispatchers.IO) { fs.resolve(entry.path) })
                val file = hostFile(entry) ?: return@launch
                when {
                    isImage(entry.name) -> viewing = file
                    withContext(Dispatchers.IO) { isText(entry.name, file) } -> edit(entry)
                    else -> openWithAndroid(file)
                }
            }
    }

    BackHandler {
        when {
            viewing != null -> viewing = null
            selected.isNotEmpty() -> selected.clear()
            query != null -> query = null
            history.isNotEmpty() -> {
                landIn(history.last(), path)
                asked = history.removeAt(history.lastIndex)
                selected.clear()
            }
            else -> onExit()
        }
    }

    Box(Modifier.fillMaxSize().screenBackground().panelInsets()) {
        val q = query
        val close = remember { FocusRequester() }
        PanelFrame(
            modifier = Modifier.holdsKeys(start = close),
            closeFocus = close,
            onClose = {
                when {
                    selected.isNotEmpty() -> selected.clear()
                    q != null -> query = null
                    else -> onExit()
                }
            },
            title = {
                when {
                    selected.isNotEmpty() -> PanelTitle(stringResource(R.string.files_selected, selected.size))
                    q != null ->
                        TextField(
                            q,
                            { query = it },
                            placeholder = stringResource(R.string.files_filter_hint),
                            textSize = TextSize.Title,
                            imeAction = ImeAction.Search,
                            framing = FieldFrame.Bare,
                            requestFocus = true,
                        )
                    else ->
                        PanelTitle(
                            when (path) {
                                "/" -> "/"
                                "/root" -> stringResource(R.string.files_home)
                                FilesFs.PHONE + "/" -> stringResource(R.string.files_place_phone_folders)
                                else -> path.substringAfterLast('/')
                            },
                        )
                }
            },
            actions = {
                if (selected.isEmpty() && q == null) {
                    PanelIcon(Icons.Search, stringResource(R.string.files_search)) { query = "" }
                    Box {
                        PanelIcon(Icons.More, stringResource(R.string.files_more)) { menuOpen = true }
                        if (menuOpen) {
                            MenuPopup(
                                listOfNotNull(
                                    (stringResource(R.string.files_new_file) to { dialog = FileDialog.NewFile }).takeIf { !atPhoneFolders },
                                    (stringResource(R.string.files_new_folder) to { dialog = FileDialog.NewFolder }).takeIf { !atPhoneFolders },
                                    (stringResource(R.string.files_add_phone_folder) to addFolder).takeIf { fs.isPhone(path) },
                                    stringResource(if (showHidden) R.string.files_hide_hidden else R.string.files_show_hidden) to { showHidden = !showHidden },
                                    (stringResource(R.string.files_open_terminal) to { runtime.terminal("cd ${shellQuote(path)} && exec bash", "Terminal", whenDone = WhenDone.CLOSE) }).takeIf { !fs.isPhone(path) },
                                ),
                                onDismiss = { menuOpen = false },
                            )
                        }
                    }
                }
            },
            contentWidth = ReadingWidth,
        ) {
            Breadcrumbs(path, onNavigate = ::navigate)
            Places(path, phoneFolders.map { it.name }, exists = fs::isDir, onNavigate = ::navigate)
            Spacer(Modifier.height(4.dp))

            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    shown == null -> {}
                    shown.isEmpty() ->
                        Text(
                            stringResource(
                                when {
                                    !query.isNullOrBlank() -> R.string.files_no_matches
                                    atPhoneFolders -> R.string.files_no_phone_folders
                                    else -> R.string.files_empty_folder
                                },
                            ),
                            Modifier.align(Alignment.Center),
                            tone = TextTone.Muted,
                        )
                    else -> {
                        val landAt = shown.indexOfFirst { it.path == landing }.coerceAtLeast(0)
                        LazyColumn(Modifier.focusRequester(rows).focusGroup(), state = listState, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            itemsIndexed(shown, key = { _, e -> e.path }) { i, entry ->
                                FileRow(
                                    modifier = (if (i == landAt) Modifier.focusRequester(land).takesPassedKeys() else Modifier).passesKeys(land, rows),
                                    entry = entry,
                                    dates = dates,
                                    selected = entry.path in selected,
                                    onClick = {
                                        if (selected.isEmpty()) {
                                            open(entry)
                                        } else if (!selected.remove(entry.path)) {
                                            selected += entry.path
                                        }
                                    },
                                    onLongClick = { if (entry.path !in selected && !atPhoneFolders) selected += entry.path },
                                    onDrag =
                                        if (!entry.isDir && !fs.isPhone(entry.path)) {
                                            { dev.omalauncher.ui.startLinuxFileDrag(view, fs.host(entry.path)) }
                                        } else {
                                            null
                                        },
                                )
                            }
                        }
                    }
                }
            }

            val clip = FileClipboard.paths
            val paste = remember { FocusRequester() }
            val running = progress
            if (running != null) {
                TransferBar(Modifier.passesKeys(land, rows), running, onCancel = { transferJob?.cancel() })
            } else if (selected.isNotEmpty()) {
                val single = entries?.firstOrNull { it.path == selected.singleOrNull() }
                val singleIsText by produceState(false, single?.path) {
                    value = single?.takeIf { !it.isDir && !fs.isPhone(it.path) }?.let { s -> withContext(Dispatchers.IO) { runCatching { isText(s.name, fs.host(s.path)) }.getOrDefault(false) } } == true
                }
                SelectionBar(
                    Modifier.passesKeys(paste, land, rows),
                    onSelectAll = {
                        selected.clear()
                        selected += shown.orEmpty().map { it.path }
                    },
                    onCopy = {
                        FileClipboard.paths = selected.toList()
                        FileClipboard.cut = false
                        selected.clear()
                    },
                    onCut = {
                        FileClipboard.paths = selected.toList()
                        FileClipboard.cut = true
                        selected.clear()
                    },
                    onDelete = { dialog = FileDialog.Delete(selected.toList()) },
                    onRename = single?.let { { dialog = FileDialog.Rename(it) } },
                    onShare = single?.takeIf { !it.isDir }?.let { { handOver(it, share = true) } },
                    onOpenWith = single?.takeIf { !it.isDir }?.let { { handOver(it, share = false) } },
                    onEdit = single?.takeIf { singleIsText }?.let { { edit(it) } },
                )
            } else if (clip.isNotEmpty()) {
                PasteBar(
                    Modifier.passesKeys(land, rows),
                    paste,
                    count = clip.size,
                    cut = FileClipboard.cut,
                    onCancel = { FileClipboard.paths = emptyList() },
                    onPaste = { pasteClipboard(clip, FileClipboard.cut) },
                )
            }
        }
    }

    viewing?.let { file -> ImageViewer(file, onClose = { viewing = null }) }

    when (val d = dialog) {
        null -> {}
        FileDialog.NewFile ->
            Input(
                title = stringResource(R.string.files_new_file),
                onDismiss = { dialog = null },
                onConfirm = { name ->
                    nameIt({ fs.createFile(path, name) }) { if (!fs.isPhone(it)) runtime.edit(it) }
                },
                confirm = stringResource(R.string.files_create),
            )
        FileDialog.NewFolder ->
            Input(
                title = stringResource(R.string.files_new_folder),
                onDismiss = { dialog = null },
                onConfirm = { name ->
                    nameIt({ fs.mkdir(path, name) })
                },
                confirm = stringResource(R.string.files_create),
            )
        is FileDialog.Rename ->
            Input(
                title = stringResource(R.string.files_rename),
                onDismiss = { dialog = null },
                onConfirm = { name ->
                    nameIt({ fs.rename(d.entry.path, name) })
                },
                initial = d.entry.name,
                confirm = stringResource(R.string.files_rename),
            )
        is FileDialog.Delete -> {
            val title =
                if (d.paths.size == 1) {
                    uiString(R.string.files_delete_one, d.paths[0].substringAfterLast('/'))
                } else {
                    uiPlural(R.plurals.files_delete_items, d.paths.size, d.paths.size)
                }
            Confirm(
                title = title,
                message = uiString(R.string.files_delete_message),
                onDismiss = { dialog = null },
                onConfirm = {
                    dialog = null
                    operate { d.paths.forEach(fs::delete) }
                },
                confirm = stringResource(R.string.files_delete),
                danger = true,
                verbatim = true,
            )
        }
    }
}

private sealed interface FileDialog {
    data object NewFile : FileDialog

    data object NewFolder : FileDialog

    data class Rename(
        val entry: GuestEntry,
    ) : FileDialog

    data class Delete(
        val paths: List<String>,
    ) : FileDialog
}
