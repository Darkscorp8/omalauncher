package dev.omalauncher.ui.settings

import dev.omalauncher.ui.LocalPanelScrollEnd
import android.Manifest
import android.app.NotificationManager
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.Runtime
import dev.omalauncher.R
import dev.omalauncher.linux.AGENTS
import dev.omalauncher.linux.GpuKind
import dev.omalauncher.linux.JobState
import dev.omalauncher.linux.LinuxAssociationsStore
import dev.omalauncher.linux.LinuxState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import dev.omalauncher.system.hasPermission
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.JobLog
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.card
import dev.omalauncher.ui.passesKeys
import dev.omalauncher.ui.rememberAskPermission
import dev.omalauncher.ui.takesPassedKeys

@Composable
fun LinuxScreen(
    runtime: Runtime,
    onDismiss: () -> Unit,
) {
    val state by runtime.bootstrap.state.collectAsState()
    OverlayPanel(stringResource(R.string.linux_title), onDismiss, contentWidth = ReadingWidth, scrollsUnderBars = true) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(LocalPanelScrollEnd.current).padding(horizontal = 4.dp)) {
            when (val s = state) {
                LinuxState.Checking -> BasicText(stringResource(R.string.settings_checking), style = Mono.copy(color = Palette.muted))
                LinuxState.NotInstalled -> InstallOffer(runtime)
                is LinuxState.Installing, is LinuxState.Failed -> LinuxProgress(s, runtime.bootstrap.chosenAgents, runtime::retryLinux, runtime::cancelLinux.takeIf { runtime.bootstrap.cancellable })
                LinuxState.Installed -> Installed(runtime)
                LinuxState.Removing -> BasicText(stringResource(R.string.linux_removing), style = Mono.copy(color = Palette.accent))
            }
        }
    }
}

/**
 * Android 13+ asks to post notifications. Its answer may never come back: on the welcome screen, becoming the home app
 * moves home to a new task, away from the dialog.
 */
@Composable
fun rememberLinuxInstall(runtime: Runtime): (List<String>) -> Unit {
    val context = LocalContext.current
    val ask =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            rememberAskPermission(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            null
        }
    return { bins ->
        runtime.installLinux(AGENTS.filter { it.bin in bins })
        if (ask != null && !context.hasPermission(Manifest.permission.POST_NOTIFICATIONS)) {
            ask()
        }
    }
}

@Composable
private fun InstallOffer(runtime: Runtime) {
    var picked by rememberSaveable { mutableStateOf(listOf(AGENTS.first().bin)) }
    val install = rememberLinuxInstall(runtime)
    BasicText(stringResource(R.string.linux_offer_title), style = Mono.copy(fontSize = TextSize.Large))
    Spacer(Modifier.height(8.dp))
    BasicText(
        stringResource(R.string.linux_offer_body),
        style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
    )
    Spacer(Modifier.height(16.dp))
    PrimaryButton(if (picked.isEmpty()) stringResource(R.string.linux_install) else pluralStringResource(R.plurals.linux_install_with_agents, picked.size, picked.size), Modifier.takesPassedKeys().passesKeys()) {
        install(picked)
    }
    Spacer(Modifier.height(24.dp))
    AgentPicker(picked) { bin -> picked = if (bin in picked) picked - bin else picked + bin }
}

@Composable
private fun Installed(runtime: Runtime) {
    var size by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(Unit) { size = withContext(Dispatchers.IO) { diskUsage(runtime.proot.rootfs) } }
    var confirm by remember { mutableStateOf(false) }
    Row(
        Modifier.card(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            BasicText(stringResource(R.string.linux_arch), style = Mono.copy(fontSize = TextSize.Item))
            BasicText(
                stringResource(R.string.linux_installed_size, size?.let(::formatSize) ?: stringResource(R.string.linux_measuring)),
                style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
            )
        }
    }
    Spacer(Modifier.height(8.dp))
    RunningRow(runtime)
    Spacer(Modifier.height(8.dp))
    StartupRow(runtime)
    val gpuKind = runtime.gpu.driverKind
    if (gpuKind != null && !runtime.linuxStopped) {
        Spacer(Modifier.height(8.dp))
        GpuRow(runtime, gpuKind)
    }
    Spacer(Modifier.height(8.dp))
    CpuPinningRow(runtime)
    Spacer(Modifier.height(8.dp))
    GuestPriorityRow(runtime)
    Spacer(Modifier.height(8.dp))
    LinuxDocumentsRow(runtime)
    Spacer(Modifier.height(8.dp))
    NotificationsRow(runtime)
    DesktopPortalRow(runtime)
    ShareSheetRow(runtime)
    Spacer(Modifier.height(8.dp))
    OpenWithRow(runtime)
    Spacer(Modifier.height(8.dp))
    LinuxShortcutsRow(runtime)
    Spacer(Modifier.height(16.dp))
    val ask = remember { FocusRequester() }
    val cancel = remember { FocusRequester() }
    if (!confirm) {
        BracketAction(stringResource(R.string.linux_remove), Palette.red, Modifier.focusRequester(ask).passesKeys(cancel)) { confirm = true }
    } else {
        Column(
            Modifier.card(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            BasicText(stringResource(R.string.linux_remove_ask), style = Mono.copy(color = Palette.red))
            BasicText(
                stringResource(R.string.linux_remove_body),
                style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
            )
            Row {
                BracketAction(stringResource(R.string.linux_remove_confirm), Palette.red, Modifier.passesKeys(), runtime::removeLinux)
                BracketAction(stringResource(R.string.linux_cancel), Palette.muted, Modifier.focusRequester(cancel).passesKeys(ask)) { confirm = false }
            }
        }
    }
}

@Composable
private fun RunningRow(runtime: Runtime) {
    val stopped = runtime.linuxStopped
    val running = runtime.linuxRunning
    var asked by remember { mutableStateOf(false) }
    val confirm = asked && running && !stopped
    Column(Modifier.card(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                BasicText(stringResource(R.string.linux_session_title), style = Mono.copy(fontSize = TextSize.Item))
                val status =
                    when {
                        stopped -> R.string.linux_session_stopped
                        running -> R.string.linux_session_running
                        else -> R.string.linux_session_starting
                    }
                BasicText(
                    stringResource(status),
                    style = Mono.copy(color = if (running) Palette.green else Palette.muted, fontSize = TextSize.Small),
                )
            }
            val passed = Modifier.takesPassedKeys().passesKeys()
            when {
                stopped -> BracketAction(stringResource(R.string.linux_start), Palette.accent, passed, runtime::startLinux)
                running && !confirm -> BracketAction(stringResource(R.string.linux_stop), Palette.red, passed) { asked = true }
            }
        }
        if (confirm) {
            BasicText(stringResource(R.string.linux_stop_ask), style = Mono.copy(color = Palette.red))
            BasicText(
                stringResource(R.string.linux_stop_body),
                style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
            )
            Row {
                BracketAction(stringResource(R.string.linux_stop_confirm), Palette.red, Modifier.takesPassedKeys().passesKeys()) {
                    asked = false
                    runtime.stopLinux()
                }
                BracketAction(stringResource(R.string.linux_cancel), Palette.muted, Modifier.passesKeys()) { asked = false }
            }
        }
    }
}

private fun gpuName(kind: GpuKind) =
    when (kind) {
        GpuKind.MALI -> R.string.linux_gpu_name_mali
        GpuKind.TURNIP -> R.string.linux_gpu_name_adreno
    }

@Composable
private fun GpuRow(
    runtime: Runtime,
    kind: GpuKind,
) {
    val gpu = runtime.gpu
    val state = gpu.state
    val status =
        when {
            state is JobState.Working -> stringResource(R.string.linux_job_working, stringResource(state.action))
            gpu.active -> stringResource(R.string.linux_gpu_on, gpu.device ?: "GPU")
            gpu.wanted && state is JobState.Failed -> stringResource(R.string.linux_gpu_off_failed)
            gpu.wanted -> stringResource(R.string.linux_gpu_waiting)
            state is JobState.Failed -> stringResource(R.string.linux_gpu_failed)
            else -> stringResource(R.string.linux_gpu_offer, stringResource(gpuName(kind)))
        }
    Column(Modifier.card()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                BasicText(stringResource(R.string.linux_gpu_title), style = Mono.copy(fontSize = TextSize.Item))
                BasicText(
                    status,
                    style = Mono.copy(color = if (gpu.active) Palette.green else Palette.muted, fontSize = TextSize.Small),
                )
            }
            val passed = Modifier.takesPassedKeys().passesKeys()
            when {
                state is JobState.Working -> {}
                gpu.wanted -> {
                    if (state is JobState.Failed) BracketAction(stringResource(R.string.linux_retry), Palette.accent, passed) { runtime.setGpu(true) }
                    BracketAction(stringResource(R.string.linux_gpu_turn_off), Palette.red, passed) { runtime.setGpu(false) }
                }
                else -> BracketAction(stringResource(R.string.linux_gpu_turn_on), Palette.accent, passed) { runtime.setGpu(true) }
            }
        }
        JobLog(state)
    }
}

@Composable
private fun StartupRow(runtime: Runtime) {
    val startup = runtime.startup
    val on = startup.linuxOnDemand
    Row(Modifier.card(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            BasicText(stringResource(R.string.linux_on_demand_title), style = Mono.copy(fontSize = TextSize.Item))
            BasicText(
                stringResource(if (on) R.string.linux_on_demand_on else R.string.linux_on_demand_off),
                style = Mono.copy(color = if (on) Palette.green else Palette.muted, fontSize = TextSize.Small),
            )
        }
        val passed = Modifier.takesPassedKeys().passesKeys()
        if (on) {
            BracketAction(stringResource(R.string.linux_gpu_turn_off), Palette.red, passed) { startup.saveLinuxOnDemand(false) }
        } else {
            BracketAction(stringResource(R.string.linux_gpu_turn_on), Palette.accent, passed) { startup.saveLinuxOnDemand(true) }
        }
    }
}

@Composable
private fun CpuPinningRow(runtime: Runtime) {
    val proot = runtime.proot
    val on = proot.cpuPinning
    Row(Modifier.card(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            BasicText(stringResource(R.string.linux_cpu_pinning_title), style = Mono.copy(fontSize = TextSize.Item))
            BasicText(
                stringResource(if (on) R.string.linux_cpu_pinning_on else R.string.linux_cpu_pinning_off),
                style = Mono.copy(color = if (on) Palette.green else Palette.muted, fontSize = TextSize.Small),
            )
        }
        val passed = Modifier.takesPassedKeys().passesKeys()
        if (on) {
            BracketAction(stringResource(R.string.linux_gpu_turn_off), Palette.red, passed) { proot.changeCpuPinning(false) }
        } else {
            BracketAction(stringResource(R.string.linux_gpu_turn_on), Palette.accent, passed) { proot.changeCpuPinning(true) }
        }
    }
}

@Composable
private fun GuestPriorityRow(runtime: Runtime) {
    val controller = runtime.guestPriority
    val policy = runtime.guestPrioritySettings.policy
    Column(Modifier.card(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        BasicText(stringResource(R.string.linux_guest_priority_title), style = Mono.copy(fontSize = TextSize.Item))
        val description =
            when (policy) {
                dev.omalauncher.linux.GuestPriorityPolicy.ADAPTIVE -> stringResource(R.string.linux_guest_priority_adaptive)
                dev.omalauncher.linux.GuestPriorityPolicy.SCHEDULING_ONLY -> stringResource(R.string.linux_guest_priority_scheduling)
                dev.omalauncher.linux.GuestPriorityPolicy.OFF -> stringResource(R.string.linux_guest_priority_off)
            }
        BasicText(
            description,
            style = Mono.copy(
                color = if (policy == dev.omalauncher.linux.GuestPriorityPolicy.OFF) Palette.muted else Palette.green,
                fontSize = TextSize.Small,
            ),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val passed = Modifier.takesPassedKeys().passesKeys()
            val modes =
                listOf(
                    dev.omalauncher.linux.GuestPriorityPolicy.ADAPTIVE to R.string.linux_guest_priority_mode_adaptive,
                    dev.omalauncher.linux.GuestPriorityPolicy.SCHEDULING_ONLY to R.string.linux_guest_priority_mode_scheduling,
                    dev.omalauncher.linux.GuestPriorityPolicy.OFF to R.string.linux_guest_priority_mode_off,
                )
            for ((option, labelId) in modes) {
                BracketAction(
                    stringResource(labelId),
                    if (policy == option) Palette.accent else Palette.muted,
                    passed,
                ) { controller.choosePolicy(option) }
            }
        }
    }
}

@Composable
private fun LinuxDocumentsRow(runtime: Runtime) {
    val docs = runtime.linuxDocuments
    val scope = rememberCoroutineScope()
    val folders by produceState(emptyList(), docs.changes) {
        value = withContext(Dispatchers.IO) { runCatching { docs.folders() }.getOrDefault(emptyList()) }
    }
    Column(Modifier.card(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        BasicText(stringResource(R.string.linux_documents_title), style = Mono.copy(fontSize = TextSize.Item))
        BasicText(
            stringResource(R.string.linux_documents_about),
            style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
        )
        for (folder in folders) {
            val status =
                when {
                    !folder.enabled -> R.string.linux_documents_off
                    folder.writable -> R.string.linux_documents_read_write
                    else -> R.string.linux_documents_read_only
                }
            val color =
                when {
                    !folder.enabled -> Palette.muted
                    folder.writable -> Palette.accent
                    else -> Palette.green
                }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    BasicText(folder.name, style = Mono.copy(fontSize = TextSize.Item))
                    BasicText(stringResource(status), style = Mono.copy(color = color, fontSize = TextSize.Small))
                }
                val passed = Modifier.takesPassedKeys().passesKeys()
                if (!folder.enabled) {
                    BracketAction(stringResource(R.string.linux_documents_enable), Palette.accent, passed) {
                        scope.launch(Dispatchers.IO) { runCatching { docs.setEnabled(folder.name, true) } }
                    }
                } else {
                    if (folder.writable) {
                        BracketAction(stringResource(R.string.linux_documents_make_read_only), Palette.muted, passed) {
                            scope.launch(Dispatchers.IO) { runCatching { docs.setWritable(folder.name, false) } }
                        }
                    } else {
                        BracketAction(stringResource(R.string.linux_documents_allow_write), Palette.accent, passed) {
                            scope.launch(Dispatchers.IO) { runCatching { docs.setWritable(folder.name, true) } }
                        }
                    }
                    BracketAction(stringResource(R.string.linux_documents_disable), Palette.red, passed) {
                        scope.launch(Dispatchers.IO) { runCatching { docs.setEnabled(folder.name, false) } }
                    }
                }
            }
        }
    }
}

@Composable
private fun NotificationsRow(runtime: Runtime) {
    val context = LocalContext.current
    val store = runtime.linuxNotifications
    val enabled = store.enabled
    val muted = store.mutedApps
    val nm = remember { context.getSystemService(NotificationManager::class.java) }
    val hasGrant =
        nm.areNotificationsEnabled() &&
            (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || context.hasPermission(Manifest.permission.POST_NOTIFICATIONS))
    val ask =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            rememberAskPermission(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            null
        }
    Column(Modifier.card(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                BasicText(stringResource(R.string.linux_notify_title), style = Mono.copy(fontSize = TextSize.Item))
                val status =
                    when {
                        !hasGrant -> R.string.linux_notify_permission
                        enabled -> R.string.linux_notify_on
                        else -> R.string.linux_notify_off
                    }
                BasicText(
                    stringResource(status),
                    style = Mono.copy(color = if (hasGrant && enabled) Palette.green else Palette.muted, fontSize = TextSize.Small),
                )
            }
            val passed = Modifier.takesPassedKeys().passesKeys()
            when {
                !hasGrant && ask != null -> BracketAction(stringResource(R.string.linux_notify_grant), Palette.accent, passed, ask)
                enabled -> BracketAction(stringResource(R.string.linux_notify_turn_off), Palette.muted, passed) { runtime.setLinuxNotificationsEnabled(false) }
                else -> BracketAction(stringResource(R.string.linux_notify_turn_on), Palette.accent, passed) { runtime.setLinuxNotificationsEnabled(true) }
            }
        }
        muted.forEach { app ->
            BracketAction(stringResource(R.string.linux_notify_unmute, app), Palette.accent, Modifier.passesKeys()) {
                store.unmute(app)
            }
        }
        val unmutedApps = runtime.linuxApps.apps.filter { app -> !store.isMuted(app.name, app.id) }
        unmutedApps.take(6).forEach { app ->
            BracketAction(stringResource(R.string.linux_notify_mute_app, app.name), Palette.muted, Modifier.passesKeys()) {
                store.mute(app.id)
            }
        }
    }
}

@Composable
private fun DesktopPortalRow(runtime: Runtime) {
    val enabled = runtime.desktopPortal.enabled
    Column(Modifier.card(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                BasicText(stringResource(R.string.linux_portal_title), style = Mono.copy(fontSize = TextSize.Item))
                BasicText(
                    stringResource(if (enabled) R.string.linux_portal_on else R.string.linux_portal_off),
                    style = Mono.copy(color = if (enabled) Palette.green else Palette.muted, fontSize = TextSize.Small),
                )
            }
            val passed = Modifier.takesPassedKeys().passesKeys()
            if (enabled) {
                BracketAction(stringResource(R.string.linux_notify_turn_off), Palette.muted, passed) {
                    runtime.setDesktopPortalEnabled(false)
                }
            } else {
                BracketAction(stringResource(R.string.linux_notify_turn_on), Palette.accent, passed) {
                    runtime.setDesktopPortalEnabled(true)
                }
            }
        }
        BasicText(
            stringResource(R.string.linux_portal_subtitle),
            style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
        )
    }
}

@Composable
private fun ShareSheetRow(runtime: Runtime) {
    val enabled = runtime.desktopPortal.shareInSheet
    Row(Modifier.card(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            BasicText(stringResource(R.string.linux_share_sheet_title), style = Mono.copy(fontSize = TextSize.Item))
            BasicText(
                stringResource(if (enabled) R.string.linux_share_sheet_on else R.string.linux_share_sheet_off),
                style = Mono.copy(color = if (enabled) Palette.green else Palette.muted, fontSize = TextSize.Small),
            )
        }
        val passed = Modifier.takesPassedKeys().passesKeys()
        if (enabled) {
            BracketAction(stringResource(R.string.linux_notify_turn_off), Palette.muted, passed) {
                runtime.setShareInSheetEnabled(false)
            }
        } else {
            BracketAction(stringResource(R.string.linux_notify_turn_on), Palette.accent, passed) {
                runtime.setShareInSheetEnabled(true)
            }
        }
    }
}

@Composable
private fun OpenWithRow(runtime: Runtime) {
    val store = runtime.linuxAssociations
    val openWith = store.openWithEnabled
    val openLinks = store.linkOpenEnabled
    Column(Modifier.card(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                BasicText(stringResource(R.string.linux_open_with_title), style = Mono.copy(fontSize = TextSize.Item))
                BasicText(
                    stringResource(R.string.linux_open_with_hint),
                    style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                )
            }
            val passed = Modifier.takesPassedKeys().passesKeys()
            if (openWith) {
                BracketAction(stringResource(R.string.linux_notify_turn_off), Palette.muted, passed) {
                    runtime.setOpenWithEnabled(false)
                }
            } else {
                BracketAction(stringResource(R.string.linux_notify_turn_on), Palette.accent, passed) {
                    runtime.setOpenWithEnabled(true)
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                BasicText(stringResource(R.string.linux_open_links_title), style = Mono.copy(fontSize = TextSize.Item))
                BasicText(
                    stringResource(R.string.linux_open_links_hint),
                    style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                )
            }
            val passed = Modifier.takesPassedKeys().passesKeys()
            if (openLinks) {
                BracketAction(stringResource(R.string.linux_notify_turn_off), Palette.muted, passed) {
                    runtime.setLinkOpenEnabled(false)
                }
            } else {
                BracketAction(stringResource(R.string.linux_notify_turn_on), Palette.accent, passed) {
                    runtime.setLinkOpenEnabled(true)
                }
            }
        }
        if (store.mimeDefaults.isNotEmpty() || store.schemeDefaults.isNotEmpty()) {
            BracketAction(stringResource(R.string.linux_reset_associations), Palette.muted, Modifier.passesKeys()) {
                runtime.resetLinuxAssociations()
            }
        }
    }
}

@Composable
private fun LinuxShortcutsRow(runtime: Runtime) {
    val store = runtime.linuxAssociations
    val pinned = store.pinnedShortcutIds
    val apps = runtime.linuxApps.apps
    Column(Modifier.card(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        BasicText(stringResource(R.string.linux_shortcuts_title), style = Mono.copy(fontSize = TextSize.Item))
        BasicText(
            stringResource(R.string.linux_shortcuts_hint, LinuxAssociationsStore.MAX_PINNED_SHORTCUTS),
            style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
        )
        apps.sortedByDescending { it.id in pinned }.take(12).forEach { app ->
            val isPinned = app.id in pinned
            BracketAction(app.name, if (isPinned) Palette.accent else Palette.muted, Modifier.passesKeys()) {
                runtime.togglePinnedLinuxShortcut(app.id)
            }
        }
    }
}

/** The rootfs is full of absolute guest links. */
private fun diskUsage(dir: File): Long {
    var total = 0L
    runCatching {
        Files.walkFileTree(
            dir.toPath(),
            object : SimpleFileVisitor<Path>() {
                override fun visitFile(
                    file: Path,
                    attrs: BasicFileAttributes,
                ): FileVisitResult {
                    if (attrs.isRegularFile) total += attrs.size()
                    return FileVisitResult.CONTINUE
                }

                override fun visitFileFailed(
                    file: Path,
                    exc: IOException,
                ) = FileVisitResult.CONTINUE
            },
        )
    }
    return total
}

private fun formatSize(bytes: Long): String =
    if (bytes >= 1L shl 30) "%.1f GB".format(bytes / (1L shl 30).toDouble()) else "${bytes shr 20} MB"
