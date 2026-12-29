#!/usr/bin/env python3
import argparse
import getpass
import gzip
import hashlib
import io
import json
import os
import re
import shlex
import shutil
import struct
import subprocess
import sys
import tarfile
import tempfile
import time
import xml.etree.ElementTree as ElementTree

try:
    from cryptography.exceptions import InvalidTag
    from cryptography.hazmat.primitives.ciphers.aead import AESGCM
except ImportError:
    InvalidTag = AESGCM = None

PACKAGE = "dev.omalauncher"
MAGIC = b"OMAB"
ENVELOPE = 1
PLAIN = 0
PASSPHRASE = 1
FORMAT = 1
PREFS_VERSION = 1
SALT_BYTES = 16
ITERATIONS = 600000
MAX_ITERATIONS = 10000000
CHUNK = 64 * 1024
TAG = 16
MANIFEST = "omabackup.json"
CHECKSUMS = "SHA256SUMS"
PLAIN_HEADER = MAGIC + bytes([ENVELOPE, PLAIN])
NAME = re.compile(r"[A-Za-z0-9_-][A-Za-z0-9._-]*")
INT = re.compile(r"[-+]?[0-9]+")
FLOAT = re.compile(r"[-+]?(?:[0-9]+\.?[0-9]*|\.[0-9]+)(?:[eE][-+]?[0-9]+)?|NaN|[-+]?Infinity")
REFUSAL_HINT = "A release build is not debuggable, and run-as only works for debuggable apps, so no computer copy is possible. The archive from legacy-backup.sh in the app's terminal is the copy to use. Nothing was written."

WIDGET_CACHES = ["widgets/" + name for name in (".errors", ".check", ".inbox", ".preview", ".review", ".removed")]
GUEST_HOME = "arch/root"
GUEST_CACHES = ["arch/root/" + name for name in (".cache", ".npm", ".local/share/mise", ".local/bin/mise")]
GUEST_STATE = ["arch/root/" + name for name in (".local/state/omarchy", ".local/state/omalauncher/sync")]
GUEST_HOST_KEY = "arch/var/lib/omalauncher-link/host_key"
LAUNCHER_DEVICE_KEYS = {key: "DEVICE_BOUND" for key in ("setup_done", "linux_stopped", "proot_cpu_pinning", "home_role_asked", "gpu_wanted", "gpu_device", "gpu_checked_build")}


def section(identifier, kind, paths=(), excepts=(), keys=None):
    return {"id": identifier, "kind": kind, "paths": list(paths), "except": list(excepts), "keys": dict(keys or {})}


SECTIONS = [
    section("home-layout", "INCLUDE", ["home"]),
    section("home-history", "SENSITIVE", ["home-history"]),
    section("home-lock", "INCLUDE", ["home-lock.json"]),
    section("workspaces", "INCLUDE", ["workspaces"], ["workspaces/session-restore.json"]),
    section("workspaces-session", "SENSITIVE", ["workspaces/session-restore.json"]),
    section("style", "INCLUDE", ["style"], ["style/defaults.toml", "style/looks/builtin", "style/search/builtin.toml"]),
    section("style-defaults", "REBUILDABLE", ["style/defaults.toml"]),
    section("wallpaper-sync", "DEVICE_BOUND", ["wallpaper-sync.json"]),
    section("icon-overrides", "INCLUDE", ["icons/overrides.toml", "icons/images"]),
    section("icon-proposals", "TRANSIENT", ["icons/proposals"]),
    section("icon-errors", "TRANSIENT", ["icons/errors.txt"]),
    section("widgets", "INCLUDE", ["widgets"], WIDGET_CACHES),
    section("widget-caches", "TRANSIENT", WIDGET_CACHES),
    section("widget-values", "INCLUDE", ["widget-state"], ["widget-state/*.secret"]),
    section("widget-secrets", "DEVICE_BOUND", ["widget-state/*.secret"]),
    section("widget-picked", "INCLUDE", ["widget-picked"]),
    section("shader-guard", "DEVICE_BOUND", ["shader-guard.json"]),
    section("themes", "INCLUDE", ["themes"]),
    section("backgrounds", "INCLUDE", ["backgrounds"]),
    section("omarchy-release", "REBUILDABLE", ["omarchy"]),
    section("omarchy-download", "TRANSIENT", [".omarchy.download"]),
    section("launcher-managed", "INCLUDE", ["launcher-managed.json"]),
    section("guest-managed", "TRANSIENT", ["managed.json"]),
    section("setup-records", "DEVICE_BOUND", ["rootfs-steps.json", "setup-agents"]),
    section("voice", "SENSITIVE", ["voice"], ["voice/settings.json", "voice/images"]),
    section("voice-settings", "INCLUDE", ["voice/settings.json"]),
    section("voice-images", "TRANSIENT", ["voice/images"]),
    section("speech-models", "INCLUDE", ["speech-models"]),
    section("speech-proposals", "TRANSIENT", ["speech-proposals"]),
    section("phone-links", "SENSITIVE", ["link"]),
    section("voip-calls", "DEVICE_BOUND", ["voip-calls.json"]),
    section("hall-of-fame", "REBUILDABLE", ["halloffame.txt"]),
    section("transient-files", "TRANSIENT", ["transfers", "launcher-font", "launcher-ui-font", "updates.json", "announcements.json"]),
    section("export-import", "TRANSIENT", ["backup"]),
    section("linux-apps-to-install", "INCLUDE", ["linux-apps.json"]),
    section("guest-overlays", "TRANSIENT", ["tmp", "tmp-discarded", "xdg", "sys", "proc", "keymap.xkb", "bwrap-shim"]),
    section("guest-home", "SENSITIVE", [GUEST_HOME], GUEST_CACHES + GUEST_STATE),
    section("guest-caches", "REBUILDABLE", GUEST_CACHES),
    section("guest-state", "TRANSIENT", GUEST_STATE),
    section("guest-system", "REBUILDABLE", ["arch"], [GUEST_HOME, GUEST_HOST_KEY]),
    section("guest-host-key", "DEVICE_BOUND", [GUEST_HOST_KEY]),
    section("guest-packages", "INCLUDE"),
    section("prefs-launcher", "INCLUDE", ["prefs/launcher"], keys=LAUNCHER_DEVICE_KEYS),
    section("prefs-widget-grid", "INCLUDE", ["prefs/widget_grid"]),
    section("prefs-shortcuts", "INCLUDE", ["prefs/shortcuts"]),
    section("prefs-themes", "INCLUDE", ["prefs/themes"], keys={"rendered_by": "REBUILDABLE"}),
    section("prefs-modes", "INCLUDE", ["prefs/modes"]),
    section("prefs-editor", "INCLUDE", ["prefs/editor"]),
    section("prefs-announcements", "INCLUDE", ["prefs/announcements"]),
    section("prefs-speech", "INCLUDE", ["prefs/speech"]),
    section("prefs-github", "TRANSIENT", ["prefs/github"]),
    section("prefs-app-usage", "REBUILDABLE", ["prefs/app_usage"]),
    section("prefs-links", "SENSITIVE", ["prefs/link"]),
    section("prefs-calls", "DEVICE_BOUND", ["prefs/calls"]),
    section("prefs-steps", "DEVICE_BOUND", ["prefs/steps"]),
    section("prefs-assistant", "DEVICE_BOUND", ["prefs/assistant"]),
    section("prefs-permissions", "DEVICE_BOUND", ["prefs/permissions_refused"]),
    section("prefs-identity", "DEVICE_BOUND", ["prefs/identity"]),
    section("prefs-hidden-apps", "SENSITIVE", ["prefs/hidden_apps"]),
    section("prefs-screen-agent", "DEVICE_BOUND", ["prefs/screen_agent"]),
    section("node", "DEVICE_BOUND", ["node"]),
    section("prefs-node", "DEVICE_BOUND", ["prefs/node"]),
    section("startup", "INCLUDE", ["startup.json"]),
    section("widget-identity", "INCLUDE", ["widget-identity.json"]),
    section("widget-permissions", "DEVICE_BOUND", ["widget-permissions.json"]),
    section("widget-connections", "INCLUDE", ["widget-connections.json"]),
    section("widget-power", "INCLUDE", ["widget-power.json"]),
    section("temporary-tiles", "INCLUDE", ["temporary-tiles.json"]),
    section("widget-revisions", "SENSITIVE", ["widget-revisions"]),
    section("widget-storage", "SENSITIVE", ["widget-storage"]),
    section("widget-storage-cache", "REBUILDABLE", ["widget-storage-cache"]),
    section("widget-compatibility", "REBUILDABLE", ["widget-compatibility.json"]),
    section("search-aliases", "INCLUDE", ["search-aliases.json"]),
    section("selected-text-actions", "INCLUDE", ["selected-text-actions.json"]),
    section("bound-app-actions", "INCLUDE", ["bound-app-actions.json"]),
    section("saved-scenarios", "SENSITIVE", ["saved-scenarios.json"]),
    section("recovery-state", "DEVICE_BOUND", ["recovery.json"]),
    section("crash-journal", "DEVICE_BOUND", ["crashes"]),
    section("diagnostics-dismissals", "REBUILDABLE", ["diagnostics-dismissals.json"]),
    section("restore-work", "TRANSIENT", ["restore"]),
    section("config-transaction", "TRANSIENT", ["config-transaction"]),
    section("ui-state", "TRANSIENT", ["ui-state.json"]),
    section("search-files-index", "REBUILDABLE", ["search-files-index.json"]),
    section("linux-documents", "DEVICE_BOUND", ["linux-documents.json"]),
    section("linux-notifications", "INCLUDE", ["linux-notifications.json"]),
    section("desktop-portal", "INCLUDE", ["desktop-portal.json"]),
    section("linux-associations", "INCLUDE", ["linux-associations.json"]),
    section("bridge-grants", "DEVICE_BOUND", ["bridge-grants.json"]),
    section("bridge-audit", "DEVICE_BOUND", ["bridge-audit.json"]),
    section("automation-tokens", "DEVICE_BOUND", ["automation.json"]),
    section("agent-jobs", "SENSITIVE", ["jobs"], ["jobs/.errors"]),
    section("agent-jobs-errors", "TRANSIENT", ["jobs/.errors"]),
    section("agent-jobs-runs", "SENSITIVE", ["private-runs"]),
    section("agent-jobs-state", "DEVICE_BOUND", ["jobs-state.json"]),
    section("agent-always-allow", "DEVICE_BOUND", ["always-allow.json"]),
    section("agent-projects", "SENSITIVE", ["agent-projects.json"]),
    section("traffic-policy", "INCLUDE", ["traffic-policy.json"]),
    section("traffic-usage", "TRANSIENT", ["traffic-usage.json"]),
    section("guest-priority", "INCLUDE", ["guest-priority.json"]),
]

OMISSIONS = {
    "DEVICE_BOUND": "stays on this phone; set it up again if needed",
    "SENSITIVE": "needs a passphrase to be included",
    "REBUILDABLE": "rebuilt by the launcher or Linux setup",
    "TRANSIENT": "rebuilt by the launcher or Linux setup",
}


def fail(message):
    sys.stderr.write("pc-backup: " + message + "\n")
    sys.exit(1)


class Phone:
    def __init__(self, adb):
        self.adb = adb

    def shell(self, tokens, binary=False):
        command = " ".join(shlex.quote(token) for token in tokens)
        mode = "exec-out" if binary else "shell"
        try:
            done = subprocess.run([self.adb, mode, command], stdout=subprocess.PIPE, stderr=subprocess.PIPE)
        except OSError as error:
            return 127, b"", "cannot run %s: %s (install platform-tools or set ADB)" % (self.adb, error)
        return done.returncode, done.stdout, done.stderr.decode("utf-8", "replace").strip()

    def run_as(self, *args, binary=False):
        return self.shell(["run-as", PACKAGE, *args], binary=binary)

    def list_files(self, device_path):
        code, out, err = self.run_as("find", device_path, "-type", "f")
        if code != 0:
            if "No such file" in err:
                return []
            fail("cannot list %s on the phone: %s" % (device_path, err or "exit %d" % code))
        return sorted(line.rstrip("\r") for line in out.decode("utf-8", "replace").splitlines() if line.strip())

    def read(self, device_path):
        code, out, err = self.run_as("cat", device_path, binary=True)
        if code != 0:
            fail("cannot read %s from the phone: %s" % (device_path, err or "exit %d" % code))
        return out


def glob_matches(pattern, rel):
    if rel == pattern or rel.startswith(pattern + "/"):
        return True
    return "*" in pattern and re.fullmatch("[^/]*".join(re.escape(part) for part in pattern.split("*")), rel) is not None


def excepted(sec, rel):
    return any(glob_matches(pattern, rel) for pattern in sec["except"])


def is_linux(sec):
    return not sec["paths"] or any(path == "arch" or path.startswith("arch/") for path in sec["paths"])


def is_prefs(sec):
    return len(sec["paths"]) == 1 and sec["paths"][0].startswith("prefs/")


def device_path(path):
    if path.startswith("prefs/"):
        return "shared_prefs/" + path[len("prefs/"):] + ".xml"
    return "files/" + path


def present(phone, path):
    if "*" not in path:
        return phone.list_files(device_path(path))
    parent, _, pattern = path.rpartition("/")
    folder = device_path(parent)
    name = re.compile("[^/]*".join(re.escape(part) for part in pattern.split("*")))
    return [item for item in phone.list_files(folder) if item.rpartition("/")[0] == folder and name.fullmatch(item.rpartition("/")[2])]


def allowed(kind, encrypted):
    return kind == "INCLUDE" or (kind == "SENSITIVE" and encrypted)


def typed_value(element):
    tag = element.tag
    if tag == "string":
        return {"type": "string", "value": element.text or ""}
    if tag == "set":
        items = [child.text or "" for child in element]
        if any(child.tag != "string" for child in element):
            raise ValueError(tag)
        return {"type": "stringSet", "value": sorted(set(items))}
    value = element.get("value")
    if value is None:
        raise ValueError(tag)
    if tag == "boolean" and value in ("true", "false"):
        return {"type": "boolean", "value": value == "true"}
    if tag == "int" and INT.fullmatch(value) and -2**31 <= int(value) < 2**31:
        return {"type": "int", "value": int(value)}
    if tag == "long" and INT.fullmatch(value) and -2**63 <= int(value) < 2**63:
        return {"type": "long", "value": int(value)}
    if tag == "float" and FLOAT.fullmatch(value):
        return {"type": "float", "value": value}
    raise ValueError(tag)


def read_prefs(data):
    entries = {}
    unknown = []
    for element in ElementTree.fromstring(data):
        name = element.get("name")
        if name is None:
            unknown.append(element.tag)
            continue
        try:
            entries[name] = typed_value(element)
        except ValueError:
            unknown.append(name)
    return entries, unknown


def encode_prefs(entries):
    data = {key: entries[key] for key in sorted(entries)}
    return json.dumps({"v": PREFS_VERSION, "data": data}, sort_keys=True, separators=(",", ":"), ensure_ascii=False).encode("utf-8")


def nonce(index, last):
    return struct.pack(">Q", index) + b"\x00\x00\x00" + (b"\x01" if last else b"\x00")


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


def read_passphrase(args):
    if args.passphrase_file:
        try:
            with open(args.passphrase_file, "rb") as f:
                data = f.read()
        except OSError:
            fail("cannot read the passphrase file %s" % args.passphrase_file)
        data = data[:-2] if data.endswith(b"\r\n") else data[:-1] if data.endswith(b"\n") else data
    else:
        first = getpass.getpass("Passphrase for the backup: ")
        second = getpass.getpass("Repeat it: ")
        if not first or first != second:
            fail("the passphrases are empty or differ")
        data = first.encode("utf-8")
    if not data:
        fail("the passphrase is empty")
    return data


def write_tar(target, entries):
    with gzip.GzipFile(fileobj=target, mode="wb", mtime=0) as gz:
        with tarfile.open(fileobj=gz, mode="w", format=tarfile.PAX_FORMAT) as tar:
            for name, data, is_dir in entries:
                info = tarfile.TarInfo(name)
                if is_dir:
                    info.type = tarfile.DIRTYPE
                    info.mode = 0o755
                    tar.addfile(info)
                else:
                    info.size = len(data)
                    info.mode = 0o644
                    tar.addfile(info, io.BytesIO(data))


def build_archive(partial, manifest, members, encrypted, passphrase):
    names = sorted(members)
    dirs = sorted({"/".join(name.split("/")[:i]) for name in names for i in range(1, len(name.split("/")))})
    checksums = "".join("%s  %s\n" % (hashlib.sha256(members[name]).hexdigest(), name) for name in names).encode("utf-8")
    entries = [(MANIFEST, manifest, False)] + [(d, b"", True) for d in dirs] + [(n, members[n], False) for n in names] + [(CHECKSUMS, checksums, False)]
    with tempfile.TemporaryFile() as payload:
        write_tar(payload, entries)
        payload.seek(0)
        with open(partial, "wb") as out:
            if encrypted:
                encrypt(payload, out, passphrase)
            else:
                out.write(PLAIN_HEADER)
                shutil.copyfileobj(payload, out)
    return [name for name, _, _ in entries], checksums


def read_back(path, passphrase):
    with open(path, "rb") as source, tempfile.TemporaryFile() as payload:
        if passphrase is None:
            if source.read(len(PLAIN_HEADER)) != PLAIN_HEADER:
                fail("the archive does not start with the backup header")
            shutil.copyfileobj(source, payload)
        else:
            decrypt(source, payload, passphrase)
        payload.seek(0)
        with tarfile.open(fileobj=payload, mode="r:gz") as tar:
            return [(item.name, item.isfile() and tar.extractfile(item).read()) for item in tar]


def verify(path, passphrase, order, checksums, members, manifest):
    entries = read_back(path, passphrase)
    if [name for name, _ in entries] != order:
        return "the entries read back are not the ones written, in the same order"
    for name, data in entries:
        if name == MANIFEST and data != manifest:
            return "the manifest read back differs"
        if name == CHECKSUMS and data != checksums:
            return "SHA256SUMS read back differs"
        if name in members and data != members[name]:
            return "%s read back differs" % name
    return None


def collect(phone, encrypted):
    members = {}
    lost = []
    copied = set()
    for sec in SECTIONS:
        identifier = sec["id"]
        if is_linux(sec):
            if sec["kind"] in ("INCLUDE", "SENSITIVE"):
                lost.append("%s: not read by this copy (legacy-backup.sh in the app's terminal carries it)" % identifier)
            continue
        if is_prefs(sec):
            found = phone.list_files(device_path(sec["paths"][0]))
            if not found:
                continue
            name = sec["paths"][0][len("prefs/"):]
            try:
                entries, unknown = read_prefs(phone.read(found[0]))
            except ElementTree.ParseError:
                lost.append("%s: the file is not readable preferences, so it is left out" % identifier)
                continue
            kept = {}
            dropped = {}
            for key, value in entries.items():
                kind = sec["keys"].get(key, sec["kind"])
                if allowed(kind, encrypted):
                    kept[key] = value
                else:
                    dropped.setdefault(OMISSIONS[kind], []).append(key)
            for reason, keys in sorted(dropped.items()):
                lost.append("%s: %s (%s)" % (identifier, reason, ", ".join(sorted(keys))))
            for key in sorted(unknown):
                lost.append("%s: %s has a type the converter does not carry, so it is left out" % (identifier, key))
            if kept:
                members["prefs/" + name] = encode_prefs(kept)
                copied.add(identifier)
            continue
        found = []
        for path in sec["paths"]:
            found += present(phone, path)
        if not found:
            continue
        if not allowed(sec["kind"], encrypted):
            lost.append("%s: %s" % (identifier, OMISSIONS[sec["kind"]]))
            continue
        for device in found:
            rel = device[len("files/"):]
            if excepted(sec, rel):
                continue
            if "\\" in rel or any(ord(ch) < 32 for ch in rel):
                fail("the name %s has a backslash or a control character, which the backup refuses: rename it on the phone, then run again" % rel)
            members["launcher/" + rel] = phone.read(device)
            copied.add(identifier)
    return members, lost, copied


def parse_args(argv):
    parser = argparse.ArgumentParser(
        description="Copy the launcher data of a debuggable build from a computer over adb into a .omabackup file.",
        epilog="Set ADB to the adb program if it is not on PATH. Needs run-as access: release builds refuse it.",
    )
    parser.add_argument("--encrypt", action="store_true", help="ask for a passphrase twice and include the secret sections")
    parser.add_argument("--passphrase-file", metavar="FILE", help="read the passphrase from FILE (implies --encrypt)")
    parser.add_argument("--name", help="the file name without .omabackup (default omalauncher-pc-<time>)")
    parser.add_argument("--out", default=".", metavar="DIR", help="the folder to write into (default: the current one)")
    parser.add_argument("--sections", action="store_true", help="print the sections this script knows, as JSON, and exit")
    args = parser.parse_args(argv)
    args.encrypt = args.encrypt or args.passphrase_file is not None
    return args


def main(argv):
    args = parse_args(argv)
    if args.sections:
        print(json.dumps(SECTIONS, sort_keys=True))
        return 0
    if args.encrypt and AESGCM is None:
        fail("encrypting needs the Python cryptography module: pip install cryptography. Nothing was written.")
    name = args.name or time.strftime("omalauncher-pc-%Y%m%d-%H%M%S")
    if not NAME.fullmatch(name):
        fail("the name %s may use letters, digits, dot, dash and underscore, and must not start with a dot" % name)
    if not os.path.isdir(args.out):
        fail("the folder %s does not exist" % args.out)
    final = os.path.join(args.out, name + ".omabackup")
    if os.path.exists(final):
        fail("%s already exists: choose another name with --name" % final)

    phone = Phone(os.environ.get("ADB", "adb"))
    code, out, err = phone.run_as("id")
    if code == 127:
        fail(err)
    if code != 0 or b"uid=" not in out:
        fail("run-as refused %s on the phone (%s). %s" % (PACKAGE, err or "exit %d" % code, REFUSAL_HINT))

    code, out, _ = phone.shell(["dumpsys", "package", PACKAGE])
    text = out.decode("utf-8", "replace") if code == 0 else ""
    version_code = re.search(r"versionCode=([0-9]+)", text)
    version_name = re.search(r"versionName=(\S+)", text)
    notes = []
    if version_code:
        notes.append("launcher %s, versionCode %s" % (version_name.group(1) if version_name else "?", version_code.group(1)))
    else:
        notes.append("launcher version unknown: dumpsys did not show it")
    notes.append("copied from the phone with run-as over adb; links and special files in the launcher folders are not copied")

    passphrase = read_passphrase(args) if args.encrypt else None
    members, lost, copied = collect(phone, args.encrypt)
    sections = [sec["id"] for sec in SECTIONS if sec["id"] in copied]
    manifest_fields = {
        "format": FORMAT,
        "created": int(time.time()) * 1000,
        "source": "app-data-dump",
    }
    if version_code:
        manifest_fields["appVersionCode"] = int(version_code.group(1))
    manifest_fields.update({"sections": sections, "lost": sorted(set(lost)), "notes": notes})
    manifest = json.dumps(manifest_fields, ensure_ascii=False, separators=(",", ":")).encode("utf-8")

    partial = final + ".partial"
    try:
        order, checksums = build_archive(partial, manifest, members, args.encrypt, passphrase)
        problem = verify(partial, passphrase, order, checksums, members, manifest)
    except BaseException:
        if os.path.exists(partial):
            os.remove(partial)
        raise
    if problem:
        os.remove(partial)
        fail("the archive failed its read-back check (%s); nothing was copied out" % problem)
    os.replace(partial, final)
    size = os.path.getsize(final)

    print("backup written: %s (%d bytes)" % (final, size))
    print("sections: %s" % ", ".join(sections))
    print("not in this backup (%d entries; the restore screen lists them too)" % len(lost))
    if not args.encrypt:
        print("\nSecret sections (links, voice) are NOT in this backup. Run again with --encrypt to include them.")
    print("\nNext, in plain words:")
    print("  1. Keep a second copy of %s somewhere else (cloud storage or a USB drive)." % final)
    print("  2. Do not uninstall the app until that copy exists and has %d bytes." % size)
    print("  3. Install the new build, choose Restore on its first screen and pick this file.")
    print("     The Linux home is not in this copy: take it with legacy-backup.sh --encrypt if you need it.")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
