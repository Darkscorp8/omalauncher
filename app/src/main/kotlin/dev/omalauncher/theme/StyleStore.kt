package dev.omalauncher.theme

import android.content.Context
import androidx.annotation.MainThread
import dev.omalauncher.linux.TerminalText
import dev.omalauncher.storage.LauncherData
import dev.omalauncher.upgrade.Managed
import dev.omalauncher.upgrade.Policy
import dev.omalauncher.upgrade.SyncedFile
import dev.omalauncher.widgets.runtime.watchFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

@MainThread
class StyleStore(
    private val context: Context,
) {
    private val dir = LauncherData.styleDir(context)

    private var table = LinkedHashMap<String, Any>()

    private var user = Style()

    private var preset = Style()

    @Volatile private var presetFile: File? = null

    private var lookFileProblems = emptyList<String>()

    private val synced = SyncedFile(File(dir, FILE), File(dir, ERRORS), "the style") { Toml.write(table, StyleFile.HEADER) }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    val style: Style get() = LauncherStyle.style

    val errors get() = synced.errors

    var onExternalChange: (old: Style, new: Style) -> Unit = { _, _ -> }

    init {
        val text = synced.open()
        if (text == null) {
            user = importPrefs(context)
            table = StyleFile.encode(table, user)
            synced.create()
        } else {
            read(text)
        }
        resolveLook()
        running = true
    }

    fun update(change: (Style) -> Style) {
        val next = change(user)
        if (next.sameSettings(user)) return
        val changed = next.changed(user)
        synced.drop { problem -> changed.any { problem.startsWith("$it:") } }
        user = next
        table = StyleFile.encode(table, next)
        if (Style.UI_LOOK.key in changed || Style.THEME.key in changed) resolveLook() else publish()
        synced.save()
    }

    val presetStyle: Style get() = preset

    fun savePreset(
        file: String,
        text: String,
    ) {
        val target = File(dir, "${LookPresets.DIR}/$file.toml")
        target.parentFile?.mkdirs()
        target.writeText(text)
        update { it.with(Style.UI_LOOK, file) }
    }

    fun report(problem: String) = synced.report(problem)

    fun replaceProblems(
        stale: (String) -> Boolean,
        found: List<String>,
    ) {
        synced.drop(stale)
        found.forEach(synced::report)
    }

    fun solved(problems: List<String>) = synced.drop { it in problems }

    fun managed(): List<Managed> =
        listOf(Managed.text(File(dir, DEFAULTS), Policy.Owned) { StyleFile.defaultsText() }) +
            context.assets.list(LookPresets.DIR).orEmpty().map { name ->
                Managed.asset(context, "${LookPresets.DIR}/$name", File(dir, "${LookPresets.DIR}/${LookPresets.BUILT_IN_DIR}/$name"), Policy.Owned)
            }

    fun start() {
        synced.start { text ->
            val old = style
            read(text)
            resolveLook()
            if (text.isEmpty() && !synced.exists) synced.save()
            if (style != old) onExternalChange(old, style)
        }
        scope.launch { watchFile { presetFile }.collect { resolveLook() } }
        scope.launch {
            LookPresets.checking(context).collect { problems ->
                lookFileProblems = problems
                resolveLook()
            }
        }
    }

    private fun resolveLook() {
        val choice = user[Style.UI_LOOK]
        val theme = user[Style.THEME] ?: ThemeStore.DEFAULT_THEME
        val look = LookPresets.load(context, choice, theme)
        preset = look.style
        presetFile = LookPresets.watchedFile(context, choice, theme)
        replaceProblems(LookPresets::isProblem, (look.problems + lookFileProblems).distinct())
        publish()
    }

    private fun publish() {
        LauncherStyle.style = user.over(preset)
    }

    /** A file that doesn't parse changes nothing but errors.txt, and isn't saved over. */
    private fun read(text: String) {
        val parsed =
            try {
                Toml.parse(text)
            } catch (e: Toml.Error) {
                synced.readable = false
                synced.setProblems(listOf("style.toml ${e.message}; nothing in it was applied, and the Style menu won't save until it's fixed"))
                return
            }
        synced.readable = true
        val old = StyleFile.versionOf(parsed)
        StyleFile.migrate(parsed)
        val decoded = StyleFile.decode(parsed, user)
        table = parsed
        user = decoded.style
        synced.setProblems(decoded.problems)
        if (old < StyleFile.VERSION) {
            table = StyleFile.encode(table, user)
            synced.save()
        }
    }

    companion object {
        const val FILE = "style.toml"
        const val DEFAULTS = "defaults.toml"
        const val ERRORS = "errors.txt"

        const val GUEST_DIR = ".config/omalauncher/style"

        /**
         * Launchers before style.toml kept these in SharedPreferences, under the
         * keys here. Read once, when there's no file yet; they're left in place
         * for a downgrade.
         */
        fun importPrefs(context: Context): Style {
            val themes = ThemeStore.prefs(context)
            val launcher = LauncherData.prefs(context)
            var s = Style()
            themes.getString("theme", null)?.let { s = s.with(Style.THEME, it) }
            themes.getString("background", null)?.let { s = s.with(Style.BACKGROUND, it) }
            s = s.with(Style.MONOCHROME_ICONS, themes.getBoolean("mono_icons", false))
            s = s.with(Style.APP_TILES, !themes.getBoolean("bare_app_icons", false))
            s = s.with(Style.RECENT_APPS, themes.getBoolean("recent_apps", true))
            // Framed was the default then; it's written out, as it no longer is.
            // Only a choice made in the Style menu: unset, the bars take today's default.
            if (themes.contains("framed_system_bars")) {
                val framed = themes.getBoolean("framed_system_bars", false)
                s = s.with(Style.STATUS_BAR.framed, framed).with(Style.NAVIGATION_BAR.framed, framed)
            }
            themes.getString("corners", null)?.let { s = s.with(Style.CORNER_SCALE, Corners.of(it).scale.toDouble()) }
            launcher.getString("terminal_font", null)?.let { s = s.with(Style.TERMINAL_FONT, it) }
            s = importGestures(s, launcher.getString(OLD_SWIPE_UP, null))
            s = s.with(Style.TERMINAL_TEXT, TerminalText.of(launcher.getString("terminal_text", null)).em.toDouble())
            return s
        }

        internal fun importGestures(
            style: Style,
            oldSwipeUp: String?,
        ): Style = if (oldSwipeUp == Style.GESTURE_NONE) style.with(Style.SWIPE_UP, Style.GESTURE_NONE) else style

        private const val OLD_SWIPE_UP = "gesture_swipe_up"

        @Volatile private var running = false

        fun read(context: Context): Style {
            if (running) return LauncherStyle.style
            val text = runCatching { File(LauncherData.styleDir(context), FILE).readText() }.getOrNull() ?: return importPrefs(context)
            return runCatching { StyleFile.decode(Toml.parse(text).also(StyleFile::migrate)).style }.getOrDefault(Style())
        }
    }
}
