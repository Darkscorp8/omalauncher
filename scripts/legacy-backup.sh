#!/bin/sh
set -u
umask 077

usage() {
  cat <<'USAGE'
usage: sh legacy-backup.sh [--encrypt | --passphrase-file FILE] [--include-build] [--name NAME]
  Writes a .omabackup of the launcher and its Linux home, run in the old
  app's terminal. Without --encrypt the Linux home and the agents' logins are
  left out: they only go into an encrypted backup.
  --encrypt             ask for a passphrase twice, then include the Linux home
                        except caches, build tools and outputs, old backups and
                        agent runtime files. Agent settings and logins are kept.
  --passphrase-file F   read the passphrase from file F (implies --encrypt)
  --include-build       also keep Gradle caches, build outputs and SDKs (encrypted only)
  --name NAME           the file name without .omabackup (default omalauncher-<time>)
USAGE
}

die() {
  printf 'legacy-backup: %s\n' "$*" >&2
  exit 1
}

encrypt=
include_build=
passfile=
name=
while [ $# -gt 0 ]; do
  case $1 in
    --encrypt) encrypt=1 ;;
    --include-build) include_build=1 ;;
    --passphrase-file)
      [ $# -ge 2 ] || die "--passphrase-file needs a file name"
      encrypt=1
      passfile=$2
      shift
      ;;
    --name)
      [ $# -ge 2 ] || die "--name needs a name"
      name=$2
      shift
      ;;
    -h | --help)
      usage
      exit 0
      ;;
    *)
      usage >&2
      die "no option $1"
      ;;
  esac
  shift
done

[ -z "$include_build" ] || [ -n "$encrypt" ] || die "--include-build requires encryption"

[ -n "$name" ] || name=omalauncher-$(date +%Y%m%d-%H%M%S)
case $name in
  .* | *[!A-Za-z0-9._-]*) die "the name $name may use letters, digits, dot, dash and underscore, and must not start with a dot" ;;
esac

missing=
for tool in sh tar gzip sha256sum find sed sort cut cp cmp diff du df mktemp date grep wc head tail cat mv rm mkdir; do
  command -v "$tool" >/dev/null 2>&1 || missing="$missing $tool"
done
[ -z "$missing" ] || die "this guest lacks:$missing (Arch packages: bash, tar, gzip, coreutils, diffutils, findutils, sed, grep)"

work=$(mktemp -d "${TMPDIR:-/tmp}/omabackup.XXXXXX") || die "cannot make a working folder in ${TMPDIR:-/tmp}"
trap '{ stty echo </dev/tty; } 2>/dev/null; rm -rf "$work"' EXIT
trap 'exit 1' HUP INT TERM

lost_file=$work/lost
notes_file=$work/notes
sections_file=$work/sections
: >"$lost_file"
: >"$notes_file"
: >"$sections_file"
stage=$work/stage
home=${HOME:?HOME is not set}
cfg=$home/.config/omalauncher
omarchy_cfg=$home/.config/omarchy
omarchy_data=$home/.local/share/omarchy

note() {
  printf '%s\n' "$*" >>"$notes_file"
  printf '%s\n' "$*"
}

lose() {
  printf '%s\n' "$*" >>"$lost_file"
  printf 'not in this backup: %s\n' "$*"
}

mark() {
  printf '%s\n' "$1" >>"$sections_file"
}

printf 'OMAB\001\000' >"$work/plain.header"

cat >"$work/crypt.py" <<'PY'
import hashlib
import os
import struct
import sys

try:
    from cryptography.exceptions import InvalidTag
    from cryptography.hazmat.primitives.ciphers.aead import AESGCM
except ImportError:
    InvalidTag = AESGCM = None

MAGIC = b"OMAB"
ENVELOPE = 1
PASSPHRASE = 1
SALT_BYTES = 16
ITERATIONS = 600000
MAX_ITERATIONS = 10000000
CHUNK = 64 * 1024
TAG = 16


def fail(message):
    sys.stderr.write("legacy-backup: " + message + "\n")
    sys.exit(1)


def nonce(index, last):
    return struct.pack(">Q", index) + b"\x00\x00\x00" + (b"\x01" if last else b"\x00")


def read_passphrase(path):
    with open(path, "rb") as f:
        data = f.read()
    if data.endswith(b"\n"):
        data = data[:-1]
    if not data:
        fail("the passphrase is empty")
    return data


def encrypt(source, target, passphrase):
    salt = os.urandom(SALT_BYTES)
    header = MAGIC + bytes([ENVELOPE, PASSPHRASE]) + salt + struct.pack(">i", ITERATIONS)
    aead = AESGCM(hashlib.pbkdf2_hmac("sha256", passphrase, salt, ITERATIONS, 32))
    target.write(header)
    index = 0
    current = source.read(CHUNK)
    while True:
        following = source.read(CHUNK)
        last = not following
        target.write(aead.encrypt(nonce(index, last), current, header))
        index += 1
        if last:
            return
        current = following


def decrypt(source, target, passphrase):
    head = source.read(6)
    if len(head) < 6 or head[:4] != MAGIC or head[4] != ENVELOPE or head[5] != PASSPHRASE:
        fail("this is not an encrypted omalauncher backup")
    salt = source.read(SALT_BYTES)
    raw = source.read(4)
    if len(salt) != SALT_BYTES or len(raw) != 4:
        fail("the backup is too short")
    iterations = struct.unpack(">i", raw)[0]
    if not 1 <= iterations <= MAX_ITERATIONS:
        fail("the key setup count %d is out of range" % iterations)
    header = head + salt + raw
    aead = AESGCM(hashlib.pbkdf2_hmac("sha256", passphrase, salt, iterations, 32))
    current = source.read(CHUNK + TAG)
    index = 0
    while True:
        following = source.read(CHUNK + TAG)
        last = not following
        if not last and len(current) != CHUNK + TAG:
            fail("a part of the backup is cut short")
        try:
            target.write(aead.decrypt(nonce(index, last), current, header))
        except InvalidTag:
            if index == 0:
                fail("the passphrase is wrong, or the backup is damaged")
            fail("part %d of the backup does not authenticate" % index)
        index += 1
        if last:
            return
        current = following


def main():
    if AESGCM is None:
        fail("python3 has no cryptography module (AES-GCM); on Arch: pacman -S python python-cryptography")
    if sys.argv[1:] == ["check"]:
        return
    if len(sys.argv) != 3 or sys.argv[1] not in ("enc", "dec"):
        fail("usage: crypt.py enc|dec PASSFILE")
    passphrase = read_passphrase(sys.argv[2])
    if sys.argv[1] == "enc":
        encrypt(sys.stdin.buffer, sys.stdout.buffer, passphrase)
    else:
        decrypt(sys.stdin.buffer, sys.stdout.buffer, passphrase)
    sys.stdout.buffer.flush()


main()
PY

if [ -n "$encrypt" ]; then
  python3 "$work/crypt.py" check >/dev/null 2>&1 ||
    die "encrypting needs python3 with the cryptography module (AES-GCM); on Arch: pacman -S python python-cryptography. Nothing was written."
  if [ -n "$passfile" ]; then
    [ -r "$passfile" ] || die "cannot read the passphrase file $passfile"
  else
    [ -r /dev/tty ] || die "encrypting needs a terminal to type the passphrase in, or --passphrase-file FILE"
    printf 'Passphrase for the backup: ' >/dev/tty
    stty -echo </dev/tty || die "cannot turn off the echo to type the passphrase"
    IFS= read -r first </dev/tty
    printf '\nRepeat it: ' >/dev/tty
    IFS= read -r second </dev/tty
    stty echo </dev/tty
    printf '\n' >/dev/tty
    [ -n "$first" ] && [ "$first" = "$second" ] || die "the passphrases are empty or differ"
    printf '%s\n' "$first" >"$work/passphrase"
    passfile=$work/passphrase
  fi
fi

if command -v omalauncher >/dev/null 2>&1; then
  version_text=$(omalauncher version 2>&1)
  version_status=$?
else
  version_text=
  version_status=127
fi
version_code=$(printf '%s\n' "$version_text" | sed -n 's/.*"versionCode":\([0-9][0-9]*\).*/\1/p')
version_name=$(printf '%s\n' "$version_text" | sed -n 's/.*"version":"\([^"]*\)".*/\1/p')
if [ -n "$version_code" ]; then
  note "launcher $version_name, versionCode $version_code"
else
  note "launcher version unknown (exit $version_status): $(printf '%s\n' "$version_text" | sed -n 1p)"
fi

folders=
if [ -n "$version_code" ]; then
  folders=$(omalauncher folders 2>/dev/null | grep -o '"name":"[^"]*"' | sed 's/^"name":"//; s/"$//')
fi
printf '%s\n' "$folders" | while IFS= read -r folder; do
  [ -n "$folder" ] && note "phone folder granted to the launcher: $folder (not in the backup: grant it again after the restore)"
done

note "Linux: this shell runs in the guest, home $home"

take() {
  [ -d "$1" ] || return 0
  cp -al "$1" "$stage/$2" || die "cannot hard-link $1 into the working folder (it must be on the same filesystem as the home)"
  mark "$3"
}

prune() {
  [ -e "$stage/$1" ] || [ -L "$stage/$1" ] || return 0
  rm -rf "$stage/$1" || die "cannot remove $1 from the working copy"
  [ -z "$2" ] || lose "$2: rebuilt by the launcher or Linux setup ($1)"
}

unseen() {
  for id in "$@"; do
    lose "$id: the launcher keeps it where Linux cannot see it, so it is unknown and left out"
  done
}

device_bound() {
  for id in "$@"; do
    lose "$id: stays on this phone (device-bound), so it is not carried"
  done
}

snapshot() {
  (cd "$stage" && find launcher guest -type f -printf '%p %s %T@\n') >"$work/stat.raw" || die "cannot read the files to check them"
  sort "$work/stat.raw"
}

mkdir -p "$stage/launcher" "$stage/guest" || die "cannot make the working folder"

take "$cfg/home" launcher/home home-layout
take "$cfg/style" launcher/style style
prune launcher/style/defaults.toml style-defaults
take "$cfg/widgets" launcher/widgets widgets
for cache in .errors .check .inbox .preview .review .removed; do
  prune "launcher/widgets/$cache" widget-caches
done
take "$omarchy_cfg/themes" launcher/themes themes
take "$omarchy_cfg/backgrounds" launcher/backgrounds backgrounds
[ -e "$omarchy_data" ] && lose "omarchy-release: rebuilt by the launcher or Linux setup ($omarchy_data)"

unseen launcher-managed voice-settings voice phone-links prefs-links prefs-launcher prefs-widget-grid prefs-shortcuts prefs-themes prefs-modes prefs-editor prefs-announcements prefs-speech
device_bound widget-secrets setup-records guest-host-key voip-calls prefs-calls prefs-assistant prefs-permissions

widgets_read=0
if command -v omalauncher >/dev/null 2>&1; then
  for owl in "$cfg"/widgets/*.owl; do
    [ -f "$owl" ] || continue
    owl_name=${owl##*/}
    answer=$(omalauncher link state self get "$owl_name" 2>"$work/link.err")
    code=$?
    reason=
    if [ $code -ne 0 ]; then
      reason=$(sed -n 1p "$work/link.err")
      [ -n "$reason" ] || reason="exit $code"
    else
      case $answer in
        '{"savedAt"'*)
          mkdir -p "$stage/launcher/widget-state"
          printf '{"v":1,%s\n' "${answer#?}" >"$stage/launcher/widget-state/$owl_name.json"
          mark widget-values
          widgets_read=$((widgets_read + 1))
          ;;
        *) reason="the launcher's answer was not a widget state" ;;
      esac
    fi
    [ -z "$reason" ] || lose "widget-values: $owl_name unknown ($reason)"
  done
  note "widget states read through the launcher: $widgets_read"
else
  lose "widget-values: unknown, this guest has no omalauncher command"
fi

if [ -n "$encrypt" ]; then
  python3 - "$home" "$stage/guest/home" "$work" "$passfile" "$include_build" >"$work/skipped" <<'PY' || die "could not snapshot the Linux home"
import json
import os
import re
import shutil
import sqlite3
import stat
import sys
import time
from contextlib import closing
from pathlib import Path

home, target, work, password = (Path(p).resolve() for p in sys.argv[1:5])
include_build = bool(sys.argv[5])
secret = password.stat()
separate = {
    ".config/omalauncher/widgets", ".config/omalauncher/style", ".config/omalauncher/home",
    ".config/omarchy/themes", ".config/omarchy/backgrounds", ".local/share/omarchy",
}
caches = {".cache", ".npm", ".local/share/mise", ".local/bin/mise"}
build_tools = {
    ".android/cache",
    ".gradle/caches", ".gradle/wrapper/dists", ".gradle/daemon", ".gradle/native",
    ".gradle/.tmp", ".gradle/workers", ".gradle/kotlin-profile",
    ".local/share/apk-maker/sdk", ".local/share/omalauncher-build/sdk",
}
runtime = {
    ".local/state/omarchy", ".local/state/omalauncher/sync",
    ".codex/.tmp", ".codex/tmp", ".codex/cache", ".codex/log", ".codex/logs", ".codex/models_cache.json",
    ".codex/plugins/cache", ".codex/plugins/.remote-plugin-install-staging",
    ".codex/shell_snapshots", ".codex/thread-writer-locks", ".codex/tui-thread-reference-capabilities",
    ".local/share/opencode/log", ".local/state/opencode/locks", ".local/state/opencode/pty",
    ".claude/debug", ".claude/shell-snapshots", ".claude/telemetry",
}
agents = {".codex", ".local/share/opencode"}
skipped = set()


def omission(path, rel, gradle):
    if path == work or rel in separate:
        return ""
    if path == password or rel == ".omabackup-pass":
        return "guest-state: backup passphrase file"
    if rel == "omalauncher-backup" or path.name.endswith(".omabackup"):
        return "guest-state: previous backups"
    if rel in caches:
        return "guest-caches: rebuilt by Linux setup (" + rel + ")"
    if not include_build:
        if rel in build_tools or re.fullmatch(r"\.local/share/omalauncher-build/(jdk-\d.*|zig-aarch64-linux-\d.*)", rel):
            return "guest-caches: build tools or cache (" + rel + ")"
        if gradle and path.name in {"build", ".gradle", ".kotlin", ".cxx"} and path.is_dir():
            return "guest-caches: generated Gradle and Android build directories"
    if path.parent.parts[-3:] == (".git", "objects", "pack") and path.name.startswith("tmp_pack_"):
        return "guest-caches: unfinished Git downloads"
    if rel in runtime or re.fullmatch(r"\.codex/(logs(_\d+)?\.sqlite(-wal|-shm|-journal)?|[^/]+\.lock)", rel):
        return "guest-state: temporary agent and launcher files, caches and logs"
    if path.parent.relative_to(home).as_posix() in agents and re.search(r"\.(sqlite|db)-(wal|shm|journal)$", path.name):
        return ""
    return None


def database_copy(src, dst):
    deadline = time.monotonic() + 30

    def progress(status, remaining, total):
        if status != sqlite3.SQLITE_DONE and time.monotonic() > deadline:
            raise TimeoutError(f"database stayed busy: {src}")

    with closing(sqlite3.connect(src.as_uri() + "?mode=ro", uri=True)) as db, closing(sqlite3.connect(dst)) as out:
        db.backup(out, pages=256, progress=progress)
        out.execute("PRAGMA journal_mode=DELETE")
    shutil.copymode(src, dst)


def history_copy(src, dst):
    with src.open("rb") as source, dst.open("xb") as out:
        remaining = os.fstat(source.fileno()).st_size
        while remaining:
            line = source.readline(remaining)
            if not line:
                raise OSError(f"{src} shrank while it was copied")
            if not line.endswith(b"\n"):
                try:
                    json.loads(line)
                except ValueError:
                    skipped.add("guest-state: unfinished last agent history record")
                    break
            out.write(line)
            remaining -= len(line)
    shutil.copystat(src, dst)


def snapshot(folder, dest):
    dest.mkdir()
    names = os.listdir(folder)
    gradle = any(n in names for n in ("build.gradle", "build.gradle.kts", "settings.gradle", "settings.gradle.kts"))
    for name in names:
        src, dst = folder / name, dest / name
        rel = src.relative_to(home).as_posix()
        reason = omission(src, rel, gradle)
        if reason is not None:
            if reason:
                skipped.add(reason)
            continue
        before = src.lstat()
        if os.path.samestat(before, secret):
            skipped.add("guest-state: backup passphrase file")
        elif stat.S_ISLNK(before.st_mode):
            dst.symlink_to(os.readlink(src))
        elif stat.S_ISDIR(before.st_mode):
            snapshot(src, dst)
        elif not stat.S_ISREG(before.st_mode):
            skipped.add("guest-state: sockets, pipes and device files")
        elif folder.relative_to(home).as_posix() in agents and src.suffix in (".sqlite", ".db"):
            database_copy(src, dst)
        elif rel.startswith((".codex/", ".claude/", ".local/state/opencode/")) and src.suffix == ".jsonl":
            history_copy(src, dst)
        else:
            shutil.copy2(src, dst)
            after = src.stat()
            if not os.path.samestat(before, after) or (before.st_size, before.st_mtime_ns) != (after.st_size, after.st_mtime_ns):
                raise OSError(f"{src} changed while it was copied")
    shutil.copystat(folder, dest)


snapshot(home, target)
for item in sorted(skipped):
    sys.stdout.buffer.write((item + "\n").encode("utf-8"))
PY
  while IFS= read -r reason; do lose "$reason"; done <"$work/skipped"
  mark guest-home
elif [ -d "$home" ]; then
  lose "guest-home: the Linux home and the agents' logins need a passphrase to be included (run with --encrypt)"
fi
lose "guest-system: rebuilt by Linux setup (only the package lists are carried)"

packages() {
  if ! command -v pacman >/dev/null 2>&1; then
    lose "guest-packages: unknown (this guest has no pacman)"
    return 0
  fi
  mkdir -p "$stage/guest/system-layer"
  pacman "$2" >"$work/$1" 2>/dev/null
  code=$?
  if [ $code -eq 0 ] || { [ $code -eq 1 ] && [ ! -s "$work/$1" ]; }; then
    mv "$work/$1" "$stage/guest/system-layer/$1"
    mark guest-packages
  else
    lose "guest-packages: unknown (pacman $2 exited $code)"
  fi
}
packages pacman-native.txt -Qqen
packages pacman-foreign.txt -Qqem

specials=$(find "$stage/launcher" "$stage/guest" \( -type p -o -type s -o -type b -o -type c \) | wc -l)
find "$stage/launcher" "$stage/guest" \( -type p -o -type s -o -type b -o -type c \) -exec rm -f {} +
[ "$specials" -eq 0 ] || note "$specials special files (sockets, pipes, devices) were left out"

unsafe=$(find "$stage/launcher" "$stage/guest" -exec sh -c 'for p; do case $p in *\\*|*[[:cntrl:]]*) printf "%s\n" "$p" ;; esac; done' _ {} + | sed -n 1p)
[ -z "$unsafe" ] || die "the name $unsafe has a backslash or a control character, which the backup refuses: rename it, or move it out of the home, then run again"

launcher_kb=$(du -sk "$stage/launcher" | cut -f1)
guest_kb=$(du -sk "$stage/guest" | cut -f1)
payload_kb=$((launcher_kb + guest_kb))
note "staged: launcher $launcher_kb KB, guest $guest_kb KB"

set -- $(df -Pk "$work" | sed -n 2p)
avail_kb=$4
[ "$avail_kb" -ge $((payload_kb * 3)) ] || die "not enough free space in ${TMPDIR:-/tmp} for the backup, its read-back copy and the check: it needs up to $((payload_kb * 3)) KB, $avail_kb KB are free"

snapshot >"$work/stat.before"
(cd "$stage" && find launcher guest -type f -exec sha256sum --text {} +) >"$work/sums.raw" || die "cannot read the files to hash them"
sort "$work/sums.raw" >"$work/SHA256SUMS"

sort -u "$sections_file" >"$work/sections.sorted"
sort -u "$lost_file" >"$work/lost.sorted"

json_list() {
  printf '['
  first=1
  while IFS= read -r item; do
    if [ $first -eq 1 ]; then first=0; else printf ','; fi
    printf '"%s"' "$(printf '%s' "$item" | sed 's/\\/\\\\/g; s/"/\\"/g')"
  done <"$1"
  printf ']'
}

{
  printf '{"format":1,"created":%s000,"source":"legacy-script"' "$(date +%s)"
  [ -z "$version_code" ] || printf ',"appVersionCode":%s' "$version_code"
  printf ',"sections":%s,"lost":%s,"notes":%s}\n' "$(json_list "$work/sections.sorted")" "$(json_list "$work/lost.sorted")" "$(json_list "$notes_file")"
} >"$work/omabackup.json"

cp "$work/omabackup.json" "$stage/omabackup.json"
cp "$work/SHA256SUMS" "$stage/SHA256SUMS"
{
  printf '%s\n' omabackup.json
  (cd "$stage" && find launcher guest -mindepth 1)
  printf '%s\n' SHA256SUMS
} >"$work/list"

archive=$work/$name.omabackup

envelope() {
  if [ -n "$encrypt" ]; then
    python3 "$work/crypt.py" enc "$passfile"
  else
    printf 'OMAB\001\000'
    cat
  fi
}

(cd "$stage" && tar --format=posix --hard-dereference --no-recursion --verbatim-files-from -cf - -T "$work/list"; printf '%s\n' "$?" >"$work/status.tar") |
  (gzip -1 -n; printf '%s\n' "$?" >"$work/status.gzip") |
  envelope >"$archive"
envelope_status=$?
snapshot >"$work/stat.after"
if ! cmp -s "$work/stat.before" "$work/stat.after"; then
  changed=$(diff "$work/stat.before" "$work/stat.after" | sed -n 's/^[<>] \([^ ]*\) .*/\1/p' | sed -n 1p)
  die "${changed:-a file} changed while the backup was made: run it again when nothing is writing to the launcher or its home"
fi
read -r tar_status <"$work/status.tar"
read -r gzip_status <"$work/status.gzip"
[ "$envelope_status" -eq 0 ] || die "writing the archive stopped with status $envelope_status (the message above says why)"
[ "$gzip_status" -eq 0 ] || die "gzip stopped with status $gzip_status: the backup is incomplete"
[ "$tar_status" -eq 0 ] || die "tar stopped with status $tar_status: the backup is incomplete"

verify() {
  rb=$work/readback
  rm -rf "$rb" "$work/readback.tgz"
  mkdir -p "$rb"
  if [ -z "$encrypt" ]; then
    head -c 6 "$1" | cmp -s - "$work/plain.header" || { echo "legacy-backup: $1 does not start with the backup header" >&2; return 1; }
    tail -c +7 "$1" >"$work/readback.tgz"
  else
    python3 "$work/crypt.py" dec "$passfile" <"$1" >"$work/readback.tgz" || { echo "legacy-backup: cannot decrypt $1 (a wrong passphrase, or a damaged copy)" >&2; return 1; }
  fi
  gzip -t <"$work/readback.tgz" || { echo "legacy-backup: the compressed data in $1 is damaged" >&2; return 1; }
  gzip -dc "$work/readback.tgz" | tar --quoting-style=literal -t -f - >"$work/readback.list" || { echo "legacy-backup: cannot list $1 back" >&2; return 1; }
  sed 's:/$::' "$work/readback.list" | cmp -s - "$work/list" || { echo "legacy-backup: the entries of $1 are not the ones written, in the same order" >&2; return 1; }
  gzip -dc "$work/readback.tgz" | tar -x --no-same-owner --no-same-permissions -f - -C "$rb" || { echo "legacy-backup: cannot extract $1 back" >&2; return 1; }
  rm -f "$work/readback.tgz"
  cmp -s "$rb/omabackup.json" "$work/omabackup.json" || { echo "legacy-backup: the manifest read back from $1 differs" >&2; return 1; }
  cmp -s "$rb/SHA256SUMS" "$work/SHA256SUMS" || { echo "legacy-backup: SHA256SUMS read back from $1 differs" >&2; return 1; }
  (cd "$rb" && find launcher guest -type f -exec sha256sum --text {} +) | sort >"$work/readback.sums"
  cmp -s "$work/readback.sums" "$work/SHA256SUMS" || { echo "legacy-backup: the files read back from $1 do not match SHA256SUMS" >&2; return 1; }
  files=$(wc -l <"$work/SHA256SUMS")
  rm -rf "$rb"
  note "read back $1: $files files, every checksum matches"
}

verify "$archive" || die "the archive failed its read-back check; nothing was copied out"
archive_bytes=$(wc -c <"$archive")

dest_dir=${OMABACKUP_DOWNLOAD:-/sdcard/Download}
final=$name.omabackup
if [ -d "$dest_dir" ] && [ -w "$dest_dir" ]; then
  target=$dest_dir/$final
  [ ! -e "$target" ] || die "$target already exists: choose another name with --name"
  cp "$archive" "$target" || die "could not copy the backup to $target"
  cmp -s "$archive" "$target" || { rm -f "$target"; die "the copy in $target differs from the backup"; }
  verify "$target" || { rm -f "$target"; die "the copy in $target failed its read-back check"; }
  saved=$target
  phone_path=/sdcard/Download/$final
elif command -v omalauncher >/dev/null 2>&1 && printf '%s\n' "$folders" | grep -qx Download; then
  omalauncher put "$archive" Download >"$work/put.out" || die "omalauncher put could not copy the backup: $(sed -n 1p "$work/put.out")"
  mkdir -p "$work/got"
  omalauncher get "Download/$final" "$work/got" >"$work/get.out" || die "omalauncher get could not read the copy back: $(sed -n 1p "$work/get.out")"
  cmp -s "$archive" "$work/got/$final" || die "the copy in the Download folder differs from the backup"
  verify "$work/got/$final" || die "the copy in the Download folder failed its read-back check"
  saved=Download/$final
  phone_path=/sdcard/Download/$final
else
  keep=$home/omalauncher-backup
  mkdir -p "$keep" || die "cannot make $keep"
  mv "$archive" "$keep/$final" || die "cannot move the backup to $keep"
  verify "$keep/$final" || die "the backup in $keep failed its read-back check"
  printf '\nNo shared storage was reachable: the backup is kept in %s/%s.\n' "$keep" "$final"
  printf 'Send it out with: omalauncher share %s/%s, and keep the copy it makes.\n' "$keep" "$final"
  printf 'Or grant the Download folder in the launcher settings (permissions), then run this again.\n'
  exit 1
fi

printf '\nbackup written: %s (%s bytes)\n' "$saved" "$archive_bytes"
if [ -s "$lost_file" ]; then
  printf 'not in this backup (%s entries; the restore screen lists them too)\n' "$(wc -l <"$lost_file")"
fi
if [ -z "$encrypt" ]; then
  printf '\nThe Linux home and the agents'"'"' logins are NOT in this backup. Run again with --encrypt to include them.\n'
fi
printf '\nNext, in plain words:\n'
printf '  1. Copy %s to a computer (adb pull %s .) or to cloud storage.\n' "$phone_path" "$phone_path"
printf '  2. Do not uninstall the app until that copy exists on the computer with %s bytes.\n' "$archive_bytes"
printf '  3. Install the new build, choose Restore on its first screen, pick this file,\n'
printf '     then finish Linux setup so the Linux parts can be put back.\n'
