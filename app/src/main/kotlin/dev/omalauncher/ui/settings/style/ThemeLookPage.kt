package dev.omalauncher.ui.settings.style

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import dev.omalauncher.ui.kit.Chip
import dev.omalauncher.theme.LookFrom
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.SettingsPage
import dev.omalauncher.theme.LookChoice
import dev.omalauncher.theme.LookImports
import dev.omalauncher.theme.LookPresets
import dev.omalauncher.theme.LookReview
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.SystemProblem
import dev.omalauncher.theme.SystemTarget
import dev.omalauncher.theme.ThemeDirs
import dev.omalauncher.theme.ThemeDownload
import dev.omalauncher.system.openScreensaverSettings
import dev.omalauncher.theme.ThemeStore
import dev.omalauncher.ui.PanelPadding
import dev.omalauncher.ui.bleed
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.Confirm
import dev.omalauncher.ui.kit.Input
import dev.omalauncher.ui.kit.LookPreview
import dev.omalauncher.ui.kit.MenuEntry
import dev.omalauncher.ui.kit.NavRow
import dev.omalauncher.ui.kit.Note
import dev.omalauncher.ui.kit.PickerRow
import dev.omalauncher.ui.kit.PreviewBackdrop
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.ui.kit.ThemeCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import dev.omalauncher.ui.settings.InstallStatus
import dev.omalauncher.ui.settings.RescanThemes
import dev.omalauncher.ui.settings.WallpaperSection


private val homeBackgroundNames = mapOf(Style.BACKDROP_THEME to R.string.style_background_theme, Style.BACKDROP_ANDROID to R.string.style_background_android)

private val syncChoices = listOf(emptySet<SystemTarget>(), setOf(SystemTarget.HOME), setOf(SystemTarget.LOCK), setOf(SystemTarget.HOME, SystemTarget.LOCK))

private val syncLabels = listOf(R.string.style_off, R.string.style_sync_home, R.string.style_sync_lock, R.string.style_sync_both)

private val syncNames =
    mapOf(
        setOf(SystemTarget.HOME) to R.string.style_sync_for_home,
        setOf(SystemTarget.LOCK) to R.string.style_sync_for_lock,
        setOf(SystemTarget.HOME, SystemTarget.LOCK) to R.string.style_sync_for_both,
    )

internal val LOOK_GROUPS =
    listOf(
        StyleGroup(null, listOf(lookCardRow())),
        StyleGroup(
            R.string.style_theme,
            listOf(
                navRow(R.string.style_browse, SettingsPage.Themes),
                StyleRow(emptyList(), Always) { env -> InstallThemeRow(env.runtime.themes) },
                StyleRow(emptyList(), Always) { env -> ThemeStatus(env.runtime.themes) },
                StyleRow(listOf(Style.THEME), Always) { env -> ThemeStrip(env.runtime) },
                StyleRow(emptyList(), Always) { env -> OwnThemeRow(env.runtime.themes) },
            ),
        ),
        StyleGroup(
            R.string.style_wallpaper,
            listOf(
                StyleRow(listOf(Style.BACKGROUND, Style.WALLPAPER, Style.LOCK_WALLPAPER), Always) { env ->
                    env.runtime.themes.current?.let { theme -> WallpaperSection(env.runtime, theme, env.onAgent, onStore = { env.open(SettingsPage.WallpaperStore) }) }
                },
            ),
        ),
        StyleGroup(R.string.style_screensaver, listOf(StyleRow(listOf(Style.SCREENSAVER), Always) { env -> ScreensaverRows(env.runtime) })),
        StyleGroup(
            null,
            listOf(
                choiceRow(R.string.style_home_background, Style.HOME_BACKGROUND, homeBackgroundNames),
                sliderRow(R.string.style_background_dim, Style.HOME_BACKGROUND_DIM).onlyWhen { style, _ -> style[Style.HOME_BACKGROUND] == Style.BACKDROP_ANDROID },
                StyleRow(emptyList(), Always) { env -> SystemSyncRow(env.runtime) },
            ),
        ),
    )

@Composable
private fun ScreensaverRows(runtime: Runtime) {
    val store = runtime.style
    val context = LocalContext.current
    val choices = runtime.widgets.screensavers()
    val picked = store.style[Style.SCREENSAVER]
    val likeHome = stringResource(R.string.style_wallpaper_like_home)

    fun pick(file: String?) = store.update { it.with(Style.SCREENSAVER, file) }
    PickerRow(
        label = stringResource(R.string.style_screensaver_shows),
        value = if (picked == null) likeHome else choices.firstOrNull { it.file.name == picked }?.name ?: picked,
        entries =
            listOf(MenuEntry.Item(likeHome, onClick = { pick(null) }, current = picked == null)) +
                choices.map { spec -> MenuEntry.Item(spec.name, onClick = { pick(spec.file.name) }, current = spec.file.name == picked, verbatim = true) },
        subtitle = stringResource(R.string.style_screensaver_hint),
    )
    NavRow(stringResource(R.string.style_screensaver_android), onClick = { context.openScreensaverSettings() })
}

internal val lookPage = StylePage(R.string.style_page_look, LOOK_GROUPS)

private fun lookCardRow(): StyleRow = StyleRow(listOf(Style.UI_LOOK), Always) { env -> LookCard(env) }

@Composable
private fun LookCard(env: StyleEnv) {
    val runtime = env.runtime
    val store = runtime.style
    val themes = runtime.themes
    val context = LocalContext.current
    val looks by produceState(emptyList<LookChoice>(), themes.picked) { LookPresets.listing(context, themes.picked).collect { value = it } }
    val selected = LookPresets.selectedChoice(store.style[Style.UI_LOOK], looks)
    val current = looks.firstOrNull { it.choice == selected }
    Column(Modifier.fillMaxWidth()) {
        PreviewBackdrop(runtime.themes.backdrop, Modifier.fillMaxWidth()) { LookPreview(Modifier.fillMaxWidth(), env.open, compact = true) }
        if (looks.isNotEmpty() && looks.all { it.from == LookFrom.BUILT_IN }) {
            FlowRow(
                Modifier.padding(vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (look in looks) {
                    Chip(
                        label = look.name,
                        selected = look.choice == selected,
                        onClick = { store.update { it.with(Style.UI_LOOK, look.choice) } },
                        toggle = false,
                        verbatim = true,
                    )
                }
            }
        } else {
            PickerRow(
                label = stringResource(R.string.style_look),
                value = current?.name ?: selected,
                entries =
                    looks.map { look ->
                        MenuEntry.Item(
                            look.name,
                            onClick = { store.update { it.with(Style.UI_LOOK, look.choice) } },
                            sublabel = stringResource(look.from.label),
                            current = look.choice == selected,
                            verbatim = true,
                        )
                    },
                subtitle = current?.let { stringResource(it.from.label) },
            )
        }
        NavRow(stringResource(R.string.look_customize), onClick = { env.open(SettingsPage.StyleLookEditor) })
        LookImportRow(runtime)
    }
}

@Composable
private fun LookImportRow(runtime: Runtime) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var imported by remember { mutableStateOf<LookReview?>(null) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { scope.launch { imported = withContext(Dispatchers.IO) { LookImports.read(context, it) } } }
    }
    NavRow(stringResource(R.string.look_import), onClick = { open.launch(arrayOf("*/*")) }, chevron = false)
    imported?.let { review -> LookImportDialog(runtime, review, onDone = { imported = null }) }
}

@Composable
private fun InstallThemeRow(store: ThemeStore) {
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    NavRow(
        stringResource(R.string.style_install),
        onClick = {
            store.clearInstallError()
            open = true
        },
        chevron = false,
    )
    if (open) {
        Input(
            title = stringResource(R.string.style_install_theme),
            onDismiss = { open = false },
            onConfirm = { url ->
                open = false
                scope.launch { store.install(url) }
            },
            message = stringResource(R.string.style_install_hint),
            confirm = stringResource(R.string.style_install),
        )
    }
}

@Composable
private fun ThemeStatus(store: ThemeStore) {
    val scope = rememberCoroutineScope()
    RescanThemes(store)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        InstallStatus(store)
        if (!store.complete) {
            DownloadPrompt(store.download, partial = store.themes.isNotEmpty()) { scope.launch { store.ensureRelease() } }
        }
    }
}

@Composable
private fun DownloadPrompt(
    state: ThemeDownload,
    partial: Boolean,
    onDownload: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Note(stringResource(if (partial) R.string.style_themes_downloading else R.string.style_themes_not_installed))
        when (state) {
            is ThemeDownload.Running -> Note(stringResource(R.string.style_downloading, state.megabytes))
            is ThemeDownload.Failed -> {
                Note(stringResource(R.string.style_failed, state.message), tone = TextTone.Danger, verbatim = true)
                Button(stringResource(R.string.style_retry), onDownload, variant = ButtonVariant.Primary)
            }
            ThemeDownload.Idle -> Button(stringResource(R.string.style_download_themes), onDownload, variant = ButtonVariant.Primary)
        }
    }
}

@Composable
private fun ThemeStrip(runtime: Runtime) {
    val store = runtime.themes
    val scope = rememberCoroutineScope()
    val current = store.current
    if (store.themes.isEmpty()) return
    val start = store.themes.indexOfFirst { it.name == current?.name }.coerceAtLeast(0)
    LazyRow(
        Modifier.bleed(PanelPadding),
        state = rememberLazyListState(start),
        contentPadding = PaddingValues(horizontal = PanelPadding),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(store.themes, key = { it.name }) { theme ->
            ThemeCard(theme, selected = theme.name == current?.name, Modifier.width(160.dp)) {
                scope.launch {
                    store.apply(theme)
                    runtime.systemWallpaper.push(store.background, replaceLive = false)
                }
            }
        }
    }
}

@Composable
private fun OwnThemeRow(store: ThemeStore) {
    val current = store.current ?: return
    if (current.own == null) return
    val scope = rememberCoroutineScope()
    val source = remember(current) { ThemeDirs.sourceOf(current) }
    val builtIn = current.dirs.size > 1
    var removing by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Note(source?.label ?: stringResource(R.string.style_own_theme), Modifier.weight(1f), verbatim = true)
            if (source != null) {
                Button(stringResource(R.string.style_update), { scope.launch { store.update(current) } }, variant = ButtonVariant.Secondary)
            }
            Button(stringResource(R.string.style_remove), { removing = true }, variant = ButtonVariant.Danger)
        }
    }
    if (removing) {
        Confirm(
            title = stringResource(R.string.style_remove_theme_title, current.title),
            message = stringResource(if (builtIn) R.string.style_remove_theme_builtin else R.string.style_remove_deleted),
            onDismiss = { removing = false },
            onConfirm = {
                removing = false
                scope.launch { store.remove(current) }
            },
            confirm = stringResource(R.string.style_remove),
            danger = true,
            verbatim = true,
        )
    }
}

@Composable
private fun SystemSyncRow(runtime: Runtime) {
    val system = runtime.systemWallpaper
    val scope = rememberCoroutineScope()
    var confirming by remember { mutableStateOf<Set<SystemTarget>?>(null) }
    val selected = syncChoices.indexOf(system.targets)
    val problem =
        system.problem?.let { problem ->
            stringResource(
                when (problem) {
                    SystemProblem.UNREADABLE -> R.string.style_sync_unreadable
                    SystemProblem.NOT_ALLOWED -> R.string.style_sync_blocked
                    SystemProblem.FAILED -> R.string.style_sync_failed
                },
            )
        }
    PickerRow(
        label = stringResource(R.string.style_sync),
        value = if (selected >= 0) stringResource(syncLabels[selected]) else "",
        entries =
            syncChoices.mapIndexed { i, chosen ->
                MenuEntry.Item(
                    stringResource(syncLabels[i]),
                    onClick = {
                        if (chosen.all { it in system.targets }) system.choose(chosen) else confirming = chosen
                    },
                    current = i == selected,
                )
            },
        subtitle = problem,
        danger = problem != null,
    )
    confirming?.let { chosen ->
        Confirm(
            title = stringResource(R.string.style_sync_title),
            message = stringResource(R.string.style_sync_message, stringResource(syncNames.getValue(chosen))),
            onDismiss = { confirming = null },
            onConfirm = {
                confirming = null
                system.choose(chosen)
                scope.launch { system.push(runtime.themes.background, replaceLive = true) }
            },
            confirm = stringResource(R.string.style_sync_confirm),
            danger = true,
        )
    }
}
