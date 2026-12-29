package dev.omalauncher.apps

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps.ShortcutQuery
import android.content.pm.ShortcutInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.os.UserHandle
import android.os.UserManager
import android.util.Log
import androidx.annotation.WorkerThread
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateSetOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.PathParser
import androidx.core.graphics.createBitmap
import androidx.core.net.toUri
import dev.omalauncher.graphics.iconMask
import dev.omalauncher.system.AccountingAccuracy
import dev.omalauncher.system.MemoryBudget
import dev.omalauncher.system.MemoryPool
import dev.omalauncher.system.PoolRole
import dev.omalauncher.system.ReclaimStage
import dev.omalauncher.theme.LauncherStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import dev.omalauncher.system.registerNotExported
import java.time.LocalDate

data class AndroidApp(
    val label: String,
    val component: ComponentName,
    val user: UserHandle,
    /** Android never reuses a profile's serial number, unlike its id. */
    val profile: Long? = null,
    /** Android can't uninstall a preinstalled app that wasn't updated in place, only disable it. */
    val system: Boolean = false,
    val clone: Boolean = false,
    val archived: Boolean = false,
    val archivable: Boolean = false,
) {
    /** Stable across restarts and unique across profiles; icons, usage and pinned apps go by it. */
    val key get() = androidAppKey(component, profile)

    internal val sortLabel = label.lowercase()

    val spoken get() = spokenLabel(label, profile, clone)

    val work get() = profile != null && !clone
}

/** Worded as Android's own badged labels. */
fun spokenLabel(
    label: String,
    profile: Long?,
    clone: Boolean = false,
) = when {
    profile == null -> label
    clone -> "Clone $label"
    else -> "Work $label"
}

/** The activity alone in the launcher's own profile, as keys were before other profiles were listed; `@serial` in any other. */
fun androidAppKey(
    component: ComponentName,
    profile: Long?,
) = component.flattenToShortString() + (profile?.let { "@$it" } ?: "")

data class ShortcutRef(
    val packageName: String,
    val id: String,
)

/** A shortcut an app put on the home screen once the user agreed (ShortcutManager.requestPinShortcut). */
data class AndroidShortcut(
    val label: String,
    val ref: ShortcutRef,
    val user: UserHandle,
    val profile: Long? = null,
    val clone: Boolean = false,
) {
    val key get() = androidShortcutKey(ref, profile)

    internal val sortLabel = label.lowercase()

    val spoken get() = spokenLabel(label, profile, clone)

    val work get() = profile != null && !clone
}

/**
 * The package first, as in an app's key, so an update of the app reloads these icons along with its own. The profile
 * comes before the id, which may hold any character, so no two shortcuts share a key.
 */
fun androidShortcutKey(
    ref: ShortcutRef,
    profile: Long?,
) = "${ref.packageName}/#${profile ?: ""}#${ref.id}"

private data class PackageUser(
    val packageName: String,
    val user: UserHandle,
)

private const val PACKAGE_SETTLE_MS = 150L
private const val ICON_BUDGET_BYTES = 24L * 1024 * 1024

private val appOrder = compareBy<AndroidApp>({ it.sortLabel }, { it.profile != null })

/** Looking up a label is a binder call. */
class AppLabels(
    private val context: Context,
) {
    private val labels = HashMap<String, String>()

    operator fun get(pkg: String): String =
        labels.getOrPut(pkg) {
            runCatching {
                val pm = context.packageManager
                pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
            }.getOrDefault(pkg)
        }

    fun get(
        pkg: String,
        info: ApplicationInfo?,
    ): String {
        val known = this[pkg]
        if (known != pkg || info?.packageName != pkg) return known
        return runCatching { context.packageManager.getApplicationLabel(info).toString() }.getOrDefault(pkg).also { labels[pkg] = it }
    }
}

fun shortcutLabel(info: ShortcutInfo) = (info.shortLabel ?: info.longLabel)?.toString()?.takeIf { it.isNotBlank() } ?: info.id

class OfferedShortcut(
    val label: String,
    val ref: ShortcutRef,
    val user: UserHandle,
    val icon: ImageBitmap?,
    val mask: ImageBitmap?,
)

/**
 * As Launcher3 picks them: those from an app's manifest before those it adds as it runs (recent chats), each by the
 * rank the app gave it.
 */
fun <T> offeredOrder(
    shortcuts: List<T>,
    dynamic: (T) -> Boolean,
    rank: (T) -> Int,
): List<T> = shortcuts.sortedWith(compareBy(dynamic, rank)).take(MAX_OFFERED)

/** As stock launchers show. */
const val MAX_OFFERED = 4

data class OfferedCacheKey(
    val profile: Long?,
    val packageName: String,
    val activityClass: String = "",
    val withIcons: Boolean = true,
)

class OfferedShortcutCache<T>(
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
    private val maxEntries: Int = 32,
) {
    private data class Entry<T>(
        val items: List<T>,
        val loadedAtMs: Long,
    )

    private val lock = Any()
    private val entries = LinkedHashMap<OfferedCacheKey, Entry<T>>(16, 0.75f, true)
    private var revision = 0L

    fun revision(): Long = synchronized(lock) { revision }

    fun putIfCurrent(key: OfferedCacheKey, items: List<T>, expected: Long): Boolean = synchronized(lock) {
        if (revision != expected) return@synchronized false
        remember(key, items)
        true
    }

    fun get(key: OfferedCacheKey): List<T>? =
        synchronized(lock) {
            val entry = entries[key] ?: return@synchronized null
            if (clock() - entry.loadedAtMs >= ttlMs) {
                entries.remove(key)
                return@synchronized null
            }
            entry.items
        }

    fun put(
        key: OfferedCacheKey,
        items: List<T>,
    ) {
        synchronized(lock) {
            remember(key, items)
        }
    }

    private fun remember(key: OfferedCacheKey, items: List<T>) {
        entries[key] = Entry(items, clock())
        while (entries.size > maxEntries.coerceAtLeast(0)) entries.remove(entries.keys.first())
    }

    fun invalidatePackage(
        profile: Long?,
        packageName: String,
    ) {
        synchronized(lock) {
            revision++
            entries.keys.removeAll { it.profile == profile && it.packageName == packageName }
        }
    }

    fun invalidateProfile(profile: Long?) {
        synchronized(lock) {
            revision++
            entries.keys.removeAll { it.profile == profile }
        }
    }

    fun invalidateAll() {
        synchronized(lock) {
            revision++
            entries.clear()
        }
    }

    companion object {
        const val DEFAULT_TTL_MS = 30_000L
    }
}

/** Android sets an app's pinned shortcuts all at once, and drops any left out. */
fun pinnedIds(
    pinned: List<String>,
    id: String,
) = (pinned + id).distinct()

/** Private space stays hidden: listing it takes ACCESS_HIDDEN_PROFILES. */
class AndroidAppCatalog(
    private val context: Context,
    private val overrides: IconOverrides,
    private val packs: IconPacks,
) {
    val apps = mutableStateListOf<AndroidApp>()

    /** Android shows pinned shortcuts only to the default home app. */
    val shortcuts = mutableStateListOf<AndroidShortcut>()

    val hidden = HiddenApps.of(context)

    val shownApps: List<AndroidApp> by derivedStateOf { apps.filter { it !in hidden } }

    val shownShortcuts: List<AndroidShortcut> by derivedStateOf {
        val away = apps.filter { it in hidden }.mapTo(HashSet()) { it.component.packageName to it.profile }
        shortcuts.filter { (it.ref.packageName to it.profile) !in away }
    }

    val icons = mutableStateMapOf<String, ImageBitmap>()

    val masks = mutableStateMapOf<String, ImageBitmap>()

    private val iconless = mutableStateSetOf<String>()

    fun hasIcon(key: String) = key !in iconless

    val openAnimation = AppOpenAnimation()

    val labels by derivedStateOf { apps.associate { it.key to it.label } + shortcuts.associate { it.key to it.label } }

    internal val byKey by derivedStateOf { apps.associateBy { it.key } }

    internal val personalPackages = PersonalPackages(apps, { it.profile == null }, { it.component.packageName }, { it.key })

    /**
     * Apps that let you pick another icon (Duolingo, X) do it by switching to another launcher activity, and an update
     * may rename theirs.
     */
    fun pinned(
        component: ComponentName,
        profile: Long?,
    ): AndroidApp? =
        byKey[androidAppKey(component, profile)]
            ?: apps.firstOrNull { it.component.packageName == component.packageName && it.profile == profile }

    var pausedProfiles by mutableStateOf(emptySet<Long>())
        private set

    fun paused(profile: Long?) = profile != null && profile in pausedProfiles

    var cloneProfiles by mutableStateOf(emptySet<Long>())
        private set

    fun cloned(profile: Long?) = profile != null && profile in cloneProfiles

    /** Android allows one work profile. */
    var workProfiles by mutableStateOf(emptySet<Long>())
        private set

    private val launcherApps = context.getSystemService(LauncherApps::class.java)
    private val userManager = context.getSystemService(UserManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val iconDispatcher = Dispatchers.IO.limitedParallelism(4)
    @OptIn(ExperimentalCoroutinesApi::class)
    private val archiveDispatcher = Dispatchers.IO.limitedParallelism(1)
    private var loading: Job? = null
    private var archiveJob: Job? = null
    private val archiveEligibility = ArchiveEligibility()

    var listsShortcuts by mutableStateOf(false)
        private set

    var visibleIcons: () -> Set<String> = { emptySet() }
    var iconsFirst: () -> Set<String> = { emptySet() }

    var listed by mutableStateOf(false)
        private set

    var iconPack: String? = null
        set(value) {
            if (field == value) return
            field = value
            if (started) reload()
        }

    @Volatile
    private var pack: IconPack? = null

    fun iconPackInUse(): IconPack? = pack
    private var packRead: String? = null
    private var started = false

    @Volatile
    private var clip: Bitmap? = null

    @Volatile
    var iconLook: IconLook = IconLook.PLAIN
        set(value) {
            if (field == value) return
            clip = value.clip(iconPx)
            field = value
            if (started) relook()
        }

    private val drawnIcons = DrawnIcons()
    private var dayRead: LocalDate? = null

    private class IconLoad(
        val key: String,
        val profile: Long?,
        val clone: Boolean,
        val look: DrawnIcons.Look?,
        val drawable: () -> Drawable?,
    )

    private class Landed(
        val ticket: IconWorkQueue.Ticket<IconLoad>,
        val icon: ImageBitmap,
        val mask: ImageBitmap,
    )

    private val iconQueue = IconWorkQueue<IconLoad>(maxPrefetch = MAX_PREFETCH)
    private val iconRetries = IconRetryGate()
    private var iconRetryJob: Job? = null
    private var prefetchSuppressedUntil = 0L
    private val waitingIcons = LinkedHashSet<String>()
    private var listingIcons = false
    private var calendarApps = emptySet<String>()
    private val shortcutRequests = HashMap<PackageUser, Long>()
    private var shortcutRequestSerial = 0L

    private val landing =
        Batched<String, Landed>(scope, ICONS_EVERY_MS) { batch ->
            val accepted = batch.filterValues { iconQueue.isCurrent(it.ticket) }
            Snapshot.withMutableSnapshot {
                for ((key, l) in accepted) {
                    icons[key] = l.icon
                    masks[key] = l.mask
                    iconless.remove(key)
                }
            }
            for ((key, l) in accepted) {
                if (iconQueue.publish(l.ticket)) {
                    val bytes = l.icon.asAndroidBitmap().allocationByteCount.toLong() + l.mask.asAndroidBitmap().allocationByteCount
                    iconBudget.touch(key, bytes)
                    iconRetries.clear(key)
                    l.ticket.value.look?.let { drawnIcons.drew(key, it) }
                }
            }
            trimIcons(ICON_BUDGET_BYTES)
        }

    private val iconPx = (52 * context.resources.displayMetrics.density).toInt().coerceAtLeast(48)

    private val pendingPackages = LinkedHashSet<PackageUser>()

    private var settling: Job? = null

    private var generation = 0

    private val iconBudget = IconBudget()

    private val offeredCache = OfferedShortcutCache<OfferedShortcut>()

    fun start() {
        started = true
        launcherApps.registerCallback(
            object : LauncherApps.Callback() {
                override fun onPackageAdded(packageName: String, user: UserHandle) = packageChanged(packageName, user)

                override fun onPackageRemoved(packageName: String, user: UserHandle) = packageChanged(packageName, user)

                override fun onPackageChanged(packageName: String, user: UserHandle) = packageChanged(packageName, user)

                override fun onPackagesAvailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) = packageNames.forEach { packageChanged(it, user) }

                override fun onPackagesUnavailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) = packageNames.forEach { packageChanged(it, user) }

                // Apps change their other shortcuts (a chat app's recent chats) often.
                override fun onShortcutsChanged(
                    packageName: String,
                    shortcuts: List<ShortcutInfo>,
                    user: UserHandle,
                ) {
                    offeredCache.invalidatePackage(serialOf(user), packageName)
                    if (shortcuts.any { it.isPinned } || this@AndroidAppCatalog.shortcuts.any { it.ref.packageName == packageName && it.user == user }) reloadShortcuts(packageName, user)
                }
            },
        )
        // The package callback doesn't tell of a work profile added, removed, paused or resumed, or the phone's language changing.
        val changed =
            IntentFilter().apply {
                addAction(Intent.ACTION_LOCALE_CHANGED)
                addAction(Intent.ACTION_MANAGED_PROFILE_ADDED)
                addAction(Intent.ACTION_MANAGED_PROFILE_REMOVED)
                addAction(Intent.ACTION_MANAGED_PROFILE_AVAILABLE)
                addAction(Intent.ACTION_MANAGED_PROFILE_UNAVAILABLE)
                if (Build.VERSION.SDK_INT >= 35) {
                    addAction(Intent.ACTION_PROFILE_ADDED)
                    addAction(Intent.ACTION_PROFILE_REMOVED)
                    addAction(Intent.ACTION_PROFILE_AVAILABLE)
                    addAction(Intent.ACTION_PROFILE_UNAVAILABLE)
                }
            }
        context.registerNotExported(changed) { reload() }
        val clock =
            IntentFilter().apply {
                addAction(Intent.ACTION_DATE_CHANGED)
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
            }
        context.registerNotExported(clock) { if (LocalDate.now() != dayRead) reload() }
        reload()
    }

    private fun packageChanged(
        packageName: String,
        user: UserHandle,
    ) {
        offeredCache.invalidatePackage(serialOf(user), packageName)
        pendingPackages += PackageUser(packageName, user)
        if (user == Process.myUserHandle()) {
            archiveJob?.cancel()
            archiveEligibility.packageChanged(packageName)
            applyArchiveEligibility(packageName)
        }
        settling?.cancel()
        settling = scope.launch {
            delay(PACKAGE_SETTLE_MS)
            flushPackages()
        }
    }

    private fun flushPackages() {
        val batch = pendingPackages.toList()
        pendingPackages.clear()
        if (batch.isEmpty()) return
        batch.forEach { packs.forget(it.packageName) }
        if (batch.any { it.packageName == iconPack }) {
            packRead = null
            return reload()
        }
        if (loading?.isActive == true) return reload()
        archiveListing(full = false)
        val gen = beginIconListing()
        loading = scope.launch {
            try {
                refreshPackages(batch, gen)
            } finally {
                finishIconListing(gen)
            }
        }
    }

    private suspend fun refreshPackages(
        batch: List<PackageUser>,
        gen: Int,
    ) {
        val me = Process.myUserHandle()
        val dpi = context.resources.displayMetrics.densityDpi
        val listings =
            withContext(Dispatchers.IO) {
                val canList = canListShortcuts()
                batch.map { (packageName, user) ->
                    val profile = if (user == me) null else userManager.getSerialNumberForUser(user)
                    val clone = profile != null && isClone(user)
                    val paused = profile != null && userManager.isQuietModeEnabled(user)
                    val activities =
                        runCatching { launcherApps.getActivityList(packageName, user) }
                            .onFailure { Log.w(TAG, "cannot list the apps of $packageName in $user", it) }
                            .getOrNull()
                            ?.filter { it.componentName.packageName != context.packageName }
                            ?.map { it to androidApp(it, profile, clone) }
                    val shortcuts = if (canList && !paused) pinnedShortcuts(user, profile, clone, packageName) else null
                    Listing(PackageUser(packageName, user), activities, shortcuts)
                }
            }
        if (gen != generation) return
        val replacedApps = listings.filter { it.activities != null }
        val replacedShortcuts = listings.filter { it.shortcuts != null }
        val nextApps = replaceCatalogRows(
            apps.toList(),
            replacedApps.mapTo(HashSet()) { it.target },
            replacedApps.flatMap { listing -> listing.activities.orEmpty().map { it.second } },
            { PackageUser(it.component.packageName, it.user) },
            appOrder,
        )
        val nextShortcuts = replaceCatalogRows(
            shortcuts.toList(),
            replacedShortcuts.mapTo(HashSet()) { it.target },
            replacedShortcuts.flatMap { listing -> listing.shortcuts.orEmpty().map { it.second } },
            { PackageUser(it.ref.packageName, it.user) },
            shortcutOrder,
        )
        val staleKeys = (nextApps.removed.map { it.key } + nextShortcuts.removed.map { it.key }).toSet()
        landing.flush()
        discardIcons(staleKeys)
        if (nextApps.rows != apps.toList()) {
            apps.clear()
            apps += nextApps.rows
        }
        if (nextShortcuts.rows != shortcuts.toList()) {
            shortcuts.clear()
            shortcuts += nextShortcuts.rows
        }
        val wanted = iconPack
        val drawing = pack
        val loads = buildList {
            for (listing in replacedApps) {
                for ((info, app) in listing.activities.orEmpty()) {
                    add(IconLoad(app.key, app.profile, app.clone, appLook(app, wanted)) { appDrawable(app, dpi, drawing) { info.getIcon(0) } })
                }
            }
            for (listing in replacedShortcuts) {
                for ((info, shortcut) in listing.shortcuts.orEmpty()) {
                    add(IconLoad(shortcut.key, shortcut.profile, shortcut.clone, null) { launcherApps.getShortcutIconDrawable(info, dpi) })
                }
            }
        }
        prefetchIcons(loads, allowExtra = false)
        archiveEligibility.listedPartial(
            replacedApps.filter { it.target.user == me }.mapTo(HashSet()) { it.target.packageName },
            pendingPersonalPackages(),
        )
        enrichArchiveEligibility()
    }

    private class Listing(
        val target: PackageUser,
        val activities: List<Pair<LauncherActivityInfo, AndroidApp>>?,
        val shortcuts: List<Pair<ShortcutInfo, AndroidShortcut>>?,
    )

    private val archive = AppArchive(context)

    private val ownUser = Process.myUserHandle()

    private fun archiveSubject(app: AndroidApp) =
        ArchiveSubject(
            packageName = app.component.packageName,
            personal = app.profile == null && app.user == ownUser,
            system = app.system,
            archived = app.archived,
        )

    private val archiveSupported get() = Build.VERSION.SDK_INT >= 35

    private fun pendingPersonalPackages() =
        pendingPackages.filter { it.user == ownUser }.mapTo(HashSet()) { it.packageName }

    private fun archiveListing(full: Boolean) {
        archiveJob?.cancel()
        archiveEligibility.listing(full)
        if (full) applyArchiveEligibility()
    }

    private fun enrichArchiveEligibility() {
        archiveJob?.cancel()
        val plan = archiveEligibility.plan(apps.map(::archiveSubject), archiveSupported)
        applyArchiveEligibility()
        if (plan.packages.isEmpty()) return
        archiveJob = scope.launch {
            val results = withContext(archiveDispatcher) {
                val ctx = currentCoroutineContext()
                plan.read({ ctx.ensureActive() }, archive::canArchive)
            }
            if (archiveEligibility.complete(plan, results)) applyArchiveEligibility()
        }
    }

    private fun applyArchiveEligibility(packageName: String? = null) {
        Snapshot.withMutableSnapshot {
            archiveEligibility.updateRows(
                apps,
                archiveSupported,
                packageName,
                ::archiveSubject,
                AndroidApp::archivable,
            ) { app, allowed -> app.copy(archivable = allowed) }
        }
    }

    fun archive(app: AndroidApp) {
        val current = byKey[app.key] ?: return
        if (current.user != app.user || !current.archivable) return
        val permit = archiveEligibility.permit(archiveSubject(current), archiveSupported) ?: return
        scope.launch {
            val packageName = current.component.packageName
            val allowed = withContext(Dispatchers.IO) { archive.canArchive(packageName) }
            if (!allowed) {
                if (archiveEligibility.withdraw(permit)) applyArchiveEligibility(packageName)
                return@launch
            }
            val fresh = byKey[app.key] ?: return@launch
            if (fresh.user == app.user && fresh.archivable && archiveEligibility.current(permit, archiveSubject(fresh), archiveSupported)) {
                archive.archive(packageName)
            }
        }
    }

    @WorkerThread
    private fun androidApp(
        info: LauncherActivityInfo,
        profile: Long?,
        clone: Boolean,
    ): AndroidApp {
        val system = info.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0
        val archived = AppArchive.archived(info)
        return AndroidApp(
            label = info.label.toString(),
            component = info.componentName,
            user = info.user,
            profile = profile,
            system = system,
            clone = clone,
            archived = archived,
        )
    }

    /** The system may ask for the work PIN before it turns work apps back on. */
    fun open(app: AndroidApp) = open(app.component, app.user)

    fun open(
        component: ComponentName,
        profile: Long?,
    ) {
        val user = userOf(profile)
        if (user == null) {
            Log.w(TAG, "cannot open $component: its profile $profile is gone")
            return
        }
        open(component, user)
    }

    private fun open(
        component: ComponentName,
        user: UserHandle,
    ) {
        if (resume(user)) return
        val profile = if (user == Process.myUserHandle()) null else serialOf(user)
        val transition = openAnimation.transitionFor(LauncherStyle.style, "a:" + androidAppKey(component, profile), dev.omalauncher.system.animatorsOff(context.contentResolver))
        val options = openAnimation.options(transition)
        val sourceBounds = openAnimation.sourceBoundsRect(transition)
        runCatching {
            val archived = apps.any { it.archived && it.component == component && it.user == user }
            if (user == Process.myUserHandle() && !archived) {
                // As Launcher3 does for its own profile; only an intent can ask for no open-an-app animation.
                context.startActivity(
                    Intent(Intent.ACTION_MAIN)
                        .addCategory(Intent.CATEGORY_LAUNCHER)
                        .setComponent(component)
                        .addFlags(launchFlags(transition.enabled, Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)),
                    options,
                )
            } else {
                launcherApps.startMainActivity(component, user, sourceBounds, options)
            }
        }.onFailure { Log.w(TAG, "cannot open $component in $user", it) }
    }

    fun openBeside(component: ComponentName) {
        val intent =
            Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setComponent(component)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
        runCatching { context.startActivity(intent) }.onFailure { Log.w(TAG, "cannot open $component beside another app", it) }
    }

    fun open(shortcut: AndroidShortcut) = open(shortcut.ref, shortcut.user)

    fun open(
        ref: ShortcutRef,
        profile: Long?,
    ) {
        val user = userOf(profile)
        if (user == null) {
            Log.w(TAG, "cannot open shortcut $ref: its profile $profile is gone")
            return
        }
        open(ref, user)
    }

    private fun open(
        ref: ShortcutRef,
        user: UserHandle,
    ) {
        if (resume(user)) return
        val profile = if (user == Process.myUserHandle()) null else serialOf(user)
        val transition = openAnimation.transitionFor(LauncherStyle.style, "s:" + androidShortcutKey(ref, profile), dev.omalauncher.system.animatorsOff(context.contentResolver))
        val options = openAnimation.options(transition)
        val sourceBounds = openAnimation.sourceBoundsRect(transition)
        runCatching { launcherApps.startShortcut(ref.packageName, ref.id, sourceBounds, options, user) }
            .onFailure { Log.w(TAG, "cannot open shortcut $ref in $user", it) }
    }

    private fun userOf(profile: Long?): UserHandle? = if (profile == null) Process.myUserHandle() else userManager.getUserForSerialNumber(profile)

    private fun resume(user: UserHandle): Boolean {
        if (!userManager.isQuietModeEnabled(user)) return false
        runCatching { userManager.requestQuietModeEnabled(false, user) }.onFailure { Log.w(TAG, "cannot resume profile $user", it) }
        return true
    }

    fun accept(request: LauncherApps.PinItemRequest): AndroidShortcut? {
        val info = request.shortcutInfo ?: return null
        // Throws if it was accepted already.
        val pinned = runCatching { request.isValid && request.accept() }.onFailure { Log.w(TAG, "cannot pin ${info.id} of ${info.`package`}", it) }.getOrDefault(false)
        if (!pinned) return null
        reload()
        val user = info.userHandle
        val profile = serialOf(user)
        return AndroidShortcut(shortcutLabel(info), ShortcutRef(info.`package`, info.id), user, profile, cloned(profile))
    }

    @WorkerThread
    fun offered(app: AndroidApp): List<OfferedShortcut> = offered(app, withIcons = true)

    @WorkerThread
    fun offeredMetadata(app: AndroidApp): List<OfferedShortcut> = offered(app, withIcons = false)

    @WorkerThread
    private fun offered(app: AndroidApp, withIcons: Boolean): List<OfferedShortcut> {
        if (!listsShortcuts || !canListShortcuts() || paused(app.profile)) return emptyList()
        val revision = offeredCache.revision()
        val fullKey = OfferedCacheKey(app.profile, app.component.packageName, app.component.className)
        offeredCache.get(fullKey)?.let { cached ->
            return if (withIcons) cached else cached.map { OfferedShortcut(it.label, it.ref, it.user, null, null) }
        }
        val cacheKey = fullKey.copy(withIcons = withIcons)
        if (!withIcons) offeredCache.get(cacheKey)?.let { return it }
        val query =
            ShortcutQuery()
                .setPackage(app.component.packageName)
                .setActivity(app.component)
                .setQueryFlags(ShortcutQuery.FLAG_MATCH_MANIFEST or ShortcutQuery.FLAG_MATCH_DYNAMIC)
        val infos =
            runCatching { launcherApps.getShortcuts(query, app.user) }
                .onFailure { Log.w(TAG, "cannot list the shortcuts of ${app.component}", it) }
                .getOrNull()
                ?.filter { it.isEnabled }
                ?: return emptyList()
        val density = context.resources.displayMetrics.densityDpi
        val result =
            offeredOrder(infos, { it.isDynamic }, { it.rank }).map { info ->
                val icon =
                    if (withIcons) {
                        runCatching { launcherApps.getShortcutIconDrawable(info, density)?.let { render(it, app.profile, app.clone) } }
                            .onFailure { Log.w(TAG, "cannot load the icon of ${info.id}", it) }
                            .getOrNull()
                    } else null
                OfferedShortcut(shortcutLabel(info), ShortcutRef(info.`package`, info.id), app.user, icon?.first, icon?.second)
            }
        if (!listsShortcuts || !canListShortcuts() || paused(app.profile)) return emptyList()
        if (!offeredCache.putIfCurrent(cacheKey, result, revision)) return emptyList()
        return result
    }

    fun isShortcutAvailable(
        ref: ShortcutRef,
        profile: Long?,
    ): Boolean {
        if (!listsShortcuts || !canListShortcuts() || paused(profile)) return false
        val user = userOf(profile) ?: return false
        if (userManager.isQuietModeEnabled(user)) return false
        val query =
            ShortcutQuery()
                .setPackage(ref.packageName)
                .setShortcutIds(listOf(ref.id))
                .setQueryFlags(ShortcutQuery.FLAG_MATCH_MANIFEST or ShortcutQuery.FLAG_MATCH_DYNAMIC or ShortcutQuery.FLAG_MATCH_PINNED)
        val info = runCatching { launcherApps.getShortcuts(query, user) }.getOrNull().orEmpty().firstOrNull { it.id == ref.id }
        val ok = info != null && info.isEnabled
        if (!ok) offeredCache.invalidatePackage(profile, ref.packageName)
        return ok
    }

    fun openIfAvailable(
        ref: ShortcutRef,
        profile: Long?,
    ): Boolean {
        if (!isShortcutAvailable(ref, profile)) return false
        open(ref, profile)
        return true
    }

    fun open(shortcut: OfferedShortcut) = open(shortcut.ref, shortcut.user)

    fun pin(
        shortcut: OfferedShortcut,
        onPinned: (AndroidShortcut) -> Unit,
    ) {
        scope.launch {
            val pinned =
                withContext(Dispatchers.IO) {
                    runCatching {
                        // Android sets an app's pinned shortcuts all at once.
                        val query = ShortcutQuery().setPackage(shortcut.ref.packageName).setQueryFlags(ShortcutQuery.FLAG_MATCH_PINNED)
                        val ids = launcherApps.getShortcuts(query, shortcut.user).orEmpty().map { it.id }
                        launcherApps.pinShortcuts(shortcut.ref.packageName, pinnedIds(ids, shortcut.ref.id), shortcut.user)
                    }.onFailure { Log.w(TAG, "cannot pin shortcut ${shortcut.ref}", it) }
                }
            if (pinned.isFailure) return@launch
            val profile = serialOf(shortcut.user)
            onPinned(AndroidShortcut(shortcut.label, shortcut.ref, shortcut.user, profile, cloned(profile)))
        }
    }

    fun remove(shortcut: AndroidShortcut) {
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching {
                    // Android sets an app's pinned shortcuts all at once, turned-off ones too.
                    val query = ShortcutQuery().setPackage(shortcut.ref.packageName).setQueryFlags(ShortcutQuery.FLAG_MATCH_PINNED)
                    val others = launcherApps.getShortcuts(query, shortcut.user).orEmpty().map { it.id }.filter { it != shortcut.ref.id }
                    launcherApps.pinShortcuts(shortcut.ref.packageName, others, shortcut.user)
                }.onFailure { Log.w(TAG, "cannot remove shortcut ${shortcut.ref}", it) }
            }
            reload()
        }
    }

    @WorkerThread
    fun iconOf(info: ShortcutInfo): ImageBitmap? =
        runCatching {
            val profile = serialOf(info.userHandle)
            launcherApps.getShortcutIconDrawable(info, context.resources.displayMetrics.densityDpi)?.let { render(it, profile, cloned(profile)).first }
        }.onFailure { Log.w(TAG, "cannot load the icon of ${info.id}", it) }
            .getOrNull()

    fun checkShortcutAccess() {
        scope.launch {
            val access = withContext(Dispatchers.IO) { canListShortcuts() }
            if (access != listsShortcuts || (!listed && loading?.isActive != true)) reload()
        }
    }

    private fun canListShortcuts() = runCatching { launcherApps.hasShortcutHostPermission() }.getOrDefault(false)

    private fun serialOf(user: UserHandle): Long? = if (user == Process.myUserHandle()) null else userManager.getSerialNumberForUser(user)

    /** Android lets only the default launcher do this, while it's in front; turning them on may ask for the work PIN. */
    fun pauseWork(pause: Boolean) {
        for (profile in workProfiles) {
            val user = userManager.getUserForSerialNumber(profile) ?: continue
            runCatching { userManager.requestQuietModeEnabled(pause, user) }
                .onFailure { Log.w(TAG, "cannot ${if (pause) "pause" else "resume"} profile $profile", it) }
        }
    }

    fun openInfo(app: AndroidApp) {
        runCatching { launcherApps.startAppDetailsActivity(app.component, app.user, null, null) }
            .onFailure { Log.w(TAG, "cannot open info for ${app.component}", it) }
    }

    fun uninstall(app: AndroidApp) {
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_DELETE, ("package:" + app.component.packageName).toUri())
                    .putExtra(Intent.EXTRA_USER, app.user)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }.onFailure { Log.w(TAG, "cannot uninstall ${app.component}", it) }
    }

    private fun reload() {
        offeredCache.invalidateAll()
        loading?.cancel()
        pendingPackages.clear()
        archiveListing(full = true)
        val gen = beginIconListing()
        loading =
            scope.launch {
                try {
                    val wanted = iconPack
                    val day = LocalDate.now()
                    dayRead = day
                    if (wanted != packRead) {
                        pack = wanted?.let { withContext(Dispatchers.IO) { packs.get(it) } }
                        packRead = wanted
                        drawnIcons.clear()
                    }
                    val iconPack = pack
                    val dpi = context.resources.displayMetrics.densityDpi
                    var paused = emptySet<Long>()
                    var clones = emptySet<Long>()
                    var works = emptySet<Long>()
                    var canList = false
                    var made = emptyList<Pair<ShortcutInfo?, AndroidShortcut>>()
                    var calendars = emptySet<String>()
                    val listed = shortcuts.toList()
                    // The system can fail a call partway: a label's lookup threw BadParcelableException on a Galaxy A15
                    // when its process died or binder ran out of buffer.
                    val infos =
                        retrying(LIST_AGAIN_MS, failed = { Log.w(TAG, "cannot list apps", it) }) {
                            paused = emptySet()
                            clones = emptySet()
                            works = emptySet()
                            made = emptyList()
                            withContext(Dispatchers.IO) {
                                val me = Process.myUserHandle()
                                // The system lists the profiles it lets a launcher see, ours included.
                                val profiles = listOf(me) + runCatching { launcherApps.profiles }.getOrDefault(emptyList()).filter { it != me }
                                canList = canListShortcuts()
                                calendars = calendarPackages()
                                profiles
                                    .flatMap { user ->
                                        val profile = if (user == me) null else userManager.getSerialNumberForUser(user)
                                        val clone = profile != null && isClone(user)
                                        if (profile != null && userManager.isQuietModeEnabled(user)) paused += profile
                                        if (profile != null && clone) clones += profile
                                        if (profile != null && !clone) works += profile
                                        // Android can't list a paused profile's shortcuts.
                                        if (canList) made += if (profile != null && profile in paused) listed.filter { it.profile == profile }.map { null to it } else pinnedShortcuts(user, profile, clone)
                                        runCatching { launcherApps.getActivityList(null, user) }
                                            .onFailure { Log.w(TAG, "cannot list apps in $user", it) }
                                            .getOrDefault(emptyList())
                                            .filter { it.componentName.packageName != context.packageName }
                                            .also { if (user == me) check(it.isNotEmpty()) { "Android listed no apps" } }
                                            .map { it to androidApp(it, profile, clone) }
                                    }
                                    .sortedWith(compareBy(appOrder) { it.second })
                            }
                        } ?: return@launch
                    if (gen != generation) return@launch
                    listsShortcuts = canList
                    pausedProfiles = paused
                    cloneProfiles = clones
                    workProfiles = works
                    val list = infos.map { it.second }
                    if (list != apps.toList()) {
                        apps.clear()
                        apps += list
                    }
                    made = made.sortedWith(compareBy(shortcutOrder) { it.second })
                    val pinned = made.map { it.second }
                    if (pinned != shortcuts.toList()) {
                        shortcuts.clear()
                        shortcuts += pinned
                    }
                    this@AndroidAppCatalog.listed = true
                    overrides.listed(list.mapTo(HashSet()) { it.key })
                    val present = (list.map { it.key } + pinned.map { it.key }).toHashSet()
                    calendarApps = calendars
                    val stale = icons.keys.filterNotTo(HashSet()) { it in present }
                    for ((_, app) in infos) {
                        if (app.key in icons && drawnIcons.outdated(app.key, appLook(app, wanted))) stale += app.key
                    }
                    // Apps can change a pinned shortcut's icon without a package update.
                    for ((info, shortcut) in made) if (info != null) stale += shortcut.key
                    discardIcons(stale)
                    iconless.clear()
                    iconRetries.clear()
                    val loads = buildList {
                        for ((info, shortcut) in made) {
                            if (info != null) add(IconLoad(shortcut.key, shortcut.profile, shortcut.clone, null) { launcherApps.getShortcutIconDrawable(info, dpi) })
                        }
                        for ((info, app) in infos) {
                            if (app !in hidden) add(IconLoad(app.key, app.profile, app.clone, appLook(app, wanted)) { appDrawable(app, dpi, iconPack) { info.getIcon(0) } })
                        }
                    }
                    prefetchIcons(loads, allowExtra = true)
                    archiveEligibility.listedFull(pendingPersonalPackages())
                    enrichArchiveEligibility()
                } finally {
                    finishIconListing(gen)
                }
            }
    }

    fun overridesChanged(keys: Set<String>) {
        landing.flush()
        discardIcons(keys)
    }

    private fun discardIcons(keys: Set<String>) {
        if (keys.isEmpty()) return
        waitingIcons += iconQueue.invalidate(keys)
        waitingIcons += iconRetries.demanded(keys)
        icons.keys.removeAll(keys)
        masks.keys.removeAll(keys)
        drawnIcons.removeAll(keys)
        iconless.removeAll(keys)
        keys.forEach {
            iconBudget.remove(it)
            iconRetries.clear(it)
        }
        if (!listingIcons) replayIconRequests()
    }

    @WorkerThread
    private fun appDrawable(
        app: AndroidApp,
        dpi: Int,
        drawing: IconPack?,
        fallback: () -> Drawable?,
    ): Drawable? = overrides.drawableOf(app.key, dpi) ?: drawing?.drawable(app.component, dpi) ?: fallback()

    private fun relook() {
        landing.flush()
        icons.clear()
        masks.clear()
        drawnIcons.clear()
        iconBudget.clear()
        iconless.clear()
        waitingIcons += iconRetries.demanded()
        iconRetries.clear()
        reload()
    }
    @WorkerThread
    private fun calendarPackages(): Set<String> =
        runCatching { context.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALENDAR), 0) }
            .onFailure { Log.w(TAG, "cannot list calendar apps", it) }
            .getOrDefault(emptyList())
            .mapTo(HashSet()) { it.activityInfo.packageName }

    private fun reloadShortcuts(
        packageName: String,
        user: UserHandle,
    ) {
        if (loading?.isActive == true || !listsShortcuts) return reload()
        val target = PackageUser(packageName, user)
        val serial = ++shortcutRequestSerial
        shortcutRequests[target] = serial
        scope.launch {
            val gen = generation
            val profile = serialOf(user)
            val clone = cloned(profile)
            val made = withContext(Dispatchers.IO) { pinnedShortcuts(user, profile, clone, packageName) }
            if (gen != generation || loading?.isActive == true || shortcutRequests[target] != serial) return@launch
            shortcutRequests.remove(target)
            val next = replaceCatalogRows(
                shortcuts.toList(),
                setOf(target),
                made.map { it.second },
                { PackageUser(it.ref.packageName, it.user) },
                shortcutOrder,
            )
            val oldKeys = next.removed.mapTo(HashSet()) { it.key }
            if (next.rows != shortcuts.toList()) {
                shortcuts.clear()
                shortcuts += next.rows
            }
            landing.flush()
            oldKeys += made.map { it.second.key }
            discardIcons(oldKeys)
            prefetchIcons(
                made.map { (info, shortcut) ->
                    IconLoad(shortcut.key, shortcut.profile, shortcut.clone, null) { launcherApps.getShortcutIconDrawable(info, context.resources.displayMetrics.densityDpi) }
                },
                allowExtra = false,
            )
            pumpIcons()
        }
    }

    /** Android can't open the shortcuts their app turned off (a chat that's gone). */
    private fun pinnedShortcuts(
        user: UserHandle,
        profile: Long?,
        clone: Boolean,
        packageName: String? = null,
    ): List<Pair<ShortcutInfo, AndroidShortcut>> =
        runCatching { launcherApps.getShortcuts(ShortcutQuery().setPackage(packageName).setQueryFlags(ShortcutQuery.FLAG_MATCH_PINNED), user) }
            .onFailure { Log.w(TAG, "cannot list shortcuts in $user", it) }
            .getOrNull()
            .orEmpty()
            .filter { it.isEnabled }
            .map { it to AndroidShortcut(shortcutLabel(it), ShortcutRef(it.`package`, it.id), user, profile, clone) }

    private fun appLook(app: AndroidApp, wanted: String?) =
        DrawnIcons.Look(wanted, dayRead.takeIf { app.component.packageName in calendarApps })

    private fun beginIconListing(): Int {
        listingIcons = true
        shortcutRequests.clear()
        waitingIcons += iconQueue.invalidate()
        waitingIcons += iconRetries.demanded()
        landing.flush()
        return ++generation
    }

    private fun finishIconListing(gen: Int) {
        if (gen != generation) return
        listingIcons = false
        replayIconRequests()
        pumpIcons()
    }

    private fun replayIconRequests() {
        if (listingIcons) return
        val requested = waitingIcons.toList()
        waitingIcons.clear()
        for (key in requested) requestIcon(key)
    }

    private fun prefetchIcons(loads: List<IconLoad>, allowExtra: Boolean) {
        val visible = visibleIcons() + waitingIcons
        val eligible = shownApps.mapTo(HashSet()) { it.key }.apply { addAll(shownShortcuts.map { it.key }) }
        val first = iconsFirst() + shortcuts.map { it.key }
        val extraSlots = ((ICON_BUDGET_BYTES - iconBudget.total).coerceAtLeast(0L) / (iconPx.toLong() * iconPx * 8)).coerceAtMost(MAX_PREFETCH.toLong()).toInt()
        var remaining = if (SystemClock.uptimeMillis() < prefetchSuppressedUntil) 0 else extraSlots
        for (load in loads.sortedBy { when (it.key) { in visible -> 0; in first -> 1; else -> 2 } }) {
            val key = load.key
            if (key in icons || key in iconless) continue
            val demand = key in visible
            if (!demand && (key !in eligible || remaining <= 0 || (!allowExtra && key !in first))) continue
            if (iconQueue.offer(key, load, demand) && remaining > 0) remaining--
        }
    }

    private fun pumpIcons() {
        if (listingIcons) return
        while (true) {
            val ticket = iconQueue.take() ?: return
            scope.launch {
                val load = ticket.value
                val rendered = withContext(iconDispatcher) {
                    runCatching { load.drawable()?.let { render(it, load.profile, load.clone) } }.getOrNull()
                }
                if (iconQueue.rendered(ticket)) {
                    if (rendered == null) {
                        if (iconQueue.publish(ticket)) {
                            iconRetries.failed(load.key, ticket.demand, SystemClock.uptimeMillis())
                            iconless += load.key
                            scheduleIconRetry()
                        }
                    } else {
                        landing.put(load.key, Landed(ticket, rendered.first, rendered.second), ticket.demand)
                    }
                }
                pumpIcons()
            }
        }
    }

    fun icon(
        key: String,
        mono: Boolean,
    ): ImageBitmap? {
        val drawn = if (mono) masks[key] else icons[key]
        if (drawn != null) {
            iconBudget.accessed(key)
        } else if (Looper.myLooper() == Looper.getMainLooper()) {
            requestIcon(key)
        } else {
            scope.launch { requestIcon(key) }
        }
        return drawn
    }

    private fun scheduleIconRetry() {
        if (iconRetryJob?.isActive == true || iconRetries.nextAutomatic() == null) return
        iconRetryJob = scope.launch {
            while (true) {
                val at = iconRetries.nextAutomatic() ?: break
                delay((at - SystemClock.uptimeMillis()).coerceAtLeast(0L))
                for (key in iconRetries.due(SystemClock.uptimeMillis())) requestIcon(key)
            }
        }
    }

    private fun requestIcon(key: String) {
        if (key in icons) return
        if (listingIcons || !listed) {
            if (byKey.containsKey(key) || shortcuts.any { it.key == key } || (!listed && waitingIcons.size < MAX_PREFETCH)) waitingIcons += key
            return
        }
        if (iconQueue.promote(key)) {
            pumpIcons()
            return
        }
        if (!iconRetries.allowed(key, SystemClock.uptimeMillis())) return
        val app = byKey[key]
        val shortcut = shortcuts.firstOrNull { it.key == key }
        val dpi = context.resources.displayMetrics.densityDpi
        val drawing = pack
        val load = when {
            app != null -> IconLoad(key, app.profile, app.clone, appLook(app, iconPack)) { appDrawable(app, dpi, drawing) { activityInfo(app)?.getIcon(dpi) } }
            shortcut != null -> IconLoad(key, shortcut.profile, shortcut.clone, null) { pinnedInfo(shortcut)?.let { launcherApps.getShortcutIconDrawable(it, dpi) } }
            else -> return
        }
        iconRetries.requested(key)
        iconQueue.offer(key, load, demand = true)
        pumpIcons()
    }

    private fun activityInfo(app: AndroidApp): LauncherActivityInfo? =
        runCatching { launcherApps.getActivityList(app.component.packageName, app.user).firstOrNull { it.componentName == app.component } }.getOrNull()

    private fun pinnedInfo(shortcut: AndroidShortcut): ShortcutInfo? =
        runCatching {
            launcherApps.getShortcuts(ShortcutQuery().setPackage(shortcut.ref.packageName).setQueryFlags(ShortcutQuery.FLAG_MATCH_PINNED), shortcut.user)
                .orEmpty()
                .firstOrNull { it.id == shortcut.ref.id }
        }.getOrNull()

    fun register(budget: MemoryBudget) {
        budget.registerPool(
            object : MemoryPool {
                override val id = "app-icons"
                override val role = PoolRole.CACHE
                override val accuracy = AccountingAccuracy.EXACT
                override val stage = ReclaimStage.STAGE_2_COLD_ARTIFACTS

                override fun bytes(): Long = iconBudget.total

                override fun entries(): Int = icons.size

                override fun reclaim(
                    targetBytes: Long,
                    aggressive: Boolean,
                ): Long {
                    val before = iconBudget.total
                    trimIcons(if (aggressive) 0L else targetBytes)
                    return (before - iconBudget.total).coerceAtLeast(0L)
                }
            },
        )
    }

    fun pauseSpeculativeIcons() {
        prefetchSuppressedUntil = SystemClock.uptimeMillis() + 30_000L
        iconQueue.cancelPrefetch()
    }

    fun trimIcons(limit: Long) {
        if (limit < ICON_BUDGET_BYTES) pauseSpeculativeIcons()
        if (iconBudget.total <= limit) return
        val keep = iconsFirst() + visibleIcons() + shortcuts.mapTo(HashSet()) { it.key }
        for (key in iconBudget.evictions(limit, keep)) {
            icons.remove(key)
            masks.remove(key)
            drawnIcons.removeAll(setOf(key))
            iconBudget.remove(key)
        }
    }

    private fun render(
        d: Drawable,
        profile: Long?,
        clone: Boolean,
    ): Pair<ImageBitmap, ImageBitmap> {
        val bmp = createBitmap(iconPx, iconPx)
        val clip = clip
        val cut = clip != null && iconLook.shape != IconShape.NONE
        val canvas = Canvas(bmp)
        if (clip != null && iconLook.backplate) canvas.drawBitmap(clip, 0f, 0f, null)
        d.setBounds(0, 0, iconPx, iconPx)
        d.draw(canvas)
        var mask = iconMask(d, iconPx)
        if (cut) {
            keepWithin(bmp, clip)
            mask = keepWithin(mask, clip)
        }
        if (profile != null) mask = addBadge(bmp, mask, if (clone) cloneMark else briefcase)
        return bmp.asImageBitmap() to mask.asImageBitmap()
    }

    private fun keepWithin(
        icon: Bitmap,
        shape: Bitmap,
    ): Bitmap {
        val out = if (icon.isMutable) icon else icon.copy(icon.config ?: Bitmap.Config.ALPHA_8, true)
        Canvas(out).drawBitmap(shape, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) })
        return out
    }

    /** Only Android 15 on tells a launcher a profile's kind. */
    private fun isClone(user: UserHandle) =
        Build.VERSION.SDK_INT >= 35 &&
            runCatching { launcherApps.getLauncherUserInfo(user)?.userType }.getOrNull() == UserManager.USER_TYPE_PROFILE_CLONE

    /** PackageManager.getUserBadgedIcon leaves some work profiles unbadged. */
    private fun addBadge(
        icon: Bitmap,
        silhouette: Bitmap,
        mark: Path,
    ): Bitmap {
        val mask = if (silhouette.isMutable) silhouette else silhouette.copy(Bitmap.Config.ALPHA_8, true)
        val r = iconPx * 0.2f
        val cx = iconPx - r
        val cy = iconPx - r
        val glyph = Path(mark)
        val scale = r * 1.2f / 24f
        glyph.transform(Matrix().apply { setScale(scale, scale); postTranslate(cx - 12 * scale, cy - 12 * scale) })
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        Canvas(icon).run {
            drawCircle(cx, cy, r, paint.apply { color = BADGE_BACKGROUND })
            drawPath(glyph, paint.apply { color = Color.WHITE })
        }
        Canvas(mask).run {
            drawCircle(cx, cy, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) })
            drawPath(glyph, paint)
        }
        return mask
    }

    companion object {
        private const val TAG = "apps"
        private const val ICONS_EVERY_MS = 16L
        private const val MAX_PREFETCH = 48
        private val LIST_AGAIN_MS = listOf(1_000L, 2_000L, 5_000L, 15_000L, 60_000L)

        private val shortcutOrder = compareBy<AndroidShortcut>({ it.sortLabel }, { it.profile != null })

        /** Material's "work" glyph, 24 units square. */
        private val briefcase by lazy {
            PathParser()
                .parsePathString(
                    "M20,6h-4V4c0,-1.11 -0.89,-2 -2,-2h-4c-1.11,0 -2,0.89 -2,2v2H4c-1.11,0 -1.99,0.89 -1.99,2L2,19c0,1.11 0.89,2 2,2h16" +
                        "c1.11,0 2,-0.89 2,-2V8c0,-1.11 -0.89,-2 -2,-2zM14,6h-4V4h4v2z",
                ).toPath()
                .asAndroidPath()
        }

        /** Launcher3's clone mark (ic_clone_app_badge), 24 units square: a disc, and a ring overlapping it. */
        private val cloneMark by lazy {
            val disc =
                PathParser()
                    .parsePathString("M22,9.5C22,13.642 18.642,17 14.5,17C10.358,17 7,13.642 7,9.5C7,5.358 10.358,2 14.5,2C18.642,2 22,5.358 22,9.5Z")
                    .toPath()
                    .asAndroidPath()
            val ring =
                PathParser()
                    .parsePathString(
                        "M9.5,20.333C12.722,20.333 15.333,17.722 15.333,14.5C15.333,11.278 12.722,8.667 9.5,8.667C6.278,8.667 3.667,11.278 3.667,14.5" +
                            "C3.667,17.722 6.278,20.333 9.5,20.333ZM9.5,22C13.642,22 17,18.642 17,14.5C17,10.358 13.642,7 9.5,7C5.358,7 2,10.358 2,14.5" +
                            "C2,18.642 5.358,22 9.5,22Z",
                    ).toPath()
                    .asAndroidPath()
                    .apply { fillType = Path.FillType.EVEN_ODD }
            // Two paths in Launcher3, one here: the ring's even-odd fill must not cut into the disc.
            disc.apply { op(ring, Path.Op.UNION) }
        }

        private const val BADGE_BACKGROUND = 0xFF3C4043.toInt()
    }
}
