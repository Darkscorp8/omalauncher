# Releasing

The Play listing lives in `fastlane/metadata/android/en-US` (title, short and
full description, `changelogs/<versionCode>.txt`, images). Publishing runs
locally; only the maintainer can upload. Release builds are signed with the upload key described in
`keystore.properties` at the repo root (gitignored), otherwise with the debug
key, which Play rejects:

```properties
storeFile=../omalauncher-upload.jks
storePassword=...
keyAlias=upload
keyPassword=...
```

`storeFile` is relative to the repo root; keep the keystore outside it.
fastlane needs the Play service-account key at `fastlane/play-store-key.json`
(gitignored).

```sh
./scripts/fetch-proot.sh                  # jniLibs aren't in git; a release build fails without them
./scripts/fetch-ghostty-vt.sh             # omaterminal's engine; without it the build has foot only
JAVA_HOME=<JDK 17> ./scripts/fetch-sherpa.sh  # voice's sherpa-onnx; the app doesn't build without it
bundle exec fastlane android metadata     # listing text and images only
bundle exec fastlane android internal     # build + upload to internal testing
bundle exec fastlane android promote      # internal -> production
bundle exec fastlane android deploy       # build + upload straight to production
git tag v<versionName> && git push origin v<versionName>
```

Before `deploy` or `promote`, run `scripts/release-smoke.sh <adb serial>` with the release APK
(`./gradlew :app:assembleFossRelease`) on a phone or emulator whose install has Linux, a coding
agent and settings changed from their defaults. It cold-starts the build many times in several
languages and fails on a crash. A debug build is not enough: 1.9.0's startup crash only showed
in a release build with Linux and an agent, in a language Parakeet knows.

The tag starts `.github/workflows/release.yml`: it runs the tests, builds the
signed APK and attaches it to a GitHub release with `SHA256SUMS` and the R8
`mapping.txt`, using `changelogs/<versionCode>.txt` as the notes (it fails
without one). That APK is the `foss` build, without Play's closed-source in-app
update library, so F-Droid can build the same thing; fastlane uploads the `play`
build.

Once the workflow has published the release, install its APK over an existing install with
`adb install -r` on a phone with Play Protect on, and do it before announcing the release.
Play Protect blocked the GitHub APKs of 1.2.0, 1.3.0 and 1.7.0 as "Harmful app blocked", while
the releases around them passed. Its verdict comes from Google's servers, so only installing
the exact file shows it. If it is blocked, upload the APK to VirusTotal (the appeal asks for
its SHA-256 there) and file it at
<https://support.google.com/googleplay/android-developer/contact/protectappeals>, one APK per
appeal. On VirusTotal only DrWeb flags those APKs, as `Tool.Linux.Proot.1`: say that proot is
what the app bundles to run Linux without root.

Bump `versionCode` for every upload and add its changelog. When releasing, add the
release's most important changes, from the commits since the last one, to
`CHANGELOG.md` under "Unreleased", and retitle that section with the version.

## Releases of a fork

A fork releases APKs from GitHub only, and its version says which upstream version it is built on, then the
fork's own name and revision (here `mix`, for what this fork is: a mix of ideas from other forks; any lower case
name works):

| | upstream | fork's 2nd release on it |
|---|---|---|
| tag | `v1.21.0` | `v1.21.0-mix.2` |
| versionName | `1.21.0` | `1.21.0-mix.2` |
| versionCode | `57` | `5702` (upstream's × 100 + revision) |
| APK | `omalauncher-1.21.0.apk` | `omalauncher-1.21.0-mix.2.apk` |

`app/build.gradle.kts` keeps upstream's `versionName` and `versionCode`, so merging upstream doesn't conflict
there. The workflow reads the suffix off the tag and passes it as `-PversionSuffix=mix.2`; a build without it
(local, CI) is upstream's version. A tag counts only when its part before the suffix is the `versionName` in the
code, so tag after merging the upstream release and start again at `.1` for the next upstream version.
`versionCode` grows with the revision and with upstream's, so each release installs over the last; a revision
goes up to 99.

The release notes are the fork's own, then upstream's `changelogs/<versionCode>.txt`. The fork's are written by
the coding agent that prepares the release, not by a person: before tagging it reads the commits since the previous
tag of the fork (`git log <previous tag>..HEAD`, for the first one since the merge of upstream's release),
summarizes what changed for the user in plain English, like `CHANGELOG.md` does, and commits it as
`release-notes/<versionName>.txt` (`release-notes/1.21.0-mix.2.txt`). Merged upstream changes are upstream's
notes, not the fork's. The workflow fails without the file.

The build checks its own repository (`-PreleasesRepo=<owner>/<name>`, which the workflow sets from where it
runs; `SimonSchubert/omalauncher` without it) for a newer release, so a fork's users are offered the fork's
releases, not upstream's, whose APK another key signed.

Releases need the `KEYSTORE_*` secrets (Settings › Secrets and variables › Actions) of the fork's own key; an
APK signed with it doesn't install over upstream's (Play) install, or the other way round.

```sh
git tag v1.21.0-mix.1 && git push origin v1.21.0-mix.1
```

## Store assets

- `art/`: the SVG masters. `scripts/make-icons.sh` renders the app and agent
  icons from them, including the Play Store icon; the feature graphic is
  exported by hand to `fastlane/metadata/android/en-US/images/featureGraphic.png`.
- `store/screenshots/`: `frame.html` adds the captions and frames to the raw
  captures in `raw/`; `scripts/render-screenshots.sh` renders the Play
  screenshots from it (needs Google Chrome).
- `store/omalauncher.txt`: the source of the privacy policy that the
  listing links to. Upload the new version before releasing a build that
  changes what the app accesses.
- `store/foreground-service-demo.mp4`: the recording for Play's
  foreground-service declaration.

Widget store previews are made with `scripts/store-previews.sh`; see its header.
