package dev.omalauncher.theme

import androidx.compose.runtime.Immutable
import dev.omalauncher.search.SearchTargets
import dev.omalauncher.search.SearchUrls

/**
 * [key] is what agents and users write in style.toml, so renaming one takes a
 * migration (see [StyleFile.MIGRATIONS]).
 */
@Immutable
sealed class Setting<T>(
    val key: String,
    val default: T,
    val doc: String,
) {
    abstract fun decode(value: Any): T

    class Flag(
        key: String,
        default: Boolean,
        doc: String,
    ) : Setting<Boolean>(key, default, doc) {
        override fun decode(value: Any) = value as? Boolean ?: throw IllegalArgumentException("takes true or false")
    }

    class Number(
        key: String,
        default: Double,
        val range: ClosedFloatingPointRange<Double>,
        doc: String,
    ) : Setting<Double>(key, default, doc) {
        override fun decode(value: Any): Double {
            val v = value as? Double
            require(v != null && v in range) { "takes a number from ${Toml.format(range.start)} to ${Toml.format(range.endInclusive)}" }
            return v
        }
    }

    class Name(
        key: String,
        doc: String,
    ) : Setting<String?>(key, null, doc) {
        override fun decode(value: Any): String? = nonBlank(value, "takes a name in quotes")
    }

    class Count(
        key: String,
        default: Int,
        val range: IntRange,
        doc: String,
    ) : Setting<Int>(key, default, doc) {
        override fun decode(value: Any): Int {
            val v = value as? Double
            require(v != null && v == Math.rint(v) && v.toInt() in range) { "takes a whole number from ${range.first} to ${range.last}" }
            return v.toInt()
        }
    }

    class Text(
        key: String,
        default: String,
        doc: String,
        private val allowBlank: Boolean = false,
    ) : Setting<String>(key, default, doc) {
        override fun decode(value: Any): String =
            if (allowBlank && value is String) value.trim() else nonBlank(value, "takes text in quotes")
    }

    class Choice(
        key: String,
        default: String,
        val options: List<String>,
        doc: String,
    ) : Setting<String>(key, default, doc) {
        override fun decode(value: Any): String {
            val picked = (value as? String)?.trim()?.lowercase()
            require(picked != null && picked in options) { "takes one of ${options.joinToString(", ") { "\"$it\"" }}" }
            return picked
        }
    }

    class Picks(
        key: String,
        val options: List<String>,
        doc: String,
        default: List<String> = options,
    ) : Setting<List<String>>(key, default, doc) {
        override fun decode(value: Any): List<String> {
            val picked = (value as? List<*>)?.map { (it as? String)?.trim()?.lowercase() }
            require(picked != null && picked.all { it in options }) {
                "takes a list of some of ${options.joinToString(", ") { "\"$it\"" }}, or []"
            }
            return options.filter { it in picked }
        }
    }

    class Words(
        key: String,
        private val word: Regex,
        doc: String,
    ) : Setting<List<String>>(key, emptyList(), doc) {
        override fun decode(value: Any): List<String> {
            val words = (value as? List<*>)?.map { (it as? String)?.trim()?.lowercase() }
            require(words != null && words.all { it != null && word.matches(it) }) { "takes a list of names in quotes, or []" }
            return words.filterNotNull().distinct()
        }
    }

    protected fun nonBlank(
        value: Any,
        takes: String,
    ): String = (value as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: throw IllegalArgumentException(takes)

    class Color(
        key: String,
        doc: String,
        val noneAllowed: Boolean = false,
        default: String = ColorSpec.THEME,
    ) : Setting<String>(key, default, doc) {
        override fun decode(value: Any): String {
            val v = (value as? String)?.trim()?.lowercase()
            require(v != null && ColorSpec.isValid(v, noneAllowed)) {
                "takes \"theme\"${if (noneAllowed) ", \"none\"" else ""}, a theme color (accent, red, color4, …) or \"#rrggbb\""
            }
            return v
        }
    }
}

object ColorSpec {
    const val THEME = "theme"
    const val NONE = "none"

    private val HEX = Regex("#[0-9a-f]{6}")

    val NAMES: Set<String> =
        buildSet {
            addAll(listOf("background", "foreground", "accent", "cursor", "muted", "selection", "selection_background", "selection_foreground"))
            addAll(listOf("light_foreground", "bright_foreground", "dark_foreground", "lighter_background", "dark_background", "darker_background"))
            for (c in listOf("red", "green", "yellow", "blue", "magenta", "purple", "cyan")) {
                add(c)
                add("bright_$c")
            }
            addAll(listOf("orange", "brown"))
            for (i in 0..15) add("color$i")
        }

    fun isValid(
        v: String,
        noneAllowed: Boolean,
    ) = v == THEME || (noneAllowed && v == NONE) || v in NAMES || HEX.matches(v)
}

@Immutable
class Style(
    private val values: Map<String, Any?> = emptyMap(),
    private val base: Style? = null,
) {
    @Suppress("UNCHECKED_CAST")
    operator fun <T> get(setting: Setting<T>): T {
        var layer: Style? = this
        while (layer != null) {
            if (setting.key in layer.values) return layer.values[setting.key] as T
            layer = layer.base
        }
        return setting.default
    }

    fun has(setting: Setting<*>) = setting.key in values

    fun <T> with(
        setting: Setting<T>,
        value: T,
    ) = Style(values + (setting.key to value), base)

    fun <T, S : Setting<T>> with(
        settings: List<S>,
        value: (S) -> T,
    ) = settings.fold(this) { acc, s -> acc.with(s, value(s)) }

    fun without(settings: List<Setting<*>>) = Style(values - settings.map { it.key }.toSet(), base)

    fun over(preset: Style) = Style(values, preset)

    fun sameSettings(other: Style) = values == other.values

    fun <T : Any> common(settings: List<Setting<T>>): T? = settings.map { this[it] }.distinct().singleOrNull()

    override fun equals(other: Any?) = other is Style && StyleFile.ALL.all { this[it] == other[it] }

    override fun hashCode() = StyleFile.ALL.map { this[it] }.hashCode()

    fun changed(other: Style) = StyleFile.ALL.filter { this[it] != other[it] }.map { it.key }.toSet()

    companion object {
        const val GLASS = 0.88

        val THEME = Setting.Name("theme", "The Omarchy theme, by its directory name in ~/.local/share/omarchy/themes or ~/.config/omarchy/themes (yours win).")
        val BACKGROUND = Setting.Name("background", "A file name from the theme's backgrounds/ or ~/.config/omarchy/backgrounds/<theme>/. Home doesn't show it while wallpaper names an animated one. Unset: the theme's first.")

        val APP_TILES = Setting.Flag("home.app-tiles", true, "Apps on home in a tile like a widget; false draws bare icons on the wallpaper.")
        val RECENT_APPS = Setting.Flag("home.recent-apps", true, "The strip of recently used apps above the prompt bar; what it shows is strip.owl in the widgets folder.")
        val APP_ANIMATION = Setting.Flag("home.app-animation", false, "Android apps open with an animation, growing out of where they were tapped; false opens them instantly. Replaced by animation.preset; kept for older configs.")
        val ANIMATION_PRESET =
            Setting.Choice(
                "animation.preset",
                "none",
                listOf("none", "reveal", "scale", "fade"),
                "How apps and Linux or owl windows open: \"none\" is instant, \"reveal\" expands from the icon, \"scale\" zooms from it, \"fade\" scales softly with a fade.",
            )
        val ANIMATION_SPEED = Setting.Number("animation.speed", 1.0, 0.25..2.0, "How fast app open and close animations run: 1 is normal, 2 is twice as fast, 0.5 twice as slow.")
        val ANIMATION_BLUR = Setting.Number("animation.blur", 12.0, 0.0..32.0, "How much home blurs behind an opening or closing app, in dp (Android 12+).")
        val ANIMATION_RADIUS = Setting.Number("animation.radius", 24.0, 0.0..48.0, "Corner radius in dp of a Linux or owl window while it grows from or shrinks back to its icon.")
        val ANIMATION_DIM = Setting.Number("animation.dim", 0.35, 0.0..0.8, "How much home dims behind an opening or closing app: 0 none, 0.8 dark.")
        val EMPTY_PAGE_LEFT = Setting.Flag("home.empty-page-left", true, "The empty page left of home's leftmost, inviting a new face; false ends home at its own first page.")
        val EMPTY_PAGE_RIGHT =
            Setting.Flag(
                "home.empty-page-right",
                true,
                "The empty page after home's last, for new tiles; false shows it only while a tile is carried, to drop it on.",
            )
        const val BACKDROP_THEME = "theme"
        const val BACKDROP_ANDROID = "android"
        val HOME_BACKGROUND =
            Setting.Choice(
                "home.background",
                BACKDROP_THEME,
                listOf(BACKDROP_THEME, BACKDROP_ANDROID),
                "What is behind home: \"theme\" draws the theme's background; \"android\" shows Android's own wallpaper, the system's or any live wallpaper from any app, and draws nothing there.",
            )
        val HOME_BACKGROUND_DIM =
            Setting.Number(
                "home.background-dim",
                0.2,
                0.0..0.6,
                "How much black covers the Android wallpaper behind home, so text stays readable on a bright photo: 0 none, 0.6 a lot. Only with home.background = \"android\".",
            )
        val PARALLAX = Setting.Flag("home.parallax", true, "The wallpaper slides a little as home's pages are swiped, the Android wallpaper too; false holds it still, centered.")
        val PAGE_TURN = Setting.Choice("home.page-turn", "flat", listOf("flat", "curl"), "How home's pages turn when swiped: \"flat\" slides them across, \"curl\" bends the sheet over a spine.")
        val HOME_PAGE = Setting.Count("home.home-page", 1, -99..99, "The page home opens on and Home returns to: 1 is the first page of tiles, 0 the face left of it, -1 the one left of that. A number with no page of its own takes the first page after it, or the last page when it is past them all.")
        val COLUMNS = Setting.Count("home.columns", 6, 4..9, "Columns of home's grid. Fewer make bigger cells, and apps show their names under their icons once a cell is tall enough.")
        val FORCE_SINGLE_PAGE =
            Setting.Flag(
                "home.single-page",
                false,
                "One page even on a screen shaped like an unfolded foldable's; false shows two there, auto-detected from the screen's shape and width.",
            )
        val COVER_SCREEN =
            Setting.Flag(
                "home.cover-screen",
                true,
                "An upright grid and the bar below it on a foldable's cover screen, whose window is wider than tall while the phone stands upright; false turns the grid on its side there as in a phone's landscape.",
            )
        val UNFOLDED_LAYOUT =
            Setting.Flag(
                "home.unfolded-layout",
                false,
                "A home of its own on a foldable's unfolded inner screen, one wide page whose tiles can span the hinge, kept under [unfolded] in home/layout.toml; it starts from home's pages side by side. False shows home's pages there as home.single-page says.",
            )
        val UNFOLDED_COLUMNS = Setting.Count("home.unfolded-columns", 12, 6..12, "Columns of the unfolded inner screen's grid, with home.unfolded-layout.")
        val LANDSCAPE_LAYOUT =
            Setting.Flag(
                "home.landscape-layout",
                false,
                "A home of its own while the screen is wider than tall, kept under [landscape] in home/layout.toml; it starts from home's pages, their tiles spread over home.landscape-columns. False keeps one home for both ways up, on home.columns.",
            )
        val LANDSCAPE_COLUMNS = Setting.Count("home.landscape-columns", 9, 4..12, "Columns of home's grid while the screen is wider than tall, with home.landscape-layout.")

        val GAPS_IN = Setting.Number("widgets.gaps-in", 6.0, 0.0..24.0, "Space in dp between two of home's widgets (all of it, unlike Hyprland's gaps_in, which each window has on its side).")
        val GAPS_OUT = Setting.Number("widgets.gaps-out", 6.0, 0.0..48.0, "Space in dp from home's widgets, the strip and the prompt bar to the screen's edges.")
        val TILE_OPACITY =
            Setting.Number(
                "widgets.opacity",
                GLASS,
                0.0..1.0,
                "How much widgets, terminal widgets among them, the prompt bar and the rails cover the wallpaper: 0 clear, 1 solid. The system bars' bands have their own.",
            )
        val TILE_FROST = Setting.Flag("widgets.frost", false, "The wallpaper behind widgets, the prompt bar and the rails blurred, like frosted glass, under widgets.opacity's tint.")

        /** owl's frost: 24, as its examples use. */
        const val TILE_FROST_DP = 24.0
        val TILE_BORDER_WIDTH = Setting.Number("widgets.border-width", 2.0, 0.0..8.0, "How thick widgets' outlines are, in dp. 0 draws none, but the focused one's.")
        val TILE_BORDER = Setting.Color("widgets.border", "The outline of widgets, the prompt bar and the rails: \"theme\" is the theme's border color.")
        val TILE_BORDER_FOCUSED = Setting.Color("widgets.border-focused", "The outline of the widget in use or being arranged: \"theme\" is the theme's accent.")

        val SCREEN_GAPS_OUT = Setting.Number("screens.gaps-out", 6.0, 0.0..48.0, "Space in dp from full-screen panels (settings, style, the stores) to the screen's edges.")
        val SCREEN_BORDER_WIDTH = Setting.Number("screens.border-width", 2.0, 0.0..8.0, "How thick full-screen panels' outlines are, in dp.")
        val SCREEN_WRAP = Setting.Flag("screens.wrap", false, "Full-screen panels (settings, style, the stores) fill the screen to its edges, their outline running along its rounded corners, instead of sitting screens.gaps-out in from them.")

        val KEYBAR_GAPS_OUT = Setting.Number("keybar.gaps-out", 6.0, 0.0..48.0, "Space in dp from the terminal key bar's frame to the screen's sides and the keyboard.")
        val KEYBAR_BORDER_WIDTH = Setting.Number("keybar.border-width", 2.0, 0.0..8.0, "How thick the terminal key bar's frame is, in dp. 0 draws none.")

        val MONOCHROME_ICONS = Setting.Flag("icons.monochrome", false, "App icons on home, in folders and the strip as silhouettes in the accent color, as on Omarchy, rather than in their own colors. icons.monochrome-drawer sets the app drawer's.")
        val ICON_PACK = Setting.Name("icons.pack", "An installed icon pack's package name (Arcticons: \"com.donnnno.arcticons\") whose icons Android apps take; apps it doesn't cover keep their own. Unset: apps' own icons. Works with icons.monochrome.")

        const val SAME = "same"
        const val AUTO = "auto"
        const val ON = "on"
        const val OFF = "off"
        const val SHAPE_NONE = "none"

        val MONOCHROME_DRAWER =
            Setting.Choice(
                "icons.monochrome-drawer",
                SAME,
                listOf(SAME, ON, OFF),
                "Whether the app drawer shows silhouettes: \"same\" follows icons.monochrome, \"on\" or \"off\" sets the drawer alone.",
            )
        val ICON_SHAPE =
            Setting.Choice(
                "icons.shape",
                SHAPE_NONE,
                listOf(SHAPE_NONE, "circle", "squircle", "rounded"),
                "The outline app icons are cut to, on home, in the drawer, the strip and folders: \"none\" keeps each icon's own shape; \"circle\", \"squircle\" and \"rounded\" clip it.",
            )
        val ICON_BACKPLATE =
            Setting.Flag(
                "icons.backplate",
                false,
                "A white disc or tile behind each full-colour icon, the shape of icons.shape (a square with \"none\"), so icons with transparent or dark edges keep a clear outline. Silhouettes get none.",
            )
        val HOME_LABELS =
            Setting.Choice(
                "home.labels",
                AUTO,
                listOf(AUTO, ON, OFF),
                "Names under home's apps: \"auto\" shows them once a cell is tall enough (home.columns), \"on\" always, \"off\" never.",
            )
        val DRAWER_LABELS =
            Setting.Choice(
                "drawer.labels",
                AUTO,
                listOf(AUTO, ON, OFF),
                "Names under the app drawer's apps: \"auto\" and \"on\" show them, \"off\" hides them, as drawer.owl draws them.",
            )
        const val SMOOTH_ICONS = "smooth"
        const val PIXEL_ICONS = "pixel"
        val ICON_STYLE = Setting.Choice("icons.style", SMOOTH_ICONS, listOf(SMOOTH_ICONS, PIXEL_ICONS), "The launcher's own icons (buttons, weather, files, editor, voice and the app store) and its widgets': \"smooth\" as they always were, \"pixel\" drawn in pixels. Other apps' icons stay as they are.")

        val CORNER_SCALE = Setting.Number("corners.scale", 0.0, 0.0..2.0, "Multiplies every frame's corner radius: 0 square (Omarchy), 0.5 soft, 1 round like stock Android.")

        val STATUS_BAR = Bar("status-bar", "Android's status bar at the top of home")
        val STATUS_BAR_SHOWN = Setting.Flag("status-bar.shown", true, "Android's status bar on home; false hides it until a swipe down from the top edge.")
        val NAVIGATION_BAR = Bar("navigation-bar", "Android's gesture or button bar on home")

        const val SYSTEM_FONT = "system"

        val WALLPAPER =
            Setting.Name(
                "wallpaper",
                "An animated wallpaper on home in place of the background: a wallpaper \"name\" { } file's name in ~/.config/omalauncher/widgets, like \"wallpaper-aurora.owl\". Leave it out to show an image, which background picks. It shows once the launcher is Android's wallpaper, which only the user can set (settings › style › wallpaper).",
            )
        val LOCK_WALLPAPER =
            Setting.Name(
                "lock-wallpaper",
                "The lock screen's wallpaper: an animated one's file name, like \"wallpaper-aurora.owl\"; \"background\" for the image background picks; or the file name of another image from the folders background takes them from. Unset: the same as home. It shows once the launcher is Android's wallpaper on the lock screen too, which only the user can set (settings › style › wallpaper).",
            )

        val SCREENSAVER =
            Setting.Name(
                "screensaver",
                "What Android's screen saver shows while the phone charges or sits in a dock: the file name of an animated wallpaper, a widget or a face in ~/.config/omalauncher/widgets, like \"wallpaper-horizon.owl\" or \"10-today.owl\". A widget is drawn large on black and moves every minute. Unset: the wallpaper home has. It shows once the launcher is Android's screen saver, which only the user can set (settings › style › wallpaper).",
            )

        val FONT = Setting.Text("font", SYSTEM_FONT, "The font family of the launcher's text and widgets: \"system\" is Android's monospace; fc-list :spacing=100 lists those Linux has.")
        val TERMINAL_FONT = Setting.Text("terminal.font", "JetBrains Mono", "The terminals' font family; fc-list :spacing=100 lists those installed.")
        val TERMINAL_TEXT = Setting.Number("terminal.text", 12.0, 6.0..32.0, "The terminals' em size in dp, before Android's font size: 10 smaller, 12 default, 14 larger.")
        val TERMINAL_BUILT_IN =
            Setting.Flag(
                "terminal.built-in",
                true,
                "New terminal windows in the launcher's own terminal rather than foot: the phone's keyboard as in any app, the theme and font set directly. false opens them in foot instead; foot stays installed either way, and terminals already open stay as they are.",
            )
        val TERMINAL_OPACITY =
            Setting.Number(
                "terminal.opacity",
                1.0,
                0.0..1.0,
                "The launcher's own terminal's background: 1 is opaque; below 1 the window behind the terminal shows through where the background is. Text and colors set by programs stay opaque.",
            )
        const val TERMINAL_BUBBLES_OWN = "own"
        const val TERMINAL_BUBBLES_SYSTEM = "system"
        const val TERMINAL_BUBBLES_OFF = "off"
        val TERMINAL_BUBBLES =
            Setting.Choice(
                "terminal.bubbles",
                TERMINAL_BUBBLES_OWN,
                listOf(TERMINAL_BUBBLES_OWN, TERMINAL_BUBBLES_SYSTEM, TERMINAL_BUBBLES_OFF),
                "What minimizing the launcher's own terminal makes: \"own\" the launcher's bubble, \"system\" Android's bubble (Android 12+, once Android allows the launcher all bubbles; the launcher's own until then), \"off\" no minimize button.",
            )
        const val GAMEPAD_OFF = "off"
        const val GAMEPAD_KEYBOARD = "keyboard"
        val GAMEPAD =
            Setting.Choice(
                "window.gamepad",
                GAMEPAD_OFF,
                listOf(GAMEPAD_OFF, GAMEPAD_KEYBOARD),
                "A gamepad's buttons in Linux windows and the built-in terminal: \"keyboard\" types A as Enter, B as Escape and the shoulder buttons as Page Up and Page Down; \"off\" leaves them to Android. The D-pad sends arrow keys either way. Wayland has no gamepad protocol, so games that read the gamepad directly don't get it.",
            )
        const val EXTERNAL_DISPLAY_OFF = "off"
        const val EXTERNAL_DISPLAY_AUTO = "auto"
        val EXTERNAL_DISPLAY =
            Setting.Choice(
                "window.external-display",
                EXTERNAL_DISPLAY_OFF,
                listOf(EXTERNAL_DISPLAY_OFF, EXTERNAL_DISPLAY_AUTO),
                "Where new Linux windows and standalone terminals open when an external display is connected: \"auto\" places them on the external display while home stays on the phone; \"off\" opens everything on the phone.",
            )
        val CLIPBOARD_PRIMARY =
            Setting.Flag(
                "clipboard.primary",
                false,
                "Select text in a Linux window or the built-in terminal to copy it to the primary selection, and middle-click to paste it there. The Android clipboard isn't changed by a selection; false turns this off.",
            )
        val TERMINAL_SUGGESTIONS = Setting.Flag("terminal.keyboard-suggestions", true,"The terminals' input as a normal text field, so the keyboard can suggest words and clipboard items, glide-type and dictate; false hides these but passes raw keys. Letters appear as you type and a picked suggestion replaces the word; Chinese, Japanese and Korean appear once picked. Takes effect when the keyboard next opens.")

        val TERMINAL_SPLASH =
            Setting.Picks(
                "terminal.splash",
                listOf("torus", "ripples", "warp"),
                "The animations the launcher's own terminal plays while an app opens, one picked at random each time; [] plays none and leaves the screen blank until the app draws.",
            )

        val KEYBOARD_BUTTON =
            Setting.Flag(
                "window.keyboard-button",
                true,
                "The ⌨ button in the corner of terminals and Linux apps, which shows or hides the phone's keyboard. Without it, a tap on the line with the cursor opens the keyboard (anywhere in the launcher's own terminal) and Android's back closes it.",
            )

        const val GESTURE_NONE = "none"

        const val GESTURE_ACTIONS =
            "\"none\" does nothing. \"lock\" locks the screen. \"shade\", \"quick-settings\", \"recents\" and \"power\" open the notification shade, " +
                "quick settings, recent apps and the power menu; they and lock need the accessibility service, on in settings › gestures, " +
                "which only the GitHub and F-Droid builds have. \"launcher:drawer\" (or another launcher word, such as launcher:settings) " +
                "does what the word says. Any other value is a panel's file name in ~/.config/omalauncher/widgets (\"my-panel.owl\"), which it opens."
        val SWIPE_UP =
            Setting.Text(
                "gestures.swipe-up",
                "drawer.owl",
                "The app drawer, which swiping up opens: a panel's file name in ~/.config/omalauncher/widgets, by default drawer.owl; \"none\" leaves only tapping the bar to open drawer.owl. One that's gone or doesn't compile falls back to drawer.owl, then to .stock-drawer.owl, the drawer as it ships.",
            )
        val SWIPE_DOWN =
            Setting.Text(
                "gestures.swipe-down",
                "none",
                "What swiping down on home does. $GESTURE_ACTIONS One that's gone or doesn't compile opens nothing.",
            )
        val DOUBLE_TAP =
            Setting.Text(
                "gestures.double-tap",
                "none",
                "What a double tap on home does where no tile or face takes the taps. $GESTURE_ACTIONS One that's gone or doesn't compile does nothing.",
            )
        val TWO_FINGER_UP = Setting.Text("gestures.two-finger-up", "none", "What sliding two fingers up on home does. $GESTURE_ACTIONS")
        val TWO_FINGER_DOWN = Setting.Text("gestures.two-finger-down", "none", "What sliding two fingers down on home does. $GESTURE_ACTIONS")
        val TWO_FINGER_TAP = Setting.Text("gestures.two-finger-tap", "none", "What a tap with two fingers on home does. $GESTURE_ACTIONS")
        val PINCH_IN = Setting.Text("gestures.pinch-in", "none", "What pinching two fingers together on home does. $GESTURE_ACTIONS")
        val PINCH_OUT = Setting.Text("gestures.pinch-out", "none", "What spreading two fingers apart on home does. $GESTURE_ACTIONS")
        val ASSISTANT = Setting.Text("gestures.assistant", "launcher:voice", "What the phone's assistant gesture (a long press on power or home, a swipe from a corner) does once the launcher is Android's digital assistant, which only the user can set (settings › gestures). $GESTURE_ACTIONS")
        val SEARCH_SOURCES =
            Setting.Picks(
                "search.sources",
                listOf("actions", "windows", "workspaces", "settings", "calculator", "contacts", "files", "answers", "suggest", "packages", "web"),
                "Which sources the drawer searches beyond apps. Contacts and files default off and show on home when enabled. answers and suggest send what is typed to online services after a pause: answers to Wikipedia, DuckDuckGo, Open-Meteo and ExchangeRate-API, suggest to Google.",
                default = listOf("actions", "windows", "workspaces", "settings", "calculator", "answers", "suggest", "web"),
            )
        val SEARCH_WEB_ENGINE =
            Setting.Text(
                "search.web-engine",
                "",
                "Web search URL template with {q} (for example \"https://duckduckgo.com/?q={q}\"); blank offers a provider picker for explicit web searches.",
                allowBlank = true,
            )
        val SEARCH_AI_ENGINE =
            Setting.Text(
                "search.ai-engine",
                SearchUrls.GOOGLE_AI,
                "AI search URL template with {q}, opened in the browser by the prompt bar's AI button; blank removes the button.",
                allowBlank = true,
            )
        val SEARCH_APPS =
            Setting.Flag(
                "search.apps",
                true,
                "The row of apps above the prompt bar that open with the typed text, and their names and ! codes typed in it. The apps come from search/builtin.toml here and any other .toml file in search/, which adds or changes some.",
            )
        val SEARCH_APPS_OFF = Setting.Words("search.apps-off", SearchTargets.ID, "Search targets to leave out of that row, by their id in search/. Their ! codes still work.")
        const val INPUT_MODE_AUTO = "auto"
        const val INPUT_MODE_EXPLICIT = "explicit"
        const val INPUT_MODE_WEB = "web"
        const val INPUT_MODE_AI = "ai"
        val SEARCH_INPUT_MODE =
            Setting.Choice(
                "search.input-mode",
                INPUT_MODE_AUTO,
                listOf(INPUT_MODE_AUTO, INPUT_MODE_WEB, INPUT_MODE_AI, INPUT_MODE_EXPLICIT),
                "What Enter does with text that names no result. auto asks an agent, or searches the web while none is installed; web searches the web; ai opens the AI search of search.ai-engine; explicit does nothing and asks an agent only via @ mode.",
            )

        val UI_LOOK =
            Setting.Text(
                "ui.look",
                "theme",
                "The look of the launcher's own UI, as a look's name: \"theme\" takes the current theme's omalauncher-look.toml when it has one, else \"omarchy\", which is the launcher as it always was. Any other name is looks/<name>.toml here, or one of the built-in looks in looks/builtin/. The look's keys apply under the ones written in this file.",
            )
        val UI_LAYOUT =
            Setting.Choice(
                "ui.layout",
                "auto",
                listOf("auto", "list", "tiles", "pixel", "metro"),
                "Navigation and control layout. auto follows the look, list uses plain rows, tiles pairs short destinations, pixel uses stepped edges and a cursor, metro uses larger labels and square icons.",
            )
        val UI_DENSITY =
            Setting.Choice(
                "ui.density",
                "normal",
                listOf("compact", "normal", "roomy"),
                "How much room panels, menus and rows give their contents: \"compact\" is tighter, \"normal\" as it is, \"roomy\" more space around things.",
            )
        val UI_FONT =
            Setting.Text(
                "ui.font",
                SAME,
                "The font family of the text in panels and menus: \"same\" follows font; an Android family (\"sans-serif\", \"serif\", \"monospace\", ...) or any text family fc-list lists sets it apart from the widgets' font.",
            )
        val UI_TEXT_SCALE = Setting.Number("ui.text-scale", 1.0, 0.85..1.3, "How large the launcher's own text is, as a multiple of its size: 1 as it is, 1.3 larger, 0.85 smaller.")
        val UI_CASE =
            Setting.Choice(
                "ui.case",
                "as-written",
                listOf("as-written", "lower"),
                "How titles and labels are written: \"as-written\" as the launcher wrote them, \"lower\" in lower case, as Omarchy writes. Data is never changed: file, folder, widget, page and window names, paths, user input, ids, tokens and command or log output keep their case under either value.",
            )

        val PANELS_STYLE =
            Setting.Choice(
                "panels.style",
                "outline",
                listOf("outline", "filled", "glass"),
                "How panels (settings, style, the stores, overlays) are drawn: \"outline\" a frame on the background, \"filled\" a solid fill inside the frame, \"glass\" the wallpaper behind the panel blurred and tinted as widgets are.",
            )
        val PANELS_CORNERS = Setting.Number("panels.corners", 20.0, 0.0..40.0, "Corner radius of panels in dp, times corners.scale: 0 square, 20 as the launcher always drew them.")
        val PANELS_BACKGROUND = Setting.Color("panels.background", "A panel's fill: \"theme\" is the theme's background.")
        val PANELS_BORDER =
            Setting.Color(
                "panels.border",
                "A panel's outline: \"accent\" is the theme's accent, \"theme\" its border color, \"none\" draws none.",
                noneAllowed = true,
                default = "accent",
            )
        val PANELS_FROST = Setting.Number("panels.frost", 0.0, 0.0..32.0, "How much the wallpaper behind a glass panel is blurred, in dp; 0 none. Only with panels.style \"glass\".")
        val PANELS_DIM = Setting.Number("panels.dim", 0.9, 0.0..1.0, "How much the screen behind an overlay panel is covered: 0 none, 1 solid background.")

        val DIALOGS_CORNERS = Setting.Number("dialogs.corners", 24.0, 0.0..40.0, "Corner radius of dialogs (confirm, input and the other forms over the screen) in dp, times corners.scale: 0 square, 24 as the launcher always drew them. A dialog's outline is panels.border.")
        val DIALOGS_BACKGROUND = Setting.Color("dialogs.background", "A dialog's fill: \"theme\" is the theme's surface color.")
        val DIALOGS_FIELD_CORNERS = Setting.Number("dialogs.field-corners", 12.0, 0.0..48.0, "Corner radius of a text field inside a dialog, in dp, times corners.scale: 0 square, 12 as the input and rename dialogs drew them.")
        val DIALOGS_FIELD_BACKGROUND = Setting.Color("dialogs.field-background", "A text field's fill inside a dialog: \"theme\" is the theme's background color.")

        val BUTTONS_STYLE =
            Setting.Choice(
                "buttons.style",
                "bracket",
                listOf("bracket", "text", "outline", "filled", "tonal"),
                "How buttons are drawn: \"bracket\" as [ label ] in text, as the launcher always drew them; \"text\" plain text; \"outline\" a frame; \"filled\" a solid accent fill; \"tonal\" a soft accent tint.",
            )
        val BUTTONS_CORNERS = Setting.Number("buttons.corners", 0.0, 0.0..999.0, "Corner radius of outlined, filled and tonal buttons in dp: 0 square, 999 a pill.")
        val BUTTONS_ICONS = Setting.Flag("buttons.icons", false, "An icon before a button's label, where the button has one.")

        val CHIPS_STYLE =
            Setting.Choice(
                "chips.style",
                "outline",
                listOf("outline", "tonal", "filled"),
                "How chips (toggles and filters) are drawn: \"outline\" a frame; \"tonal\" a soft tint when on; \"filled\" a solid fill when on.",
            )
        val CHIPS_CORNERS = Setting.Number("chips.corners", 14.0, 0.0..48.0, "Corner radius of chips in dp, times corners.scale: 0 square, 14 as the store and sort chips drew them.")

        val CONTROLS_CORNERS = Setting.Number("controls.corners", 12.0, 0.0..48.0, "Corner radius in dp, times corners.scale, of segmented choices, switches and steppers.")
        val SWITCHES_STYLE =
            Setting.Choice(
                "switches.style",
                "segments",
                listOf("segments", "track"),
                "How on/off switches are drawn: \"segments\" an on and an off segment; \"track\" a knob sliding on a track.",
            )
        val FIELDS_STYLE =
            Setting.Choice(
                "fields.style",
                "filled",
                listOf("underline", "filled", "outline"),
                "How text fields are drawn: \"filled\" a solid fill, \"underline\" a line under the text, \"outline\" a frame.",
            )
        val FIELDS_CORNERS = Setting.Number("fields.corners", 24.0, 0.0..48.0, "Corner radius in dp, times corners.scale, of filled and outlined text fields.")

        val GROUPS_STYLE =
            Setting.Choice(
                "groups.style",
                "none",
                listOf("none", "lines", "cards", "outlined"),
                "How a group of rows is drawn: \"none\" no frame, except a group a screen draws as a card, which stays a card; \"lines\" a line above it; \"cards\" a filled card; \"outlined\" a frame.",
            )
        val GROUPS_CORNERS = Setting.Number("groups.corners", 12.0, 0.0..48.0, "Corner radius in dp, times corners.scale, of cards and outlined groups.")
        val GROUPS_BACKGROUND = Setting.Color("groups.background", "A card's fill: \"theme\" is the theme's surface color.")
        val ROWS_DIVIDERS = Setting.Flag("rows.dividers", false, "A thin line between the rows of a group.")

        val MENUS_STYLE =
            Setting.Choice(
                "menus.style",
                "list",
                listOf("list", "sheet"),
                "How menus are drawn: \"list\" a plain list; \"sheet\" a bottom sheet with icons and sections.",
            )
        val MENUS_CORNERS = Setting.Number("menus.corners", 16.0, 0.0..48.0, "Corner radius in dp, times corners.scale, of menus.")
        val MENUS_BORDER =
            Setting.Color(
                "menus.border",
                "A menu's outline: \"accent\" is the theme's accent, \"theme\" its border color, \"none\" draws none.",
                noneAllowed = true,
                default = "accent",
            )
        val MENUS_DIM = Setting.Number("menus.dim", 0.5, 0.0..1.0, "How much the screen behind a sheet menu is covered: 0 none, 1 solid background. A list menu covers nothing.")

        val MOTION_UI =
            Setting.Choice(
                "motion.ui",
                "none",
                listOf("none", "subtle", "normal"),
                "How the launcher's own UI moves: \"none\" instantly; \"subtle\" short fades and a press feedback; \"normal\" panels slide in and out with the press feedback. Apps' own animations are animation.preset.",
            )

        val LOOK: List<Setting<*>> =
            listOf(CORNER_SCALE, TILE_OPACITY, TILE_FROST, TILE_BORDER, TILE_BORDER_WIDTH, TILE_BORDER_FOCUSED, GAPS_IN, GAPS_OUT, SCREEN_GAPS_OUT, SCREEN_BORDER_WIDTH, SCREEN_WRAP, FONT, ICON_STYLE) +
                STATUS_BAR.all + NAVIGATION_BAR.all +
                listOf(
                    UI_LAYOUT, UI_DENSITY, UI_FONT, UI_TEXT_SCALE, UI_CASE,
                    PANELS_STYLE, PANELS_CORNERS, PANELS_BACKGROUND, PANELS_BORDER, PANELS_FROST, PANELS_DIM,
                    DIALOGS_CORNERS, DIALOGS_BACKGROUND, DIALOGS_FIELD_CORNERS, DIALOGS_FIELD_BACKGROUND,
                    BUTTONS_STYLE, BUTTONS_CORNERS, BUTTONS_ICONS, CHIPS_STYLE, CHIPS_CORNERS,
                    CONTROLS_CORNERS, SWITCHES_STYLE, FIELDS_STYLE, FIELDS_CORNERS,
                    GROUPS_STYLE, GROUPS_CORNERS, GROUPS_BACKGROUND, ROWS_DIVIDERS,
                    MENUS_STYLE, MENUS_CORNERS, MENUS_BORDER, MENUS_DIM, MOTION_UI,
                )
    }

    @Immutable
    class Bar(
        name: String,
        what: String,
    ) {
        val framed = Setting.Flag("$name.framed", false, "$what on a band of the tiles' glass; false leaves the bare wallpaper.")
        val background = Setting.Color("$name.background", "The band's color: \"theme\" is the theme's background, like the tiles.")
        val opacity = Setting.Number("$name.opacity", GLASS, 0.0..1.0, "How much the band covers the wallpaper: ${Toml.format(GLASS)} like the tiles by default (widgets.opacity), 1 solid.")
        val border = Setting.Color("$name.border", "The line on the band's side facing the widgets: \"theme\" follows widgets.border.", noneAllowed = true)
        val borderWidth = Setting.Number("$name.border-width", 2.0, 0.0..8.0, "How thick that line is, in dp; 0 draws none.")
        val all = listOf(framed, background, opacity, border, borderWidth)
    }
}

/**
 * Holds only what differs from the defaults. Keys it doesn't know are kept,
 * for a newer launcher (after a downgrade) or a typo the user can still see and fix.
 */
object StyleFile {
    /** The file's format. Bump it with a step in [MIGRATIONS] when a key is renamed or a value's meaning changes. */
    const val VERSION = 1
    const val VERSION_KEY = "version"

    /**
     * MIGRATIONS[n] turns a version n + 1 table into version n + 2, in place.
     * Adding a setting doesn't need one; renaming or reshaping one does, for
     * example `{ t -> t.remove("icons")?.let { t["icons.monochrome"] = it == "monochrome" } }`.
     */
    val MIGRATIONS: List<(MutableMap<String, Any>) -> Unit> = emptyList()

    private val SETTINGS: List<Setting<*>> =
        with(Style) {
            listOf(THEME, BACKGROUND, WALLPAPER, LOCK_WALLPAPER, SCREENSAVER, FONT, APP_TILES, RECENT_APPS, APP_ANIMATION, ANIMATION_PRESET, ANIMATION_SPEED, ANIMATION_BLUR, ANIMATION_RADIUS, ANIMATION_DIM, EMPTY_PAGE_LEFT, EMPTY_PAGE_RIGHT, HOME_BACKGROUND, HOME_BACKGROUND_DIM, PARALLAX, PAGE_TURN, HOME_PAGE, COLUMNS, FORCE_SINGLE_PAGE, COVER_SCREEN, UNFOLDED_LAYOUT, UNFOLDED_COLUMNS, LANDSCAPE_LAYOUT, LANDSCAPE_COLUMNS, GAPS_IN, GAPS_OUT, TILE_OPACITY, TILE_FROST, TILE_BORDER_WIDTH, TILE_BORDER, TILE_BORDER_FOCUSED) +
                listOf(SCREEN_GAPS_OUT, SCREEN_BORDER_WIDTH, SCREEN_WRAP, KEYBAR_GAPS_OUT, KEYBAR_BORDER_WIDTH, MONOCHROME_ICONS, MONOCHROME_DRAWER, ICON_PACK, ICON_STYLE, ICON_SHAPE, ICON_BACKPLATE, HOME_LABELS, DRAWER_LABELS, CORNER_SCALE) +
                listOf(STATUS_BAR_SHOWN) + STATUS_BAR.all + NAVIGATION_BAR.all + listOf(TERMINAL_BUILT_IN, TERMINAL_FONT, TERMINAL_TEXT, TERMINAL_OPACITY, TERMINAL_BUBBLES, TERMINAL_SUGGESTIONS, TERMINAL_SPLASH, KEYBOARD_BUTTON, SWIPE_UP, SWIPE_DOWN, DOUBLE_TAP, TWO_FINGER_UP, TWO_FINGER_DOWN, TWO_FINGER_TAP, PINCH_IN, PINCH_OUT, ASSISTANT) +
                listOf(CLIPBOARD_PRIMARY, GAMEPAD, EXTERNAL_DISPLAY, SEARCH_SOURCES, SEARCH_WEB_ENGINE, SEARCH_AI_ENGINE, SEARCH_INPUT_MODE, SEARCH_APPS, SEARCH_APPS_OFF) +
                listOf(
                    UI_LOOK, UI_LAYOUT, UI_DENSITY, UI_FONT, UI_TEXT_SCALE, UI_CASE,
                    PANELS_STYLE, PANELS_CORNERS, PANELS_BACKGROUND, PANELS_BORDER, PANELS_FROST, PANELS_DIM,
                    DIALOGS_CORNERS, DIALOGS_BACKGROUND, DIALOGS_FIELD_CORNERS, DIALOGS_FIELD_BACKGROUND,
                    BUTTONS_STYLE, BUTTONS_CORNERS, BUTTONS_ICONS,
                    CHIPS_STYLE, CHIPS_CORNERS,
                    CONTROLS_CORNERS,
                    SWITCHES_STYLE,
                    FIELDS_STYLE, FIELDS_CORNERS,
                    GROUPS_STYLE, GROUPS_CORNERS, GROUPS_BACKGROUND,
                    ROWS_DIVIDERS,
                    MENUS_STYLE, MENUS_CORNERS, MENUS_BORDER, MENUS_DIM,
                    MOTION_UI,
                )
        }

    val ALL: List<Setting<*>> = SETTINGS.groupBy { it.key.substringBefore('.', "") }.values.flatten()

    private val byKey = ALL.associateBy { it.key }

    /** A file without a version was written by hand against the current defaults.toml; one below 1 reads as the first. */
    fun versionOf(table: Map<String, Any>) = ((table[VERSION_KEY] as? Double)?.toInt() ?: VERSION).coerceAtLeast(1)

    /** A newer one (after a downgrade) is left as it is. */
    fun migrate(table: MutableMap<String, Any>) {
        var v = versionOf(table)
        while (v < VERSION) {
            MIGRATIONS[v - 1](table)
            v++
        }
        table[VERSION_KEY] = maxOf(v, VERSION).toDouble()
    }

    class Decoded(
        val style: Style,
        val problems: List<String>,
    )

    fun decode(
        table: Map<String, Any>,
        previous: Style = Style(),
    ): Decoded {
        val values = HashMap<String, Any?>()
        val problems = ArrayList<String>()
        for ((key, value) in table) {
            if (key == VERSION_KEY) continue
            val setting = byKey[key]
            if (setting == null) {
                problems += "$key: not a setting; see defaults.toml"
                continue
            }
            try {
                values[key] = setting.decode(value)
            } catch (e: IllegalArgumentException) {
                if (previous.has(setting)) values[key] = previous[setting]
                problems += "$key: ${e.message}; keeping ${previous[setting]?.let(Toml::format) ?: "it unset"}"
            }
        }
        return Decoded(Style(values), problems)
    }

    fun encode(
        table: Map<String, Any>,
        style: Style,
    ): LinkedHashMap<String, Any> {
        val out = LinkedHashMap<String, Any>()
        out[VERSION_KEY] = (table[VERSION_KEY] as? Double) ?: VERSION.toDouble()
        for ((k, v) in table) if (k != VERSION_KEY && k !in byKey) out[k] = v
        for (setting in ALL) if (style.has(setting)) style[setting]?.let { out[setting.key] = it }
        return out
    }

    const val HEADER =
        "# The launcher's style. The Style menu writes it too; settings left out have\n" +
            "# their default, and defaults.toml next to this file lists them all.\n" +
            "# Changes show on the phone within a second; errors.txt says what was ignored.\n\n"

    fun defaultsText(): String =
        buildString {
            append("# Every setting style.toml takes, at its default. Copy what you want to change into\n")
            append("# style.toml next to this file. The launcher rewrites this file on updates.\n")
            append("# A look is a file in looks/ here, or in looks/builtin/ (the launcher's own). It sets the keys\n")
            append("# marked below as look keys; style.toml's own values win over it, and ui.look picks the look.\n\n")
            append("$VERSION_KEY = $VERSION\n")
            var section = ""
            for (setting in ALL) {
                val s = setting.key.substringBefore('.', "")
                if (s != section) {
                    section = s
                    append("\n[").append(s).append("]\n")
                } else {
                    append('\n')
                }
                append("# ").append(setting.doc).append('\n')
                if (setting in Style.LOOK) append("# A look may set this.\n")
                val name = setting.key.substringAfter('.')
                val default = setting.default
                if (default == null) append("# ").append(name).append(" = \"…\"\n") else append(name).append(" = ").append(Toml.format(default)).append('\n')
            }
        }
}
