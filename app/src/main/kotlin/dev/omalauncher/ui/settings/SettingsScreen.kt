package dev.omalauncher.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.runtime.setValue
import dev.omalauncher.actions.LauncherWord
import dev.omalauncher.actions.runOnHome
import dev.omalauncher.ui.LocalPanelScrollEnd
import android.app.role.RoleManager
import android.content.Intent
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.annotation.WorkerThread
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import dev.omalauncher.net.GitHubStars
import dev.omalauncher.system.openUrl
import androidx.compose.foundation.layout.size
import dev.omalauncher.ui.Icons
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import dev.omalauncher.theme.UiLook
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.omalauncher.system.AppLanguage
import dev.omalauncher.BuildConfig
import dev.omalauncher.net.LocalNetwork
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.linux.JobState
import dev.omalauncher.linux.LinuxState
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.Group
import dev.omalauncher.ui.kit.NavigationItem
import dev.omalauncher.ui.kit.NavigationGroup
import dev.omalauncher.ui.kit.Menu
import dev.omalauncher.ui.kit.MenuEntry
import dev.omalauncher.ui.kit.Icon
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.widgets.Market
import dev.omalauncher.widgets.WidgetEngine
import dev.omalauncher.widgets.runtime.PowerChoice
import dev.omalauncher.widgets.runtime.WidgetPowerSettings
import dev.omalauncher.widgets.market.CatalogEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import dev.omalauncher.ui.BelowAnchorEnd
import dev.omalauncher.ui.JobLog
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.home.AnnouncementDialog
import dev.omalauncher.ui.home.gestureLabel
import dev.omalauncher.ui.kit.Chip
import dev.omalauncher.ui.passesKeys
import dev.omalauncher.ui.rememberAskPermission

@Composable
fun SettingsScreen(
    runtime: Runtime,
    onDismiss: () -> Unit,
    onStyle: () -> Unit,
    onPages: () -> Unit,
    onAgents: () -> Unit,
    onPackages: () -> Unit,
    onLinux: () -> Unit,
    onLicenses: () -> Unit,
    onGestures: () -> Unit,
    onPermissions: () -> Unit,
    onBackup: () -> Unit,
    onComputers: () -> Unit,
    onHallOfFame: () -> Unit,
    onDiagnostics: () -> Unit,
    onCrashes: () -> Unit,
    onPrivacy: () -> Unit,
    onActivity: () -> Unit,
    onTraffic: () -> Unit = {},
) {
    val context = LocalContext.current
    val linux by runtime.bootstrap.state.collectAsState()
    val installed = linux == LinuxState.Installed && !runtime.linuxStopped
    val missingApps by produceState(0, installed, runtime.pacman.revision.intValue, runtime.widgets.missing.toMap()) { value = if (installed) runtime.missingApps.count() else 0 }
    var localNetworkMissing by remember { mutableStateOf(LocalNetwork.missing(context)) }
    // Once Android won't show its dialog any more, the switch is in the app's own settings.
    val askLocalNetwork = rememberAskPermission(LocalNetwork.PERMISSION) { localNetworkMissing = !it }
    val roles = remember { context.getSystemService(RoleManager::class.java) }
    val homeRoleMissing = { roles.isRoleAvailable(RoleManager.ROLE_HOME) && !roles.isRoleHeld(RoleManager.ROLE_HOME) }
    var notHome by remember { mutableStateOf(homeRoleMissing()) }
    LifecycleResumeEffect(Unit) {
        notHome = homeRoleMissing()
        localNetworkMissing = LocalNetwork.missing(context)
        onPauseOrDispose {}
    }
    val askHome =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            notHome = homeRoleMissing()
            // Android stops asking after earlier refusals: the choice is then in its home app settings.
            if (notHome) context.startActivity(Intent(Settings.ACTION_HOME_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    LaunchedEffect(Unit) { runtime.announcements.check() }
    AnnouncementDialog(runtime)
    OverlayPanel(stringResource(R.string.settings_title), onDismiss, contentWidth = ReadingWidth, scrollsUnderBars = true) {
        val linuxStatus =
            when (val l = linux) {
                LinuxState.Installed -> stringResource(if (runtime.linuxStopped) R.string.settings_linux_stopped else R.string.settings_linux_installed)
                is LinuxState.Installing ->
                    l.progress?.let { stringResource(R.string.settings_linux_installing_percent, (it * 100).toInt(), stringResource(l.stage.label)) }
                        ?: stringResource(R.string.settings_linux_installing, stringResource(l.stage.label))
                is LinuxState.Failed -> stringResource(R.string.settings_linux_failed)
                LinuxState.Removing -> stringResource(R.string.settings_linux_removing)
                LinuxState.Checking -> stringResource(R.string.settings_checking)
                LinuxState.NotInstalled -> stringResource(R.string.settings_linux_not_installed)
            }
        val needsLinux = stringResource(R.string.settings_needs_linux)
        val home =
            listOf(
                SettingsRow(R.string.settings_style, runtime.themes.current?.title ?: stringResource(R.string.settings_style_subtitle), onStyle),
                SettingsRow(R.string.settings_pages, pluralStringResource(R.plurals.settings_pages_subtitle, runtime.widgets.pages.size, runtime.widgets.pages.size), onPages),
                runtime.widgets.specs.filter { runtime.widgets.isHomeKind(it) && !runtime.widgets.isTerminal(it) }.let { installed ->
                    SettingsRow(R.string.widgets_title, stringResource(R.string.widgets_summary, installed.size, installed.count { !runtime.widgets.isOffHome(it) })) {
                        context.runOnHome(LauncherWord.Widgets)
                    }
                },
                SettingsRow(
                    R.string.settings_gestures,
                    stringResource(R.string.settings_gestures_subtitle, runtime.gestureLabel(runtime.gestures.swipeUp), runtime.gestureLabel(runtime.gestures.swipeDown)),
                    onGestures,
                ),
            )
        val diagnostics =
            listOf(
                widgetPowerRow(runtime.widgets.power),
                SettingsRow(R.string.settings_battery_wakeups, stringResource(R.string.settings_battery_wakeups_subtitle), onDiagnostics),
                SettingsRow(R.string.crashes_title, crashesSummary(), onCrashes),
                SettingsRow(R.string.settings_traffic, stringResource(R.string.settings_traffic_subtitle), onTraffic),
                SettingsRow(R.string.activity_title, stringResource(R.string.activity_summary), onActivity),
            )
        val system =
            listOf(
                languageRow(),
                SettingsRow(R.string.settings_linux, linuxStatus, onLinux),
                if (installed) {
                    SettingsRow(
                        R.string.settings_agents,
                        runtime.agents.default?.let { stringResource(R.string.settings_agents_default, it.name) } ?: stringResource(R.string.settings_agents_install),
                        onAgents,
                    )
                } else {
                    SettingsRow(R.string.settings_agents, needsLinux, onLinux)
                },
                SettingsRow(R.string.settings_packages, if (!installed) needsLinux else if (missingApps > 0) stringResource(R.string.settings_packages_missing, missingApps) else stringResource(R.string.settings_packages_subtitle), if (installed) onPackages else onLinux),
            )
        val access =
            listOfNotNull(
                SettingsRow(R.string.link_computers_title, linkedComputersStatus(runtime), onComputers),
                if (notHome) {
                    SettingsRow(R.string.settings_home_app, stringResource(R.string.settings_home_app_subtitle)) {
                        askHome.launch(roles.createRequestRoleIntent(RoleManager.ROLE_HOME))
                    }
                } else {
                    null
                },
                if (localNetworkMissing) {
                    SettingsRow(R.string.settings_local_network, stringResource(R.string.settings_local_network_subtitle)) {
                        askLocalNetwork()
                    }
                } else {
                    null
                },
                SettingsRow(R.string.settings_permissions, stringResource(R.string.settings_permissions_subtitle), onPermissions),
                SettingsRow(R.string.privacy_title, stringResource(R.string.privacy_subtitle), onPrivacy),
                SettingsRow(R.string.backup_title, stringResource(R.string.backup_subtitle), onBackup),
                SettingsRow(R.string.settings_android, stringResource(R.string.settings_android_subtitle)) {
                    context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                },
                SettingsRow(R.string.settings_licenses, stringResource(R.string.settings_licenses_subtitle), onLicenses),
            )
        Column(Modifier.verticalScroll(rememberScrollState()).padding(LocalPanelScrollEnd.current)) {
            UpdatesBox(runtime, installed)
            if (installed) SetupUpdates(runtime)
            SettingsRows(listOf(home, diagnostics, system, access))
            CommunityChips(runtime, onHallOfFame)
        }
    }
}

private class SettingsRow(
    @StringRes val title: Int,
    val subtitle: String,
    val onClick: () -> Unit,
) {
    var menu: (@Composable (close: () -> Unit) -> Unit)? = null
}

@Composable
private fun languageRow(): SettingsRow {
    val context = LocalContext.current
    val picked by AppLanguage.language.collectAsState()
    val phone = stringResource(R.string.settings_language_phone)
    val label = { tag: String? -> tag?.let(AppLanguage::offeredName) ?: phone }
    return SettingsRow(R.string.settings_language, label(picked)) {}.apply {
        menu = { close ->
            Menu(
                entries = (listOf(null) + AppLanguage.supported).map { tag -> MenuEntry.Item(label(tag), onClick = { AppLanguage.pick(context, tag) }, current = tag == picked) },
                onDismiss = close,
                position = BelowAnchorEnd,
                markerColumn = true,
            )
        }
    }
}

@Composable
private fun widgetPowerRow(power: WidgetPowerSettings): SettingsRow {
    val explained = PowerChoice.entries.associateWith { stringResource(it.explanation) }
    return SettingsRow(R.string.settings_widget_power, explained.getValue(power.choice)) {}.apply {
        menu = { close ->
            Menu(
                entries = PowerChoice.entries.map { choice -> MenuEntry.Item(explained.getValue(choice), onClick = { power.choose(choice) }, current = choice == power.choice) },
                onDismiss = close,
                position = BelowAnchorEnd,
                markerColumn = true,
            )
        }
    }
}

private val PowerChoice.explanation: Int
    get() =
        when (this) {
            PowerChoice.BALANCED -> R.string.settings_widget_power_balanced
            PowerChoice.ECONOMY -> R.string.settings_widget_power_economy
            PowerChoice.PERFORMANCE -> R.string.settings_widget_power_performance
        }

@Composable
private fun settingsIcon(@StringRes title: Int): Painter =
    when (title) {
        R.string.settings_style -> Icons.Palette
        R.string.settings_pages -> Icons.Layers
        R.string.widgets_title -> Icons.Widget
        R.string.settings_gestures -> Icons.Tune
        R.string.settings_widget_power -> Icons.Timer
        R.string.settings_battery_wakeups -> Icons.Usage
        R.string.crashes_title -> Icons.Restart
        R.string.settings_traffic -> Icons.Share
        R.string.activity_title -> Icons.Play
        R.string.settings_language -> Icons.Title
        R.string.settings_linux -> Icons.TextFile
        R.string.settings_agents -> Icons.Voice
        R.string.settings_packages -> Icons.Folder
        R.string.link_computers_title -> Icons.Panel
        R.string.settings_home_app -> Icons.App
        R.string.settings_local_network -> Icons.Share
        R.string.settings_permissions -> Icons.Shield
        R.string.backup_title -> Icons.Undo
        R.string.settings_licenses -> Icons.File
        else -> Icons.Gear
    }

@Composable
private fun SettingsRows(groups: List<List<SettingsRow>>) {
    val next = remember { FocusRequester() }
    Column(verticalArrangement = Arrangement.spacedBy(UiLook.current.space(12.dp))) {
        groups.forEachIndexed { index, rows ->
            val items =
                rows.map { row ->
                    val focus =
                        when (row.title) {
                            R.string.settings_home_app, R.string.settings_local_network -> Modifier.passesKeys(next)
                            R.string.settings_android -> Modifier.focusRequester(next)
                            else -> Modifier
                        }
                    NavigationItem(stringResource(row.title), settingsIcon(row.title), row.subtitle, focus, row.menu, row.onClick)
                }
            NavigationGroup(items, allowPairs = index == 0)
        }
    }
}

@Composable
private fun SetupUpdates(runtime: Runtime) {
    val state by runtime.bootstrap.updates.collectAsState()
    val failed = state as? JobState.Failed
    val working = state as? JobState.Working
    if (failed == null && working == null) return
    Group(modifier = Modifier.padding(bottom = 8.dp), card = true) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (working != null) stringResource(R.string.settings_system_updating, stringResource(working.action).lowercase()) else stringResource(R.string.settings_system_update_failed),
                Modifier.weight(1f),
                tone = if (failed != null) TextTone.Danger else TextTone.Accent,
            )
            if (failed != null) Button(stringResource(R.string.settings_retry), runtime::retryUpdates, variant = ButtonVariant.Primary)
        }
        JobLog(state)
    }
}

@Composable
private fun UpdatesBox(
    runtime: Runtime,
    linux: Boolean,
) {
    val updates = runtime.updates
    val engine = runtime.widgets
    val markets = engine.markets
    val launcher = runtime.launcherUpdates
    // Out here: Play's screen answers after the launcher section may have gone.
    val playScreen = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { launcher.onResult(it.resultCode) }
    if (linux) LaunchedEffect(Unit) { updates.check() }
    LaunchedEffect(Unit) { launcher.check() }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { markets.forEach { it.load() } }
        markets.forEach { it.refreshIfStale() }
    }
    val linuxPending = linux && (updates.pending?.count ?: 0) > 0
    val marketUpdates by produceState(MarketUpdates(emptyList(), emptyList()), markets) {
        snapshotFlow { markets.map { it.entries to it.installed.toMap() } to engine.specs.toList() }.collectLatest {
            value = withContext(Dispatchers.IO) { marketUpdates(markets) }
        }
    }
    val (held, ready) = marketUpdates
    val pending = held + ready
    val busy = updates.job is JobState.Working || updates.checking || engine.updating || markets.any { it.loading } || launcher.checking
    val widgets = pending.isNotEmpty() || engine.updating || engine.updateError != null
    val launcherShown = launcher.available || launcher.failed
    if (!linux && !widgets && !launcherShown) return
    Group(modifier = Modifier.padding(bottom = 8.dp), card = true) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val title =
                when {
                    linux -> R.string.settings_system_updates
                    widgets -> R.string.settings_widget_updates
                    else -> R.string.settings_launcher_updates
                }
            Text(stringResource(title), Modifier.weight(1f), size = TextSize.Item)
            when {
                busy -> {}
                linuxPending && ready.isNotEmpty() ->
                    Button(stringResource(R.string.settings_update_all), {
                        runtime.updateSystem()
                        engine.updateAll()
                    }, variant = ButtonVariant.Primary)
                linuxPending || ready.isNotEmpty() || launcher.available -> {}
                // A composition scope would cancel the check: this branch leaves composition as soon as checking starts.
                else ->
                    Button(stringResource(R.string.settings_check), {
                        runtime.checkUpdates()
                        engine.checkUpdates()
                    }, variant = ButtonVariant.Text)
            }
        }
        if (linux) LinuxUpdatesRows(runtime)
        if (linux && widgets) Text(stringResource(R.string.settings_widget_updates), Modifier.padding(top = 8.dp), size = TextSize.Item)
        if (widgets) WidgetUpdatesRows(engine, markets, ready, held)
        if (launcherShown && (linux || widgets)) Text(stringResource(R.string.settings_launcher_updates), Modifier.padding(top = 8.dp), size = TextSize.Item)
        if (launcherShown) {
            // Play restarts the launcher, which would cut a running system or widget update off halfway.
            val launcherReady = launcher.available && !busy
            val line = launcher.version?.let { stringResource(R.string.settings_launcher_update_github, BuildConfig.VERSION_NAME, it) } ?: stringResource(R.string.settings_launcher_update_available)
            if (launcher.available) UpdateLines(listOf(line), launcherReady) { launcher.start(playScreen) }
            if (launcher.failed) Text(stringResource(R.string.settings_launcher_update_failed), tone = TextTone.Danger, size = TextSize.Small)
        }
    }
}

@Composable
private fun LinuxUpdatesRows(runtime: Runtime) {
    val updates = runtime.updates
    val pending = updates.pending
    val job = updates.job
    val working = job is JobState.Working
    val lines =
        when {
            working -> listOf(stringResource(R.string.settings_updating))
            updates.checking -> listOf(stringResource(R.string.settings_checking))
            pending == null -> listOf(stringResource(R.string.settings_not_checked))
            pending.error != null -> listOf(stringResource(pending.error))
            pending.count == 0 -> listOf(stringResource(R.string.settings_up_to_date, ago(pending.checkedAt)))
            else -> pending.tools.map { "${it.name} ${it.current} → ${it.latest}" } + pending.packages
        }
    val ready = (pending?.count ?: 0) > 0 && !working && !updates.checking
    UpdateLines(lines, ready) { runtime.updateSystem() }
    JobLog(job)
}

private class MarketUpdate(
    val entry: CatalogEntry,
    val from: String?,
) {
    val line get() = "${entry.name} $from → ${entry.version}"
}

private data class MarketUpdates(
    val held: List<MarketUpdate>,
    val ready: List<MarketUpdate>,
)

@WorkerThread
private fun marketUpdates(markets: List<Market>): MarketUpdates {
    val (held, ready) = markets.flatMap { m -> m.updates.map { m to it } }.partition { (m, e) -> m.edited(e) }
    fun lines(updates: List<Pair<Market, CatalogEntry>>) = updates.map { (m, e) -> MarketUpdate(e, m.installedVersion(e)?.version) }
    return MarketUpdates(lines(held), lines(ready))
}

@Composable
private fun WidgetUpdatesRows(
    engine: WidgetEngine,
    markets: List<Market>,
    ready: List<MarketUpdate>,
    held: List<MarketUpdate>,
) {
    val checking = markets.any { it.loading }
    val lines =
        when {
            engine.updating -> listOf(stringResource(R.string.settings_updating))
            checking -> listOf(stringResource(R.string.settings_checking))
            ready.isNotEmpty() || held.isNotEmpty() -> ready.map { it.line }
            markets.any { it.error != null } -> listOf(stringResource(R.string.settings_store_unreachable))
            markets.any { it.refreshedAt == 0L } -> listOf(stringResource(R.string.settings_not_checked))
            else -> listOf(stringResource(R.string.settings_up_to_date, ago(markets.minOf { it.refreshedAt })))
        }
    UpdateLines(lines, ready.isNotEmpty() && !engine.updating && !checking, engine::updateAll)
    if (!engine.updating && !checking && held.isNotEmpty()) {
        val names = held.joinToString { it.line }
        Text(stringResource(R.string.settings_updates_held, names), tone = TextTone.Muted, size = TextSize.Small, verbatim = true)
    }
    engine.updateError?.let { Text(it, tone = TextTone.Danger, size = TextSize.Small, maxLines = 3, verbatim = true) }
}

@Composable
private fun UpdateLines(
    lines: List<String>,
    ready: Boolean,
    onUpdate: () -> Unit,
) {
    val shown = if (lines.size > MAX_LINES) lines.take(MAX_LINES - 1) + stringResource(R.string.settings_more_lines, lines.size - MAX_LINES + 1) else lines
    val style = Mono.copy(color = if (ready) Palette.accent else Palette.muted, fontSize = TextSize.Small)
    Row {
        Column(Modifier.weight(1f).padding(top = 4.dp)) {
            for (line in shown) BasicText(line, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (ready) Button(stringResource(R.string.settings_update), onUpdate, variant = ButtonVariant.Primary)
    }
}

private const val MAX_LINES = 10

@Composable
private fun ago(millis: Long): String {
    val minutes = (System.currentTimeMillis() - millis) / 60_000
    return when {
        minutes < 1 -> stringResource(R.string.settings_just_now)
        minutes < 60 -> stringResource(R.string.settings_minutes_ago, minutes)
        minutes < 48 * 60 -> stringResource(R.string.settings_hours_ago, minutes / 60)
        else -> stringResource(R.string.settings_days_ago, minutes / (24 * 60))
    }
}

@Composable
private fun CommunityChips(
    runtime: Runtime,
    onHallOfFame: () -> Unit,
) {
    val context = LocalContext.current
    val stars = runtime.gitHubStars
    LaunchedEffect(Unit) {
        stars.check()
        runtime.hallOfFame.refresh()
    }
    FlowRow(
        Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CommunityChip(Icons.X, HallOfFame.AUTHOR_HANDLE) { context.openUrl(HallOfFame.AUTHOR_URL) }
        CommunityChip(Icons.GitHub, "★ " + (stars.count?.let(GitHubStars::label) ?: "")) { context.openUrl(GitHubStars.REPO_URL) }
        CommunityChip(Icons.X, stringResource(R.string.settings_hall_of_fame), onHallOfFame)
    }
}

@Composable
private fun CommunityChip(
    icon: Painter,
    label: String,
    onClick: () -> Unit,
) {
    Chip(
        label.trim(),
        selected = false,
        onClick = onClick,
        toggle = false,
        leading = { Icon(icon, null, Modifier.size(14.dp), tone = TextTone.Foreground) },
    )
}
