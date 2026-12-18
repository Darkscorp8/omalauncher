# Backing up an older build with an agent

Paste everything under the line to a coding agent that runs in the **old app's
terminal** (the Linux of the build you are about to replace). It makes the
backup, checks it and stops before anything is uninstalled. The steps by hand
are in the README, "Backing up an older build".

If the agent runs on a computer instead, it can do the same through adb: see
"Agent on a computer" at the end.

---

You are helping me move from an older build of Omalauncher to a new one. The new
build is signed with a different key, so Android makes me uninstall the old app,
and that deletes its data. Your job is to make a verified backup of the old app
now. Do not uninstall, reinstall, reset or delete anything.

You are in the old app's Linux (Arch, proot). Work in the terminal you have.

1. Check you are in the guest: `echo $HOME` and `ls ~/.config/omalauncher`
   should show the launcher's folder. If `~/.config/omalauncher` does not exist,
   stop and tell me.
2. If running from this checkout, use `scripts/legacy-backup.sh` for the commands
   below. Otherwise get the script in this order and stop at the first that works:
   - `curl -fLo legacy-backup.sh https://github.com/Darkscorp8/omalauncher/releases/latest/download/legacy-backup.sh`
   - `curl -fLo legacy-backup.sh https://raw.githubusercontent.com/Darkscorp8/omalauncher/main/scripts/legacy-backup.sh`
   - `/sdcard/Download/legacy-backup.sh`, if I put it there
   If none works, tell me and stop. Do not write the script yourself.
3. Read the script's usage with `sh legacy-backup.sh --help`.
4. Ask me whether the backup should be encrypted. Explain: without encryption it
   leaves out the Linux home and the agents' logins, with it they are included.
   I recommend encrypting. With encryption the script snapshots agent data
   while Codex is running. It skips runtime logs, previous backups, Gradle
   caches, build outputs and downloaded SDKs. Add `--include-build` only if
   I need the build tools or outputs too. If I say yes:
   - install what it needs if it is missing: `pacman -S --needed python python-cryptography`
   - ask me for the passphrase and write it to a file readable only by me,
     `umask 077; printf '%s' '<passphrase>' > ~/.omabackup-pass`
   - never print the passphrase back, never put it in a command's output or in
     the logs, and delete `~/.omabackup-pass` when the script is done.
5. Run it, with a name I can recognise:
   - encrypted: `sh legacy-backup.sh --passphrase-file ~/.omabackup-pass --name omalauncher-old`
   - plain: `sh legacy-backup.sh --name omalauncher-old`
   It reads the archive back and checks it before it says it is done. If it
   fails, show me the message and stop; do not retry with other options.
6. Find the file in `/sdcard/Download/omalauncher-old.omabackup`. Check that it
   exists, print its size in bytes (`stat -c %s`) and its `sha256sum`, and check
   that the size is the one the script printed.
7. Tell me:
   - the path, size and sha256 of the file;
   - the script's list of what is **not** in the backup (it prints "not in this
     backup: ..." lines), in plain words;
   - that device-bound things (widget secrets, the phone's links, calls, the
     step count) never travel and I will have to set them up again.
8. Tell me what to do next, and do not do it yourself:
   - copy the file off the phone (`adb pull /sdcard/Download/omalauncher-old.omabackup .`
     from a computer, or to cloud storage) and check the copy's size in bytes
     against the one you printed;
   - only then uninstall the old app and install the new one;
   - on the new app's first screen choose Restore, pick the file, enter the
     passphrase if there is one, and finish the Linux setup.

Finish with one line saying the backup is verified, or why it is not.

---

## Agent on a computer

If the agent has `adb` and the phone is connected with USB debugging on, replace
steps 1 to 6 with the following and keep 7 and 8:

- `adb devices` shows exactly one device, or `ANDROID_SERIAL` is set.
- `adb push scripts/legacy-backup.sh /sdcard/Download/` from a checkout of the
  repository, or download the script as in step 2 and push that.
- The script has to run inside the old app's Linux, which `adb shell` cannot
  reach on a release build. Tell me to open the old app's terminal and run
  `sh /sdcard/Download/legacy-backup.sh --name omalauncher-old` (add `--encrypt`
  to be asked for a passphrase twice), then to say when it has finished.
- `adb pull /sdcard/Download/omalauncher-old.omabackup .`, compare the size in
  bytes with the phone's (`adb shell stat -c %s /sdcard/Download/omalauncher-old.omabackup`)
  and print the sha256 of the copy.

`scripts/pc-backup.py` is not an option for a release build: it only reads
debuggable apps and stops with a message.
