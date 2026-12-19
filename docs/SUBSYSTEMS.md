# Subsystems

What the main subsystems are, which files own them, the rule each must keep and the test that guards it.
[ARCHITECTURE.md](ARCHITECTURE.md) covers the compositor, rendering, updates and where to change what; this page
is the map of everything else. Paths are under `app/src/main/kotlin/dev/omalauncher/` unless they start with
`app/` or `owl/`, and test classes are named as in `app/src/test` and `owl/src/test`. Where this page and the code
disagree, the code is right.

Behavior on a real device has been checked for few of these: they were built and tested on the JVM, with no device
attached. Numbers named as limits, graces, thresholds or defaults are first values that the code uses, not measured
optima. See the end of the page for what is known to be open.

Language additions of the fork are on their own axis: `SINCE_MIX` and `Compiler.MIX_LEVEL` in the owl module, declared with `meta { mix: N }`, so they never share a number with an upstream level. See "The mix axis" in `app/src/main/assets/widgets/docs/versions.md`; the test is owl `MixAxisTest`.

## Data safety

### Atomic writes and safe moves

`AtomicFiles` (`storage/AtomicFiles.kt`) is the write path for launcher files: a temp file in the target's directory is fsynced and moved over the target, so a kill leaves the old or the new content. `Transfer` (`storage/Transfer.kt`) runs every copy and move from Files, share-in and `omalauncher get`/`put`/`pick`. It plans, stages, checks SHA-256 digests, removes a source only after the copy is published, and journals each transfer in `files/transfers/` (Versioned, `TransferJournal.kt`). `Runtime` reconciles that journal at start. A name clash is a parameter: `get`/`put` fail unless `--replace` is given. Never rename, truncate or delete a user file outside these two. Still hand-rolled: `widgets/render/Previews.kt` (tmp file, `renameTo`, no fsync).

Files: `storage/AtomicFiles.kt`, `storage/Transfer.kt`, `storage/TransferJournal.kt`, `storage/TransferSide.kt`, `linux/PhoneCopy.kt`, `linux/PhoneBridge.kt`
Tests: `AtomicFilesTest`, `TransferTest`, `TransferJournalTest`, `OmalauncherScriptTest` (`commandsAgree`)
User docs: README.md, Files and omalauncher commands (`get`/`put` never overwrite; `--replace`, `--was=<mtime>`)

### Backup, restore and the legacy script

A `.omabackup` is a gzip tar (`backup/BackupWriter.kt`) with `omabackup.json`, `SHA256SUMS` and the roots `launcher/`, `prefs/`, `guest/` (`BackupFormat.kt`). With a passphrase it is wrapped by `backup/Envelope.kt` (PBKDF2-SHA256, 600,000 iterations, AES-GCM). `backup/BackupSections.kt` is the registry: every stored path has one kind (include, sensitive, rebuildable, device-bound, transient), and `BackupCoverageTest` checks it. Restore omits device-bound sections (`RestoreTargets.kt`). A newer format is refused. Before an update or restore, `backup/RecoverySnapshot.kt` keeps a verified private copy in `noBackupFilesDir/recovery`, taken in `App.onCreate` before Runtime starts. `scripts/legacy-backup.sh` (old build, POSIX sh) and `scripts/pc-backup.py` (adb with run-as) write archives.

Files: `backup/BackupFormat.kt`, `backup/Envelope.kt`, `backup/BackupWriter.kt`, `backup/BackupSections.kt`, `backup/BackupRestore.kt`, `backup/RestoreApply.kt`, `backup/RestoreJournal.kt`, `backup/RecoverySnapshot.kt`, `scripts/legacy-backup.sh`, `scripts/pc-backup.py`
Tests: `BackupCoverageTest`, `RestoreTest`, `BackupTamperTest`, `RecoverySnapshotTest`, `LegacyBackupScriptTest`, `PcBackupScriptTest`
User docs: README.md, backup section (legacy script, `adb pull`, pc-backup.py)

### Widget identity

`widgets/WidgetIdentity.kt` gives each installed `.owl` a random id, stored in `files/widget-identity.json` (Versioned). Values, the device-bound secret and revisions are keyed by that id. A rename done by the launcher (`WidgetEngine.renameWidget`) is journaled before the file moves, so values and placement follow it. A file moved or copied outside the launcher gets a new identity and inherits nothing. Replacing a file in place under its own name keeps its identity. Name-keyed stores implement `FileKeyed.renamed`. Rule: no file name, content or ID inside a downloaded file may grant trust or secrets.

Files: `widgets/WidgetIdentity.kt`, `widgets/WidgetEngine.kt`, `recovery/StartupGuard.kt`, `widgets/WidgetLayout.kt`, `widgets/HomeItems.kt`, `ui/home/Home.kt`
Tests: `widgets/WidgetIdentityTest`, `widgets/WidgetRestartTest`, `widgets/WidgetRenameStoresTest`
User docs: none found

### Configuration transactions

`storage/ConfigTransaction.kt` makes a change that spans files one revision. A Market install writes widget files, its record and the home layout together (`widgets/Market.kt`). Each file must still hold the digest it was read with. The change is staged, journalled in `files/config-transaction/journal.json` (Versioned, transient), and published through `AtomicFiles`. `WidgetEngine` runs `recover()` before any consumer reads a file: a `staged` journal is discarded, an `applying` one completes only if every file is old or new, otherwise it reverts. A file changed by someone else is never overwritten; its rejected content goes to `review/` (newest 32). Do not write these file sets around this transaction.

Files: `storage/ConfigTransaction.kt`, `storage/LauncherData.kt`, `widgets/Market.kt`, `widgets/WidgetEngine.kt`
Tests: `storage/ConfigTransactionTest`
User docs: none found

### Widget compatibility check

`CompatibilityChecker` (owl, `widgets/lang/CompatibilityCheck.kt`) compiles widgets and their `components/` modules offline and sorts each into OK, unsupported level, missing dependency, pre-existing failure or regression. `CompatibilityStore.validateStaged` runs it on a staged in-app update before the update is committed (`Market.kt`, `WidgetEngine.kt`). `WidgetEngine` also runs `checkDirectory` over the widget folder, so one incompatible widget is isolated and Home stays usable. The report is `files/widget-compatibility.json` (Versioned, rebuildable). Rule: the check compiles only and must never start a source, action or process.

Files: `widgets/CompatibilityStore.kt`, `owl/src/main/kotlin/dev/omalauncher/widgets/lang/CompatibilityCheck.kt`, `widgets/Market.kt`, `widgets/WidgetEngine.kt`
Tests: `widgets/CompatibilityStoreTest`, owl `widgets/lang/CompatibilityCheckTest`
User docs: none found

### Safe mode and widget quarantine

A widget whose edit fails keeps its last working program as a frozen stale spec (`WidgetHealth.STALE` in `WidgetEngine.kt`, `WidgetInstance.freeze`). Frozen means no tap, submit, key, goUp, owl send or refresh reaches it. `recovery/StartupGuard.kt` counts failed starts in `files/recovery.json` (Versioned, device-bound, left out of Android backup). A start counts as good 15 s after the first full Home load (`SETTLE_MS` in `WidgetEngine.kt`). Two failures in a row quarantine the one widget both name; otherwise `SafeModeActivity` starts. Safe mode must never create Runtime, so it lists widgets and Android apps only. Entry points: a failed start, the launcher shortcut, and `dev.omalauncher.action.SAFE_MODE`.

Files: `recovery/StartupGuard.kt`, `SafeModeActivity.kt`, `ui/recovery/SafeModeScreen.kt`, `widgets/WidgetEngine.kt`, `widgets/runtime/WidgetInstance.kt`, `App.kt`, `app/src/main/AndroidManifest.xml`
Tests: `recovery/StartupGuardTest` (decisions only; no test of the Android process)
User docs: none found

### Home layout history and undo

The home layout is written only to `files/home/layout.toml` (`widgets/HomeStore.kt`, `HomeFile.kt`, version 2, app records as `[[item]]`). `HomeSource.kt` picks the start from that file and the `home_layout_in_file` flag. Older preference copies are read only on a legacy start. `widgets/HomeHistory.kt` keeps up to 50 digest-named text entries in `files/home-history` (Versioned index, 1 MiB cap). Undo and Redo (`ui/home/HomeMenu.kt`) refuse when the file no longer holds the current entry. `widgets/HomeLock.kt` (`files/home-lock.json`) blocks layout edits and undo while locked. Source undo is in `recovery/SourceRevisions.kt` (`files/widget-revisions`, last 10) and has no UI.

Files: `widgets/HomeStore.kt`, `widgets/HomeFile.kt`, `widgets/HomeSource.kt`, `widgets/HomeHistory.kt`, `widgets/HomeLock.kt`, `recovery/SourceRevisions.kt`, `ui/home/HomeMenu.kt`, `storage/LauncherData.kt`
Tests: `widgets/HomeHistoryTest`, `widgets/HomeLockTest`, `widgets/HomeAuthorityTest`, `widgets/HomeFileTest`, `recovery/SourceRevisionsTest`
User docs: `assets/widgets/docs/home.md` (Undo mentioned only for temporary tiles)

### Diagnostics and guided recovery

`system/GuidedDiagnostics.kt` builds a local report on demand (`buildLocalReport`) from state the app already holds: setup, storage, services, widget health, tasks and GPU. Statuses are OK, WARNING, ERROR, STOPPED and UNAVAILABLE. Deeper probes run only when the user asks, with a 5 s timeout (`DEFAULT_DEEP_PROBE_TIMEOUT_MS`), and never start a stopped guest. `RecoveryExecutor` offers only retry-setup-step, permissions, isolate widget, restore revision and open settings or activity; it never removes packages or resets the rootfs. The export keeps versions, counters and status codes and drops paths, logs and command lines. Its temp file lives in `cacheDir/share` and expires.

Files: `system/GuidedDiagnostics.kt`, `ui/settings/DiagnosticsScreen.kt`, `ui/settings/SettingsPages.kt`
Tests: `system/GuidedDiagnosticsTest`
User docs: none found

### Activity restoration

After Android recreates an activity (for example a locale change or process loss), `ui/UiRestoration.kt` restores the destination, page, widget id, drawer query and selection, scroll anchor and focus owner from `files/ui-state.json` (`UiSnapshotStore`, Versioned, held in `Runtime.uiRestoration`). `UiSnapshot.sanitized()` drops anything not eligible. Drafts (prompt, editor text) live only in memory in `InMemoryDrafts`, with a time limit. Never store or replay command text, permission decisions, secrets or action intents (sends, launches, approvals, guest commands). The snapshot is transient in the backup registry (`ui-state`). A deliberate Home press still closes overlays.

Files: `ui/UiRestoration.kt`, `ui/home/LauncherState.kt`, `Runtime.kt`, `backup/BackupSections.kt`
Tests: `ui/UiRestorationTest`
User docs: none found

## Performance, power and resources

### Power state, frame caps and idle wakeups
`PowerState` (`system/PowerState.kt`) reads power save, thermal status and charging. `savingFrames` is true under power save or thermal status SEVERE or worse, and it caps Linux window frames at 30 fps (`WindowRenderer.minInterval`), sets the launcher's effect floor and the widget ceilings. `modes.saver` reads power save only. The window throttle is 12.5 ms (60 fps on 60 and 120 Hz panels), and the surface hints 60 Hz while drawing and 30 Hz after 2 s idle (API 30+). `WakeGate` parks the DeviceSync supervisor unless Linux is up, devices are known and sync is not paused; ProcShim writes its `/proc` stand-ins once a second only while a screen is active. Guarded by `PowerStateTest` and `WakeGateTest`.
Files: `system/PowerState.kt`, `wayland/WindowRenderer.kt`, `wayland/Seat.kt`, `linux/WakeGate.kt`, `linux/DeviceSync.kt`, `linux/ProcShim.kt`, `widgets/runtime/Modes.kt`
User docs: none found in README. Widget docs `assets/widgets/docs/drawing.md` (`fps`, `modes.saver`).

### Startup and on-demand Linux
With the Linux on-demand setting (`startup.json`, `StartupSettings`, off by default), an installed Linux is not started at launch. `Runtime.whenLinux` queues the request in memory (`LinuxRequests`) and `startOnDemand` starts Linux once. With Linux stopped or not installed, the request opens Linux settings. An explicit stop and a failed start drop queued requests. Package callbacks reload only the affected packages after a 150 ms settle (`AndroidApps`). Icons are held to a 24 MiB budget (`IconBudget`) and trimmed on `TRIM_MEMORY_RUNNING_LOW`. The `.owl` read is shared between classification and compile for files up to 1 MiB (`SourceReads`), and stale task sweeps in `MainActivity` run through `Coalesced`. Guarded by `StartupSettingsTest`, `LinuxRequestsTest`, `IconBudgetTest`, `SourceReadsTest` and `CoalescedTest`. No timings are recorded.
Files: `linux/StartupSettings.kt`, `linux/LinuxRequests.kt`, `Runtime.kt`, `apps/AndroidApps.kt`, `apps/IconBudget.kt`, `widgets/SourceReads.kt`, `system/Coalesced.kt`, `MainActivity.kt`
User docs: none found (README has no on-demand text).

### Widget budgets and power choice
Each widget has a power choice, `balanced`, `economy` or `performance` (`WidgetPowerSettings`, `widget-power.json`, backup INCLUDE). `Ceilings` caps widget frames at 30 fps and doubles refresh intervals: economy always, balanced only while `PowerState.savingFrames`, performance never. Periodic work (`every`, `clock`) runs for live widgets, meaning the active home page and its neighbour (`WidgetEngine.isLive`). Waits share one monotonic next-due timer (`DueTimer`, with a 100 ms slack). A user can pause a widget's refreshes (`pausedRefreshes`). Per-widget counters (`WidgetUsage`) are in memory only. Guarded by `WidgetPowerTest`, `DueTimerTest` and `WidgetScheduleTest`. The 30 fps and 2x values are proposals.
Files: `widgets/runtime/WidgetPower.kt`, `widgets/runtime/DueTimer.kt`, `widgets/runtime/WidgetUsage.kt`, `widgets/runtime/WidgetInstance.kt`, `widgets/WidgetEngine.kt`
User docs: `assets/widgets/docs/declarations.md` (`every` while the page is live), `assets/widgets/docs/drawing.md` (`fps`).

### Admission and backpressure
`system/Admission` is a bounded slot pool per resource with three priorities: interactive (a widget the user has open), nearby (a live widget on screen) and deferrable (everything else). Deferrable work never takes reserved slots, a waiter moves up one priority per 5 s, and a full deferrable queue throws `AdmissionRefused`. Waiting suspends and never blocks the UI thread, and a block holding one admission cannot wait for another. Current users: guest commands (`ShellPool`, `guest-commands`: 3 slots, 1 reserved, 32 deferrable waiters), image decodes (`image-decodes`: 2 slots, 1 reserved, 16) and transfers (`traffic`: 4 slots, 1 reserved, 32). Guarded by `AdmissionTest`. Not built: promoting a queued request when its widget becomes visible.
Files: `system/Admission.kt`, `linux/GuestShell.kt`, `widgets/runtime/DecodedImages.kt`, `net/TrafficPolicy.kt`, `Runtime.kt`, `widgets/WidgetServices.kt`
User docs: none (internal).

### OWL invalidation (incremental rendering)
Each OWL property is one `derivedStateOf(structuralEqualityPolicy())` over `inst.eval` (`widgets/render/Props.kt`), so an unchanged result stops there. A shared list read by 100 nodes re-evaluates all 100 when one cell changes, and a component parameter re-evaluates on every read. The counts are the ones `InvalidationFixtureTest` records on the JVM. Narrowing the dependencies to single fields would need a new mechanism and has not been built. Evaluation counters (`WidgetInstance.evaluations`) run only while `EvalCounts.enabled`, which is on in debug builds, and they do not change output.
Files: `widgets/render/Props.kt`, `widgets/render/Render.kt`, `widgets/runtime/WidgetInstance.kt`, `widgets/runtime/EvalCounts.kt`
User docs: none found.

### Adaptive effects
`EffectGovernor` (`ui/EffectQuality.kt`) moves between three tiers: FULL (Frost blur at scale 8), REDUCED (scale 16) and MINIMAL (scale 16, and the terminal launch splash snaps instead of animating). It steps down after two overloaded 1 s windows (over 25% of time lost; a late frame is over 1.5 periods) and steps up after five calm windows (under 5%), with a 3 s dwell between steps. The floor comes from the widget power choice and `savingFrames`, and the transient tier is in memory only. It samples only while `LauncherState.frameMotion` is true, and `ANIMATOR_DURATION_SCALE == 0` turns decorative motion off in every tier. Guarded by `EffectQualityTest`. Thresholds are proposals.
Files: `ui/EffectQuality.kt`, `widgets/render/Frost.kt`, `ui/terminal/LaunchSplash.kt`, `ui/home/LauncherState.kt`, `ui/home/Launcher.kt`
User docs: none found.

### Image memory
Widget images are decoded at the pixel size of their box and shared through `DecodedImages`. One decode runs per key while pending, held entries are protected, unheld entries sit in an LRU up to 48 MiB (`IMAGE_BUDGET_BYTES`, on `IconBudget`), and superseded or disposed entries are dropped. Decodes go through `Admission("image-decodes")`, and a refused decode is requested again at the next composition. Intrinsic size stays the legacy header-derived size (`RasterPainter`), so layout does not depend on the sample. Per widget: at most 64 images on show and 32 MiB per decoded image (`WidgetImages`). Guarded by `DecodedImagesTest` and `ImageSizingTest`; decoding itself is checked only on a device.
Files: `widgets/runtime/DecodedImages.kt`, `widgets/runtime/ImageSizing.kt`, `widgets/runtime/WidgetImage.kt`, `widgets/runtime/WidgetImages.kt`, `widgets/render/Render.kt`, `apps/IconBudget.kt`
User docs: `assets/widgets/README.md` "Limits" (64 images on show); `assets/widgets/docs/nodes.md` "Images from the web".

### Memory budget
`system/MemoryBudget` is the engine's accounting point. Each pool registers an accuracy label (`EXACT`, `ESTIMATED`, `UNKNOWN`) and a role (`CACHE`, `LIVE`, `PERSISTENT`). Only `CACHE` pools are reclaimed, in stage order: obsolete previews first, then the owl compile cache. Limits are 96 MiB total with 16 MiB headroom. Optional reservations are refused at `TRIM_MEMORY_RUNNING_LOW` and above. `onTrimMemory` sets the cache target to half (running low, UI hidden), a quarter (moderate, background) or zero (critical, complete). Registered pools: app icons, fonts, glyph atlases, the Frost blur cache, live widgets, obsolete previews, owl compile cache and widget images. Guarded by `MemoryBudgetTest`. Device totals are not measured.
Files: `system/MemoryBudget.kt`, `Runtime.kt`, `widgets/render/Frost.kt`, `ui/terminal/GlyphAtlas.kt`, `linux/LauncherFont.kt`, `apps/AndroidApps.kt`, `widgets/WidgetEngine.kt`, `widgets/runtime/DecodedImages.kt`
User docs: none found.

### Frame scheduling
`widgets/render/FrameCoordinator` is one frame source per display, built on Compose's `withFrameNanos`, to which animated widgets register. It dispatches frames only to registered consumers, each at its own requested rate. A consumer unread for three frames (`unread >= 3`, unless it runs every frame) is parked. `Render.kt` registers a widget's clock while it is on screen and unregisters it when covered, so a static or covered page keeps no frame callback. Guarded by `FrameCoordinatorTest`, which uses a fake driver. Device traces, multi-display handoff and input latency were not measured.
Files: `widgets/render/FrameCoordinator.kt`, `widgets/render/Render.kt`, `widgets/runtime/WidgetInstance.kt`
User docs: `assets/widgets/README.md` "Limits" (a widget that draws slowly animates at half rate).

### Worker isolation (image decoding)
Image decoding runs in `ImageWorkerService`, declared `android:isolatedProcess="true"` in `app/src/main/AndroidManifest.xml`, behind `ImageDecodeCoordinator`. `InProcessImageWorker` is the fallback (`WidgetEngine.kt`). The isolated process contains native decoder crashes and out-of-memory kills. It gives no permissions and is not a security sandbox. `ImageWorkerLimits` bounds input (8 MiB), output (32 MiB), time (5 s), side (4096 px) and restarts (3 per 60 s). An input that fails three times is blocked. Replies that arrive after a cancel are discarded. Guarded by `ImageWorkerTest`.
Files: `widgets/runtime/ImageDecodeCoordinator.kt`, `widgets/runtime/IsolatedImageWorker.kt`, `widgets/runtime/ImageWorkerService.kt`, `widgets/runtime/ImageWorkerContract.kt`, `widgets/runtime/InProcessImageWorker.kt`, `app/src/main/AndroidManifest.xml`
User docs: none found.

### Guest priority
`GuestPriorityController` (`linux/GuestPriority.kt`) lowers the nice value of launcher-owned background processes to 10 while an interactive source is active: a focused terminal or Linux window, visible Linux windows, audio, or terminal input in the last 2 s. It also does so when the phone is hot. It restores them when the source ends. It acts only on processes it registered, after checking same UID and start time. It acts only after a probe shows the change can be reverted (`OsPrioritySupport`). Otherwise it keeps launcher-side scheduling: job runs and deferrable shell commands drop to one while busy. Policy is `adaptive` (default), `scheduling` or `off`, set in Settings > Linux and saved in `guest-priority.json`. Guarded by `GuestPriorityTest`.
Files: `linux/GuestPriority.kt`, `linux/GuestShell.kt`, `jobs/JobRunner.kt`, `ui/FocusOwnership.kt`, `ui/settings/LinuxScreen.kt`
User docs: none found.

### Traffic policies
`net/TrafficPolicy` applies a per-category policy (`widgets`, `agents`, `updates`) to transfers the launcher makes. Each has a mode (`unrestricted`, `unmetered`, `wifi`), an optional warning and cap in bytes, and a reset period (daily, weekly, monthly). `TrafficPolicyEngine.evaluate` refuses transfers when offline, when the network is unknown or metered (per mode), or when the cap is reached. Refused transfers wait in `DeferredTransferQueue` and are retried on connectivity change. Bytes are charged where the launcher reads them, and a read shared by several subscribers is charged once. Agent jobs are gated at launch only. The guest's own traffic is uncontrolled. Guarded by `TrafficPolicyTest`.
Files: `net/TrafficPolicy.kt`, `widgets/WidgetServices.kt`, `linux/Bootstrap.kt`, `theme/ThemeStore.kt`, `jobs/JobRunner.kt`, `ui/settings/TrafficScreen.kt`, `Runtime.kt`
User docs: none found.

### Resource lifecycle
`system/ResourceLedger` attributes engine resources to an `Owner` (id and generation). Each source subscription (`SOURCE`), shared stream process (`STREAM_PROCESS`) and terminal surface (`TERMINAL`) is a `Lease` that its holder closes. When an owner is retired its leases are unclaimed. A lease still open after its kind's grace (5 s, 10 s, 30 s) is overdue and names its owner. `snapshot()` runs on demand only and returns counts plus up to eight overdue examples. Stream processes close after their last claimant and a 5 s linger (`widgets/runtime/Streams.kt`). Guarded by `ResourceLedgerTest`, `SourceSubscriptionsTest` and `StreamsTest`. The graces are proposals.
Files: `system/ResourceLedger.kt`, `widgets/runtime/WidgetInstance.kt`, `widgets/runtime/Streams.kt`, `ui/home/TerminalTiles.kt`, `system/GuidedDiagnostics.kt`, `system/PowerDiagnostics.kt`, `Runtime.kt`
User docs: none found; the snapshot feeds the diagnostics builders.

### Cancellation
Stop reaches owned work. After `ResourceLedger.retire(owner)`, later `open` calls for that owner throw `RetiredOwnerException`, a `CancellationException`. `GuestShell.run` aborts its shell when the caller is cancelled and restarts it for the next command. `blockingIo` (`system/BlockingIo.kt`) aborts a blocking call when the awaiting coroutine is cancelled. `SharedRequests` cancels a shared run only when its last holder leaves. Side-effecting widget actions run to completion (`interruptible = false`). The Market install reports installed when its commit happened before a cancel (`installEnding`). Guarded by `GuestShellTest`, `BlockingIoTest`, `SharedRequestsTest`, `RemoteFilesTest`, `WidgetInstanceCancelTest` and `MarketInstallEndingTest`.
Files: `system/ResourceLedger.kt`, `linux/GuestShell.kt`, `system/BlockingIo.kt`, `system/SharedRequests.kt`, `widgets/WidgetServices.kt`, `widgets/Market.kt`
User docs: none found.

### Incremental compiler
`owl/src/main/kotlin/dev/omalauncher/widgets/lang/CompileCache.kt` holds reusable compile results in one LRU capped at 4 MiB (`DEFAULT_MAX_BYTES`). It has four kinds: parsed AST, compiled module, declaration and whole program. Module and program entries are keyed by content digests, language and `Compiler.LEVEL`, with dependency digests for modules. `RevisionGate` lets a result be published only for the current source digest. The cache is the `owl-compile-cache` pool, reclaimed in stage 2 of the memory budget. Guarded by `IncrementalCompilerTest` (owl). On the JVM `10-today.owl` compiled in 287 ms cold and 8.6 ms warm when this was measured.
Files: `owl/src/main/kotlin/dev/omalauncher/widgets/lang/CompileCache.kt`, `owl/src/main/kotlin/dev/omalauncher/widgets/lang/Compiler.kt`, `owl/src/main/kotlin/dev/omalauncher/widgets/lang/Ast.kt`, `widgets/WidgetEngine.kt`
User docs: none (authors do not see the cache).

### Expression optimization
`owl/src/main/kotlin/dev/omalauncher/widgets/lang/Compiler.kt` folds only pure expressions. A user `fn` is `pure` when its body reads no state, time, random, host or secret (`isPureExpr`), and `memoizable` when it is non-trivial. `&&`, `||` and `??` fold when their left side is constant. Within one `Budget.run` or `Budget.eval` scope, a memoizable call with equal arguments reuses its result, up to 512 entries (`MAX_MEMO_ENTRIES`, `Program.kt`). Builtins declared `pure = false`, such as `parseTime`, are never folded. Guarded by `ExpressionOptimizationTest`. JVM: `50-koi.owl` 200 frames went from 37.2 ms to 28.3 ms.
Files: `owl/src/main/kotlin/dev/omalauncher/widgets/lang/Compiler.kt`, `owl/src/main/kotlin/dev/omalauncher/widgets/lang/Program.kt`, `owl/src/main/kotlin/dev/omalauncher/widgets/lang/Builtins.kt`
User docs: none found.

### Demand-driven evaluation
Inactive branches are not evaluated. `Render.kt` returns before composing an element whose `visible` prop is false, including a component call's wrapper (`if (p.has("visible") && ...)`, added by this item). `WNode.If` composes only its taken branch, lazy lists compose only visible items, and a covered widget's clock parks. Off-screen triggers and sources are deliberately not gated, so no trigger, sample or stream is lost. Guarded by `InvalidationFixtureTest` (hidden `if`, `visible: false`, a handler reading a hidden `let`, nested conditions). Recomposition counts were not measured on a device.
Files: `widgets/render/Render.kt`, `widgets/render/Props.kt`, `widgets/render/Canvas.kt`, `widgets/runtime/WidgetInstance.kt`
User docs: `assets/widgets/docs/declarations.md` (`every` runs while the page is live: on screen or next to it).

### Collection diffs
For a keyed `For`, a list change keeps the state of items whose key is unchanged and invalidates only changed fields, positions and aggregates (`owl/src/main/kotlin/dev/omalauncher/widgets/lang/CollectionDiff.kt`). The diff falls back to full replacement when `matchedCount * 2 < max(old, new)` (`CollectionDiff.kt`, line 118) or when either list exceeds 2048 items (`DEFAULT_MAX_INDEX_ENTRIES`). Row-scoped node keys (`LocalForKey`, `Render.kt`) keep input focus and scroll state with their row, and `WidgetInstance.releaseForRows` frees state for rows that leave. Guarded by `CollectionDiffTest` (owl).
Files: `owl/src/main/kotlin/dev/omalauncher/widgets/lang/CollectionDiff.kt`, `widgets/render/Render.kt`, `widgets/render/Inputs.kt`, `widgets/runtime/WidgetInstance.kt`
User docs: none found for keyed `For` identity.

### OWL profiler
`widgets/runtime/OwlProfiler` is an off-by-default capture (`enabled` is false) of evaluation counts and sampled time per source site. It is bounded to 32 revisions with 256 entries each, and a capture expires after 5 minutes. `EvalTrace` in `owl/src/main/kotlin/dev/omalauncher/widgets/lang/Program.kt` carries source positions through compiled expressions, so counts attribute to the defining line and to the calling site. `EvalCounts.enabled` (on in debug builds) gates the per-evaluation counters. The diagnostics screen shows the snapshot only in debug builds. Guarded by `SourceAttributionTest` (owl) and `OwlProfilerTest`. Capture overhead and device numbers were not measured.
Files: `widgets/runtime/OwlProfiler.kt`, `widgets/runtime/EvalCounts.kt`, `owl/src/main/kotlin/dev/omalauncher/widgets/lang/Program.kt`, `ui/settings/DiagnosticsScreen.kt`
User docs: none found.

## The widget platform

### Widget permissions
Each widget has its own decision for thirteen `WidgetPermission` keys (location, calendar, calls, sms, notifications, airpods, speech, clipboard, apps, network, files, storage, guest), kept in `files/widget-permissions.json`. `ScopedServices` checks `allows` before a source, file, URL or shell call. `GUEST` is `broad`: it lets a widget run Linux commands with no per-widget limit. Revoking `GUEST` or `NETWORK` closes that widget's terminals or browsers, and `WidgetInstance.revoke` stops the sources they feed. Grants are device-bound in backup and reset on restore. Test: `WidgetPermissionsTest` (6 tests).
Files: `app/src/main/kotlin/dev/omalauncher/widgets/WidgetPermissions.kt`, `app/src/main/kotlin/dev/omalauncher/widgets/ScopedServices.kt`, `app/src/main/kotlin/dev/omalauncher/widgets/runtime/WidgetInstance.kt`, `app/src/main/kotlin/dev/omalauncher/backup/BackupSections.kt`
User docs: AGENT_GUIDE in `app/src/main/kotlin/dev/omalauncher/widgets/WidgetEngine.kt` ("Each widget has its own permissions"); `docs/android.md`.

### Capability registry
`Capabilities` (`system/Capabilities.kt`) answers availability for eleven `Capability` keys: linux, gpu, speech, display.external, airpods, location, calendar, calls, sms, system.actions, wallpaper. Each `CapabilityFact` has a `CapabilityState` (available, unsupported, disabled, blocked, unknown) and an optional reason, produced by a per-key provider behind `CapabilityProvider`. Availability is not authority: a widget still needs its own `WidgetPermission`, whose `capability` field links the two. OWL reads it as `android.capabilities`, and the Linux CLI as `omalauncher capabilities` through `PhoneBridge` (answer version 1). The widget permission dialog reads it. Test: `CapabilitiesTest` (18 tests).
Files: `app/src/main/kotlin/dev/omalauncher/system/Capabilities.kt`, `app/src/main/kotlin/dev/omalauncher/widgets/WidgetServices.kt`, `app/src/main/kotlin/dev/omalauncher/linux/PhoneBridge.kt`, `app/src/main/kotlin/dev/omalauncher/ui/home/WidgetPermissionsDialog.kt`
User docs: `docs/android.md` (`android.capabilities`); AGENT_GUIDE (`omalauncher capabilities`).

### Shared sources
`SharedSourceRegistry` (`widgets/runtime/SharedSourceRegistry.kt`) lets equivalent public `http` GETs share one in-flight request across the widgets that asked for it. `PolledBatchCache` in the same file samples the polled `device`, `system`, `network` and `power` reads once per scheduler batch. `SourceSharingPolicy` decides eligibility: a GET with no body, credentials, sensitive headers, private hosts or secret hosts, and an identical URL, headers, pin, timeout, provider, profile, permission scope and network generation. Each subscriber applies its own handling to the raw response. Bounds: 64 in-flight entries (`SharedSourceRegistry.MAX_ENTRIES`) and 16 batch entries (`PolledBatchCache`). Android push flows are shared per source name in `WidgetServices`. Tests: `SharedSourceRegistryTest` (6 tests), `WidgetInstanceHttpTest`.
Files: `app/src/main/kotlin/dev/omalauncher/widgets/runtime/SharedSourceRegistry.kt`, `app/src/main/kotlin/dev/omalauncher/widgets/WidgetServices.kt`
User docs: none found. Sharing is automatic and has no authoring knob.

### Scoped events
`WidgetEventBroker` carries `emit` from a widget's `output` port to the `input` ports of connections the user approved (`WidgetConnections`, `widget-connections.json`). Sender and receiver are installation IDs. Both widgets' permissions are checked on publish and again when a queue drains; a failed check drops the event with a `DropReason`. Limits: 16,384-byte payloads, 32 queued events per connection, 4 hops, the last 32 drops kept. Unlinking, permission changes and receiver removal clear queues. An `emit` inside `atomic { }` goes out after the block commits. Tests: `WidgetEventsTest` (6), owl `EventPortsTest` (4).
Files: `app/src/main/kotlin/dev/omalauncher/widgets/runtime/WidgetEventBroker.kt`, `app/src/main/kotlin/dev/omalauncher/widgets/runtime/WidgetInstance.kt`, `app/src/main/kotlin/dev/omalauncher/widgets/WidgetConnections.kt`, `app/src/main/kotlin/dev/omalauncher/widgets/WidgetEngine.kt`, `owl/src/main/kotlin/dev/omalauncher/widgets/lang/Parser.kt`, `owl/src/main/kotlin/dev/omalauncher/widgets/lang/Schema.kt`
User docs: `docs/declarations.md` (`input`, `output`), `docs/handlers.md` (`emit`).

### Widget storage
`WidgetStorage` (`widgets/WidgetStorage.kt`) gives a widget with the `STORAGE` permission two namespaces under `files/`: durable `widget-storage/` (128 records, 256 KiB per item, 2 MiB total) and discardable `widget-storage-cache/` (256 records, 512 KiB per item, 4 MiB total). Widget ids (at most 128 characters, `validWidgetId`) and keys (at most 256) are validated. A write checks item size, record count and total bytes, then replaces the file atomically (`AtomicFiles.write`). Over a limit it returns `full`; a stale version returns `conflict`. Backup: durable is SENSITIVE, cache REBUILDABLE. Tests: `WidgetStorageTest` (9 tests), owl `StorageLangTest` (4 tests).
Files: `app/src/main/kotlin/dev/omalauncher/widgets/WidgetStorage.kt`, `app/src/main/kotlin/dev/omalauncher/backup/BackupSections.kt`, `owl/src/main/kotlin/dev/omalauncher/widgets/lang/Schema.kt`
User docs: `docs/declarations.md` (storage sources), `docs/handlers.md` (storage actions).

### Local components
Library files live in `components/` inside the widgets folder (`WidgetEngine.componentsDir`). A widget imports named exports with `import X from "name"`. `FileModuleResolver` resolves a name only to a file under that folder: URLs, drive paths, `.` or `..` segments and links out of the folder are refused. `Compiler` caps a widget at 32 modules (`MAX_MODULES`) and import depth at 8 (`MAX_IMPORT_DEPTH`). `ComponentExtractor` plans extraction and "make local copy"; `WidgetEngine.extractComponent` and `makeLocalCopy` run it, and `ui/files/EditorScreen.kt` calls them. Store sharing bundles only the reachable exported definitions. Tests: owl `ModuleTest` (9 tests), owl `CompatibilityCheckTest`, app `CompatibilityStoreTest`.
Files: `owl/src/main/kotlin/dev/omalauncher/widgets/lang/ModuleResolver.kt`, `owl/src/main/kotlin/dev/omalauncher/widgets/lang/ComponentExtractor.kt`, `owl/src/main/kotlin/dev/omalauncher/widgets/lang/Compiler.kt`, `app/src/main/kotlin/dev/omalauncher/widgets/WidgetEngine.kt`, `app/src/main/kotlin/dev/omalauncher/widgets/CompatibilityStore.kt`, `app/src/main/kotlin/dev/omalauncher/ui/files/EditorScreen.kt`
User docs: `docs/declarations.md` (import, export), `docs/sharing.md` (bundling of components).

### OWL functions
`fn name(params) = expr` (`Parser`, `Decl.Fn`) defines a named expression helper; `export fn` makes it importable from `components/`. `Compiler.compileFn` compiles the body to the existing expression evaluator. Recursion, direct or indirect, is a compile error that names the call chain, and nesting stops at 64 (`MAX_FN_DEPTH`). Names start with a lowercase letter. Introduced at SINCE_MIX 1 (`FN_DECL`, `EXPORT_FN`). Test: owl `FunctionTest` (7 tests).
Files: `owl/src/main/kotlin/dev/omalauncher/widgets/lang/Parser.kt`, `owl/src/main/kotlin/dev/omalauncher/widgets/lang/Compiler.kt`, `owl/src/main/kotlin/dev/omalauncher/widgets/lang/Schema.kt`
User docs: `docs/declarations.md` (`fn`), `docs/expressions.md` (`export`).

### Parameter types
Component parameters and `input`/`output` ports can carry a type: `number`, `text`, `bool`, `color`, `list`, `map`, `gradient` or `event`, nullable with `?` (`ParamKind` and `ParamType` in `Ast.kt`; read by `Parser.parsePortType`). A statically known argument is checked at the call site. A dynamic argument that does not match is reported with the declared location (`Compiler.checkedArg`). Untyped parameters keep their old behaviour. Introduced at SINCE_MIX 1 (`PARAM_TYPE`). Tests: owl `LangTest` (typed-params case), owl `ModuleTest` (extract-typed case).
Files: `owl/src/main/kotlin/dev/omalauncher/widgets/lang/Ast.kt`, `owl/src/main/kotlin/dev/omalauncher/widgets/lang/Parser.kt`, `owl/src/main/kotlin/dev/omalauncher/widgets/lang/Compiler.kt`
User docs: `docs/declarations.md` (typed `input` and `output` ports, lines 20-21).

### Hot reload
`planHotReload` (`widgets/runtime/HotReload.kt`) decides whether an edited widget keeps its running instance. It returns a cold plan (stop and start over) for a deliberate cold reload, a frozen widget, changed permissions, or a changed widget id, kind or Linux need. Otherwise a hot plan goes to `WidgetInstance.commitHotReload`, which transfers terminal focus, and the old instance stops. Otherwise `WidgetInstance.adopt` copies state, sources and trigger history by name and class (triggers by position and kind). `WidgetEngine.reload` reuses a widget's previous compile unless its file stamp, its imported modules or its language changed. Test: `HotReloadTest` (7 tests).
Files: `app/src/main/kotlin/dev/omalauncher/widgets/runtime/HotReload.kt`, `app/src/main/kotlin/dev/omalauncher/widgets/runtime/WidgetInstance.kt`, `app/src/main/kotlin/dev/omalauncher/widgets/WidgetEngine.kt`
User docs: none found (host behaviour).

### Atomic state
`atomic { ... }` (handlers and triggers, SINCE_MIX 1) publishes its state writes together. `WidgetInstance.atomic` runs them in one Compose `MutableSnapshot`: reads inside see the block's own writes, while observers, triggers and saves see only the committed result. An exception discards the whole block and is rethrown. Nested blocks merge into the outermost one. The compiler refuses anything but state writes, `let` and `if` inside a block. Tests: app `WidgetInstanceAtomicTest` (10 tests), owl `LangTest` (atomic cases).
Files: `app/src/main/kotlin/dev/omalauncher/widgets/runtime/WidgetInstance.kt`, `owl/src/main/kotlin/dev/omalauncher/widgets/lang/Compiler.kt`, `owl/src/main/kotlin/dev/omalauncher/widgets/lang/Parser.kt`, `owl/src/main/kotlin/dev/omalauncher/widgets/lang/Program.kt`
User docs: `docs/handlers.md` (atomic block), `docs/versions.md`.

### Notification source
Legacy `android.notifications` (`widgets/runtime/Notifications.kt`) lists at most 50 records and hides ongoing, foreground, summary and untitled ones. The opt-in `android.notifications(all: true)` (SINCE_MIX 1) reads every active record in pages through `notifications("page", cursor, limit)` (default 100, at most 1000), and each snapshot carries a `revision`. `NotificationSnapshotStore` (`NotificationFeed.kt`) keeps six revisions. `notifications("detail", key)` returns up to 50 lines and 50 messages. Images are cached in `NotificationImageCache` (16 entries, 8 MiB), and `ScopedServices.androidImage` refuses `notif:` images without the `NOTIFICATIONS` permission. Records come from `MediaListener`, which needs notification access. Tests: `NotificationFeedTest` (5 tests), owl `LangTest` (`extendedNotificationsRequireOwl31AndSupportTwoPanelStyles`).
Files: `app/src/main/kotlin/dev/omalauncher/widgets/runtime/Notifications.kt`, `app/src/main/kotlin/dev/omalauncher/widgets/runtime/NotificationFeed.kt`, `app/src/main/kotlin/dev/omalauncher/widgets/runtime/Media.kt`, `app/src/main/kotlin/dev/omalauncher/widgets/ScopedServices.kt`
User docs: `docs/android.md` (`android.notifications`), `docs/handlers.md` (notification commands), `examples/98-notifications.owl`.

### Notification publishing
`notify` has a legacy form (one or two arguments) and an object form, `notify({ id, title, mode, style, ... })`, plus `notifyCancel(id)`. `NotifyHub` posts. `PublishedNotificationStore`, held by `WidgetEngine`, keeps each producer's entries in memory with their IDs, generations and per-destination results. Modes: `android`, `internal`, `both`. Custom `data` is checked by `NotificationDataValidator` (16 KiB, depth 8, 128 nodes) and never sent to Android. Per 2-second window: 8 new posts per producer, 20 updates per notification. Also 3 actions, 7 lines, 20 messages, 540 px images, 128-character IDs. Tests: app `NotificationPublisherTest` (5), `NotifyTest`, owl `NotifyLangTest` (4).
Files: `app/src/main/kotlin/dev/omalauncher/system/Notify.kt`, `app/src/main/kotlin/dev/omalauncher/widgets/runtime/NotificationPublisher.kt`, `app/src/main/kotlin/dev/omalauncher/widgets/WidgetEngine.kt`, `app/src/main/kotlin/dev/omalauncher/widgets/WidgetServices.kt`
User docs: `docs/declarations.md` and `docs/handlers.md` (`notify`), AGENT_GUIDE (`notify({ ... })`, `notifyCancel`, `on notify each`).

### Notification reliability
Fixes in the existing contract, in `Notifications.kt` and the stock `controls.owl` (version 1.3). A dismissed key stays hidden only while its posting time matches (`swipedAt`), so a repost shows. `ShownButtons` remembers the buttons the last snapshot showed, and `control("action", key, i)` presses button `i` only if its title and reply flag still match. One item that fails to build is skipped and the snapshot still goes out. A tap on a granted but disconnected listener asks Android to rebind (`rebindListener`) instead of opening settings. Test: `NotificationActionsTest` (6 tests).
Files: `app/src/main/kotlin/dev/omalauncher/widgets/runtime/Notifications.kt`, `app/src/main/kotlin/dev/omalauncher/widgets/runtime/Media.kt`, `app/src/main/assets/widgets/controls.owl`
User docs: `docs/android.md` (`android.notifications`).

### Network source (android.connectivity)
`android.connectivity` (SINCE_MIX 1) is event-driven. `Connectivity` (`widgets/runtime/Connectivity.kt`) registers a default-network callback only while a widget collects it, and `WidgetServices` shares that one flow per source name. Its state is none, unknown, reachable or validated, plus transports, VPN, metered and Wi-Fi quality (`signal`, `rssi`, `linkSpeed`, `rxLinkSpeed`, `frequency`) read from `WifiInfo`. SSID and BSSID are never read. Only `ACCESS_NETWORK_STATE` is needed (manifest and play allowlist). `WidgetServices` also keeps one start-up default-network callback that bumps the shared-HTTP network generation. Test: `ConnectivityTest` (5 tests).
Files: `app/src/main/kotlin/dev/omalauncher/widgets/runtime/Connectivity.kt`, `app/src/main/kotlin/dev/omalauncher/widgets/WidgetServices.kt`, `owl/src/main/kotlin/dev/omalauncher/widgets/lang/Schema.kt`
User docs: `docs/android.md` (`source c = android.connectivity`).

### Temporary tiles
A temporary tile is a widget on Home with no permanent grid cell. `TemporaryTiles` (`widgets/TemporaryTiles.kt`) stores leases in `files/temporary-tiles.json` (version 1, backup INCLUDE). Durations are 5 minutes, 30 minutes, 2 hours, or until the widget calls `launcher("done")` with its own token. Deadlines run on elapsed realtime with a boot estimate; a boot or wall-clock change over 2 seconds (`BOOT_SLACK_MS`) ends the lease. Terminals and faces cannot be temporary. Engine entry points: `WidgetEngine.showTemporarily`, `pinTemporary`, `dismissTemporary`. Tests: `TemporaryTilesTest` (22 tests), `TemporaryLeaseTest` (2 tests).
Files: `app/src/main/kotlin/dev/omalauncher/widgets/TemporaryTiles.kt`, `app/src/main/kotlin/dev/omalauncher/widgets/WidgetEngine.kt`, `app/src/main/kotlin/dev/omalauncher/backup/BackupSections.kt`
User docs: `docs/home.md` (Temporary tiles), `docs/handlers.md` (`launcher("done")`).

### Quick view
Quick view opens a widget's `screen { }` in a popup anchored to its tile (`QuickViewPopup`, at most 360 by 480 dp with a 12 dp margin). The popup shares the tile's instance, so the screen and tile do not duplicate sources. Entry points: the edit bar's "quick view" action and a `quick:<file>` gesture (`GestureAction.QUICK`). A widget with no screen, a terminal-screen widget, or a face gets no quick view (`offersQuickView`). A gesture opens one only when the tile is on the active page. Tests: app `QuickViewTest` (5 tests), app `GestureActionTest`, owl `ScreenTerminalTest` (5 tests).
Files: `app/src/main/kotlin/dev/omalauncher/ui/home/QuickView.kt`, `app/src/main/kotlin/dev/omalauncher/ui/home/GestureAction.kt`, `app/src/main/kotlin/dev/omalauncher/widgets/WidgetEngine.kt`, `app/src/main/kotlin/dev/omalauncher/ui/home/Home.kt`
User docs: `docs/screens.md` (quick view, lines 42-43), `examples/85-quick.owl`.

## Input and home screen

### Gestures and system actions

Home's swipes, double tap, two-finger slides and pinches each take an action string from `gestures.*` in style.toml. `GestureAction.of` parses it: `none`, `lock`, a panel file name, `launcher:<word>`, `quick:<file>`, `action:<id>`, or a system action (`shade`, `quick-settings`, `recents`, `power`). `LauncherActions` runs the `launcher(...)` words for widgets and gestures alike. System actions go through the `ScreenLock` accessibility service, which the play build does not declare, so there they show as unavailable. Resolve the string at use, not at parse. Enable a system action only when `ScreenLock.declared` says so, never by flavor.

Files: `ui/home/Gestures.kt`, `ui/home/GestureAction.kt`, `ui/home/LauncherActions.kt`, `ui/home/DoubleTaps.kt`, `ui/home/TwoFingers.kt`, `system/ScreenLock.kt`, `theme/Style.kt`
User docs: `assets/widgets/docs/panels.md` (gesture settings, two-finger keys), `handlers.md` (`launcher(...)` words), `defaults.toml` (setting text from `theme/Style.kt`)

### Keyboard, pointer, clipboard and displays

Keys, pointers and clipboard for Linux windows and the built-in terminal, external displays, and the landscape home layout. `wayland/Keys.kt` maps keys; `Keys.gamepad` maps A, B, L1 and R1 when `window.gamepad = keyboard`. `ui/WindowInput.kt` handles pointers. `wayland/Clipboard.kt` carries text and primary selection; a copied image (32 MiB at most) goes to Android's clipboard through `wayland/ClipboardImages.kt`. `system/Displays.kt` picks the launch display (`window.external-display = off|auto`) and falls back to the phone when one is denied, private or removed. `wayland/WaylandServer.kt` keeps one `wl_output` per display. `home.landscape-layout` gives landscape its own `[landscape]` pages.

Files: `ui/Keyboard.kt`, `wayland/Keys.kt`, `ui/WindowInput.kt`, `wayland/Clipboard.kt`, `wayland/ClipboardImages.kt`, `wayland/WaylandServer.kt`, `wayland/FractionalScale.kt`, `system/Displays.kt`, `ui/home/Home.kt`
User docs: README.md "Keyboard and gamepad"; `assets/widgets/docs/keybar.md`; `home.md` (landscape layout); `defaults.toml` (`window.*`, `terminal.opacity`)

### Input routing

`InputRouter` (`ui/InputRouting.kt`) decides which surface receives each key and pointer sequence (`routeKey`, `beginPointer`, `updatePointer`, `endPointer`). `MainActivity`, `LinuxWindowActivity` and `InstantActivity` call it instead of deciding among themselves. It releases held keys and buttons on `onDeviceRemoved`, `onFocusLost` and `onTransfer`. Invariant: one input yields one action or one guest key. Platform-reserved keys (per `KeyboardBridge` in `ui/Keyboard.kt`) and IME text composition stay on their native paths.

Files: `ui/InputRouting.kt`, `ui/Keyboard.kt`, `MainActivity.kt`, `LinuxWindowActivity.kt`, `InstantActivity.kt`
Tests: `InputRoutingTest`, `TerminalKeyboardTest`
User docs: README.md "Keyboard and gamepad" (behaviour only; the router is internal)

### Focus ownership

`ui/FocusOwnership.kt` gives each screen and display a `FocusScope` in `FocusRegistry` (reached as `FocusOwners.registry`), with a recorded target and a generation. Overlays push an `OverlayFrame`; dismissing one restores the previous target. `ui/KeyFocus.kt` records and requests focus through that registry. Invariant: a callback from a replaced view or a dismissed overlay is dropped by its generation. Hover never takes text focus, and one window or display's focus change never clears another's.

Files: `ui/FocusOwnership.kt`, `ui/KeyFocus.kt`
Tests: `FocusOwnershipTest`
User docs: none found (internal)

### Drag and drop

Content dropped from another app onto home or the prompt bar is handled by `system/DragDropImporter.kt` (`DragEventExtractor`, `DragDropValidator`, `DropLimits`, `DragDropStaging`) and the preview in `ui/DragDropUi.kt`. A drop checks MIME, count and size before it is accepted. A grant is requested only for an accepted drop and released in `finally`; content is copied into bounded private staging first. A drop executes and sends nothing: a text drop fills a draft. Invariant: a cancelled drop moves no original, holds no grant, and gives access to no other file. An OWL node receives a drop only when it declares `drop: [...]` and the user confirms.

Files: `system/DragDrop.kt`, `system/DragDropImporter.kt`, `ui/DragDropUi.kt`, `ui/home/PromptBar.kt`
Tests: `DragDropTest`
User docs: `assets/widgets/docs/handlers.md` (`onDrop`, `drop` payload)

### Workspaces

A workspace is a saved home layout with its own pages and optional launch list. `widgets/WorkspaceStore.kt` keeps them under `files/workspaces/` (`LauncherData.workspacesDir`): `workspaces.toml` is the index, one file per layout. `switchTo` saves the outgoing layout and swaps the active one inside a `ConfigTransaction`, so a failed validation or write returns to the previous workspace. `ui/home/WorkspacesScreen.kt` is the switcher. `widgets/WorkspaceSessionStore.kt` keeps `session-restore.json` for the after-restart checklist; its project items name the project and agent, and the session to reopen is resolved at restore through `ProjectStore.latestSession`, not stored there. Invariant: a switch launches nothing, copies no secrets or device bindings, and keeps Android widgets of inactive workspaces bound.

Files: `widgets/WorkspaceStore.kt`, `widgets/WorkspaceSessionStore.kt`, `ui/home/WorkspacesScreen.kt`, `storage/ConfigTransaction.kt`, `storage/LauncherData.kt`
Tests: `WorkspacesTest`
User docs: `assets/widgets/docs/handlers.md` (`launcher("workspaces")`, `launcher("workspace:<id>")`)

### Search

The drawer's search runs the sources in `search/SearchSources.kt` (`SearchSource`: windows, workspaces, actions, settings, calculator, contacts, files, packages, web) through `search/SearchEngine.kt`, off the main thread, dropping replies from older queries. `AppSearch` in `owl/src/main/kotlin/dev/omalauncher/widgets/lang/AppSearch.kt` scores every hit, so apps rank first. A non-app hit takes Enter only when it is exact and no app is a strong match. The `calc` builtin (`owl/.../lang/Calc.kt`) is a pure parser with no eval. Contacts and files are off by default (`search.sources`). The file index (`search/FileSearchIndex.kt`) is rebuildable. Invariant: Enter on an app never opens a contact or a file.

Files: `search/SearchEngine.kt`, `search/SearchSource.kt`, `search/SearchSources.kt`, `search/FileSearchIndex.kt`, `system/Contacts.kt`, `ui/home/AppDrawer.kt`, `owl/src/main/kotlin/dev/omalauncher/widgets/lang/AppSearch.kt`, `owl/src/main/kotlin/dev/omalauncher/widgets/lang/Calc.kt`
Tests: `SearchEngineTest`, owl `AppSearchTest`, owl `CalcTest`
User docs: `assets/widgets/docs/android.md` (`android.search` source), `handlers.md` (`webSearch`), `defaults.toml` (`search.*`)

### Search input: Russian layout, aliases, input modes

Matching in owl's `AppSearch` tries literal names and aliases first, then keyboard-layout pairs (`LayoutPair`, Russian and English), transliteration (`RuEnTranslit`), and typos, with match kinds `TYPO`, `TRANSLIT` and `LAYOUT` so exact matches stay first. Personal aliases are stored in `search/SearchAliases.kt`. `search/InputMode.kt` reads a leading mode token (`@`, `>`, `/`, `#`, `=`, `:`, `!`). With `search.input-mode = explicit`, Enter sends to an agent only via `@`. Invariant: no fuzzy match authorises a command, agent request or web query. Pasted text stays inert.

Files: `owl/src/main/kotlin/dev/omalauncher/widgets/lang/AppSearch.kt`, `search/SearchAliases.kt`, `search/InputMode.kt`, `apps/AppUsage.kt`, `ui/home/PromptBar.kt`
Tests: `SearchAliasesTest`, `InputModeTest`, owl `AppSearchTest` (Russian fixtures)
User docs: `assets/widgets/docs/android.md` (aliases, `explicitOnly`), `defaults.toml` (`search.input-mode`)

### Android actions: selected text and app shortcuts

`ProcessTextActivity.kt` receives text selected in another app as inert input. `actions/SelectedTextActions.kt` (`SelectedTextStore`, `SelectedTextRouter`) offers the user's authorised actions with the destination shown, and sends nothing outside until the user confirms. `apps/AndroidApps.kt` `offered` returns up to four enabled shortcuts per app, held in `OfferedShortcutCache` and rechecked before launch. `ui/home/ShortcutMenu.kt` shows them. Invariant: selected text never runs an action by itself, and a locked profile exposes no action data.

Files: `ProcessTextActivity.kt`, `actions/SelectedTextActions.kt`, `apps/AndroidApps.kt`, `ui/home/ShortcutMenu.kt`
Tests: `AndroidActionsTest`, `OfferedShortcutsTest`
User docs: `assets/widgets/docs/handlers.md` (`appAction(...)` menu words); none found for selected text

### Icons: shape, overrides, pack coverage, proposals

`apps/IconShape.kt` cuts icons to a shape and adds the backplate in `AndroidApps.kt` `render`, shared by home, drawer, strip and folders. `apps/IconOverrides.kt` reads `files/icons/overrides.toml`; an override beats the icon pack. `apps/IconPack.kt` `covers` tells "not in pack" from "failed to load". Proposals (`apps/IconProposals.kt`) sit in `files/icons/proposals/<id>/` and change no icon until the user taps Apply. Invariant: a proposal never applies itself. Backup: overrides included, proposals transient.

Files: `apps/IconShape.kt`, `apps/IconOverrides.kt`, `apps/IconOverrideFile.kt`, `apps/IconImages.kt`, `apps/IconPack.kt`, `apps/IconProposals.kt`, `apps/AndroidApps.kt`, `ui/settings/IconsScreen.kt`
Tests: `IconShapeTest`, `IconOverrideFileTest`, `IconImagesTest`, `IconPackTest`, `IconProposalsTest`
User docs: `assets/widgets/docs/android.md` (`icons.monochrome-drawer`, shape and backplate words); `defaults.toml` (`icons.*`); the proposals folder is in the guest's AGENT_GUIDE (`widgets/WidgetEngine.kt`)

### Animations: app open, close and back

`apps/AppTransition.kt` holds one model, `AppTransition`, with presets `none`, `reveal`, `scale` and `fade`, and `IconBoundsRegistry`, which records real tile bounds at tap time. Android app launches use it through `apps/AppOpenAnimation.kt`. Linux and OWL windows open and close with it in `InstantActivity.kt`, which also has `PredictiveLeaveBack`, enabled on `LinuxWindowActivity` and `OwlAppActivity`. `ui/home/Launcher.kt` dims home, and blurs it only on API 31+ at the FULL effect tier. Invariant: with system animations off, everything is instant, and geometry from an old generation is discarded. Closing a foreign Android app is not animated.

Files: `apps/AppTransition.kt`, `apps/AppOpenAnimation.kt`, `InstantActivity.kt`, `LinuxWindowActivity.kt`, `OwlAppActivity.kt`, `ui/home/Launcher.kt`, `theme/Style.kt`
Tests: `AppTransitionTest`
User docs: `defaults.toml` only (`animation.*`, `home.app-animation`)

### Wallpaper behind home and system sync

`theme/HomeBackdrop.kt` reads `home.background`: the theme's colour or image (`OWN_COLOR`, `OWN_IMAGE`), or `ANDROID`, where Android's own static or live wallpaper shows and `ui/home/Launcher.kt` draws nothing behind home. `theme/SystemWallpaper.kt` can mirror the theme background to Android's home and lock wallpaper, off by default, with `SET_WALLPAPER` in the manifest and `app/play-permissions.txt`. Its state is `wallpaper-sync.json`, a DEVICE_BOUND backup section, so a restored style file cannot turn device writes on. Invariant: the launcher writes Android's wallpaper only from `wallpaper-sync.json`.

Files: `theme/HomeBackdrop.kt`, `theme/SystemWallpaper.kt`, `theme/WallpaperPick.kt`, `theme/OmarchyWallpaperService.kt`, `ui/home/Launcher.kt`
Tests: `HomeBackdropTest`, `SystemWallpaperTest`, `WallpaperPickTest`
User docs: `defaults.toml` (`home.background`, wallpaper keys); `assets/widgets/docs/wallpapers.md` covers `wallpaper` files, not this setting

### Android widgets on home

`widgets/android/AndroidWidgets.kt` owns the one `AppWidgetHost` and its `LauncherAppWidgetHostView`; `MainActivity` calls `startListening` and `stopListening`. A binding tries `bindAppWidgetIdIfAllowed` first and otherwise opens the system bind consent (`ACTION_APPWIDGET_BIND`). Binding ids live per device in `android-widgets.json` in `noBackupFilesDir` (`widgets/android/AndroidWidgetIds.kt`, Versioned). The portable layout holds only a placement id, provider and size. A `stack` tile (`ui/home/StackTile.kt`) holds any tiles, one active at a time, swiped vertically. Invariant: Android's binding ids never appear in `layout.toml`. A missing binding shows the missing-widget text (`home_android_widget_missing`) until set up again.

Files: `widgets/android/AndroidWidgets.kt`, `widgets/android/AndroidWidgetIds.kt`, `widgets/HomeFile.kt`, `ui/home/AndroidWidgetTile.kt`, `ui/home/StackTile.kt`, `MainActivity.kt`
Tests: `AndroidWidgetIdsTest`, `StackTest`
User docs: `assets/widgets/docs/home.md` (`androidwidget` and `stack` tile fields)

### Terminal handoff: moving a live terminal

`terminal/TerminalHandoff.kt` keeps one record per running terminal (backend `WAYLAND` or `BUILT_IN`, host `Tile` or `Window`) and the transfer tickets that move it. `ui/home/TerminalTiles.kt` `expand` and `returnToTile` move a Wayland tile terminal to a window and back. The built-in terminal (`ui/terminal/TerminalWindows.kt`, `terminal/TerminalSession.kt`) keeps its session across view recreation. Invariant: the two backends are never converted into each other, a failed transfer leaves the original usable, a second tap starts no second command, and session ids are process-local and never backed up.

Files: `terminal/TerminalHandoff.kt`, `terminal/TerminalSession.kt`, `ui/home/TerminalTiles.kt`, `ui/terminal/TerminalWindows.kt`, `ui/terminal/NativeTerminalView.kt`
Tests: `TerminalHandoffTest`, `TerminalSessionTest`
User docs: `assets/widgets/docs/handlers.md` (`terminal(...)` only); none found for expand or return

## Linux, Android integration and agents

### Linux desktop notifications
Notifications from Linux apps (`notify-send`, Chromium, Electron) appear on Android with their buttons. `dbus/NotificationsService.kt` owns `org.freedesktop.Notifications` on the session bus through the client in `dbus/DbusClient.kt`, and `Runtime.kt` builds it as the `DbusNotificationsAdapter`. The launcher is the bus peer, so ActionInvoked and NotificationClosed go back over the same connection. Auth is AUTH EXTERNAL with the app UID, then 0; never ANONYMOUS. If auth fails the adapter stays off and `omalauncher notify` still works. Past 5 per sender per 2 s, a notification replaces that sender's latest one; past 20 in total per 5 s it is not posted. On/off and the mute list are in `linux-notifications.json` (`dbus/LinuxNotificationsStore.kt`, `Versioned`). Tests: `NotificationsServiceTest`, `LinuxNotificationsStoreTest`, `NotifyTest`.

Files: `dbus/NotificationsService.kt`, `dbus/DbusClient.kt`, `dbus/DbusWire.kt`, `dbus/LinuxNotificationsStore.kt`, `linux/SessionBus.kt`, `system/Notify.kt`, `ui/settings/LinuxScreen.kt`
User docs: README.md (paragraph after the command list, line 80)

### Desktop portals
The launcher is the backend of `xdg-desktop-portal` (`org.freedesktop.impl.portal.desktop.omalauncher`). `dbus/PortalService.kt` serves it on the same D-Bus client as notifications. It advertises FileChooser (OpenFile and SaveFile, staged in `dbus/PortalFiles.kt` and shown through `PickActivity.kt`), OpenURI (http and https only), Notification, Inhibit (`FLAG_KEEP_SCREEN_ON` in `LinuxWindowActivity.kt`) and Settings (color-scheme, accent-color). SaveFiles and OpenFile fd transfer answer NotSupported. The toggle is `desktop-portal.json` (`dbus/DesktopPortalStore.kt`); turning it on installs `xdg-desktop-portal` through the `desktop-portal-1` step (`linux/Bootstrap.kt`), and `linux/Proot.kt` sets `GTK_USE_PORTAL=1` while it is on. Test: `PortalServiceTest`.

Files: `dbus/PortalService.kt`, `dbus/PortalFiles.kt`, `dbus/DesktopPortalStore.kt`, `PickActivity.kt`, `LinuxWindowActivity.kt`, `linux/Bootstrap.kt`, `linux/Proot.kt`
User docs: README.md (line 80)

### Share into Linux apps
A file shared from Android can be copied into the guest and opened in a Linux app whose desktop entry declares its MIME type. `ShareInActivity.kt` handles it, through the `ShareToLinux` alias, which `AndroidManifest.xml` ships with `enabled="false"`; the activity enables it only when the user's share setting is on (line ~222). Desktop entries are parsed in `linux/LinuxApps.kt`: `parseDesktopExec` rejects ambiguous forms, and `buildExecArgv` passes paths as arguments and refuses shell wrappers with arguments. Test: `ShareInTest`, `LinuxAssociationsTest` (parse and argv cases).

Files: `ShareInActivity.kt`, `linux/LinuxApps.kt`, `app/src/main/AndroidManifest.xml`
User docs: README.md (line 80 and lines 105-108)

### Linux documents in the document picker
Android's document picker can browse folders the user chose from the Linux guest. `storage/LinuxDocumentsProvider.kt` is the `DocumentsProvider` (authority `${applicationId}.documents`, `MANAGE_DOCUMENTS`, declared in `AndroidManifest.xml`). `storage/LinuxDocuments.kt` decides what is visible: only folders the user enabled (suggested: Downloads, Documents, Pictures, Projects), and read-only until set writable; disabling clears writable. Paths are walked with `NOFOLLOW_LINKS`, leaves opened with `O_NOFOLLOW`, and hard links (`st_nlink > 1`) refused. Writes are staged and committed only if the folder is still enabled, writable and at the same generation. Config is `linux-documents.json` (device-bound in backup). Test: `LinuxDocumentsTest`.

Files: `storage/LinuxDocuments.kt`, `storage/LinuxDocumentsProvider.kt`, `backup/BackupSections.kt`, `ui/settings/LinuxScreen.kt` (`LinuxDocumentsRow`), `app/src/main/AndroidManifest.xml`
User docs: none found (README.md lines 95-96 describe phone folders, the other direction)

### Linux file associations and links
Android can open a document or link in a Linux app. `OpenInLinuxActivity.kt` handles VIEW for documents and links. Its two aliases, `OpenFileInLinux` (content URIs for text, image, audio, video, PDF, JSON, XML, zip, tar, gzip) and `OpenLinkInLinux` (http, https, mailto, magnet), ship disabled in `AndroidManifest.xml`; `OpenInLinuxActivity`'s companion turns them on and off with `setComponentEnabledSetting`. Per-MIME and per-scheme choices, the pinned shortcuts and the two opt-ins are in `linux-associations.json` (`linux/LinuxAssociationsStore.kt`, `Versioned`, in backup). Test: `LinuxAssociationsTest`.

Files: `OpenInLinuxActivity.kt`, `linux/LinuxAssociationsStore.kt`, `linux/LinuxApps.kt`, `ui/settings/LinuxScreen.kt`, `backup/BackupSections.kt`, `app/src/main/AndroidManifest.xml`
User docs: none found

### Activity and agent integration
`system/TaskCenter.kt` is the one registry of running things. A `TaskRecord` has a kind, a state (queued, running, waiting-for-user, done, failed, cancelled, interrupted), progress, actions and a reply path; it keeps the last 50 finished tasks. Producers (`system/TaskProducers.kt`) register tasks and never post notifications; `system/TaskNotifier.kt` posts them, grouped. `linux/BridgeConsent.kt` puts a decision in front of each guest request that needs one: grants in `bridge-grants.json`, audit (200 entries) in `bridge-audit.json`, an unanswered prompt ends as `timeout` after 30 s and is not allowed. `AutomationTokens` (`automation.json`, hashed, device-bound) guards `dev.omalauncher.action.RUN_JOB`, off until enabled. Tests: `TaskCenterTest`, `BridgeConsentTest`, owl `TasksLangTest`.

Files: `system/TaskCenter.kt`, `system/TaskNotifier.kt`, `system/TaskProducers.kt`, `system/NativeEntryPoints.kt`, `linux/BridgeConsent.kt`, `linux/PhoneBridge.kt`, `linux/McpConnector.kt`, `ui/settings/ActivityScreen.kt`, `LinuxService.kt`, `widgets/WidgetServices.kt` (`tasks` source), `ui/home/LauncherActions.kt` (`launcher("activity")`)
User docs: `app/src/main/assets/omalauncher.sh` usage (task, mcp, ask); `app/src/main/assets/widgets/docs/android.md` (`android.tasks`)

### Agent jobs
A job is an agent run, on demand or on a schedule, with approval and a run record. Job files are `files/jobs/<id>.toml` (`jobs/JobSpec.kt`, `jobs/JobStore.kt`), bound into the guest at `~/.config/omalauncher/jobs`. A job that the guest writes or adds starts paused; approval is recorded per digest in `jobs-state.json`, and a changed revision needs approval again. The digest covers the whole spec except `paused`. Each approval also keeps a snapshot of the approved spec (`ApprovedRevision.spec`, the job file's TOML, saved by `approve` and `saveFromUi`). Re-run and resume start from that snapshot, not from the file on disk, so an edit after approval cannot change what runs (a legacy approval resumes from the file only while the file still matches it). An approval saved before snapshots (legacy) still starts normal runs while the file matches it; re-run returns `null` for it until the job is approved again, and `JobEntry.needsApproval` is true for it so the UI offers approve. A snapshot that does not hash to its digest drops the approval. Guard tests: `JobStoreTest.approvalSnapshotThatNoLongerMatchesItsDigestIsDropped`, `JobRunnerTest.rerunStartsTheApprovedSnapshotAfterTheFileIsEdited`, `JobRunnerTest.legacyApprovalRunsAsBeforeButRerunNeedsAFreshApproval`, `JobStoreTest.approvalWithoutSnapshotNeedsApprovalUntilApprovedAgain`. `jobs/JobRunner.kt` runs a job with `LinkExecutor` (agents with an `AgentLink`) or `TerminalExecutor` (`jobs/AgentExecutor.kt`); per-agent capabilities are data in `linux/Agents.kt`. A run the agent can't keep to its mode is skipped. Scheduling is `jobs/JobScheduler.kt`; exact alarms need `SCHEDULE_EXACT_ALARM`, declared in `app/src/foss/AndroidManifest.xml` only. Runs: `files/private-runs/<job>/<run>/run.json` and `log.txt`. A run with no job (a conversation started from the prompt bar, a widget, share, the process-text action, or as a background prompt) lives in `files/private-runs/_free/<run>/`, and its `run.json` has no `jobId` (`RunRecord.jobId` is null). `JobRunner.startRun` is the one function that starts such a run; it takes the source, agent, project, prompt, mode and an optional session id to continue, and goes through the same queue, mode, project and executor checks as a job run. Its approval is the call itself, made by the user at the entry point, and nothing else starts one; a run that is resumed or re-run from history is started the same way. Task-less runs keep the same count and byte budget as job runs (`pruneRuns`), except the newest run with a session id of each project and agent, which pruning never deletes (`sessionAnchors`). The session to continue for a project and agent is one query, `ProjectStore.latestSession(project, agent, runs)`: the newest run of that project and agent that carries a session id (`JobStore.latestSessionId`, by start time), else the legacy `sessionRefs` map of `agent-projects.json`. That map is read and kept as it is, but nothing writes it any more, so it only answers for projects no run carries an id for. A run that failed before its agent reported an id has none and is skipped; a chosen id (Claude Code, OpenCode) counts from launch, because the record cannot tell whether the agent started. Voice (`VoiceSession.load`) and the restore of a project's agent (`Runtime.reopenRestoreItems`) both call it, so they resume the same id. Tests: `JobStoreTest.latestSessionIsTheNewestRunWithAnIdPerProjectAndAgent`, `JobStoreTest.pruningKeepsTheLatestSessionOfEachProjectAndAgent`, `JobRunnerTest.thePromptBarAndVoicePathsResolveTheSameSessionThroughOneQuery`, `AgentProjectsAndQueueTest.latestSessionReadsRunsFirstAndTheOldProjectFieldOnlyWithoutOne`. A conversation run (`JobRunner.openConversation`, `jobs/ConversationRun.kt`) records an agent that runs in a terminal outside the executor: it is RUNNING from launch, with the session id chosen before launch (`newAgentSessionId`: Claude Code `--session-id <uuid>`, OpenCode `-s ses_<hex>`; no id for other agents, which are never parsed from the screen) and the id of the built-in terminal window (`RunRecord.terminalSessionId`). `Runtime.runAgentInTerminal` is the one launch path for these: the prompt bar, a widget's `ask`, the widget prompts (new, edit, fix, publish, check, review), process-text (source SHARE), and an agent opened from the Agents screen with no prompt (source MANUAL; it runs the agent's own command, with the chosen session id for Claude Code and OpenCode). The record finishes when the window's shell exits (DONE, or FAILED with its exit code) or the user closes the window (CANCELLED), through `TerminalWindows.Window.onGone`; a record left open is marked interrupted at startup. The prompt bar's background send, share into agent (`ShareInActivity`, source SHARE, with its attachments) and the speech-model search (`voice/SpeechModelSearch.kt`, MANUAL) each start a task-less `startRun` and create no job; the old `bg-*`, `share-*` and `speech-models-*` jobs stay as they are, with no migration. Voice (`voice/VoiceSession.kt`) records one conversation per agent process, opened with its first prompt (source VOICE, mode ASK, the active project's workdir): the session id the agent reports is attached when it arrives, and the record finishes when the process ends (DONE; FAILED with the exit code, or on a failure event; CANCELLED when it was stopped during a turn). A restored agent terminal (`Runtime.reopenRestoreItems`, only when it resumes a session) records a new conversation with the restored session id (source MANUAL, no prompt), and the restored plain shell has no record. A job run started by the guest CLI (`job run`) has source CLI. Not recorded: the sign-in terminal the voice screen opens for an agent (not a conversation), and foot terminals (no exit hook, so their run stays RUNNING until the next start). Each run's changed files (path, added and removed lines, null when a file is binary or too large to count) are recorded at the end of a staged run (`RunRecord.changedFiles`); runs written before that have none. Run files are versioned: `RUN_VERSION` 8 (adds `node` and `parent` on timeline events; 7 added the `paused` status; 6 added `terminalSessionId`; each step is the identity), and every older version still reads. Tests for the version steps: `JobStoreTest.runFilesFromEveryOlderVersionStillParse` (versions 1 to 7). The first start that finds `jobs-state.json` at version 2 moves each `bg-<digits>` job's runs (those with a `PROMPT` run, and without a schedule) into `_free` with `jobId` dropped and source `PROMPT`, then removes the job file and its approval. Each run is copied, checked, rewritten and only then deleted from the job folder, and the job file goes first, so an interrupted move is finished by the next start and never duplicates a run. Tests: `JobRunnerTest` (`startRunRecordsOneTaskLessRunWithItsSourceAndSession`, `taskLessRunKeepsTheSafetyRulesOfJobRuns`, `finishedStagedRunRecordsItsChangedFiles`, `aConversationIsOneRunningRunThatFinishesOnce`, `anUnfinishedConversationIsInterruptedOnStartup`, `aTaskLessStartLeavesNoJobBehind`, `aVoiceConversationIsOneRunRecordThatFinishesWhenItEnds`, `aTerminalEndingFinishesTheConversationByItsExitCode`, `aShareIntoAgentIsOneTaskLessRunAndCreatesNoJob`, `aSpeechModelSearchIsOneTaskLessRunAndCreatesNoJob`, `aRestoredAgentConversationKeepsItsSessionInOneNewRecord`), `JobStoreTest` (`runRoundTripsWithAndWithoutJobIdAndTaskLessRunsOmitIt`, `runFilesFromEveryOlderVersionStillParse`, `terminalSessionIdRoundTripsAndRunsWithoutItReadAsNull`, `taskLessRunsArePrunedByCountAndRecoveredOnStartup`, `changedFilesRoundTripWithUnknownCountsAndOldRunsHaveNone`, `backgroundJobsMigrateIntoTaskLessRunsAndTheirJobFilesGo`, `onlyPromptBackgroundJobsMoveSoScheduledRunlessAndOtherJobsStay`, `anInterruptedBackgroundMigrationResumesWithoutDuplicatingRuns`), `JobSchedulerTest`, `ScheduleTest`, `AgentsTest` (`aLaunchOfClaudeOrOpenCodeNamesTheChosenSession`, `anAgentOpenedWithoutAPromptRunsItsOwnCommandWithTheChosenSession`, `anAgentWithoutSessionSupportGetsNoIdAndNoFlag`), `AgentRunTest`.

Run control (`jobs/RunActions.kt`, `JobRunner.pauseRun` / `sendInstruction` / `resumeRun` / `deleteRun`): `pauseRun` stops a run's process through the executor's cancel and keeps its session id; the run ends `RunStatus.PAUSED`, which is finished and resumable and not active, so startup does not mark it interrupted, retention prunes it like any finished run, and erase history deletes it. A pause the user asked for ends PAUSED unless the turn had already completed (an agent's interrupted turn may end as an error, so the agent's own result is not used). Only a run that JobRunner holds, that is RUNNING, has a session id, and whose agent can stop cleanly and resume can be paused: `AgentCapability.control` (in `linux/Agents.kt`) derives `AgentControl` from the capability table (LINK agents stop cleanly; LINK agents with `supportsResume` are resumable). Any other case is refused with a `RunUnavailable` reason. `resumeRun(jobId, runId, instruction)` refuses an active run (`ResumeRefusal.STILL_ACTIVE`) and continues any finished run under the same rules as before; with an instruction, the continued run sends it instead of the original prompt, and records an `instruction` timeline event whose argument is the text (the run's own prompt stays the original). `sendInstruction` is a pause followed by a continue: the text waits in `pendingInstructions` until the run has stopped, then `resumeRun` sends it, and a refused continue leaves an `instruction-not-sent` event on the stopped run. `deleteRun` removes a finished run's record, log and task card; it refuses an active run, and a run whose staged changes are neither applied nor discarded (`DeleteRefusal.UNAPPLIED_CHANGES`). `runActions(run, control)` (`RunSnapshot` from `RunRecord.snapshot`) lists the actions for a state: waiting: answer, stop; queued: stop; running: pause, stop, send instruction; finished (paused included, since PAUSED is finished): continue, run again, pin, delete; a continued run adds open continuation; a run whose built-in terminal window is open adds open terminal. Each usual action that is missing comes with a `RunUnavailable` reason. A paused run has no stop, because stopping one does nothing (`cancelRun` only reaches a running process). The run page is `ui/settings/RunScreen.kt` (`SettingsPage.Run`, opened by `Runtime.openRun`): it runs these actions and shows the sections from `RunScreenModel.kt`; the approval buttons it shares with the Activity task cards are in `ui/settings/TaskCardParts.kt`. Stop on a terminal run with no held process closes its window, which finishes the run as CANCELLED. Tests for the screen's pure parts: `RunScreenModelTest`; every action and reason has a label: `TaskLabelsTest`. The changed-files list and its diff are in `ui/settings/RunChangedFiles.kt`. A file's diff is shown only while the project file still matches the run's base: staging keeps the base's hashes, not its text, so the original is the live file, checked by hash (`ChangeStaging.fileDiff`). After apply, discard or a later edit the diff says why (`DiffUnavailable`). Tests: `ChangeStagingTest`, `LineDiffTest`. Tests: `RunActionsTest` (every status × resumable × terminal window open, and the reasons), `JobRunnerTest` (`resumeRefusesARunThatIsStillRunning`, `resumeWithoutAnInstructionSendsTheOriginalPrompt`, `pauseKeepsTheSessionAndContinueSendsTheInstruction`, `sendInstructionPausesTheRunAndSendsItOnceItHasStopped`, `pauseIsRefusedWithoutASessionAndForAgentsThatCannotResume`, `deleteRefusesARunningRunAndRemovesAFinishedOne`, `deleteRefusesUnappliedChangesUntilTheyAreDiscarded`), `JobStoreTest` (`aPausedRunIsFinishedResumableAndNotMarkedInterruptedOnStartup`, `deleteRunRemovesTheRecordAndItsLog`), `AgentsTest.agentControlFollowsItsCapability`.

Steps and subagents (`voice/AgentLink.kt`, `jobs/AgentExecutor.kt`, `jobs/SubagentHold.kt`, `jobs/RunTimeline.kt`): a link reports each tool step as `LinkEvent.Step(act, images, node)`, where `node` is the subagent the step belongs to (null is the main agent), and each subagent's state as `LinkEvent.Subagent(id, parent, label, status, summary)`, an upsert that is sent only when the state changes; the latest event for an `id` is its state. `SubagentStatus` is running, needs-action, idle, done, failed, cancelled or unknown, and only running and needs-action count as working. Claude Code (`ClaudeLink`) builds the tree from its `system` task events (`task_started` with `task_id` and `parent_task_id`, `task_updated`, `task_progress`, `task_notification`) and attributes a message by its `agent_id`; without `agent_id`, by the `tool_use_id` of the call that started the subagent. The subagent tool is named `Agent` (`Task` is the older name): both are a subtask step. Codex (`CodexLink`) runs subagents as threads of its one process, and every notification names its `threadId`: only the main thread's notifications are the reply or end the turn. A child's `item/started` is a step with `node` set to the child's thread id; its `turn/completed` sets the child's state (completed, failed or interrupted); its text, its `error` and its `turn/completed` never reach the reply or the turn's end. The tree comes from `collabAgentToolCall` items (`senderThreadId` is the parent, `receiverThreadIds` the children, the first line of `prompt` the label of a spawn, `agentsStates` the status and message of each child), from `subAgentActivity` items (the parent is the notification's thread) and from `thread/started` with `parentThreadId`. A parent that is the main thread is no parent, as at Claude's top level. ACP (`AcpLink`) advertises `clientCapabilities.subagents: {}` (ACP v1's opt-in; an agent that has no subagents never sends `subagent_update`). A `subagent_update` session update gives the child's state: `running`, `requires_action` (needs action), `idle` (with `stopReason` `cancelled` as cancelled and `error` as failed), `unknown`; its outer `sessionId` is the parent, unless that is the root session. A `session/update` whose `sessionId` is a child announced that way is the child's: its steps get the child as `node`, and its text is not the reply; any other session id is the main reply, as before. An approval or a question from a subagent is asked as before, without naming the subagent (`LinkEvent.Ask` has no node). A single working subagent can be stopped: `AgentLink.canStopSubagent` and `stopSubagent` (the link's own protocol; `AgentExecutorHandle` passes them on, and `JobRunner.canStopSubagent` and `JobRunner.stopSubagent` refuse with `NOT_HELD_BY_RUNNER` for a run that is not held by the runner, so voice and terminal windows are not stopped there). A subagent can be stopped when it is working (running or needs-action) and its protocol can address it; otherwise the refusal is `UNKNOWN_SUBAGENT`, `NOT_WORKING` or `NOT_SUPPORTED`. Claude writes a `control_request` with subtype `stop_task` and the subagent's `task_id` (`ClaudeLink`); an `error` reply to it is logged as a refusal (`LinkEvent.SubagentStopRefused`). Codex sends `turn/interrupt` for the child thread (`threadId` of the child) with the `turnId` of the child's current turn, taken from the child's `turn/started` or from any notification of that thread that carries a `turnId`; a child with no known turn is `NOT_SUPPORTED`, and an error reply is logged as a refusal. ACP sends `session/cancel` with the child's session id, and only when the child announced `capabilities.cancel` as an object in its `subagent_update`. Nothing is set locally: the subagent's state ends where the agent reports it (Claude `task_notification` `stopped`, Codex `turn/completed` `interrupted`, ACP `idle` with `stopReason` `cancelled`), through the same `LinkEvent.Subagent` upsert, so `SubagentHold` releases the run's end when it is the last one working. Nothing is sent to a subagent as input. Subagent text is not forwarded: `--forward-subagent-text` is not passed, because nothing in the repo records the installed agent version to check against. The job executor (`LinkExecutor`) ends a run on the main turn's `result` except while a subagent is working: that end is held (`SubagentHold`) and released when the last working subagent reaches a final state; the run's timeout still ends it. Voice ignores subagent events, so its behaviour is unchanged. The run record keeps steps and subagent updates in its timeline (`RunTimelineEvent.node` and `parent`): a `step` event's args are the verb's enum name and its text, a `subagent` event's args are the label and the status's wire word, and the sentences come from `TaskLabels.kt` (a step's verb reuses the `voice_step_*` strings). Verb names are stored, so a verb must not be renamed. The timeline is capped per run (`RunTimeline.MAX_STEPS` 200 steps, `MAX_SUBAGENT_UPDATES` 300 subagent updates); past the cap one marker event (`steps-omitted`, `subagents-omitted`) is recorded and the rest is only in `log.txt`, which keeps every line. Tests: `AgentLinkTest` (`nestedSubagentsBuildATwoLevelTree`, `eventsWithoutAParentStayTopLevelAndTheAgentToolIsASubtask`, `aMessageWithoutAgentIdIsAttributedThroughTheCallThatStartedIt`, `subagentTextIsStillNotForwarded`, `progressAndNotificationsEmitOnlyWhatChanged`), `AgentLinkTest` for Codex and ACP (`codexSubagentsBuildATwoLevelTreeAndTheMainTurnEndsOnlyOnItsOwn`, `codexChildOutputNeitherSpeaksNorEndsTheMainTurn`, `codexEventsWithoutAParentStayTopLevelAndUnknownFieldsAreIgnored`, `codexAgentStatesMapToTheSharedStatuses`, `acpAdvertisesSubagentsAsItsOptIn`, `acpSubagentUpdatesBuildATreeAndMapTheirState`), `SubagentHoldTest`, `RunTimelineTest`, `JobRunnerTest.stepsAndSubagentUpdatesAreRecordedInTheTimelineWithTheirNode`, `JobStoreTest.timelineNodesRoundTripAndEventsWithoutThemReadAsTopLevel`, `TaskLabelsTest.everyStepVerbAndSubagentEventHasASentence`. Not covered by a test: `LinkExecutor` itself, which needs a `Proot` (an Android context); the hold is tested as its own class. Not checked against a live run: the stream's task-event shapes and the timing of a background subagent's report relative to the main `result`; for Codex, whether a child thread's notifications reach this connection at all (the parser is correct either way), and for ACP, which agents send `subagent_update` once it is advertised. The stop requests themselves are not checked live: `stop_task` on the `-p` path (its reply shape is read as `response.subtype` `error` with `response.error`), Codex `turn/interrupt` on a child thread, and ACP `session/cancel` on a child. Tests for the stop: `AgentLinkTest` (`claudeStopsOneWorkingSubagentByItsTaskId`, `claudeStopEndsTheSubagentWhenItReportsItStopped`, `codexStopsOneChildByItsThreadAndItsTurn`, `acpStopsOnlyAChildThatAdvertisesCancel`, `aLinkWithoutSubagentsRefusesAStop`) and `JobRunnerTest.aSubagentOfARunnerRunCanBeStoppedAndOnlyWhileTheRunIsHeld`. The run screen builds the tree from the timeline (`buildRunTree`, `ui/settings/RunStepTree.kt`): a subagent is one row with its status, steps and time; its steps open inline one level; a subagent nested in a subagent opens its own screen (`SettingsArg.NODE`, back to its parent). Stop shows only where `JobRunner.canStopSubagent` allows it. Tests: `RunStepTreeTest`.

Files: `jobs/JobSpec.kt`, `jobs/JobStore.kt`, `jobs/JobRunner.kt`, `jobs/ConversationRun.kt`, `jobs/RunActions.kt`, `jobs/AgentExecutor.kt`, `jobs/JobScheduler.kt`, `jobs/Schedule.kt`, `linux/Agents.kt`, `voice/AgentLink.kt`, `voice/AgentRun.kt`, `voice/VoiceSession.kt`, `voice/SpeechModelSearch.kt`, `ShareInActivity.kt`, `linux/PhoneBridge.kt` (`job`, `ask`), `system/NativeEntryPoints.kt` (`RunJobReceiver`), `ui/settings/AgentJobsSection.kt`, `app/src/main/AndroidManifest.xml` (`AgentJobService`, `JobAlarmReceiver`, `JobBootReceiver`)
User docs: `omalauncher.sh` usage (job, ask); README.md (`job list`, `ask`); AGENT_GUIDE (`widgets/WidgetEngine.kt`, ~lines 2268-2270)

### Agent projects
A project is a name, a guest working directory, a preferred agent and per-agent session references, kept in `agent-projects.json` (`jobs/ProjectStore.kt`, `Versioned`, sensitive in backup). The directory is checked again at launch (`validateForLaunch`). A job names its project with `project` (`JobSpec.projectId`), and `JobRunner` applies the project's agent and session. Writing runs are capped (`maxConcurrentRuns`, default 2) and excluded per project. Changes made by a run are staged and diffed before apply (`jobs/ChangeStaging.kt`); attachments are copied first (`jobs/RunAttachments.kt`). Test: `AgentProjectsAndQueueTest`.

Files: `jobs/ProjectStore.kt`, `jobs/ChangeStaging.kt`, `jobs/RunAttachments.kt`, `jobs/JobRunner.kt`, `ui/settings/ActivityScreen.kt`, `ui/home/PromptBar.kt`, `backup/BackupSections.kt`
User docs: none found

### Speech models
`voice/SpeechModels.kt` is the registry of on-device recognizers: the built-in Parakeet (`voice/ParakeetModel.kt`) and every model the user added. Each `SpeechModel` has an id, languages, a multilingual flag, `ModelFiles` (pinned URLs, sizes and SHA-256, resumable, checked before use) and a config. The launcher carries no other model, URL or weight: a model is a `model.toml` (`voice/SpeechModelManifest.kt`, parsed with `theme/Toml`) naming a recognizer `kind` from an allowlist (`transducer`, `nemo_transducer`, `nemo_ctc`, `paraformer`, `sense_voice`), a `[roles]` table, and one `[[file]]` per file with an https URL on huggingface.co or github.com, a size and a SHA-256, all required, plus a licence the user is shown. Added models live in `files/speech-models/<id>/model.toml` (`voice/InstalledSpeechModels.kt`, backup section `speech-models`, INCLUDE); their weights are downloaded into `noBackupFilesDir/speech/<id>/` and are not backed up. An agent proposes one by writing `~/.config/omalauncher/speech/proposals/<id>/model.toml` (bound to `files/speech-proposals`, TRANSIENT). `SpeechModelProposals.scan` refuses a proposal with a broken rule, another file in its folder or an id already in the list; the user sees name, languages, size, host and licence in Settings > Voice and adds it (the manifest is installed and the download starts) or dismisses it. "Find models" there starts a one-off agent job in ASK mode (`voice/SpeechModelSearch.kt`) whose prompt names the language, the allowed kinds, how to read file sizes and SHA-256 from the Hugging Face API, and the manifest format. For a language, `selectModel` takes the user's `voice.model.<lang>` choice if it is downloaded, else a language-specific model over a multilingual one. `voice/ModelFiles.kt` downloads pinned files (size and SHA-256, resumable) into `noBackupFilesDir/speech`; `voice/ArchiveExtractor.kt` extracts tar.bz2 with size, entry and path limits. `voice/Parakeet.kt` keeps one model resident and reloads it when the revision changes. Tests: `SpeechModelsTest`, `SpeechModelManifestTest`, `ParakeetModelTest`.

Files: `voice/SpeechModels.kt`, `voice/SpeechModelManifest.kt`, `voice/InstalledSpeechModels.kt`, `voice/SpeechModelProposals.kt`, `voice/SpeechModelSearch.kt`, `voice/ParakeetModel.kt`, `voice/Parakeet.kt`, `voice/ModelFiles.kt`, `voice/ArchiveExtractor.kt`, `voice/Speech.kt`, `ui/voice/VoiceScreen.kt`
User docs: README.md (line 47, "recognized by Android"); `widgets/docs/android.md` (`android.speech`)

## Open

- Nothing in the subsystems above has been run on a device; each needs its own pass (rotation, fold, locale change,
  process death, two displays, Doze, Android 10 to current) before it is trusted.
- `omalauncher get` and `put` fail on an existing file where they used to overwrite; scripts that relied on the old
  behavior need `--replace`.
- Zero-copy frame transport between Wayland clients and the launcher is undecided; it needs Perfetto traces on a
  Mali and an Adreno device (`scripts/dev.sh trace`) before anyone changes the transport.

Behaviors that are as built, not gaps: a `home-lock.json` that cannot be read reads as unlocked (`HomeLock.read`);
`AutomationTokens` ties a `RUN_JOB` intent to a bearer token and checks a nonce only when the sender supplies one,
which adds nothing against a holder of the token, who can send fresh nonces; `widgets/render/Previews.kt` writes
preview PNGs, which are not user data, with a temp file and `renameTo` and no fsync.
