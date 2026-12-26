package dev.omalauncher.widgets

import android.content.ComponentName
import android.content.Context
import dev.omalauncher.apps.AndroidApp
import dev.omalauncher.apps.AndroidShortcut
import dev.omalauncher.apps.ShortcutRef
import androidx.compose.runtime.mutableStateListOf
import dev.omalauncher.linux.LinuxApp
import dev.omalauncher.widgets.lang.STORE_APP

sealed interface HomeItem {
    val key: String
    val page: Int
    val size: Pair<Int, Int>?
    val minSize: Pair<Int, Int>

    val resizable: Boolean get() = true

    val isFace: Boolean get() = false
}

data class WidgetItem(
    val spec: WidgetSpec,
) : HomeItem {
    override val key get() = spec.file.name
    override val page get() = spec.page
    override val size get() = spec.size
    override val minSize get() = spec.minSize
    override val resizable get() = !spec.isFace
    override val isFace get() = spec.isFace
}

internal fun owlKey(file: String) = "owl:$file"

internal fun androidWidgetKey(id: String) = "androidwidget:$id"

internal fun stackKey(id: String) = "stack:$id"

fun canStack(
    item: HomeItem,
    onto: HomeItem,
) = item.key != onto.key && item !is StackItem && !item.isFace && !onto.isFace && (onto is WidgetItem || onto is AndroidWidgetItem || onto is StackItem) && (item as? Shortcut)?.folder == null

data class StackItem(
    val id: String,
    val members: List<HomeItem>,
    val active: Int = 0,
    override val page: Int,
    override val size: Pair<Int, Int>? = null,
    override val minSize: Pair<Int, Int> = 1 to 1,
    override val resizable: Boolean = true,
) : HomeItem {
    override val key get() = stackKey(id)
    val activeIndex: Int get() = if (members.isEmpty()) 0 else active.coerceIn(0, members.lastIndex)
    val activeMember: HomeItem? get() = members.getOrNull(activeIndex)

    fun hides(memberKey: String) = activeMember?.key != memberKey && members.any { it.key == memberKey }

    fun moved(
        from: Int,
        to: Int,
    ): StackItem {
        if (from !in members.indices || to !in members.indices || from == to) return this
        val shown = activeMember?.key
        val reordered = members.toMutableList().apply { add(to, removeAt(from)) }
        return copy(members = reordered, active = reordered.indexOfFirst { it.key == shown }.coerceAtLeast(0))
    }
}

data class AndroidWidgetItem(
    val id: String,
    val provider: ComponentName,
    val profile: Long? = null,
    val label: String? = null,
    override val page: Int,
    override val size: Pair<Int, Int>? = null,
    override val minSize: Pair<Int, Int> = 1 to 1,
    override val resizable: Boolean = true,
) : HomeItem {
    override val key get() = androidWidgetKey(id)
}

data class Shortcut(
    override val key: String,
    override val page: Int,
    val label: String,
    val component: ComponentName? = null,
    val profile: Long? = null,
    val linux: LinuxApp? = null,
    val androidShortcut: ShortcutRef? = null,
    val owl: String? = null,
    val folder: String? = null,
    val stack: String? = null,
) : HomeItem {
    override val size get() = 1 to 1
    override val minSize get() = 1 to 1
    override val resizable get() = false

    val isStore get() = key == STORE_APP

    val opensBeside get() = component != null && profile == null

    fun launchKey(): String? =
        when {
            component != null -> "a:" + dev.omalauncher.apps.androidAppKey(component, profile)
            androidShortcut != null -> "s:" + dev.omalauncher.apps.androidShortcutKey(androidShortcut, profile)
            linux != null -> "l:" + linux.id
            owl != null -> "o:" + owl
            else -> null
        }
}

data class Folder(
    override val key: String,
    override val page: Int,
    val apps: List<Shortcut>,
    val name: String? = null,
    val together: Boolean = false,
) : HomeItem {
    override val size get() = 1 to 1
    override val minSize get() = 1 to 1
    override val resizable get() = false

    val pair: Pair<Shortcut, Shortcut>? get() = apps.takeIf { it.size == 2 && it.all(Shortcut::opensBeside) }?.let { (first, second) -> first to second }
}

data class FolderEntry(
    val key: String,
    val page: Int,
    val name: String? = null,
    val stack: String? = null,
    val together: Boolean = false,
)

internal fun <T> putBack(
    before: List<T>,
    now: List<T>,
    keys: Set<String>,
    keyOf: (T) -> String,
): List<T> {
    val current = now.associateBy(keyOf)
    val known = before.mapTo(HashSet(), keyOf)
    return before.mapNotNull { if (keyOf(it) in keys) it else current[keyOf(it)] } + now.filter { keyOf(it) !in known }
}

/** Folders are saved apart from the apps, so a launcher that predates them still reads its apps (each back on the grid on its own). */
class Shortcuts(
    private val layout: WidgetLayout,
    initial: HomeSeed,
) : FileKeyed {
    val items = mutableStateListOf<Shortcut>()
    private val folderEntries = mutableStateListOf<FolderEntry>()

    init {
        items += initial.items.map { it.toShortcut() }
        folderEntries += initial.folders
        val known = folderEntries.map { it.key }.toSet()
        for (i in items.indices) if (items[i].folder?.let { it !in known } == true) items[i] = items[i].copy(folder = null)
    }

    fun onGrid(screen: Screen = layout.screen): List<HomeItem> {
        if (screen == Screen.MAIN) return items.filter { it.folder == null && it.stack == null } + folderEntries.filter { it.stack == null }.map { f -> Folder(f.key, f.page, items.filter { it.folder == f.key }, f.name, f.together) }
        // Compose: reading it makes a page chosen on this screen recompute home's items.
        layout.pageStamp
        return items.filter { it.folder == null && it.stack == null }.map { it.copy(page = layout.page(it.key, screen) ?: screen.fromMain(it.page)) } +
            folderEntries.filter { it.stack == null }.map { f -> Folder(f.key, layout.page(f.key, screen) ?: screen.fromMain(f.page), items.filter { it.folder == f.key }, f.name, f.together) }
    }

    fun group(
        app: Shortcut,
        target: HomeItem,
    ): String? {
        if (app.key == target.key) return null
        val folder =
            when (target) {
                is Folder -> target.key
                is Shortcut -> {
                    val key = "folder:" + System.currentTimeMillis().toString(36)
                    val saved = items.first { it.key == target.key }
                    folderEntries += FolderEntry(key, saved.page)
                    if (layout.screen != Screen.MAIN) layout.setPage(key, target.page)
                    for (screen in Screen.entries) layout.cell(target.key, screen)?.let { layout.set(key, it, screen) }
                    layout.remove(target.key)
                    setFolder(target.key, key, saved.page)
                    key
                }
                else -> return null
            }
        if (folder == app.folder) return folder
        val page = folderEntries.first { it.key == folder }.page
        moveIntoFolder(app, folder, page)
        return folder
    }

    private fun moveIntoFolder(
        app: Shortcut,
        folderKey: String,
        page: Int,
    ) {
        if (folderKey == app.folder) return
        layout.remove(app.key)
        setFolder(app.key, folderKey, page)
        tidy()
        save()
    }

    fun rename(
        key: String,
        name: String,
    ) = change(key) { it.copy(name = name.trim().ifEmpty { null }) }

    fun openTogether(
        key: String,
        together: Boolean,
    ) = change(key) { it.copy(together = together) }

    private fun change(
        key: String,
        to: (FolderEntry) -> FolderEntry,
    ) {
        val i = folderEntries.indexOfFirst { it.key == key }
        if (i < 0) return
        folderEntries[i] = to(folderEntries[i])
        save()
    }

    fun moveBefore(
        key: String,
        before: String?,
    ) {
        val i = items.indexOfFirst { it.key == key }
        val folder = items.getOrNull(i)?.folder ?: return
        if (key == before) return
        val app = items.removeAt(i)
        val at = before?.let { b -> items.indexOfFirst { it.key == b && it.folder == folder } }?.takeIf { it >= 0 } ?: (items.indexOfLast { it.folder == folder } + 1)
        items.add(at, app)
        if (at != i) save()
    }

    private fun setFolder(
        key: String,
        folder: String?,
        page: Int,
    ) {
        val i = items.indexOfFirst { it.key == key }
        if (i < 0) return
        val app = items.removeAt(i).copy(folder = folder, page = page)
        items += app
    }

    private fun tidy() {
        for (f in folderEntries.toList()) {
            if (f.stack != null) continue
            val apps = items.filter { it.folder == f.key }
            if (apps.size >= 2) continue
            layout.save()
            apps.firstOrNull()?.let { app ->
                for (screen in Screen.entries) {
                    if (layout.cell(app.key, screen) == null) layout.cell(f.key, screen)?.let { layout.set(app.key, it, screen) }
                    if (screen != Screen.MAIN) layout.page(f.key, screen)?.let { layout.setPage(app.key, it, screen) }
                }
                setFolder(app.key, null, f.page)
            }
            folderEntries.remove(f)
            layout.remove(f.key)
        }
    }

    fun addAndroid(
        app: AndroidApp,
        page: Int,
    ) = add(Shortcut("app:" + app.key, page, app.label, component = app.component, profile = app.profile))

    fun addLinux(
        app: LinuxApp,
        page: Int,
    ) = add(Shortcut("linux:" + app.id, page, app.name, linux = app))

    fun removeLinux(id: String) {
        val key = "linux:$id"
        if (items.none { it.key == key }) return
        layout.remove(key)
        remove(key)
    }

    fun addAndroidShortcut(
        shortcut: AndroidShortcut,
        page: Int,
        folder: String? = null,
    ) {
        val targetPage = folder?.let { f -> folderEntries.firstOrNull { it.key == f }?.page } ?: page
        add(Shortcut(keyOf(shortcut), targetPage, shortcut.label, folder = folder, profile = shortcut.profile, androidShortcut = shortcut.ref))
    }

    fun addAppToFolder(
        folderKey: String,
        packageName: String,
        label: String,
        componentName: String?,
        userId: Int,
        profile: Long? = userId.takeIf { it != 0 }?.toLong(),
    ) {
        val folder = folderEntries.firstOrNull { it.key == folderKey } ?: return
        val comp =
            componentName?.let {
                android.content.ComponentName.unflattenFromString(it)
                    ?: android.content.ComponentName(packageName, it)
            }
        val key =
            if (comp != null) {
                "app:" + dev.omalauncher.apps.androidAppKey(comp, profile)
            } else if (profile == null) {
                "app:$packageName"
            } else {
                "app:$packageName@$profile"
            }
        val existing = items.firstOrNull { it.key == key }
        if (existing != null) {
            moveIntoFolder(existing, folderKey, folder.page)
        } else {
            add(Shortcut(key, folder.page, label, folder = folderKey, component = comp, profile = profile))
        }
    }

    fun addOwl(
        spec: WidgetSpec,
        page: Int,
    ) = add(Shortcut(keyOf(spec), page, spec.name, owl = spec.file.name))

    override fun renamed(
        from: String,
        to: String,
    ) {
        val index = items.indexOfFirst { it.key == owlKey(from) }
        if (index < 0) return
        val old = items[index]
        val key = owlKey(to)
        layout.renamed(old.key, key)
        items[index] = old.copy(key = key, owl = to)
        save()
    }

    fun addStore(
        label: String,
        page: Int,
    ) = add(Shortcut(STORE_APP, page, label))

    fun removeOwl(spec: WidgetSpec) {
        val key = keyOf(spec)
        if (items.none { it.key == key }) return
        layout.remove(key)
        remove(key)
    }

    private fun keyOf(spec: WidgetSpec) = owlKey(spec.file.name)

    fun removeAndroidShortcut(shortcut: AndroidShortcut) {
        val key = keyOf(shortcut)
        if (items.none { it.key == key }) return
        layout.remove(key)
        remove(key)
    }

    private fun keyOf(shortcut: AndroidShortcut) = "shortcut:" + shortcut.key

    private fun add(shortcut: Shortcut) {
        items.removeAll { it.key == shortcut.key }
        if (layout.screen == Screen.MAIN) {
            items += shortcut
        } else {
            items += shortcut.copy(page = 1)
            layout.setPage(shortcut.key, shortcut.page)
        }
        tidy()
        save()
    }

    fun move(
        key: String,
        page: Int,
        screen: Screen = layout.screen,
    ) {
        val f = folderEntries.indexOfFirst { it.key == key }
        if (screen != Screen.MAIN) {
            if (f < 0) {
                val i = items.indexOfFirst { it.key == key }
                if (i < 0) return
                if (items[i].folder != null) {
                    items[i] = items[i].copy(folder = null)
                    tidy()
                    save()
                }
            }
            layout.setPage(key, page, screen)
            return
        }
        if (f >= 0) {
            folderEntries[f] = folderEntries[f].copy(page = page)
            for (i in items.indices) if (items[i].folder == key) items[i] = items[i].copy(page = page)
        } else {
            val i = items.indexOfFirst { it.key == key }
            if (i < 0) return
            items[i] = items[i].copy(page = page, folder = null)
            tidy()
        }
        save()
    }

    fun replace(
        apps: List<Shortcut>,
        folders: List<FolderEntry>,
    ) {
        val keep = apps.mapTo(HashSet()) { it.key } + folders.map { it.key }
        (items.map { it.key } + folderEntries.map { it.key }).filter { it !in keep }.forEach(layout::remove)
        items.clear()
        items += apps
        folderEntries.clear()
        folderEntries += folders
        tidy()
        save()
    }

    fun remove(key: String) {
        if (folderEntries.removeAll { it.key == key }) {
            items.filter { it.folder == key }.forEach { layout.remove(it.key) }
            items.removeAll { it.folder == key }
        }
        items.removeAll { it.key == key }
        tidy()
        save()
    }

    class Kept(
        val keys: Set<String>,
        val items: List<Shortcut>,
        val folders: List<FolderEntry>,
    )

    fun keep(key: String): Kept {
        val folder = items.firstOrNull { it.key == key }?.folder ?: key
        val keys = items.filter { it.folder == folder }.mapTo(hashSetOf(key, folder)) { it.key }
        return Kept(keys, items.toList(), folderEntries.toList())
    }

    fun putBack(kept: Kept) {
        val apps = putBack(kept.items, items, kept.keys) { it.key }
        val folders = putBack(kept.folders, folderEntries, kept.keys) { it.key }
        items.clear()
        items += apps
        folderEntries.clear()
        folderEntries += folders
        save()
    }

    private fun save() {
        onSave()
    }

    var onSave: () -> Unit = {}
}

fun Shortcut.toAppItem() =
    AppItem(
        key = key,
        label = label,
        component = component?.flattenToString(),
        profile = profile,
        linux = linux,
        shortcut = androidShortcut,
    )

private const val OWL = "owl:"

private fun SeedItem.toShortcut() =
    Shortcut(
        key = item.key,
        page = page,
        label = item.label,
        component = item.component?.let(ComponentName::unflattenFromString),
        profile = item.profile,
        linux = item.linux,
        androidShortcut = item.shortcut,
        owl = item.key.takeIf { it.startsWith(OWL) }?.removePrefix(OWL),
        folder = folder,
        stack = stack,
    )
