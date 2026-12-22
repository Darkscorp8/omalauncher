package dev.omalauncher.ui.settings

import dev.omalauncher.ui.kit.ButtonRow
import dev.omalauncher.ui.LocalPanelScrollEnd
import android.view.WindowManager
import java.text.DateFormat
import java.util.Date
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import dev.omalauncher.ui.store.QrCode
import dev.omalauncher.ui.store.qrCode
import dev.omalauncher.linux.ComputerLink
import dev.omalauncher.linux.DeviceSync
import dev.omalauncher.widgets.lang.OwlKind
import kotlinx.coroutines.launch
import dev.omalauncher.net.LocalNetwork
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.home.LinuxPhase
import dev.omalauncher.ui.home.linuxPhase
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.FrameLine
import dev.omalauncher.ui.kit.Group
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.ui.kit.framed
import dev.omalauncher.ui.rememberAskPermission

/** The code the computer's screen shows, to compare, since a link sent by someone else looks the same. Linked only on the user's tap. */
@Composable
fun LinkComputerScreen(
    runtime: Runtime,
    link: String,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val invite = remember(link) { ComputerLink.Invite.parse(link) }
    var done by remember(link) { mutableStateOf(false) }
    val linkIt = {
        invite?.let(runtime.computerLink::link)
        done = true
    }
    // Android 17 keeps incoming connections from the local network out without it.
    val askLocalNetwork = rememberAskPermission(LocalNetwork.PERMISSION) { linkIt() }
    val noLinux = linuxPhase(runtime) == LinuxPhase.Absent
    OverlayPanel(stringResource(R.string.link_title), onDismiss, contentWidth = ReadingWidth) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when {
                invite == null -> Text(stringResource(R.string.link_unreadable), tone = TextTone.Danger, size = TextSize.Body)
                done -> {
                    Text(stringResource(R.string.link_done, invite.name), tone = TextTone.Positive, size = TextSize.Body, verbatim = true)
                    Button(stringResource(R.string.link_close), onDismiss, variant = ButtonVariant.Primary)
                }
                noLinux -> Text(stringResource(R.string.link_needs_linux), tone = TextTone.Muted, size = TextSize.Body)
                else -> {
                    Text(stringResource(R.string.link_ask, invite.name), size = TextSize.Title, verbatim = true)
                    Text(stringResource(R.string.link_what), tone = TextTone.Muted, size = TextSize.Body)
                    Text(stringResource(R.string.link_compare, invite.name), tone = TextTone.Danger, size = TextSize.Body, verbatim = true)
                    Text(invite.code, tone = TextTone.Accent, size = TextSize.Title, verbatim = true)
                    ButtonRow {
                        Button(stringResource(R.string.link_confirm), {
                            if (LocalNetwork.missing(context)) askLocalNetwork() else linkIt()
                        }, variant = ButtonVariant.Primary)
                        Button(stringResource(R.string.linux_cancel), onDismiss, variant = ButtonVariant.Text)
                    }
                }
            }
        }
    }
}

@Composable
fun LinkedComputersScreen(
    runtime: Runtime,
    onDismiss: () -> Unit,
    onLinux: () -> Unit,
) {
    val link = runtime.computerLink
    val computers = link.computers
    val phase = linuxPhase(runtime)
    OverlayPanel(stringResource(R.string.link_computers_title), onDismiss, contentWidth = ReadingWidth, scrollsUnderBars = true) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(LocalPanelScrollEnd.current), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.link_computers_about), tone = TextTone.Muted, size = TextSize.Body)
            if (phase == LinuxPhase.Absent) {
                Text(stringResource(R.string.link_needs_linux), tone = TextTone.Danger, size = TextSize.Body)
                Button(stringResource(R.string.settings_linux), onLinux, variant = ButtonVariant.Primary)
                return@Column
            }
            if (link.paused) {
                Group(card = true) {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.link_paused), tone = TextTone.Danger, size = TextSize.Body)
                        Button(stringResource(R.string.link_resume), { link.pause(false) }, variant = ButtonVariant.Primary)
                    }
                }
            } else {
                Group(card = true) {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.link_computers_how), size = TextSize.Item)
                        Text(stringResource(R.string.link_computers_how_body), tone = TextTone.Muted, size = TextSize.Body)
                        ShowCode(runtime)
                    }
                }
            }
            val following = runtime.deviceSync.devices
            if (computers.isNotEmpty() || following.isNotEmpty()) {
                Group(card = true) {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!link.paused) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    if (computers.isEmpty()) "" else stringResource(if (link.listening) R.string.link_computers_listening else R.string.link_computers_waiting, ComputerLink.PORT),
                                    Modifier.weight(1f),
                                    tone = if (link.listening) TextTone.Positive else TextTone.Muted,
                                    size = TextSize.Small,
                                )
                                Button(stringResource(R.string.link_pause), { link.pause(true) }, variant = ButtonVariant.Text)
                            }
                        }
                        for (c in computers) {
                            Column {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    BasicText(c.name, Modifier.weight(1f), style = Mono.copy(fontSize = TextSize.Item))
                                    Button(stringResource(R.string.link_unlink), { link.unlink(c.id) }, variant = ButtonVariant.Danger)
                                }
                                SyncRow(R.string.link_sync_theme, c.syncTheme) { link.setSyncTheme(c.id, it) }
                                SyncRow(R.string.link_sync_background, c.syncBackground) { link.setSyncBackground(c.id, it) }
                                WidgetPicker(runtime, c.id, c.widgets) { file, on -> link.setSyncWidget(c.id, file, on) }
                            }
                        }
                        for (d in following) {
                            val sync = runtime.deviceSync
                            Column {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    BasicText(d.name, Modifier.weight(1f), style = Mono.copy(fontSize = TextSize.Item))
                                    Button(stringResource(R.string.link_unlink), { sync.disconnect(d.id) }, variant = ButtonVariant.Danger)
                                }
                                val s = d.sync
                                if (s == null) {
                                    if (!link.paused) Text(stringResource(R.string.link_device_asking), tone = TextTone.Muted, size = TextSize.Small)
                                } else {
                                    SyncRow(R.string.link_sync_theme, s.optBoolean("theme")) { sync.setSync(d.id, "theme", it) }
                                    SyncRow(R.string.link_sync_background, s.optBoolean("background")) { sync.setSync(d.id, "background", it) }
                                    WidgetPicker(runtime, "device-" + d.id, DeviceSync.widgetsOf(s)) { file, on -> sync.setWidget(d.id, file, on) }
                                }
                            }
                        }
                    }
                }
            }
            if (computers.isNotEmpty() || following.isNotEmpty() || link.activity.isNotEmpty()) ActivityList(link.activity)
        }
    }
}

@Composable
private fun ActivityList(activity: List<ComputerLink.Activity>) {
    var open by remember { mutableStateOf(false) }
    Group(card = true) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth().clickable { open = !open }, verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.link_activity), Modifier.weight(1f), size = TextSize.Item)
                Text(if (open) "▴" else "▾", tone = TextTone.Accent)
            }
            if (!open) return@Column
            if (activity.isEmpty()) Text(stringResource(R.string.link_activity_none), tone = TextTone.Muted, size = TextSize.Body)
            val format = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
            for (a in activity) {
                Column {
                    Text(format.format(Date(a.at)) + " · " + a.device, tone = TextTone.Muted, size = TextSize.Small, verbatim = true)
                    // English, as the requests are named: a log's lines.
                    BasicText(a.what, style = Mono.copy(fontSize = TextSize.Body))
                }
            }
        }
    }
}

@Composable
private fun WidgetPicker(
    runtime: Runtime,
    key: String,
    synced: List<String>,
    onSet: (file: String, on: Boolean) -> Unit,
) {
    var open by remember(key) { mutableStateOf(false) }
    val specs = runtime.widgets.specs.filter { ComputerLink.validName(it.file.name) }.associateBy { it.file.name }
    fun title(file: String) = specs[file]?.name?.ifEmpty { null } ?: file.removeSuffix(".owl")
    val names = (specs.keys + synced).distinct().sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { title(it) })
    Row(Modifier.fillMaxWidth().padding(top = 6.dp).clickable { open = !open }, verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.link_sync_widgets), Modifier.weight(1f), tone = TextTone.Muted, size = TextSize.Body)
        Text(
            pluralStringResource(R.plurals.link_sync_widgets_count, synced.size, synced.size) + if (open) "  ▴" else "  ▾",
            tone = TextTone.Accent,
            size = TextSize.Body,
        )
    }
    if (!open) return
    for (file in names) {
        val on = file in synced
        Row(
            Modifier.fillMaxWidth().clickable { onSet(file, !on) }.padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(if (on) "[x] " else "[ ] ", tone = if (on) TextTone.Accent else TextTone.Muted, size = TextSize.Body)
            BasicText(title(file), Modifier.weight(1f, fill = false), style = Mono.copy(fontSize = TextSize.Body), maxLines = 1)
            val kind =
                when (specs[file]?.kind) {
                    OwlKind.App -> stringResource(R.string.store_kind_app)
                    OwlKind.Face -> stringResource(R.string.store_kind_face)
                    else -> null
                }
            if (kind != null) Text("  [$kind]", tone = TextTone.Muted, size = TextSize.Small, maxLines = 1)
        }
    }
}

@Composable
private fun ShowCode(runtime: Runtime) {
    val sync = runtime.deviceSync
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf("") }
    var invite by remember { mutableStateOf<DeviceSync.Invite?>(null) }
    var connected by remember { mutableStateOf<String?>(null) }
    DisposableEffect(Unit) { onDispose { if (step == "waiting") sync.cancel() } }
    val context = LocalContext.current
    val start = {
        step = "making"
        scope.launch {
            val made = sync.invite()
            invite = made
            if (made == null) {
                step = "failed"
                return@launch
            }
            step = "waiting"
            connected = sync.await()
            step = if (connected != null) "done" else "failed"
        }
        Unit
    }
    // Android 17 keeps connecting out to the local network off without it.
    val askLocalNetwork = rememberAskPermission(LocalNetwork.PERMISSION) { start() }
    LaunchedEffect(sync.showCode) {
        if (sync.showCode && step == "") {
            sync.showCode = false
            if (LocalNetwork.missing(context)) askLocalNetwork() else start()
        }
    }
    when (step) {
        "" ->
            Button(stringResource(R.string.link_show_code), {
                if (LocalNetwork.missing(context)) askLocalNetwork() else start()
            }, variant = ButtonVariant.Primary)
        "making" -> Text(stringResource(R.string.link_code_making), tone = TextTone.Muted, size = TextSize.Body)
        "waiting" -> {
            val code = invite ?: return
            val matrix = remember(code) { qrCode(code.link) }
            // The code holds the secret that proves this phone: kept out of screenshots, recordings and the recents picture.
            val window = LocalActivity.current?.window
            DisposableEffect(window) {
                window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
            }
            // Black on white whatever the theme: what cameras read best.
            QrCode(matrix, Modifier.fillMaxWidth(0.8f).aspectRatio(1f))
            Text(stringResource(R.string.link_code_scan), tone = TextTone.Muted, size = TextSize.Body)
            Text(code.code, tone = TextTone.Accent, size = TextSize.Title, verbatim = true)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.link_code_waiting), Modifier.weight(1f), tone = TextTone.Muted, size = TextSize.Small)
                Button(stringResource(R.string.linux_cancel), {
                    sync.cancel()
                    step = ""
                }, variant = ButtonVariant.Text)
            }
        }
        "done" -> {
            Text(stringResource(R.string.link_code_done, connected.orEmpty()), tone = TextTone.Positive, size = TextSize.Body, verbatim = true)
            Button(stringResource(R.string.link_close), { step = "" }, variant = ButtonVariant.Primary)
        }
        else -> {
            Text(stringResource(R.string.link_code_failed), tone = TextTone.Danger, size = TextSize.Body)
            Button(stringResource(R.string.link_show_code), { step = "" }, variant = ButtonVariant.Primary)
        }
    }
}

@Composable
private fun SyncRow(
    label: Int,
    on: Boolean,
    set: (Boolean) -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(label), Modifier.weight(1f), tone = TextTone.Muted, size = TextSize.Body)
        Row(Modifier.framed(line = FrameLine.Border, radius = 12.dp)) {
            for ((value, text) in listOf(true to R.string.link_sync_on, false to R.string.link_sync_off)) {
                val active = value == on
                BasicText(
                    stringResource(text),
                    Modifier
                        .background(if (active) Palette.accent else Color.Transparent)
                        .clickable { if (!active) set(value) }
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    style = Mono.copy(color = if (active) Palette.background else Palette.foreground, fontSize = TextSize.Body),
                    softWrap = false,
                )
            }
        }
    }
}

@Composable
fun linkedComputersStatus(runtime: Runtime): String {
    val n = runtime.computerLink.computers.size
    return if (n == 0) stringResource(R.string.link_computers_none) else pluralStringResource(R.plurals.link_computers_count, n, n)
}
