package dev.omalauncher.widgets

import androidx.core.content.edit
import dev.omalauncher.apps.IconProposals
import dev.omalauncher.search.SearchTargets
import dev.omalauncher.theme.LookPresets
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.StyleStore
import dev.omalauncher.voice.RecognizerKind
import dev.omalauncher.voice.SpeechModelManifest
import dev.omalauncher.voice.SpeechModelProposals
import dev.omalauncher.voice.VoiceKind
import kotlinx.coroutines.flow.drop

internal object AgentGuide {
    /** Global instructions of agents that don't read ~/AGENTS.md or ~/CLAUDE.md from a project of their own: Codex, OpenCode, Qwen Code, and Claude Code outside ~. */
    val GLOBAL_FILES = listOf(".claude/CLAUDE.md", ".codex/AGENTS.md", ".config/opencode/AGENTS.md", ".qwen/QWEN.md")

    private val GLOBAL_POINTER =
        """
        # omalauncher

        This Linux runs inside an Android launcher, omalauncher, as Arch Linux ARM under proot. Before working on
        the phone, its home screen, widgets or apps (`.owl` files), or on why something doesn't work in this Linux
        (there is no systemd), read ~/${WidgetEngine.GUEST_GUIDE}: the launcher keeps it up to date.
        """.trimIndent() + "\n"

    private const val LINUX_SECTION = "\n\n## This Linux"

    private val GUIDE =
        """
        # omalauncher

        This Arch system runs inside an Android launcher, omalauncher; its source is at
        https://github.com/SimonSchubert/omalauncher, should you need to understand how the launcher works.

        ## This Linux

        It's Arch Linux ARM under proot, not a booted system: you are root already (no sudo needed), and there is no
        systemd (systemctl, services and timers don't work), no cron, no Docker and no kernel modules. A server, bot or
        gateway keeps running in the background, but only as long as the terminal or window it was started in stays
        open, and nothing starts it again: run it in the foreground there. An agent's own scheduler is such a program:
        Hermes's cron jobs and messaging bots only run while a window with Hermes is open. For scheduled or background
        agent runs managed by the launcher, use `omalauncher job` (or write `~/.config/omalauncher/jobs/<id>.toml`);
        jobs created from Linux start paused until the user approves them on the phone, and `omalauncher ask` asks the
        user a question on the phone and waits for their answer.

        Install packages with pacman or yay, command-line tools with mise. A Chromium that a tool downloads
        (Playwright, an agent's browser) needs --no-sandbox, as you are root, and its libraries from pacman: nss
        at-spi2-core libcups libxcomposite libxdamage libxrandr mesa cairo pango.

        ## Files and apps

        /sdcard is the phone's own storage, but it shows only the files Linux put there itself: save files for the
        user's other apps in /sdcard/Download or /sdcard/Documents (pictures in /sdcard/Pictures). The user's other
        files are in the phone folders they let Linux reach, which have no path: `omalauncher folders` lists them,
        `omalauncher ls`, `get` and `put` list and copy files in and out, and `omalauncher pick` lets the user choose
        any file on the phone. `get` and `put` never overwrite by default: a file already there is an error that names
        it, and `--replace` writes over it. `--was=<mtime>` (Unix seconds, as `ls` shows them) replaces a file only while
        it still has that time, and works only into Linux. Their answer is {written, kept}: what was copied, and what
        wasn't (a link or pipe inside a phone folder, or a file that changed while it was copied). What the user shares
        to Linux from another app's share sheet is saved in ~/Downloads (text and links as shared-<date>-<time>.txt)
        and can be opened directly in a matching Linux app. When Desktop integration is enabled in settings › linux,
        xdg-desktop-portal routes GUI file dialogs, theme dark/light & accent, links, notifications, and
        screen-inhibit requests to Android.

        xdg-open opens http(s) links in Android's browser; `omarchy-edit <file>` opens a file in the launcher's
        editor and `omarchy-files [folder]` its file manager; GUI apps (Wayland) open as windows on the launcher.

        ## Widgets, apps and panels

        Home-screen widgets are `.owl` files in ~/${WidgetEngine.GUEST_DIR}, written in a small declarative language documented in
        README.md there (and docs/ next to it); so are apps for the app drawer (`app "name" { }`) and panels that
        swiping up or down or a double tap on home opens (`panel "name" { }`, picked with gestures.swipe-up, gestures.swipe-down and gestures.double-tap in
        ~/${StyleStore.GUEST_DIR}/${StyleStore.FILE}). When the user asks for an app, a game or a tool for the phone,
        write it as an owl app unless they ask for something else, such as a web page or a Linux program; README.md
        lists games and other examples to start from.

        The app drawer is the panel drawer.owl there: to change the drawer, edit it; .stock-drawer.owl is the drawer
        as this launcher ships it. Likewise keybar.owl (`keybar "name" { }`) is the terminal key bar over the soft
        keyboard while typing in a terminal, and .stock-keybar.owl the bar as shipped; strip.owl (`strip "name" { }`)
        is the strip of recent apps above home's prompt bar, and .stock-strip.owl the strip as shipped.

        An animated wallpaper for the lock screen or home is a `wallpaper "name" { }` file there (docs/wallpapers.md),
        picked in ${StyleStore.FILE} with wallpaper for home and lock-wallpaper for the lock screen. When the user asks for a
        live wallpaper or an animated lock screen, write one. Only the user can make the launcher Android's wallpaper, once,
        in settings › style › wallpaper; owl-check says whether they have.

        Saved files show up on the phone within a second. After saving, run `owl-check <file>`: it prints the errors
        and the path of a PNG of the tile or view, drawn with live data; look at it to check the layout. examples/
        holds more widgets to learn from or move up to use. Scripts and hooks can set a running widget's state or
        refresh it with `owl-send <file> set <state> <value>` and `owl-send <file> refresh`.
        Each widget has its own permissions (personal Android data, network origins, Linux files and shell
        commands): a new widget or one edited to add sensitive access starts with the new access blocked until
        the user allows it from the widget's menu.

        ## The launcher's look and home

        The launcher's look (theme, the wallpapers of home and the lock screen, an image or an animated one each, tile
        spacing and borders, corners, the system bars' colors, the terminals' font) is ~/${StyleStore.GUEST_DIR}/${StyleStore.FILE}; ${StyleStore.DEFAULTS} next to it lists
        every setting with its default and range. Changes show within a second; ${StyleStore.ERRORS} there says what
        was ignored and why.

        A look is a preset of how the launcher's UI is shaped: a file in ~/${StyleStore.GUEST_DIR}/${LookPresets.DIR}/<name>.toml,
        picked with ui.look in ${StyleStore.FILE}. It sets only the keys ${StyleStore.DEFAULTS} marks as look keys; the launcher's
        own examples are in ${LookPresets.DIR}/${LookPresets.BUILT_IN_DIR}/.

        Text typed in the prompt bar can open an app or site with it. Those targets are files in
        ~/${StyleStore.GUEST_DIR}/${SearchTargets.DIR}/: ${SearchTargets.BUILT_IN} there is the launcher's own and explains every key; add or change one in a
        file of your own next to it, <name>.toml. `omalauncher apps` lists the phone's apps, `omalauncher apps <package>` the links
        one takes and `omalauncher apps <link>` the apps that open a link. ${StyleStore.ERRORS} says what was left out and why. What Enter
        does, the search sources and the web and AI search links are search.* in ${StyleStore.FILE}.

        Where everything on home is (pages in order, faces, widgets, Android widgets, stacks, pinned apps and folders, each tile's cell) is
        ~/${HomeStore.GUEST_DIR}/${HomeStore.FILE}; edit it to move, resize or pin things or reorder pages;
        ${HomeStore.ERRORS} next to it says what was left out and why. docs/home.md in the widgets folder explains it.
        Widgets that build notification panels can use `android.notifications(all: true)` with `notifications("page", ...)` / `notifications("detail", ...)` and scoped `notification(...)` actions (see docs/android.md and docs/handlers.md).
        Widgets can also publish, update and cancel their own Android/internal notifications via `notify({ id, title, mode, style, progress, actions, data })`, `notifyCancel(id)` and `on notify each` (private `data` stays in launcher memory and reaches other panels only through an explicit widget connection on `notifications`/`notificationData`).

        An app's icon is the user's to change (Settings > Style > Icons), and the files behind it are not yours to edit.
        To propose one, make a new folder in ~/${IconProposals.GUEST_DIR}, named with letters, digits, - and _, holding a
        proposal.toml (`app = "package/class"`, `image = "file.png"`, and an optional `note` of up to 300 characters) and
        the image beside it: a PNG, JPEG or WebP under 2 MB. The user sees each proposal with its preview and applies it
        or dismisses it, so propose, do not override.

        A speech recognition model or a voice that reads replies aloud is the user's to add (Settings > Voice). To propose one, make a folder named with its id (a-z, 0-9 and -) in
        ~/.config/omalauncher/${SpeechModelProposals.GUEST_DIR}, holding model.toml: id, name, kind (${RecognizerKind.entries.joinToString(", ") { it.wire }} to recognize; ${VoiceKind.entries.joinToString(", ") { it.wire }} to read aloud), languages,
        description, licence (as the model's page states it), a [roles] table naming the file for each role of the kind (such as encoder, decoder, joiner and tokens for
        a transducer, or model, tokens and lexicon for a vits voice) and one [[file]] block per file with name, an https url on ${SpeechModelManifest.HOSTS.joinToString(" or ")}, size in bytes and sha256
        (the lfs oid of a large Hugging Face file is its sha256). Do not download the weights: the user sees each proposal with its size, source and
        licence, and the launcher downloads it on a yes.

        ## The phone

        The phone's approximate location, its calendar, the AirPods connected to it, its battery, what its
        air pressure, light, temperature and humidity sensors read and the steps walked today are
        `omalauncher location`, `omalauncher calendar [days]`, `omalauncher airpods`, `omalauncher battery`,
        `omalauncher environment` and `omalauncher steps`
        (JSON; `omalauncher --help` says more), where the launcher was allowed them.
        `omalauncher notify <title> [text]` puts a notification on the phone, to tell the user something they should
        know while away, such as a long task being done; desktop notifications sent over the session D-Bus
        (`org.freedesktop.Notifications`, e.g. `notify-send` or browser/Electron apps) also appear on Android with
        their action buttons and return to the app's window when tapped. `omalauncher share <file>...` opens Android's share sheet for files, to send them on
        with an app the user picks. `omalauncher capabilities [name...]` says what the phone can do now (available,
        unsupported, disabled, blocked or unknown, each with a reason), without starting Linux or asking for anything.
        `omalauncher task list|show <id>|watch [id]|stop <id>` follows what the launcher is running for the user (setup
        steps, updates, transfers, agent runs). `omalauncher mcp` is a stdio MCP server for agents; the launcher adds it
        to Claude Code, Codex and opencode when they are installed.
        `omalauncher version` prints the launcher's version and the commands it has.

        ## Other devices

        Connected devices (the user's other phones and Omarchy computers with the Omalauncher plugin) keep widgets,
        their `persist` values, the theme and the background the same as this phone, over SSH on the local network.
        `omalauncher devices` lists them both ways, with what syncs with each;
        `omalauncher devices sync <device> theme|background on|off` and `… widget <name> on|off` change that,
        `omalauncher devices disconnect <device>` forgets one, and `omalauncher devices connect` puts a code on the
        screen for the user to scan with the other device. Only the user can accept a device, by confirming on the
        one that scans. `omalauncher-sync call <request>…` sends one request to a device this phone follows and
        prints its JSON answer (`omalauncher-sync --help` lists them: its widgets, a widget's file or values, its
        theme…); `--device=<name>` picks one when there are several.
        """.trimIndent() + "\n"

    fun pointer(limits: BuildLimits) = GLOBAL_POINTER + "\n" + limits.abilities

    fun guide(limits: BuildLimits) = GUIDE.replaceFirst(LINUX_SECTION, "\n\n" + limits.abilities + LINUX_SECTION.drop(1)) + limits.guide

    fun guideCopy(limits: BuildLimits) =
        guide(limits).replaceFirst(
            "\n\n## What you can do here",
            "\n\nThe launcher keeps this file up to date until it's edited; ~/${WidgetEngine.GUEST_GUIDE} always matches the installed " +
                "launcher, so where the two differ, that one is right.\n\n## What you can do here",
        )
}
