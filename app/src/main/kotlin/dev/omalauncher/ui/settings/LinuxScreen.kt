package dev.omalauncher.ui.settings

import dev.omalauncher.ui.kit.ButtonRow
import dev.omalauncher.ui.LocalPanelScrollEnd
import android.Manifest
import android.app.NotificationManager
import android.os.Build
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
import dev.omalauncher.ui.JobLog
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.Group
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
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
                LinuxState.Checking -> Text(stringResource(R.string.settings_checking), tone = TextTone.Muted)
                LinuxState.NotInstalled -> InstallOffer(runtime)
                is LinuxState.Installing, is LinuxState.Failed -> LinuxProgress(s, runtime.bootstrap.chosenAgents, runtime::retryLinux, runtime::cancelLinux.takeIf { runtime.bootstrap.cancellable })
                LinuxState.Installed -> Installed(runtime)
                LinuxState.Removing -> Text(stringResource(R.string.linux_removing), tone = TextTone.Accent)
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
    Text(stringResource(R.string.linux_offer_title), size = TextSize.Large)
    Spacer(Modifier.height(8.dp))
    Text(
        stringResource(R.string.linux_offer_body),
        tone = TextTone.Muted,
        size = TextSize.Small,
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
    Group(card = true) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.linux_arch), size = TextSize.Item)
                Text(
                    stringResource(R.string.linux_installed_size, size?.let { formatSize(it) } ?: stringResource(R.string.linux_measuring)),
                    tone = TextTone.Muted,
                    size = TextSize.Small,
                )
            }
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
        Button(stringResource(R.string.linux_remove), { confirm = true }, Modifier.focusRequester(ask).passesKeys(cancel), variant = ButtonVariant.Danger)
    } else {
        Group(card = true) {
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(stringResource(R.string.linux_remove_ask), tone = TextTone.Danger)
                Text(
                    stringResource(R.string.linux_remove_body),
                    tone = TextTone.Muted,
                    size = TextSize.Small,
                )
                ButtonRow {
                    Button(stringResource(R.string.linux_remove_confirm), runtime::removeLinux, Modifier.passesKeys(), variant = ButtonVariant.Danger)
                    Button(stringResource(R.string.linux_cancel), { confirm = false }, Modifier.focusRequester(cancel).passesKeys(ask), variant = ButtonVariant.Text)
                }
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
    Group(card = true) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.linux_session_title), size = TextSize.Item)
                    val status =
                        when {
                            stopped -> R.string.linux_session_stopped
                            running -> R.string.linux_session_running
                            else -> R.string.linux_session_starting
                        }
                    Text(
                        stringResource(status),
                        tone = if (running) TextTone.Positive else TextTone.Muted,
                        size = TextSize.Small,
                    )
                }
                val passed = Modifier.takesPassedKeys().passesKeys()
                when {
                    stopped -> Button(stringResource(R.string.linux_start), runtime::startLinux, passed, variant = ButtonVariant.Primary)
                    running && !confirm -> Button(stringResource(R.string.linux_stop), { asked = true }, passed, variant = ButtonVariant.Danger)
                }
            }
            if (confirm) {
                Text(stringResource(R.string.linux_stop_ask), tone = TextTone.Danger)
                Text(
                    stringResource(R.string.linux_stop_body),
                    tone = TextTone.Muted,
                    size = TextSize.Small,
                )
                ButtonRow {
                    Button(stringResource(R.string.linux_stop_confirm), {
                        asked = false
                        runtime.stopLinux()
                    }, Modifier.takesPassedKeys().passesKeys(), variant = ButtonVariant.Danger)
                    Button(stringResource(R.string.linux_cancel), { asked = false }, Modifier.passesKeys(), variant = ButtonVariant.Text)
                }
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
    Group(card = true) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.linux_gpu_title), size = TextSize.Item)
                Text(
                    status,
                    tone = if (gpu.active) TextTone.Positive else TextTone.Muted,
                    size = TextSize.Small,
                    verbatim = true,
                )
            }
            val passed = Modifier.takesPassedKeys().passesKeys()
            when {
                state is JobState.Working -> {}
                gpu.wanted -> {
                    if (state is JobState.Failed) Button(stringResource(R.string.linux_retry), { runtime.setGpu(true) }, passed, variant = ButtonVariant.Primary)
                    Button(stringResource(R.string.linux_gpu_turn_off), { runtime.setGpu(false) }, passed, variant = ButtonVariant.Danger)
                }
                else -> Button(stringResource(R.string.linux_gpu_turn_on), { runtime.setGpu(true) }, passed, variant = ButtonVariant.Primary)
            }
        }
        JobLog(state)
    }
}

@Composable
private fun StartupRow(runtime: Runtime) {
    val startup = runtime.startup
    val on = startup.linuxOnDemand
    Group(card = true) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.linux_on_demand_title), size = TextSize.Item)
                Text(
                    stringResource(if (on) R.string.linux_on_demand_on else R.string.linux_on_demand_off),
                    tone = if (on) TextTone.Positive else TextTone.Muted,
                    size = TextSize.Small,
                )
            }
            val passed = Modifier.takesPassedKeys().passesKeys()
            if (on) {
                Button(stringResource(R.string.linux_gpu_turn_off), { startup.saveLinuxOnDemand(false) }, passed, variant = ButtonVariant.Danger)
            } else {
                Button(stringResource(R.string.linux_gpu_turn_on), { startup.saveLinuxOnDemand(true) }, passed, variant = ButtonVariant.Primary)
            }
        }
    }
}

@Composable
private fun CpuPinningRow(runtime: Runtime) {
    val proot = runtime.proot
    val on = proot.cpuPinning
    Group(card = true) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.linux_cpu_pinning_title), size = TextSize.Item)
                Text(
                    stringResource(if (on) R.string.linux_cpu_pinning_on else R.string.linux_cpu_pinning_off),
                    tone = if (on) TextTone.Positive else TextTone.Muted,
                    size = TextSize.Small,
                )
            }
            val passed = Modifier.takesPassedKeys().passesKeys()
            if (on) {
                Button(stringResource(R.string.linux_gpu_turn_off), { proot.changeCpuPinning(false) }, passed, variant = ButtonVariant.Danger)
            } else {
                Button(stringResource(R.string.linux_gpu_turn_on), { proot.changeCpuPinning(true) }, passed, variant = ButtonVariant.Primary)
            }
        }
    }
}

@Composable
private fun GuestPriorityRow(runtime: Runtime) {
    val controller = runtime.guestPriority
    val policy = runtime.guestPrioritySettings.policy
    Group(card = true) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.linux_guest_priority_title), size = TextSize.Item)
            val description =
                when (policy) {
                    dev.omalauncher.linux.GuestPriorityPolicy.ADAPTIVE -> stringResource(R.string.linux_guest_priority_adaptive)
                    dev.omalauncher.linux.GuestPriorityPolicy.SCHEDULING_ONLY -> stringResource(R.string.linux_guest_priority_scheduling)
                    dev.omalauncher.linux.GuestPriorityPolicy.OFF -> stringResource(R.string.linux_guest_priority_off)
                }
            Text(
                description,
                tone = if (policy == dev.omalauncher.linux.GuestPriorityPolicy.OFF) TextTone.Muted else TextTone.Positive,
                size = TextSize.Small,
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
                    Button(
                        stringResource(labelId),
                        { controller.choosePolicy(option) },
                        passed,
                        variant = if (policy == option) ButtonVariant.Primary else ButtonVariant.Text,
                    )
                }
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
    Group(card = true) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.linux_documents_title), size = TextSize.Item)
            Text(
                stringResource(R.string.linux_documents_about),
                tone = TextTone.Muted,
                size = TextSize.Small,
            )
            for (folder in folders) {
                val status =
                    when {
                        !folder.enabled -> R.string.linux_documents_off
                        folder.writable -> R.string.linux_documents_read_write
                        else -> R.string.linux_documents_read_only
                    }
                val tone =
                    when {
                        !folder.enabled -> TextTone.Muted
                        folder.writable -> TextTone.Accent
                        else -> TextTone.Positive
                    }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        BasicText(folder.name, style = Mono.copy(fontSize = TextSize.Item))
                        Text(stringResource(status), tone = tone, size = TextSize.Small)
                    }
                    val passed = Modifier.takesPassedKeys().passesKeys()
                    if (!folder.enabled) {
                        Button(stringResource(R.string.linux_documents_enable), {
                            scope.launch(Dispatchers.IO) { runCatching { docs.setEnabled(folder.name, true) } }
                        }, passed, variant = ButtonVariant.Primary)
                    } else {
                        if (folder.writable) {
                            Button(stringResource(R.string.linux_documents_make_read_only), {
                                scope.launch(Dispatchers.IO) { runCatching { docs.setWritable(folder.name, false) } }
                            }, passed, variant = ButtonVariant.Text)
                        } else {
                            Button(stringResource(R.string.linux_documents_allow_write), {
                                scope.launch(Dispatchers.IO) { runCatching { docs.setWritable(folder.name, true) } }
                            }, passed, variant = ButtonVariant.Primary)
                        }
                        Button(stringResource(R.string.linux_documents_disable), {
                            scope.launch(Dispatchers.IO) { runCatching { docs.setEnabled(folder.name, false) } }
                        }, passed, variant = ButtonVariant.Danger)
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
    Group(card = true) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.linux_notify_title), size = TextSize.Item)
                    val status =
                        when {
                            !hasGrant -> R.string.linux_notify_permission
                            enabled -> R.string.linux_notify_on
                            else -> R.string.linux_notify_off
                        }
                    Text(
                        stringResource(status),
                        tone = if (hasGrant && enabled) TextTone.Positive else TextTone.Muted,
                        size = TextSize.Small,
                    )
                }
                val passed = Modifier.takesPassedKeys().passesKeys()
                when {
                    !hasGrant && ask != null -> Button(stringResource(R.string.linux_notify_grant), ask, passed, variant = ButtonVariant.Primary)
                    enabled -> Button(stringResource(R.string.linux_notify_turn_off), { runtime.setLinuxNotificationsEnabled(false) }, passed, variant = ButtonVariant.Text)
                    else -> Button(stringResource(R.string.linux_notify_turn_on), { runtime.setLinuxNotificationsEnabled(true) }, passed, variant = ButtonVariant.Primary)
                }
            }
            muted.forEach { app ->
                Button(stringResource(R.string.linux_notify_unmute, app), { store.unmute(app) }, Modifier.passesKeys(), variant = ButtonVariant.Primary, verbatim = true)
            }
            val unmutedApps = runtime.linuxApps.apps.filter { app -> !store.isMuted(app.name, app.id) }
            unmutedApps.take(6).forEach { app ->
                Button(stringResource(R.string.linux_notify_mute_app, app.name), { store.mute(app.id) }, Modifier.passesKeys(), variant = ButtonVariant.Text, verbatim = true)
            }
        }
    }
}

@Composable
private fun DesktopPortalRow(runtime: Runtime) {
    val enabled = runtime.desktopPortal.enabled
    Group(card = true) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.linux_portal_title), size = TextSize.Item)
                    Text(
                        stringResource(if (enabled) R.string.linux_portal_on else R.string.linux_portal_off),
                        tone = if (enabled) TextTone.Positive else TextTone.Muted,
                        size = TextSize.Small,
                    )
                }
                val passed = Modifier.takesPassedKeys().passesKeys()
                if (enabled) {
                    Button(stringResource(R.string.linux_notify_turn_off), { runtime.setDesktopPortalEnabled(false) }, passed, variant = ButtonVariant.Text)
                } else {
                    Button(stringResource(R.string.linux_notify_turn_on), { runtime.setDesktopPortalEnabled(true) }, passed, variant = ButtonVariant.Primary)
                }
            }
            Text(
                stringResource(R.string.linux_portal_subtitle),
                tone = TextTone.Muted,
                size = TextSize.Small,
            )
        }
    }
}

@Composable
private fun ShareSheetRow(runtime: Runtime) {
    val enabled = runtime.desktopPortal.shareInSheet
    Group(card = true) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.linux_share_sheet_title), size = TextSize.Item)
                Text(
                    stringResource(if (enabled) R.string.linux_share_sheet_on else R.string.linux_share_sheet_off),
                    tone = if (enabled) TextTone.Positive else TextTone.Muted,
                    size = TextSize.Small,
                )
            }
            val passed = Modifier.takesPassedKeys().passesKeys()
            if (enabled) {
                Button(stringResource(R.string.linux_notify_turn_off), { runtime.setShareInSheetEnabled(false) }, passed, variant = ButtonVariant.Text)
            } else {
                Button(stringResource(R.string.linux_notify_turn_on), { runtime.setShareInSheetEnabled(true) }, passed, variant = ButtonVariant.Primary)
            }
        }
    }
}

@Composable
private fun OpenWithRow(runtime: Runtime) {
    val store = runtime.linuxAssociations
    val openWith = store.openWithEnabled
    val openLinks = store.linkOpenEnabled
    Group(card = true) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.linux_open_with_title), size = TextSize.Item)
                    Text(
                        stringResource(R.string.linux_open_with_hint),
                        tone = TextTone.Muted,
                        size = TextSize.Small,
                    )
                }
                val passed = Modifier.takesPassedKeys().passesKeys()
                if (openWith) {
                    Button(stringResource(R.string.linux_notify_turn_off), { runtime.setOpenWithEnabled(false) }, passed, variant = ButtonVariant.Text)
                } else {
                    Button(stringResource(R.string.linux_notify_turn_on), { runtime.setOpenWithEnabled(true) }, passed, variant = ButtonVariant.Primary)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.linux_open_links_title), size = TextSize.Item)
                    Text(
                        stringResource(R.string.linux_open_links_hint),
                        tone = TextTone.Muted,
                        size = TextSize.Small,
                    )
                }
                val passed = Modifier.takesPassedKeys().passesKeys()
                if (openLinks) {
                    Button(stringResource(R.string.linux_notify_turn_off), { runtime.setLinkOpenEnabled(false) }, passed, variant = ButtonVariant.Text)
                } else {
                    Button(stringResource(R.string.linux_notify_turn_on), { runtime.setLinkOpenEnabled(true) }, passed, variant = ButtonVariant.Primary)
                }
            }
            if (store.mimeDefaults.isNotEmpty() || store.schemeDefaults.isNotEmpty()) {
                Button(stringResource(R.string.linux_reset_associations), { runtime.resetLinuxAssociations() }, Modifier.passesKeys(), variant = ButtonVariant.Text)
            }
        }
    }
}

@Composable
private fun LinuxShortcutsRow(runtime: Runtime) {
    val store = runtime.linuxAssociations
    val pinned = store.pinnedShortcutIds
    val apps = runtime.linuxApps.apps
    Group(card = true) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.linux_shortcuts_title), size = TextSize.Item)
            Text(
                stringResource(R.string.linux_shortcuts_hint, LinuxAssociationsStore.MAX_PINNED_SHORTCUTS),
                tone = TextTone.Muted,
                size = TextSize.Small,
            )
            apps.sortedByDescending { it.id in pinned }.take(12).forEach { app ->
                val isPinned = app.id in pinned
                Button(app.name, { runtime.togglePinnedLinuxShortcut(app.id) }, Modifier.passesKeys(), variant = if (isPinned) ButtonVariant.Primary else ButtonVariant.Text, verbatim = true)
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

@Composable
private fun formatSize(bytes: Long): String =
    if (bytes >= 1L shl 30) stringResource(R.string.linux_size_gb, bytes / (1L shl 30).toDouble())
    else stringResource(R.string.linux_size_mb, bytes shr 20)
