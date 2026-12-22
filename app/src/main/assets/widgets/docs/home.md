# Home and scripts

Part of the widget docs: README.md, one folder up, comes first, and paths here are from the widgets folder.

## Home's layout

`~/.config/omalauncher/home/layout.toml` is home as it is: its pages left to
right, and where each tile sits. Moving things on the phone rewrites it, and
home follows your edits within a second. A widget's `page:`, `order:` and
`size:` only place it the first time; after that, move it here.

```toml
version = 2
columns = 6   # the grid the cells are on; home.columns in ../style/style.toml sets the grid

[[page]]                  # left of page 1: a face fills its page
face = "terminal.owl"

[[page]]                  # page 1, where home opens by default: the first page of tiles
tiles = [
  { widget = "50-memory.owl", x = 0, y = 0, w = 3, h = 4, look = { background = "blue", opacity = 0.6, corners = 1 } },
  { app = "org.mozilla.firefox", x = 3, y = 0 },
  { folder = "Work", x = 4, y = 0, apps = ["com.slack", "linux:foot"] },
  { androidwidget = "aw-1a2b3c4d", provider = "com.google.android.deskclock/com.android.alarmclock.AnalogAppWidgetProvider", x = 0, y = 4, w = 2, h = 2 },
  { stack = "st-1a2b3c4d", x = 2, y = 4, w = 4, h = 2, active = 0, tiles = [ { widget = "10-today.owl" }, { widget = "20-fetch.owl" } ] },
  { widget = "20-fetch.owl" },   # no x and y: the first free spot, at its size:
]
```

- Pages are `[[page]]` blocks in order: move a block to move the page. The
  first one with tiles is page 1; faces before it are left of it.
  Home opens on page 1 and returns to it when Home is pressed with nothing
  open; `home.home-page` in ../style/style.toml picks another (0 is the face
  left of page 1).
- `x` and `y` count cells from the top left; `w` and `h` are a widget's size.
  A folder of two Android apps with `together = true` opens both side by side in a split screen when it is tapped (Android 12L and newer; not for work profile or Linux apps).
  Apps and folders are one cell. A tile off the grid or on top of one before it
  takes the first free spot instead. How many rows fit depends on the phone: `owl-check <a widget on home>`
  says the grid, as `on a grid of 6x11` (columns x rows).
- `androidwidget` is an Android app's widget: its unique placement id, `provider` (`pkg/class`), and optional `profile` (work profile serial) and `label`. Android's own binding ids stay on the device and are never written to `layout.toml`.
- `stack` is a stack of tiles (`widget`, `androidwidget`, `app`, `folder`; no nested stacks) with a unique id, `tiles` list in the order they are shown, and optional `active` index (0-based), the tile shown first. Swiping sideways on the stack switches the shown tile, and dots at its bottom show where it is while it switches and while the stack is being arranged (a tap on one goes there); past its first or last tile the swipe turns the home page. A widget in a stack is on home like one on a page. The user makes one by holding a tile over a widget or stack for half a second while arranging (dropping it at once swaps the two), or from a tile's edit bar (stack), and arranges it from the menu beside it while it is selected: the order, which tile shows, taking a tile out onto the page or off home, and adding tiles, widgets that are off home among them.
- `look` is a widget's, Android widget's or stack's own glass, set by the user from the tile's edit bar (look) or
  the widgets list; whatever it leaves out follows settings › style. `glass` (false: no backdrop, frost or outline,
  only the focus frame; a widget has glass and an Android widget hasn't, until its look says so), `background` and
  `border` (`"theme"`, a theme color like `accent` or `color4`, or `"#rrggbb"`), `opacity` (0 to 1), `frost` (true or
  false), `border-width` (dp, 0 to 8), `shape` (`"rounded"`, `"none"`, `"capsule"`, `"leaf-left"`, `"leaf-right"`, `"drop-left"` or `"drop-right"`), `corners` (a multiplier like `corners.scale`, 0 to 2) and `padding` (dp
  between the glass's edge and the content, 0 to 24). A stack's look is every tile's in it; a tile inside a stack
  has none of its own. A widget reads its tile's look as `tileOpacity`, `tileFrost`, `borderWidth`, `corners`,
  `tileBackground` and `tileBorder` (see docs/nodes.md).
- `app` is an Android package (`"org.mozilla.firefox"`), an activity with its
  profile when there's more than one (`"com.android.chrome/.Main@10"`),
  `"linux:<desktop id>"`, `"owl:<file>"` for an owl app, `"launcher:store"` for the app store, or `"shortcut:<id>"` for an app's shortcut pinned
  from its long-press menu (leave those as they are: only the launcher knows the id). Adding one pins it;
  removing it takes it off home (it stays installed).
- Each app on home also has an `[[item]]` block after the pages: its `key`, `label`, and what launches it
  (`component`, `profile`, `linux`, `shortcut`). The launcher writes them, so an app stays on home while it
  isn't installed. Version 1 kept them in the launcher's preferences, and a version 1 file is read with those
  until the launcher writes version 2.
- A widget file left out of the file is off home: it stays installed, with its
  values, secrets and storage, and settings › widgets (`launcher("widgets")`)
  lists it to put back. A new file goes on home once, by its `page:`, `order:`
  and `size:`; after that this file alone says whether it's on home. Files of
  version 2 and older kept a widget left out where it was: the launcher reads
  them that way and writes version 3 (mix 2). Moving a widget's file to
  `.removed/` uninstalls it.
- What couldn't be read is in `errors.txt` next to it, and on the phone's home.
  A file that doesn't parse changes nothing, and isn't saved over until it's fixed.

On a foldable, the cover screen has pages of its own, under `[cover]`: the
same tiles, placed for a screen a third as tall. The pages at the top say
what's on home; `[cover]` only says where it goes there. A tile left out of
`[cover]` keeps its place on the cover screen, and without the section the
cover screen starts from the pages at the top, each tile at its own size and
what doesn't fit on to the next page. The launcher writes the section the
first time it's shown on the cover screen; deleting it starts over.

```toml
[cover]
columns = 6

[[cover.page]]
tiles = [
  { widget = "10-today.owl", x = 0, y = 0, w = 3, h = 3 },
  { widget = "20-fetch.owl", x = 3, y = 0, w = 3, h = 3 },
]

[[cover.page]]
tiles = [ { widget = "45-terminal.owl", x = 0, y = 0, w = 6, h = 3 } ]
```

A Fold's unfolded inner screen shows home's pages two side by side. With
`home.unfolded-layout = true` in style.toml it has pages of its own instead,
under `[unfolded]`, the same way as `[cover]`: one wide page whose tiles can
span the hinge, on a grid of `home.unfolded-columns` (12 by default). The first
time it shows, it starts from the pages at the top as it showed them, pages 1
and 2 side by side as its page 1, 3 and 4 as page 2; after that the two go
their own ways.

```toml
[unfolded]
columns = 12

[[unfolded.page]]
tiles = [
  { widget = "10-today.owl", x = 0, y = 0, w = 6, h = 3 },
  { widget = "45-terminal.owl", x = 6, y = 0, w = 6, h = 6 },
]
```

With `home.landscape-layout = true` in style.toml, a screen wider than tall (a phone or tablet on its side)
has pages of its own under `[landscape]`, on a grid of `home.landscape-columns` (9 by default). The first time it
shows, it starts from the pages at the top with their tiles spread over the wider grid; after that the two go
their own ways. A foldable's cover and unfolded screens keep their own sections.

```toml
[landscape]
columns = 9

[[landscape.page]]
tiles = [
  { widget = "10-today.owl", x = 0, y = 0, w = 4, h = 3 },
  { widget = "20-fetch.owl", x = 4, y = 0, w = 5, h = 3 },
]
```

## Temporary tiles (mix 1)

A widget can be on home for a while instead of for good. The owner makes a tile temporary from its edit bar
("Make temporary") or shows a widget that is off home from the widgets list (widgets in the home menu, or settings › widgets), and picks how long: 5 minutes, 30 minutes,
2 hours, or until the widget says it is done. A temporary tile is not in layout.toml. It shows on the page the owner
is on, in the first free space, and nothing else moves; with no free space it is offered with Pin and Dismiss, and
still nothing moves. When its time is up, or the widget calls `launcher("done")`, the tile goes away and the widget
stops running. Its files and saved values stay, and the owner can show it again from settings › widgets. Pin keeps it: it takes its place in
layout.toml, and Undo can take that back. A widget can't make itself temporary, and terminals and faces can't be
temporary.

The time counts phone-on time, sleep included. A reboot, or a clock change of more than two seconds, ends a temporary
tile, because the time the phone was off can't be counted. `launcher("done")` ends only the tile that calls it: a call
from an earlier showing is ignored.

## From scripts

Anything in this system (a script, a cron job, a pacman hook, an agent) can reach a running widget:

```
$ owl-send build.owl set status passing     # sets the state `status`; a value that parses as JSON is JSON
$ owl-send build.owl set info - < info.json   # the value from stdin
$ owl-send build.owl refresh                  # runs its sources now
```

It waits for the launcher's answer and exits 1 if the widget isn't running or has no such
state. Setting a state works like a tap setting it: what reads it redraws, and triggers run.
For data a script writes anyway, a `file(...)` source is the other way: it updates the moment
the file changes.

```owl
widget "build" {
  meta { owl: 4 }
  state status = "unknown" persist
  source log = file("~/.cache/build.log")
  Column {
    Text { text: "build ${status}"; color: status == "passing" ? green : status == "failing" ? red : muted }
    Text { text: last(lines(log)) ?? "no log yet"; style: small; maxLines: 3 }
  }
}
```
