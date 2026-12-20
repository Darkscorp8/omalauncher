#!/usr/bin/env bash
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
PKG=dev.omalauncher

usage() {
  cat >&2 <<'EOF'
scripts/dev.sh: the debug build on a device, in one call each.

  serial                    the device the other commands use, and why
  install [gradle args]     build and install the foss debug build (never uninstalls); it carries the
                            version of the fork's latest release tag, so it installs over that release,
                            and a stamp of the code it was built from (1.22.0-mix.3+1a2b3c4.9f3e)
  version                   the installed version and whether its stamp matches this working tree
  open [activity]           bring the launcher to the front, or start an activity of the debug build
                            (ui.kit.KitPreviewActivity is the kit preview)
  exec '<cmd>' [seconds]    run a guest command (debug build, Linux installed), print its
                            output, exit with its exit code; waits 60 s by default
  shot [name] [options]     screenshot, waits until the screen stops changing (up to 5 s),
                            prints the PNG's path
      --scale N             percent of full size, default 50
      --crop WxH+X+Y        crop first, in full-size pixels
      --now                 don't wait for the screen to settle
      --out DIR             default $DEV_OUT, else ${TMPDIR:-/tmp}/omalauncher-dev
  trace [seconds] [name]    record a Perfetto trace for N seconds (default 10) with the launcher's
                            own sections (frames, JNI calls, widget frames); start the workload when
                            it begins; prints the trace's path
      --out DIR             as for shot
  crashes [--out DIR]       copy the launcher's crash journal (files/crashes, debug build) into
                            DIR/crashes and list it, newest first

The device: $ANDROID_SERIAL if set, else the only one `adb devices` lists. With several,
set ANDROID_SERIAL. Cuttlefish: ~/cuttlefish/README.md.
EOF
  exit 2
}

pick_serial() {
  if [ -n "${ANDROID_SERIAL:-}" ]; then
    echo "$ANDROID_SERIAL"
    return
  fi
  mapfile -t devices < <(adb devices | awk 'NR > 1 && $2 == "device" { print $1 }')
  case ${#devices[@]} in
    1) echo "${devices[0]}" ;;
    0)
      echo "no device in adb devices. Is Cuttlefish running (podcvd fleet)? See ~/cuttlefish/README.md." >&2
      exit 1
      ;;
    *)
      echo "several devices, set ANDROID_SERIAL to one of: ${devices[*]}" >&2
      exit 1
      ;;
  esac
}

remote_quote() {
  printf "'%s'" "${1//\'/\'\\\'\'}"
}

cmd_serial() {
  if [ -n "${ANDROID_SERIAL:-}" ]; then
    echo "$ANDROID_SERIAL (from ANDROID_SERIAL)"
  else
    echo "$(pick_serial) (the only device)"
  fi
}

version_name() {
  sed -n 's/^ *versionName = "\(.*\)"$/\1/p' "$HERE/../app/build.gradle.kts" | head -1
}

version_code() {
  sed -n 's/^ *versionCode = \([0-9]*\)$/\1/p' "$HERE/../app/build.gradle.kts" | head -1
}

release_suffix() {
  local name tag
  name="$(version_name)"
  tag="$(git -C "$HERE/.." tag --list "v$name-*" --sort=-v:refname | head -1)"
  echo "${tag#"v$name-"}"
}

build_version_code() {
  local suffix="$1" base
  base="$(version_code)"
  if [ -n "$suffix" ]; then
    echo $((base * 100 + ${suffix#*.}))
  else
    echo "$base"
  fi
}

tree_stamp() {
  local commit change
  commit="$(git -C "$HERE/.." rev-parse --short=7 HEAD)"
  change="$({ git -C "$HERE/.." diff HEAD; git -C "$HERE/.." ls-files --others --exclude-standard -z | xargs -0 -r git -C "$HERE/.." hash-object --; } | sha1sum | cut -c1-4)"
  if [ -z "$(git -C "$HERE/.." status --porcelain)" ]; then echo "$commit"; else echo "$commit.$change"; fi
}

cmd_install() {
  local serial suffix arg code installed
  serial="$(pick_serial)"
  suffix="$(release_suffix)"
  for arg in "$@"; do
    case "$arg" in
      -PversionSuffix=*) suffix="${arg#-PversionSuffix=}" ;;
    esac
  done
  code="$(build_version_code "$suffix")"
  installed="$(adb -s "$serial" shell dumpsys package $PKG | sed -n 's/^ *versionCode=\([0-9]*\).*/\1/p')"
  installed="${installed%%$'\n'*}"
  if [ -n "$installed" ] && [ "$code" -lt "$installed" ]; then
    echo "refusing to build: versionCode $code is below the installed $installed on $serial, so the install would be a downgrade." >&2
    echo "the build's suffix is ${suffix:-empty, because no tag v$(version_name)-* exists}. Tag the release first (v$(version_name)-<name>.<revision>, e.g. v$(version_name)-mix.1 gives versionCode $(build_version_code mix.1)), then run this again. Nothing was built." >&2
    return 1
  fi
  ANDROID_SERIAL="$serial" "$HERE/../gradlew" -q -p "$HERE/.." ${suffix:+-PversionSuffix=$suffix} "-PbuildStamp=$(tree_stamp)" :app:installFossDebug "$@"
}

cmd_version() {
  local installed stamp
  installed="$(adb -s "$(pick_serial)" shell dumpsys package $PKG | tr -d '\r' | sed -n 's/^ *versionName=//p' | head -1)"
  stamp="$(tree_stamp)"
  echo "installed: $installed"
  echo "tree:      $stamp"
  case "$installed" in
    *"+$stamp") echo "fresh: the installed build is this working tree" ;;
    *+*) echo "stale: the installed build is from other code" ;;
    *) echo "release: the installed build is not a dev build" ;;
  esac
}

cmd_open() {
  adb -s "$(pick_serial)" shell am start -n "$PKG/.${1:-MainActivity}" >/dev/null
}

cmd_exec() {
  [ $# -ge 1 ] || usage
  local command wait="${2:-60}" serial since
  command="sh -c $(remote_quote "$1")"
  serial="$(pick_serial)"
  if ! adb -s "$serial" shell run-as $PKG test -d files/arch/usr 2>/dev/null; then
    echo "Linux isn't installed on $serial (or this isn't a debug build): nothing started" >&2
    return 1
  fi
  since="$(adb -s "$serial" shell "date '+%m-%d %H:%M:%S.000'")"
  adb -s "$serial" shell am start -n $PKG/.MainActivity --es exec "$(remote_quote "$command")" >/dev/null
  COMMAND="$command" SERIAL="$serial" SINCE="$since" WAIT="$wait" python3 -I -c '
import os, re, subprocess, sys, threading
command = os.environ["COMMAND"]
prefix = "[" + command[:24] + "] "
logcat = subprocess.Popen(["adb", "-s", os.environ["SERIAL"], "logcat", "-v", "raw", "-T", os.environ["SINCE"], "-s", "runtime:I"],
                          stdout=subprocess.PIPE, text=True, errors="replace")
deadline = threading.Timer(float(os.environ["WAIT"]), logcat.kill)
deadline.daemon = True
deadline.start()
started = False
code = None
for line in logcat.stdout:
    line = line.rstrip("\n")
    if not started:
        started = line == "launch: " + command
        continue
    if line.startswith(prefix):
        print(line[len(prefix):], flush=True)
    elif line.startswith("exited ") and line.split(": ", 1)[-1].rsplit(", ", 1)[0] == command:
        code = int(re.match(r"exited (-?\d+)", line).group(1)) & 255
        break
logcat.kill()
sys.exit(code if code is not None else 124 if started else 125)
' || {
    code=$?
    case $code in
      124) echo "no exit within ${wait}s; it may still be running (scripts/dev.sh exec '<cmd>' <seconds>)" >&2 ;;
      125) echo "it didn't start within ${wait}s: a release build, Linux not installed, or the device locked" >&2 ;;
    esac
    return $code
  }
}

screen_hash() {
  adb -s "$1" exec-out screencap | md5sum | cut -d' ' -f1
}

cmd_crashes() {
  local out="${DEV_OUT:-${TMPDIR:-/tmp}/omalauncher-dev}"
  while [ $# -gt 0 ]; do
    case "$1" in
      --out) out="$2"; shift 2 ;;
      *) usage ;;
    esac
  done
  mkdir -p "$out"
  rm -rf "$out/crashes"
  adb -s "$(pick_serial)" exec-out run-as $PKG tar -C files -cf - crashes | tar -xf - -C "$out"
  ls -1r "$out/crashes" | grep '\.txt$' | sed "s#^#$out/crashes/#"
}

cmd_shot() {
  local name=shot scale=50 crop="" wait=1 out="${DEV_OUT:-${TMPDIR:-/tmp}/omalauncher-dev}"
  if [ $# -gt 0 ] && [ "${1#--}" = "$1" ]; then
    name="$1"
    shift
  fi
  while [ $# -gt 0 ]; do
    case "$1" in
      --scale) scale="$2"; shift 2 ;;
      --crop) crop="$2"; shift 2 ;;
      --now) wait=0; shift ;;
      --out) out="$2"; shift 2 ;;
      *) usage ;;
    esac
  done
  local serial file previous current tries=0
  serial="$(pick_serial)"
  mkdir -p "$out"
  file="$out/$name.png"
  if [ $wait = 1 ]; then
    previous="$(screen_hash "$serial")"
    while [ $tries -lt 10 ]; do
      sleep 0.5
      current="$(screen_hash "$serial")"
      [ "$current" = "$previous" ] && break
      previous="$current"
      tries=$((tries + 1))
    done
  fi
  adb -s "$serial" exec-out screencap -p >"$file"
  local args=()
  [ -n "$crop" ] && args+=(-crop "$crop" +repage)
  [ "$scale" != 100 ] && args+=(-resize "$scale%")
  if [ ${#args[@]} -gt 0 ]; then
    if command -v magick >/dev/null; then
      magick "$file" "${args[@]}" "$file"
    else
      echo "ImageMagick (magick) isn't installed: full size, uncropped" >&2
    fi
  fi
  echo "$file"
}

cmd_trace() {
  local seconds=10 name=trace out="${DEV_OUT:-${TMPDIR:-/tmp}/omalauncher-dev}" serial remote
  if [ $# -gt 0 ] && [ "${1#--}" = "$1" ]; then
    seconds="$1"
    shift
  fi
  if [ $# -gt 0 ] && [ "${1#--}" = "$1" ]; then
    name="$1"
    shift
  fi
  while [ $# -gt 0 ]; do
    case "$1" in
      --out) out="$2"; shift 2 ;;
      *) usage ;;
    esac
  done
  serial="$(pick_serial)"
  remote="/data/misc/perfetto-traces/$name.perfetto-trace"
  mkdir -p "$out"
  echo "recording $seconds s from $serial: start the workload now" >&2
  {
    cat <<CONFIG
duration_ms: $((seconds * 1000))
buffers {
  size_kb: 65536
  fill_policy: RING_BUFFER
}
data_sources {
  config {
    name: "linux.ftrace"
    ftrace_config {
      atrace_apps: "$PKG"
      atrace_categories: "gfx"
      atrace_categories: "view"
      atrace_categories: "sched"
      atrace_categories: "freq"
      atrace_categories: "input"
      atrace_categories: "am"
      atrace_categories: "wm"
      ftrace_events: "sched/sched_switch"
      ftrace_events: "sched/sched_wakeup"
    }
  }
}
data_sources {
  config {
    name: "linux.process_stats"
  }
}
CONFIG
  } | adb -s "$serial" shell perfetto --txt -c - -o "$remote"
  adb -s "$serial" pull "$remote" "$out/$name.perfetto-trace" >/dev/null
  adb -s "$serial" shell rm -f "$remote"
  echo "$out/$name.perfetto-trace"
}

[ $# -ge 1 ] || usage
sub="$1"
shift
case "$sub" in
  serial) cmd_serial ;;
  install) cmd_install "$@" ;;
  version) cmd_version ;;
  open) cmd_open "$@" ;;
  exec) cmd_exec "$@" ;;
  shot) cmd_shot "$@" ;;
  trace) cmd_trace "$@" ;;
  crashes) cmd_crashes "$@" ;;
  *) usage ;;
esac
