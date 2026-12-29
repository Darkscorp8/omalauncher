package dev.omalauncher.backup

import dev.omalauncher.theme.SystemWallpaper
import dev.omalauncher.widgets.CompatibilityStore
import dev.omalauncher.widgets.WidgetIdentity
import dev.omalauncher.widgets.WidgetPermissions

enum class Kind { INCLUDE, SENSITIVE, REBUILDABLE, DEVICE_BOUND, TRANSIENT }

enum class Area { HOME, WIDGETS, THEMES, SETTINGS, VOICE, LINKS, CALLS, PERMISSIONS, LINUX_HOME, LINUX_PACKAGES, LINUX_SETUP }

class Section(
    val id: String,
    val kind: Kind,
    val area: Area,
    vararg val paths: String,
    val except: List<String> = emptyList(),
    val keys: Map<String, Kind> = emptyMap(),
    val copied: Boolean = kind != Kind.TRANSIENT && kind != Kind.REBUILDABLE,
    val carries: List<String> = emptyList(),
) {
    val prefsName: String? get() = paths.singleOrNull()?.takeIf { it.startsWith(PREFS) }?.removePrefix(PREFS)

    private companion object {
        const val PREFS = "prefs/"
    }
}

object BackupSections {
    const val PACKAGES = "guest-packages"
    const val LINUX_ROOT = "arch"

    private val widgetCaches = listOf(".errors", ".check", ".inbox", ".preview", ".review", ".removed").map { "widgets/$it" }
    private val guestCaches = listOf(".cache", ".npm", ".local/share/mise", ".local/bin/mise").map { "arch/root/$it" }
    private val guestState = listOf(".local/state/omarchy", ".local/state/omalauncher/sync").map { "arch/root/$it" }
    private const val GUEST_HOST_KEY = "$LINUX_ROOT/var/lib/omalauncher-link/host_key"
    const val GUEST_HOME = "$LINUX_ROOT/root"
    private val launcherDeviceKeys =
        listOf("setup_done", "linux_stopped", "proot_cpu_pinning", "home_role_asked", "gpu_wanted", "gpu_device", "gpu_checked_build")

    val all: List<Section> =
        listOf(
            Section("home-layout", Kind.INCLUDE, Area.HOME, "home", carries = listOf("home-history")),
            Section("home-history", Kind.SENSITIVE, Area.HOME, "home-history"),
            Section("home-lock", Kind.INCLUDE, Area.HOME, "home-lock.json"),
            Section("workspaces", Kind.INCLUDE, Area.HOME, "workspaces", except = listOf("workspaces/session-restore.json")),
            Section("workspaces-session", Kind.SENSITIVE, Area.HOME, "workspaces/session-restore.json"),
            Section("style", Kind.INCLUDE, Area.HOME, "style", except = listOf("style/defaults.toml", "style/looks/builtin", "style/search/builtin.toml")),
            Section("style-defaults", Kind.REBUILDABLE, Area.HOME, "style/defaults.toml", copied = true),
            Section("wallpaper-sync", Kind.DEVICE_BOUND, Area.HOME, SystemWallpaper.FILE),
            Section("icon-overrides", Kind.INCLUDE, Area.HOME, "icons/overrides.toml", "icons/images"),
            Section("icon-proposals", Kind.TRANSIENT, Area.HOME, "icons/proposals"),
            Section("icon-errors", Kind.TRANSIENT, Area.HOME, "icons/errors.txt"),
            Section("widgets", Kind.INCLUDE, Area.WIDGETS, "widgets", except = widgetCaches),
            Section("widget-caches", Kind.TRANSIENT, Area.WIDGETS, *widgetCaches.toTypedArray()),
            Section("widget-values", Kind.INCLUDE, Area.WIDGETS, "widget-state", except = listOf("widget-state/*.secret")),
            Section("widget-secrets", Kind.DEVICE_BOUND, Area.WIDGETS, "widget-state/*.secret"),
            Section("widget-picked", Kind.INCLUDE, Area.WIDGETS, "widget-picked"),
            Section("shader-guard", Kind.DEVICE_BOUND, Area.WIDGETS, "shader-guard.json"),
            Section("widget-storage", Kind.SENSITIVE, Area.WIDGETS, dev.omalauncher.widgets.WidgetStorage.DURABLE_DIR),
            Section("widget-storage-cache", Kind.REBUILDABLE, Area.WIDGETS, dev.omalauncher.widgets.WidgetStorage.CACHE_DIR),
            Section("themes", Kind.INCLUDE, Area.THEMES, "themes"),
            Section("backgrounds", Kind.INCLUDE, Area.THEMES, "backgrounds"),
            Section("omarchy-release", Kind.REBUILDABLE, Area.THEMES, "omarchy"),
            Section("omarchy-download", Kind.TRANSIENT, Area.THEMES, ".omarchy.download"),
            Section("launcher-managed", Kind.INCLUDE, Area.WIDGETS, "launcher-managed.json"),
            Section("guest-managed", Kind.TRANSIENT, Area.LINUX_SETUP, "managed.json"),
            Section("setup-records", Kind.DEVICE_BOUND, Area.LINUX_SETUP, dev.omalauncher.linux.HomeEditingSteps.JOURNAL, "setup-agents"),
            Section("voice", Kind.SENSITIVE, Area.VOICE, "voice", except = listOf("voice/settings.json", "voice/images")),
            Section("voice-settings", Kind.INCLUDE, Area.VOICE, "voice/settings.json"),
            Section("voice-images", Kind.TRANSIENT, Area.VOICE, "voice/images"),
            Section("speech-models", Kind.INCLUDE, Area.VOICE, "speech-models"),
            Section("speech-proposals", Kind.TRANSIENT, Area.VOICE, "speech-proposals"),
            Section("phone-links", Kind.SENSITIVE, Area.LINKS, "link"),
            Section("voip-calls", Kind.DEVICE_BOUND, Area.CALLS, "voip-calls.json"),
            Section("hall-of-fame", Kind.REBUILDABLE, Area.SETTINGS, "halloffame.txt"),
            Section("transient-files", Kind.TRANSIENT, Area.SETTINGS, "transfers", "launcher-font", "launcher-ui-font", "updates.json", "announcements.json"),
            Section("export-import", Kind.TRANSIENT, Area.SETTINGS, "backup"),
            Section("linux-apps-to-install", Kind.INCLUDE, Area.LINUX_PACKAGES, "linux-apps.json"),
            Section("guest-overlays", Kind.TRANSIENT, Area.LINUX_SETUP, "tmp", "tmp-discarded", "xdg", "sys", "proc", "keymap.xkb", "bwrap-shim"),
            Section("guest-home", Kind.SENSITIVE, Area.LINUX_HOME, GUEST_HOME, except = guestCaches + guestState),
            Section("guest-caches", Kind.REBUILDABLE, Area.LINUX_HOME, *guestCaches.toTypedArray()),
            Section("guest-state", Kind.TRANSIENT, Area.LINUX_HOME, *guestState.toTypedArray()),
            Section("guest-system", Kind.REBUILDABLE, Area.LINUX_SETUP, "arch", except = listOf(GUEST_HOME, GUEST_HOST_KEY)),
            Section("guest-host-key", Kind.DEVICE_BOUND, Area.LINKS, GUEST_HOST_KEY),
            Section(PACKAGES, Kind.INCLUDE, Area.LINUX_PACKAGES),
            Section("prefs-launcher", Kind.INCLUDE, Area.SETTINGS, "prefs/launcher", keys = launcherDeviceKeys.associateWith { Kind.DEVICE_BOUND }, carries = listOf("home-layout")),
            Section("prefs-widget-grid", Kind.INCLUDE, Area.HOME, "prefs/widget_grid"),
            Section("prefs-shortcuts", Kind.INCLUDE, Area.HOME, "prefs/shortcuts"),
            Section("prefs-themes", Kind.INCLUDE, Area.THEMES, "prefs/themes", keys = mapOf("rendered_by" to Kind.REBUILDABLE)),
            Section("prefs-modes", Kind.INCLUDE, Area.HOME, "prefs/modes"),
            Section("prefs-editor", Kind.INCLUDE, Area.SETTINGS, "prefs/editor"),
            Section("prefs-announcements", Kind.INCLUDE, Area.SETTINGS, "prefs/announcements"),
            Section("prefs-speech", Kind.INCLUDE, Area.VOICE, "prefs/speech"),
            Section("prefs-github", Kind.TRANSIENT, Area.SETTINGS, "prefs/github"),
            Section("prefs-app-usage", Kind.REBUILDABLE, Area.SETTINGS, "prefs/app_usage", copied = true),
            Section("prefs-links", Kind.SENSITIVE, Area.LINKS, "prefs/link"),
            Section("prefs-calls", Kind.DEVICE_BOUND, Area.CALLS, "prefs/calls"),
            Section("prefs-steps", Kind.DEVICE_BOUND, Area.WIDGETS, "prefs/steps"),
            Section("prefs-assistant", Kind.DEVICE_BOUND, Area.PERMISSIONS, "prefs/assistant"),
            Section("prefs-permissions", Kind.DEVICE_BOUND, Area.PERMISSIONS, "prefs/permissions_refused"),
            Section("prefs-identity", Kind.DEVICE_BOUND, Area.PERMISSIONS, "prefs/identity"),
            Section("prefs-hidden-apps", Kind.SENSITIVE, Area.SETTINGS, "prefs/hidden_apps"),
            Section("prefs-screen-agent", Kind.DEVICE_BOUND, Area.PERMISSIONS, "prefs/screen_agent"),
            Section("node", Kind.DEVICE_BOUND, Area.LINKS, "node"),
            Section("prefs-node", Kind.DEVICE_BOUND, Area.LINKS, "prefs/node"),
            Section("startup", Kind.INCLUDE, Area.SETTINGS, "startup.json"),
            Section("widget-identity", Kind.INCLUDE, Area.WIDGETS, WidgetIdentity.FILE_NAME),
            Section("widget-permissions", Kind.DEVICE_BOUND, Area.WIDGETS, WidgetPermissions.FILE_NAME),
            Section("widget-connections", Kind.INCLUDE, Area.WIDGETS, dev.omalauncher.widgets.WidgetConnections.FILE_NAME),
            Section("widget-power", Kind.INCLUDE, Area.WIDGETS, "widget-power.json"),
            Section("temporary-tiles", Kind.INCLUDE, Area.WIDGETS, "temporary-tiles.json"),
            Section("widget-revisions", Kind.SENSITIVE, Area.WIDGETS, "widget-revisions"),
            Section("widget-compatibility", Kind.REBUILDABLE, Area.WIDGETS, CompatibilityStore.FILE_NAME),
            Section("search-aliases", Kind.INCLUDE, Area.SETTINGS, dev.omalauncher.search.SearchAliases.FILE_NAME),
            Section("selected-text-actions", Kind.INCLUDE, Area.SETTINGS, dev.omalauncher.actions.SelectedTextStore.FILE_NAME),
            Section("bound-app-actions", Kind.INCLUDE, Area.SETTINGS, dev.omalauncher.actions.BoundAppActions.FILE_NAME),
            Section("saved-scenarios", Kind.SENSITIVE, Area.SETTINGS, dev.omalauncher.search.SavedScenarios.FILE_NAME),
            Section("recovery-state", Kind.DEVICE_BOUND, Area.SETTINGS, "recovery.json"),
            Section("crash-journal", Kind.DEVICE_BOUND, Area.SETTINGS, "crashes"),
            Section("diagnostics-dismissals", Kind.REBUILDABLE, Area.SETTINGS, dev.omalauncher.system.DiagnosticDismissals.FILE_NAME),
            Section("restore-work", Kind.TRANSIENT, Area.SETTINGS, "restore"),
            Section("config-transaction", Kind.TRANSIENT, Area.WIDGETS, "config-transaction"),
            Section("ui-state", Kind.TRANSIENT, Area.HOME, dev.omalauncher.system.UiSnapshotStore.FILE_NAME),
            Section("search-files-index", Kind.REBUILDABLE, Area.SETTINGS, dev.omalauncher.search.FileSearchIndex.FILE_NAME),
            Section("linux-documents", Kind.DEVICE_BOUND, Area.LINUX_SETUP, dev.omalauncher.storage.LinuxDocuments.FILE_NAME),
            Section("linux-notifications", Kind.INCLUDE, Area.LINUX_SETUP, dev.omalauncher.dbus.LinuxNotificationsStore.FILE_NAME),
            Section("desktop-portal", Kind.INCLUDE, Area.LINUX_SETUP, dev.omalauncher.dbus.DesktopPortalStore.FILE_NAME),
            Section("linux-associations", Kind.INCLUDE, Area.LINUX_SETUP, dev.omalauncher.linux.LinuxAssociationsStore.FILE_NAME),
            Section("bridge-grants", Kind.DEVICE_BOUND, Area.PERMISSIONS, dev.omalauncher.linux.BridgeConsent.GRANTS_FILE),
            Section("bridge-audit", Kind.DEVICE_BOUND, Area.PERMISSIONS, dev.omalauncher.linux.BridgeConsent.AUDIT_FILE),
            Section("automation-tokens", Kind.DEVICE_BOUND, Area.SETTINGS, dev.omalauncher.linux.AutomationTokens.FILE_NAME),
            Section("agent-jobs", Kind.SENSITIVE, Area.SETTINGS, "jobs", except = listOf("jobs/.errors")),
            Section("agent-jobs-errors", Kind.TRANSIENT, Area.SETTINGS, "jobs/.errors"),
            Section("agent-jobs-runs", Kind.SENSITIVE, Area.SETTINGS, "private-runs"),
            Section("agent-jobs-state", Kind.DEVICE_BOUND, Area.PERMISSIONS, dev.omalauncher.jobs.JobStore.STATE_FILE),
            Section("agent-always-allow", Kind.DEVICE_BOUND, Area.PERMISSIONS, dev.omalauncher.jobs.AlwaysAllowStore.FILE_NAME),
            Section("agent-projects", Kind.SENSITIVE, Area.SETTINGS, dev.omalauncher.jobs.ProjectStore.FILE_NAME),
            Section("traffic-policy", Kind.INCLUDE, Area.SETTINGS, dev.omalauncher.net.TrafficPolicyStore.FILE_NAME),
            Section("traffic-usage", Kind.TRANSIENT, Area.SETTINGS, dev.omalauncher.net.TrafficUsageStore.FILE_NAME),
            Section("guest-priority", Kind.INCLUDE, Area.SETTINGS, dev.omalauncher.linux.GuestPrioritySettings.FILE_NAME),
        )

    fun byId(id: String): Section? = all.firstOrNull { it.id == id }

    fun carrierOf(section: Section): Section? = all.firstOrNull { section.id in it.carries }
    fun carriersOf(section: Section): List<Section> = generateSequence(carrierOf(section)) { carrierOf(it) }.toList()

    fun carriedBy(section: Section): List<Section> = section.carries.mapNotNull { byId(it) }.flatMap { listOf(it) + carriedBy(it) }

    fun owner(rel: String): Section? = all.filter { s -> s.paths.any { matches(it, rel) } && s.except.none { matches(it, rel) } }.singleOrNull()

    fun matches(
        pattern: String,
        rel: String,
    ) = rel == pattern || rel.startsWith("$pattern/") || ('*' in pattern && glob(pattern).matches(rel))

    fun glob(pattern: String): Regex = Regex(pattern.split('*').joinToString("[^/]*") { Regex.escape(it) })
}
