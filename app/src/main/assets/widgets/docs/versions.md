# Versions

Part of the widget docs: README.md, one folder up, comes first, and paths here are from the widgets folder.

`meta { owl: N }` is the language version a file needs; this launcher has 33, and without `meta` it's 1. Declare
the highest level of what the file uses: using something from a later level than the file declares is an error,
and a launcher older than the level says "update the launcher" instead of failing on what it doesn't know. Declaring
higher than the file needs only shuts out older launchers: a store widget at the lowest level that works reaches the most phones.

- **2**: `Terminal`
- **3**: `sprite`
- **4**: triggers, `file`, `Slider`, `Input`, `android.notifications`, `android.volume`, `volume` and `notification`
- **5**: `screen { }`, `screen()`, `close()`, `screenWidth` and `screenHeight`; `optional` sources, `linux` and `android.system`
- **6**: Input's `focus`, `sh()` and `corners`
- **7**: `android.alarm`, `android.modes`, `torch`, `share` and `haptic`
- **8**: `app "…" { }` files, `android.apps`, `enc`, `post`, images from the web, `sound` and `screenInset`
- **9**: `parseTime`, `fmtAgo`, `fmtNum`, `random`, `shuffle`, `hash`, fmtTime's zone and language, `set`, `remove`,
  `merge`, `reduce`, `scan`, `groupBy`, `toJson`, `capitalize`, `asin`, `acos`, flatten's depth, `on … first`, and
  `if` and `let` in handlers
- **10**: `face "…" { }` files, `onLongPress`, Text's `spans`, `fontWeight` and `letterSpacing`, gradient backgrounds,
  `frost`, fonts of a widget's own and Canvas `text`'s `font`, `fontWeight`, `italic` and `letterSpacing`,
  `android.agents`, `android.recent`, `open`, `ask`, `Popup` and Input's `underline`. A Text in a Row or Flow is as
  wide as its text (see Text in a Row in docs/nodes.md)
- **11**: `android.drawer`, `appAction`, `workApps`, `rank`, `strongMatch`, `chunk`, Column's and Grid's `lazy` and
  `reverse`, `panel "…" { }` files with `query`, `enter`, `onSubmit` and `onKey`, `shortcuts`, Image's `label`, Text's
  `minLines` and an app's `statusBar`. A Column in a Row is as wide as its content
- **12**: `screenTop`, `gapsIn`, `gapsOut`, `borderWidth`, `keybar "…" { }` files, `pressKey`, `typeText`, `latch`, `android.modifiers`, `onPress`,
  `onRelease`, `repeats`, post's `method:`, `toBase64`, `fromBase64`, `secret` states and Input's `password`
- **13**: `settings`, `notification("clear")`, `"action"` and `"reply"`, `volume`'s stream, `drag`, `onDragEnd`, `android.network`, `android.volume`'s
  `output`, a panel's `opacity`, `android.sim`, `dnd`, `torch(level)`,
  `notification("snooze")`, `"snoozeAll"`, `"unsnooze"` and `"unsnoozeAll"`, `animate offset`, `tileOpacity`, `tileFrost`, and in `android.modes` the radios, location, rotation, dark theme, brightness, `dndAllows` and `torchLevel`.
  Only a brightness written out, `torch(40)`, asks for owl 13; `torch(value)` from a Slider can't be told from on and off when the file is
  checked, so a file that dims the torch should say `owl: 13` itself, as older launchers do nothing with a number
- **14**: a face's `edge`, with `screenTop`, `screenLeft` and `screenRight` in a face, and `ripple`
- **15**: a panel's `keyboard`, `pickImages`, `android.speech` and `speech`, `android.power`, and `launcher("page:N")`, which older launchers ignore
- **16**: `strings { }` and `str`, and `lang()`
- **17**: `onPull`, `pin:` on `http`, `post` and `ws`, `ws`, `send` and `on … each`
- **18**: `Input`'s `lines`, a widget's or a face's `lock:`, `Browser`, `web`, and the page's `onNavigate`, `onTitle` and `onProgress`, `android.location` and `location`, `android.airpods` and `airpods`, and `android.calendar` and `calendar`
- **19**: `fps:` on a widget, face, app or panel
- **20**: `dot` on the apps of `android.drawer`
- **21**: `android.motion` and `every frame`
- **22**: `onTouch`; 3D: Canvas `scene` and `model`, `cube`, `sphere`, `cylinder`, `cone`, `plane`, `terrain`, `mesh`, `parseObj`,
  `project`, `turn`, `dot`, `cross`, `norm` and `dist`; Shader image uniforms (`uniform shader`) and array uniforms
- **23**: `media("seek", seconds)`, `media("speed", ...)` and `media("action", id)`; `android.media`'s `canSeek`, `speed` and `actions`; `haptic("light")`, `"medium"` and `"strong"`
- **24**: `strip "…" { }` files and `android.strip`, Row's `scroll`, and `mask` on the apps of `android.drawer` and `android.strip` (`Image { src: "mask:…" }`, an app's silhouette)
- **25**: `launcher("store:apps")`, the store on its apps alone, which older launchers ignore; `volume("request")` and `android.volume`'s `output.battery` and `output.granted`
- **26**: `appAction("voice", key)`, an owl app changed by talking to the agent in Voice
- **27**: a file whose `strings` has a set for a right-to-left language (`ar`, `fa`, `he`, `ur` and the others docs/declarations.md lists) is laid out right to left on a phone in that language; see Right to left in docs/declarations.md
- **28**: 4000 drawing calls per frame and 64 images on show at once, where launchers before it stop at 2000 and 32 (see Limits in README.md); no new names
- **29**: Input's `font`, `android.calls` and `calls`; `x = paste()`, the clipboard's text; `android.sms` and `sms`
- **30**: `launcher("lock")`, which locks the screen (the launcher from GitHub and F-Droid) and older launchers ignore
- **31**: an animated GIF or WebP plays in `Image` and Canvas `image(...)` while it's on screen, where launchers before it show its first frame; `radius: screen`, a node's outline following the screen's rounded corners, and `screenRadius`, their radius; `photo = pickImage()` and `photos = pickImages()`, photos picked on Android for a widget to show
- **32**: a `zht` set in `strings`, shown on a phone in Traditional Chinese, where launchers before it show the `zh` set; a file with one can declare a lower level; `appAction("pin", "launcher:store")`, the app store put on home; `wallpaper "…" { }` files
- **33**: `android.acceleration`, `android.environment`, `android.compass`, `android.steps` and `steps("request")`, and `spin` in `android.motion`
- **34**: `pixelIcons`, whether the launcher draws its icons in pixels, and `Image { src: "pixel:gear" }`, its pixel icons
- **35**: a panel's `bar`, how the prompt bar under it looks

## The mix axis

A fork of the launcher can add to the language without taking a level number the project's own releases will use. Those
additions sit on a second axis: `meta { owl: 32; mix: 1 }`. `mix: N` is the fork's addition level a file needs; this
launcher has 4, and without `mix` a file needs none. It works as `owl` does: using a name from a later mix than the file
declares is an error that says `add meta { mix: N }`, and a launcher with a lower mix says "update the launcher".
A launcher without the fork ignores `mix` and fails on the first name it doesn't know, so a file that needs mix
runs only on the fork. The `owl` level of such a file is the highest upstream level it uses.

- **mix 1**: `android.capabilities`, what the phone can do now (`available`, `unsupported`, `disabled`, `blocked` or `unknown`, with a reason), without starting Linux or asking for anything, including `system.actions` (see docs/android.md);
  `atomic { }` in handlers and triggers, which publishes its state writes together or not at all (see `atomic { }` in docs/handlers.md); `launcher("done")`, which ends this widget's temporary place on home, and older launchers ignore it (see Temporary tiles in docs/home.md);
  `android.drawer`'s `labels` and its `monochrome` now follow `icons.monochrome-drawer`, and drawer.owl 1.5 draws no names when `labels` is false (see docs/android.md);
  `android.notifications(all: true)` with `status`, `total`, `complete`, `cursor`, `revision`, ranking updates, metadata, `notifications("page", ...)`, `notifications("detail", ...)` (including `messages`, `lines`, `bigText`, `progress` and revocable `image` handles), targeted `notification("reply", ...)` with choices, `notification("dismissMany", ...)` / `"snoozeMany"` and `res = notification(...)` outcomes (see docs/android.md and docs/handlers.md);
  `import ... from "..."` and `export component ...` for reusable component libraries in `components/` (see `components/` in docs/declarations.md), and caller-bound component event parameters (`onSelect`, `onTap`, etc.);
  `fn name(...) = expr` and `export fn ...` for user-defined expression functions (see User-defined functions in docs/expressions.md);
  optional component parameter types (`number`, `text`, `bool`, `color`, `list`, `map`, `gradient`, `event`, with `?` for nullable) in `component Name(...)` (see Components in docs/nodes.md);
  scoped widget events: `input` and `output` ports, `emit(port, [value])` (including in `atomic { }`), and `on port each` for user-connected widgets (see docs/declarations.md and docs/handlers.md);
  private per-widget storage and quotas: `storage(...)`, `storageList(...)`, `storageQuota()` sources and `storage(...)` actions (`put`, `putCache`, `get`, `getCache`, `delete`, `deleteCache`, `list`, `listCache`, `clear`, `clearCache`, `quota`) (see docs/declarations.md and docs/handlers.md);
  drag and drop on widget nodes: `drop` property (accepted MIME types or `"text"`, `"image"`, `"file"`, `"app"`) and `onDrop` handler receiving `{kind, text, mime, name, bytes, files, app}` (see docs/handlers.md);
  `android.tasks` (active and recent launcher tasks) and `launcher("activity")` (see docs/android.md);
  `calc(text)` for arithmetic and unit conversion (see docs/expressions.md);
  `android.search` source and `webSearch(query[, package])` action (see docs/android.md and docs/handlers.md);
  `appShortcut(ref)` action to launch an owner-bound app shortcut by opaque reference in a user gesture handler (see docs/handlers.md);
  `notify({ ... })` object form, `notifyCancel(id)`, `on notify each` callback trigger, and `origin`/`logicalId`/`revision`/`destination`/scoped `data` on `android.notifications(all: true)` (see docs/handlers.md and docs/android.md);
  `android.connectivity` for event-driven network state, transports, metering, VPN and nullable Wi-Fi quality without polling (see docs/android.md);
  `launcher("workspaces")` and `launcher("workspace:<id>")` to open or switch workspaces (see docs/handlers.md)
- **mix 2**: `launcher("widgets")`, which opens the list of installed widgets, and older launchers ignore it (see docs/handlers.md);
  `home/layout.toml` version 3, where a widget left out of the file is off home but stays installed (see docs/home.md);
  `tileBackground` and `tileBorder`, the colors of the tile's own look, which also changes `tileOpacity`, `tileFrost`,
  `borderWidth` and `corners` for that tile (see docs/nodes.md and the tile's `look` in docs/home.md)
- **mix 3**: `buttonStyle`, `chipStyle`, `switchStyle`, `groupStyle`, `panelStyle`, `density`, `uiFont`, `textScale` and
  `controlCorners`, the launcher's own look (see docs/nodes.md, the look's values after `tileBorder`); `variant` on a
  Button (`bracket`, `text`, `outline`, `filled`, `tonal`, or `buttonStyle`), and the `Chip` node with `selected`,
  `variant` (`outline`, `tonal`, `filled`, or `chipStyle`) and `onTap` (see docs/nodes.md, Buttons and chips)
- **mix 4**: the `Switch`, `Section` and `Group` nodes, the launcher's own controls (see docs/nodes.md, Switches and
  groups); `import ... from "launcher/search"` and `"launcher/apps"`, the parts of the stock drawer and strip every widget
  can use and you can replace (see docs/declarations.md, The launcher's modules); `appAction("archive", a.key)`,
  `appAction("hide", a.key)` and
  `archived` on the apps of `android.drawer`; the launcher word `voice`
- **mix 5**: `cell` on a `Grid`, the least width of a column, from which it counts its columns (see docs/nodes.md)
- **mix 6**: the `feed(name)` source, a value published under an open name; with no publisher it is `null` (see docs/declarations.md);
  `import Glance from "launcher/glance"`, one thing at a glance on any kind of screen; `form` (`"dial"`, `"page"` or
  `"tile"`; always `"tile"` on a phone), `knob` (`false` on a phone), the `onTurn` handler and `meta { forms: [...] }`, so
  that one widget also runs on small devices; `onTap == null` in a component, whether its user gave the event
  (see docs/declarations.md, Widgets for more than the phone)
- **mix 7**: `act(name, value)`, does what the device offers under a name, only in `onTap` and `onLongPress`; this launcher
  offers nothing under any name yet, so it does nothing here (see docs/handlers.md); `import Menu from "launcher/menu"`,
  a list on any kind of screen (see docs/declarations.md, The launcher's modules)
