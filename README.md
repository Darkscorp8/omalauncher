# Omalauncher

An Android home screen with the look of [Omarchy](https://omarchy.org), and an
optional Arch Linux ARM system next to your phone apps. Omalauncher runs the
system under proot, without root, and is its Wayland compositor: every Linux
window opens as its own Android task, with its own card in Recents.

<a href="https://play.google.com/store/apps/details?id=dev.omalauncher"><img src="https://play.google.com/intl/en_us/badges/static/images/badges/en_badge_web_generic.png" alt="Get it on Google Play" height="80"></a>

<p>
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/01.png" width="24%" alt="The manga face">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/02.png" width="24%" alt="Arch Linux widgets and a terminal tile in Aetheria">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/03.png" width="24%" alt="A rocket-launch home screen in Redshift">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/04.png" width="24%" alt="Coding agent widgets in Tokyo Night">
</p>

<p>
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/05.png" width="24%" alt="Vantablack">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/06.png" width="24%" alt="Voice: talk to your coding agent">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/07.png" width="24%" alt="The terminal">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/08.png" width="24%" alt="The widget store">
</p>

- **Themes**: all 23 Omarchy themes, with their wallpapers, applied to the
  launcher and to the Linux apps, plus the community themes from
  [themes.omarchy.org](https://themes.omarchy.org/), or your own in
  `~/.config/omarchy/themes`
- **Widgets** written in OWL, a small declarative language you can edit on the
  phone, plus a [widget store](https://github.com/SimonSchubert/omarchy-widgets)
- **Linux, optional**: pacman and the AUR, Linux apps in their own windows,
  terminal widgets, a file manager, and opt-in GPU acceleration on Mali and Adreno 6xx+ GPUs
- **Coding agents**: the bar at the bottom sends a prompt to Claude Code, Codex,
  Copilot, opencode and others, which open in a terminal
- No account, no ads, no tracking

Needs an arm64 phone with Android 10 or newer. Without Linux, the launcher still
has the themes, wallpapers, Android apps and the widgets that don't run commands.

## Omaracle: only the voice agent

Omaracle is Omalauncher's voice agent as an app of its own, for any home screen:
you talk to a coding agent that runs in Linux on the phone, also from a popup
over other apps when it is the phone's assistant, and it uses your apps when you
let it. It has a repository of its own,
[omaracle-android](https://github.com/SimonSchubert/omaracle-android), with its
releases.

## Using it

The bar: the one input at the bottom of the home screen opens apps and asks
coding agents. Focusing it opens the list of Linux and Android apps; typing
narrows the list. One search covers it all: apps, their shortcuts, windows,
phone and launcher settings, sums and unit conversions (`12*8`, `5 km to mi`),
and, after a short pause, search suggestions and quick answers from the web
(`100 usd to eur`, `weather tokyo`, a name or a term). Contacts, files and
packages join when you turn them on. An address opens directly, and `!yt cats`
or `cats !gh` searches one site.

Above the bar is a row of the apps on your phone that open with what you typed:
shops, video, music and maps to search in, messengers, notes and a translator to
send it to, taxis and maps for an address. `ozon headphones` does the same from
the text. Add your own in Settings → Appearance → Search, or ask an agent to:
each is a few lines in a file.

Enter opens a strong app match or an exact result. What it does with anything
else is set in Settings → Appearance → Search: ask your agent (or search the
web while there is none), search the web, open an AI search, or nothing.
Whatever is set there, all of these are buttons above the bar once you type, so
you can decide then. AI search opens
Google's AI Mode in the browser; Perplexity, ChatGPT or any address with `{q}`
can take its place. Tab and the arrow keys move the highlight. The
browser opens only on submission, with a choice of providers the first time.
The selector on the left is for when you want another kind of input: agent,
background run or terminal. A first character does the same: `@` agent,
`>` terminal, `/` action, `#` files, `=` calculator, `:` settings, `!` site or
saved prompt.

Suggestions send what you type to Google, and quick answers to Wikipedia,
DuckDuckGo, Open-Meteo and ExchangeRate-API. Nothing is sent before you pause
or while the text looks like an email address, a link or a path, nor from the
agent and terminal modes. Turn either off in Settings → Appearance → Search,
which also sets what Enter does, the sources and the provider. A list of
sources you changed before stays as it was: switch the new ones on there.

Agent and terminal input offer matching
saved prompts and commands. Tapping a suggestion fills in the text for review.
Pick an agent in the selector's management menu. The choice is saved
in `~/.config/omalauncher/agent`. Hold the mic to talk and release to send, or tap it to dictate
into the field. Speech is recognized by Android (on the device when the phone
supports it), or by a model on the phone: Parakeet, or one an agent finds for your language (Settings
> Voice, "find speech models"; you see its size, source and licence before it downloads), so only text reaches Linux.

The app drawer is a widget too, `drawer.owl` in the widgets folder, so an
agent can rewrite it. Here Grok sorts it into folders:

<img src="art/drawer-folders.webp" width="360" alt="Grok rewrites drawer.owl, and the app drawer opens sorted into folders">

### The `omalauncher` command

Scripts and agents in Linux reach the phone through `omalauncher`:

```sh
omalauncher location          # approximate {lat, lon, accuracy, time}
omalauncher calendar 7        # the events of the next 7 days (14 if not given)
omalauncher battery           # level, charging, temperature, health...
omalauncher environment       # air pressure, altitude, light, temperature, humidity, where the phone has the sensor
omalauncher steps             # the steps walked today
omalauncher capabilities      # what the phone can do now: available, disabled, blocked...
omalauncher apps              # the apps on the phone; a package or a link for what opens what
omalauncher airpods anc       # the connected AirPods: read them, or change a mode or setting
omalauncher notify "build done" "all tests passed"
omalauncher share report.pdf  # Android's share sheet, for you to pick an app
omalauncher folders           # the phone folders you let Linux reach
omalauncher ls Camera         # what's in one
omalauncher get Camera/IMG_1.jpg .          # copy from one into Linux
omalauncher put report.pdf Documents        # and back
omalauncher pick              # Android's file picker; what you pick is copied to ~/Downloads
omalauncher devices           # the other phones and Omarchy computers that sync with this one
omalauncher devices sync Laptop theme off   # what syncs with one; also connect, disconnect
omalauncher-sync call widgets # a request to a device this phone follows
omalauncher job list          # scheduled and background agent jobs; also add, run, pause, resume, rm, logs
omalauncher task list         # what the launcher is running: setups, updates, transfers, agent runs; also show, watch, stop
omalauncher mcp               # a stdio MCP server for agents, added to Claude Code, Codex and opencode when they're installed
omalauncher ask "Continue?"   # ask the user on the phone and print their answer
omalauncher screen            # what's on the screen; shot, open, tap, scroll, type, notifications, wait… (GitHub/F-Droid build)
omalauncher version           # the launcher's version and the commands it has
```

Settings › linux can also offer folders of the Linux home to Android's document picker (read-only until you allow
writing) and show Omalauncher in Android's Open with menu for documents and links, which then open in a Linux app.
Linux apps' desktop notifications over the session D-Bus (`org.freedesktop.Notifications`, e.g. `notify-send`, Chromium, or Electron) also appear on Android with their action buttons and return to the app's window on tap. With Desktop integration enabled in settings › linux, `xdg-desktop-portal` connects GUI file dialogs, theme dark/light and accent color, links, portal notifications, and screen-on requests to Android, and files shared from Android can open in a matching Linux app.

It prints JSON and only uses what the launcher was already allowed: it never
asks for a permission itself. Exit codes: 1 nothing to say (no location fix
yet, no AirPods connected, no such file), 2 wrong arguments, 3 the launcher
isn't allowed it, 4 the launcher isn't running or didn't answer.
`omalauncher --help` has the details. The coding agents are told about it, so
you can ask one to tell you when a long task is done. `phone`, its name before 0.20, still works.

`omalauncher screen` needs the build from GitHub or F-Droid and "screen lock
and agents" on in settings › permissions, an accessibility service Google Play
doesn't allow. With it an agent reads the screen and takes screenshots, and taps
and types in an app after you allow that app on a card that comes up. While a
voice conversation is going, its bubble then also floats over other apps: tap
to talk, hold to go back to the conversation, drag it onto the × to end it.

### Phone files

The launcher asks for no storage permission. Linux has `/sdcard`, but Android
shows it only the files Linux saved there itself: what it puts in
`/sdcard/Download` or `/sdcard/Documents` (pictures in `/sdcard/Pictures`), your
other apps see too (Android 11 and newer). For your own photos, downloads and
documents, add folders at the top of settings, permissions, in Android's folder
picker. Files shows them under "phone folders", where you can open, copy, move,
rename and delete files and copy them to and from Linux; agents reach them
through the `omalauncher` commands above. Android keeps the access until you
remove the folder there.

`omalauncher get` and `put` never overwrite by default: a file already there is
an error that names it. `--replace` writes over it, and `--was=<mtime>` replaces
a file copied into Linux only while it still has that modification time.

Files also get into Linux from Android's share sheet: while Linux is installed,
other apps' share sheets list **Linux**, and what you share there is saved in
Linux's `~/Downloads`, where `omalauncher pick` saves what you pick. A link or
text becomes a small `shared-<date>-<time>.txt` file.

Touch input in Linux windows: tap is a left click, long press is a right
click, drag scrolls; apps with touch support (foot, GTK) get real touch.

### Your own devices

With the assistant's node built in (see Building; not in releases yet), the
phone passes your own small devices on to your computers while they are away
from home, over Bluetooth to the ones nearby. Turn on settings, device bridge,
and add each computer and device by its name and id; give them this phone's id
in return. A computer in another network needs its address too, or a relay
server set on both. What passes is encrypted end to end, and a device gets no rights
over the phone.

### Keyboard and gamepad

| Keys | Where | What it does |
| --- | --- | --- |
| Super+D | home | the app drawer |
| Super+T | home | a terminal |
| Super+Down | home | the swipe-down panel |
| Super+1..9 | home | home pages |
| Super+W | Linux window | close it |
| Super+Esc, gamepad B | Linux window, terminal tile | leave it without closing it, since Esc itself is theirs (the gamepad's buttons stay the launcher's) |
| Arrows, Tab, D-pad | home, drawer, panels, widgets | move between tiles and what takes taps, past the first or last tile to the next page |
| Right / Left | widget | into its own buttons / back out to its tile |
| Up | the bar | back to the tiles, or into the open drawer |
| Enter (A) | tile | open it; on a terminal tile, go into it, then type into it or restart it once it has exited |
| Menu, or hold Enter | tile | long-press it, which selects a home tile for editing |
| Esc (B) | drawer, panel, widget screen | close it, like Back |
| Arrows, Page Up/Down | long text (a license, a file being shared) | scroll until it has all been shown, a screenful at a time with Page Up/Down |
| Enter, then arrows | pages screen | pick a page up by its ≡ and move it, until Enter or Esc puts it down |
| Menu | notification in the swipe-down panel | dismiss it |

Android keeps Super on its own, Super+Space, Super+A and Super+Enter for
itself, so Omarchy's Super+Space and Super+Enter can't be used.

## Backing up an older build

If Android refuses to install this build over an older one (the signing key
differs), the older app has to be uninstalled first, and that deletes its data.
Make a backup first, in the old app's terminal:

```sh
curl -fLO https://github.com/Darkscorp8/omalauncher/releases/latest/download/legacy-backup.sh
sh legacy-backup.sh
```

Without curl, push the script from a computer with USB debugging on, then run
it from the old app's terminal:

```sh
adb push scripts/legacy-backup.sh /sdcard/Download/
sh /sdcard/Download/legacy-backup.sh
```

The script reads the backup back and checks it before it says it is done, and
writes it to `/sdcard/Download`. It names what it could not carry over. Options:

- `--encrypt` asks for a passphrase twice and adds the Linux home and the
  agents' logins, which only go into an encrypted backup. It needs Python with
  the cryptography module: `pacman -S python python-cryptography`.
- `--passphrase-file FILE` does the same without the prompt.
- `--include-build` with encryption keeps the Gradle caches, Gradle project
  outputs and local APK Maker and Omalauncher SDKs and toolchains. By default
  the script skips these before copying. Use this flag for customized SDKs.
- `--name NAME` chooses the file name (default `omalauncher-<time>`).

An encrypted backup keeps project sources, agent settings and logins. It takes
separate copies of the Linux files, snapshots Codex and OpenCode databases
through SQLite and saves complete agent history records up to the point of
copying. You can keep Codex running. Runtime logs, locks, caches, previous
`.omabackup` files and the passphrase file are left out. Avoid editing launcher
files and running builds while the script works.

Then copy the file to a computer (`adb pull /sdcard/Download/<name>.omabackup .`)
or to cloud storage, and check that the copy has the size in bytes the script
printed. Only then uninstall the old app, install this build, choose Restore on
its first screen and finish Linux setup.

A coding agent can do all of this for you: [docs/backup-prompt.md](docs/backup-prompt.md) is a prompt to paste
to the agent in the old app's terminal.

### Copying from a computer

`scripts/pc-backup.py` copies the launcher's data over USB with `adb`, with
Python 3. It reads the app through `adb shell run-as`, and Android allows that
only for debuggable builds, so it stops with a message on a release build and
writes nothing. The script never uninstalls anything.

```sh
python scripts/pc-backup.py --out ~/backups
```

- `--encrypt` asks for a passphrase twice and adds the voice data and the
  phone links. It needs `pip install cryptography`.
- `--passphrase-file FILE` does the same without the prompt.
- `--name NAME` chooses the file name (default `omalauncher-pc-<time>`).
- Set `ADB` to the `adb` program if it is not on your PATH.

It does not copy the Linux home or the package list. The `legacy-backup.sh`
archive has the package list, and the Linux home with `--encrypt`. Both kinds
of archive are restored the same way.

## Building

```sh
./scripts/fetch-proot.sh          # Termux's proot, built with patches/proot -> app/src/main/jniLibs (needs bsdtar, python3)
JAVA_HOME=<JDK 17> ./scripts/fetch-sherpa.sh  # sherpa-onnx, voice's speech recognition -> app/libs (needs unzip)
./scripts/fetch-node.sh           # optional: the device bridge, from ../esp-assistant (needs cargo and its Android target)
./gradlew :app:installFossDebug
# optional: skip the 830 MB download on the device
adb push ArchLinuxARM-aarch64-latest.tar.gz /sdcard/Android/data/dev.omalauncher/files/
```

Tests: `./gradlew :owl:test :app:testFossDebugUnitTest`. `./gradlew :owl:owlJar`
builds `owl/build/cli/owl.jar`, the checker the widget store's CI runs.

In debug builds you can launch guest commands with
`adb shell am start -n dev.omalauncher/.MainActivity --es exec foot`.

- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md): the compositor, rendering, GPU
  acceleration, and how updates reach existing installs
- [docs/RELEASING.md](docs/RELEASING.md): Play releases and store assets
- [app/src/main/assets/widgets/README.md](app/src/main/assets/widgets/README.md):
  the widget language
- [AGENTS.md](AGENTS.md): working on the code, as a person or a coding agent:
  build and test, the rules for changes, commit style

## Layout

- `app/`: the Android app (Kotlin, Jetpack Compose, and the JNI bridge in `src/main/cpp`)
- `owl/`: the widget language and the `owl` command line, plain Kotlin
- `art/`: SVG masters for the app, agent and store icons
- `store/`: Play listing sources (screenshot frames, privacy policy)
- `fastlane/`: the Play listing and the upload lanes
- `scripts/`: fetching proot and theme colors, rendering icons, screenshots and widget previews

## License

MIT, see [LICENSE](LICENSE), for Omalauncher's own code and artwork. The
coding agents' logos, the symbol font and Omarchy's theme colors are not
covered; [THIRD_PARTY.md](THIRD_PARTY.md) lists them with their sources and
licenses. The app also ships proot (GPL-2.0, built from Termux's source with
`patches/proot`), talloc and libandroid-shmem (LGPL-3.0 and BSD-3-Clause,
built from source the way Termux builds them) and libghostty-vt (MIT) with what it builds in, listed in
the app under settings › licenses.

Omalauncher is an independent project and is not affiliated with or endorsed
by Omarchy, Arch Linux, or the makers of the coding agents it installs.
