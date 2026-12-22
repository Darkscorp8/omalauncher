#!/bin/bash
# omalauncher: the phone's location, calendar, AirPods, battery, sensors and steps as JSON,
# notifications and Android's share sheet, the phone folders the user let
# Linux reach, and the screen, for agents and scripts (see PhoneBridge.kt). Only what the launcher was already allowed; nothing here
# asks for a permission. Drops a request into the launcher's inbox and waits.
# /usr/local/bin/phone, its name until 0.20, runs this too.
set -u
inbox=${OMALAUNCHER_INBOX:-/run/user/0/phone}

usage() {
  local out=2 code=2
  [ "${1-}" = help ] && out=1 code=0
  cat >&$out <<USAGE
usage: omalauncher location       {lat, lon, accuracy (metres), time}, approximate
       omalauncher calendar [days]
                                  the events still to come from today on, 14 days
                                  unless given: [{id, eventId, title, start, end,
                                  allDay, calendar, color, location}]
       omalauncher airpods        the connected AirPods: batteries, mode, settings
       omalauncher airpods <control> [value]
                                  off, anc, transparency, adaptive, next;
                                  conversation, oneBud, earDetection [on|off];
                                  adaptiveLevel <0-100>
       omalauncher battery        {level, charging, status, plugged, saver,
                                  temp, voltage, health, technology, cycles}
       omalauncher environment    {pressure (hPa), altitude (m, from the
                                  pressure), light (lux), temp (°C), humidity
                                  (%)}, null where the phone has no such sensor
       omalauncher steps          {today, since}: the steps walked today, counted
                                  from since, in Unix seconds (midnight, or when
                                  the launcher started counting that day)
       omalauncher capabilities [name...]
                                  what the phone can do now, asked without
                                  starting anything: {version, capabilities:
                                  {name: {state, reason}}}; state is available,
                                  unsupported, disabled, blocked or unknown.
                                  Names: linux, gpu, speech, display.external,
                                  airpods, location, calendar, calls, sms,
                                  system.actions; all when none is given
       omalauncher apps           the apps on the phone: [{name, package}]
       omalauncher apps <package> what one takes from other apps: {name, package,
                                  takes: [search, share, process-text,
                                  web-search, play], links: [{schemes, hosts,
                                  paths}]}
       omalauncher apps <link>    the apps that open a link: [{name, package}]
       omalauncher notify <title> [text]
                                  a notification on the phone (tapped, it opens
                                  the home screen); prints nothing
       omalauncher share <file>...
                                  Android's share sheet for the files, for the
                                  user to pick an app; prints nothing
       omalauncher folders        the phone folders you can reach: [{name}]; the
                                  user adds them in the launcher's settings
                                  (permissions)
       omalauncher ls [folder[/path]]
                                  what's in one: [{name, dir, size, modified}]
       omalauncher get [--replace] [--was=<mtime>] <folder/path>... <dest>
                                  copies phone files or folders into Linux, as
                                  cp -r does; prints {written, kept}
       omalauncher put [--replace] [--was=<mtime>] <file>... <folder[/path]>
                                  copies Linux files or folders into a phone
                                  folder, as cp -r does; prints {written, kept}
       omalauncher pick [dir]     Android's file picker, for the user to choose
                                  files from anywhere on the phone (Download
                                  too); copies them into dir (~/Downloads) and
                                  prints their paths
       omalauncher devices        the connected devices (other phones, Omarchy
                                  computers), both ways: [{id, name, follows,
                                  theme, background, widgets}]; follows is "this
                                  phone" or "it". widgets: the synced ones
       omalauncher devices sync <device> theme|background on|off
       omalauncher devices sync <device> widget <name> on|off
                                  what syncs with one (by name or id); prints
                                  the list again
       omalauncher devices disconnect <device>
       omalauncher devices connect
                                  shows a code on the phone's screen for the
                                  user to scan with the other device, which asks
                                  them; the user confirms there, not you
       omalauncher screen         what's on the screen now: {app, label, width,
                                  height, keyboard, nodes: [{id, role, text,
                                  desc, label, state, res, bounds: [left, top,
                                  right, bottom], click, edit, scroll, checked,
                                  selected, focused, disabled, range: [min, max,
                                  now]}]}, a line per node; label is what a
                                  field is called, text what's in it; cut: true
                                  when there was more than it lists
       omalauncher screen shot [file]
                                  a PNG of the screen (in /tmp unless given):
                                  {path, width, height}
       omalauncher screen open <app|link>
                                  starts an Android or Linux app by its name,
                                  package or id, or opens a link (https:, tel:, geo:, mailto:...)
       omalauncher screen tap <id> | <x> <y> | <text> | text <text>
                                  taps a node of the last \`omalauncher screen\`,
                                  a point in pixels, or the node with that text;
                                  a number alone is an id, so a button that says
                                  7 is: tap text 7
       omalauncher screen hold <id> | <x> <y> | <text> | text <text>
                                  the same, held down (a long press)
       omalauncher screen scroll up|down|left|right [id]
                                  scrolls the list a node is in, or the
                                  screen's biggest (down shows what's below)
       omalauncher screen scroll to <text>
                                  until a node says it, down to the list's end
                                  and then up: prints that node
       omalauncher screen swipe <x1> <y1> <x2> <y2> [ms]
                                  a finger from one point to the other
                                  (300 ms unless given)
       omalauncher screen zoom in|out [<x> <y>]
                                  two fingers around a point, or the middle of
                                  the screen
       omalauncher screen set <id> | <text> <value>
                                  moves a slider (a node with a range)
       omalauncher screen type [<id> | <label>] <text>
                                  types at the cursor of the field with the
                                  focus, or the one named, like the keyboard
       omalauncher screen fill [<id> | <label>] <text>
                                  replaces that field's whole text
       omalauncher screen key <key>
                                  enter, tab, backspace, delete, escape, space,
                                  up, down, left, right, home, end, pageup,
                                  pagedown, selectall, copy, cut or paste in
                                  that field (enter needs Android 11, the
                                  others 13)
       omalauncher screen wait <text> [seconds]
                                  until a node with that text shows (10 s
                                  unless given): prints that node
       omalauncher screen back | home | recents
                                  Android's back, home and recent apps
       omalauncher screen notifications | quick
                                  pulls down the notifications or the quick
                                  settings; back closes them
                                  acting in an app (tap, hold, scroll, swipe,
                                  zoom, set, type, fill, key) asks the user once for each
                                  app; all of screen needs the launcher from
                                  GitHub or F-Droid, with "screen lock and
                                  agents" on in its settings (permissions).
                                  Each prints nothing once the screen has
                                  settled
       omalauncher-sync call <request>...
                                  a request to a device this phone follows, as
                                  JSON (omalauncher-sync --help lists them)
       omalauncher task list|show <id>|watch [id] [s]|stop <id>
                                  running and recent launcher tasks
       omalauncher job list|add <id> <agent> <schedule> <prompt>|run <id>|pause <id>|resume <id>|rm <id>|logs <id>
                                  scheduled and background agent jobs
       omalauncher ask <question> [--options=a,b]
                                  ask the user on the phone and print their answer
       omalauncher mcp            stdio MCP server for agents (tools/list, tools/call)
       omalauncher version        {version, versionCode, commands}

Words that start with - are kept for options; put -- before one meant as
a title, text or file (omalauncher notify -- "-5 degrees out").
/sdcard holds only files Linux put there itself (any in Download and
Documents); the rest of the phone's files are reached through the folders.
get and put never overwrite by default: a file already there is an error that
names it. --replace writes over it, a folder's files one by one (the others in
the folder stay). --was=<mtime> (Unix seconds, as ls shows them) replaces one
file only while it still has that time, into Linux only. Their JSON is
{written: [paths], kept: [{path, why}]}; why is cant_carry (a link or pipe
inside a phone folder, which can't hold it) or changed (it changed while it was
copied, so it was not written).
Times are Unix seconds. Prints JSON and exits 0, or says why not on stderr:
  1  nothing to say (no fix yet, no AirPods connected, no such file...)
  2  wrong arguments
  3  the launcher isn't allowed it: a widget showing it asks, or Android's
     settings for the app (notifications: the launcher's settings, permissions;
     a phone folder: the launcher's settings, permissions); or the user said no
  4  the launcher isn't running or didn't answer
USAGE
  exit $code
}

# The launcher doesn't know where this runs: Linux paths go to it as absolute ones.
absolute() {
  case $1 in
    /*) printf '%s' "$1" ;;
    *) printf '%s' "$PWD/$1" ;;
  esac
}

[ $# -ge 1 ] || usage
case $1 in
  -h | --help | help) usage help ;;
  --version) set -- version ;;
esac
# No command has options yet: one given is refused, so adding some later breaks no script.
cmd=$1
shift
opts=()
words=()
while [ $# -gt 0 ]; do
  case $1 in
    --)
      shift
      words+=("$@")
      break
      ;;
    -h | --help) usage help ;;
    --replace | --was=*)
      case $cmd in
        get | put) ;;
        *)
          echo "omalauncher: $cmd has no option $1" >&2
          exit 2
          ;;
      esac
      if [ "${1#--was=}" != "$1" ]; then
        case ${1#--was=} in
          '' | *[!0-9]*)
            echo "omalauncher: --was=<mtime> takes Unix seconds, as ls shows them" >&2
            exit 2
            ;;
        esac
      fi
      opts+=("$1")
      ;;
    --options=*)
      case $cmd in
        ask) ;;
        *)
          echo "omalauncher: $cmd has no option $1" >&2
          exit 2
          ;;
      esac
      opts+=("$1")
      ;;
    --options)
      case $cmd in
        ask) ;;
        *)
          echo "omalauncher: $cmd has no option $1" >&2
          exit 2
          ;;
      esac
      [ $# -ge 2 ] || usage
      opts+=("--options=$2")
      shift
      ;;
    -?*)
      echo "omalauncher: $cmd has no option $1 (put -- before a word that starts with -)" >&2
      exit 2
      ;;
    *) words+=("$1") ;;
  esac
  shift
done
set -- "$cmd" ${words[@]+"${words[@]}"}
case $1 in
  location | battery | environment | steps | version | folders) [ $# -eq 1 ] || usage ;;
  capabilities) ;;
  apps | ls) [ $# -le 2 ] || usage ;;
  calendar) [ $# -le 2 ] || usage ;;
  airpods) [ $# -le 3 ] || usage ;;
  notify) [ $# -ge 2 ] && [ $# -le 3 ] && [ -n "$2" ] || usage ;;
  share)
    [ $# -ge 2 ] || usage
    args=(share)
    for f in "${@:2}"; do
      if [ ! -f "$f" ]; then
        echo "omalauncher: share: $f isn't a file" >&2
        exit 2
      fi
      args+=("$(absolute "$f")")
    done
    set -- "${args[@]}"
    ;;
  get)
    [ $# -ge 3 ] || usage
    set -- get ${opts[@]+"${opts[@]}"} -- "${@:2:$#-2}" "$(absolute "${!#}")"
    ;;
  put)
    [ $# -ge 3 ] || usage
    args=(put ${opts[@]+"${opts[@]}"} --)
    for f in "${@:2:$#-2}"; do
      if [ ! -e "$f" ]; then
        echo "omalauncher: put: no $f" >&2
        exit 2
      fi
      args+=("$(absolute "$f")")
    done
    set -- "${args[@]}" "${!#}"
    ;;
  pick)
    [ $# -le 2 ] || usage
    [ $# -eq 1 ] || set -- pick "$(absolute "$2")"
    ;;
  devices) [ $# -le 5 ] || usage ;;
  task) [ $# -ge 2 ] && [ $# -le 4 ] || usage ;;
  job) [ $# -ge 2 ] || usage ;;
  ask)
    [ $# -ge 2 ] || usage
    set -- ask ${opts[@]+"${opts[@]}"} -- "${@:2}"
    ;;
  mcp)
    if [ $# -eq 1 ]; then
      exec python3 -c '
import json, subprocess, sys
for line in sys.stdin:
    line = line.strip()
    if not line:
        continue
    req = json.loads(line)
    rid = req.get("id")
    method = req.get("method")
    if method == "initialize":
        res = {"protocolVersion": "2024-11-05", "capabilities": {"tools": {}}, "serverInfo": {"name": "omalauncher", "version": "1.0"}}
        print(json.dumps({"jsonrpc": "2.0", "id": rid, "result": res}), flush=True)
    elif method == "tools/list":
        out = subprocess.check_output(["omalauncher", "mcp", "tools"], text=True)
        tools = [{"name": t["name"], "description": t["description"], "inputSchema": {"type": "object"}} for t in json.loads(out)]
        print(json.dumps({"jsonrpc": "2.0", "id": rid, "result": {"tools": tools}}), flush=True)
    elif method == "tools/call":
        p = req.get("params") or {}
        name = p.get("name", "")
        args = json.dumps(p.get("arguments") or {})
        proc = subprocess.run(["omalauncher", "mcp", "call", name, args], capture_output=True, text=True)
        if proc.returncode == 0:
            res = {"content": [{"type": "text", "text": proc.stdout.strip()}]}
        else:
            res = {"isError": True, "content": [{"type": "text", "text": proc.stderr.strip() or proc.stdout.strip()}]}
        print(json.dumps({"jsonrpc": "2.0", "id": rid, "result": res}), flush=True)
    elif rid is not None:
        print(json.dumps({"jsonrpc": "2.0", "id": rid, "error": {"code": -32601, "message": "method not found"}}), flush=True)
'
    fi
    ;;
  screen)
    [ "${2-}" != shot ] || [ $# -ne 3 ] || set -- screen shot "$(absolute "$3")"
    ;;
  # A linked computer's request, from omalauncher-link (ComputerLink.kt); not for agents, so not in the usage.
  link) [ $# -ge 3 ] || usage ;;
  *) usage ;;
esac
if [ ! -d "$inbox" ]; then
  echo "omalauncher: the launcher isn't listening; is it running?" >&2
  exit 4
fi

# bash's own sleep and rm, where it has them, rather than starting them as
# programs: each start is slow under proot.
fast=
enable -f /usr/lib/bash/sleep sleep 2>/dev/null && fast=1
enable -f /usr/lib/bash/rm rm 2>/dev/null

id="${EPOCHREALTIME/./}-$$"
# Each ended by a NUL: a notification's text can span lines. Written in place, not
# moved there: the launcher reads it once it's closed.
printf '%s\0' "$@" >"$inbox/$id.req"

# The launcher acks each request at once, and keeps <id>.wait stamped while it waits for the user: that wait has no
# limit, but a launcher that stops stamping is gone. Any other answer is due within two minutes of the ack.
quiet_ms=${OMALAUNCHER_QUIET_MS:-120000}
stale_ms=${OMALAUNCHER_STALE_MS:-60000}
acked=
quiet=0
ms=0
while :; do
  if [ -f "$inbox/$id.done" ]; then
    reply=
    IFS= read -r -d '' reply <"$inbox/$id.done"
    reply=${reply%$'\n'}
    rm -f "$inbox/$id.done" "$inbox/$id.ack"
    case ${reply%%$'\n'*} in
      ok)
        [ "$reply" = ok ] || printf '%s\n' "${reply#*$'\n'}"
        exit 0
        ;;
      usage:*) code=2 ;;
      denied:*) code=3 ;;
      *) code=1 ;;
    esac
    echo "omalauncher: ${reply#*: }" >&2
    exit $code
  fi
  if [ -z "$acked" ] && [ -f "$inbox/$id.ack" ]; then
    acked=$ms
    quiet=$ms
  fi
  if [ -z "$acked" ] && ((ms >= 5000)); then
    rm -f "$inbox/$id.req"
    echo "omalauncher: the launcher didn't take the request; is it running?" >&2
    exit 4
  fi
  if { read -r beat <"$inbox/$id.wait"; } 2>/dev/null; then
    if ((${EPOCHREALTIME/./} / 1000 - beat > stale_ms)); then
      rm -f "$inbox/$id.ack"
      echo "omalauncher: the launcher stopped while it waited for you" >&2
      exit 4
    fi
    quiet=$ms
  elif [ -n "$acked" ] && ((ms - quiet >= quiet_ms)); then
    rm -f "$inbox/$id.ack"
    echo "omalauncher: the launcher took the request but didn't answer" >&2
    exit 4
  fi
  if [ -n "$fast" ] && ((ms < 500)); then
    sleep 0.01
    ((ms += 10))
  else
    sleep 0.1
    ((ms += 100))
  fi
done
