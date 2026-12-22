package dev.omalauncher.search

import androidx.annotation.StringRes
import dev.omalauncher.R
import dev.omalauncher.SettingsPage

internal class LauncherPage(
    val word: String,
    @StringRes val label: Int,
    val page: SettingsPage,
)

internal object LauncherPages {
    val ALL =
        listOf(
            LauncherPage("style", R.string.settings_style, SettingsPage.Style),
            LauncherPage("agents", R.string.settings_agents, SettingsPage.Agents),
            LauncherPage("store", R.string.store_widgets_title, SettingsPage.Store),
            LauncherPage("linux", R.string.settings_linux, SettingsPage.Linux),
            LauncherPage("gestures", R.string.settings_gestures, SettingsPage.Gestures),
            LauncherPage("permissions", R.string.settings_permissions, SettingsPage.Permissions),
            LauncherPage("backup", R.string.backup_title, SettingsPage.Backup),
            LauncherPage("icons", R.string.style_icons, SettingsPage.Icons),
            LauncherPage("app store", R.string.store_apps_title, SettingsPage.AppStore),
            LauncherPage("activity", R.string.activity_title, SettingsPage.Activity),
            LauncherPage("workspaces", R.string.home_workspaces, SettingsPage.Workspaces),
            LauncherPage("battery", R.string.diagnostics_title, SettingsPage.Diagnostics),
            LauncherPage("packages", R.string.settings_packages, SettingsPage.Packages),
            LauncherPage("style look", R.string.style_page_look, SettingsPage.StyleLook),
            LauncherPage("style look editor", R.string.look_customize, SettingsPage.StyleLookEditor),
            LauncherPage("style home", R.string.style_home_screen, SettingsPage.StyleHome),
            LauncherPage("style tiles", R.string.style_page_tiles, SettingsPage.StyleTiles),
            LauncherPage("style text", R.string.style_text, SettingsPage.StyleText),
            LauncherPage("style animation", R.string.style_page_animation, SettingsPage.StyleAnimation),
            LauncherPage("style search", R.string.style_search_section, SettingsPage.StyleSearch),
            LauncherPage("style terminal", R.string.style_terminal, SettingsPage.StyleTerminal),
            LauncherPage("style bars", R.string.style_page_bars, SettingsPage.StyleBars),
        )
}
