package dev.omalauncher.widgets.runtime

import android.app.Notification
import android.app.NotificationChannel
import android.content.Context
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.service.notification.NotificationListenerService
import android.service.notification.NotificationListenerService.Ranking
import android.service.notification.NotificationListenerService.RankingMap
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

data class DotKey(
    val packageName: String,
    val profile: Long?,
    val shortcut: String? = null,
)

/** Launcher3's rules. Android's own dot settings are [Ranking.canShowBadge]'s. */
internal fun countsForDot(
    flags: Int,
    channel: String?,
    title: CharSequence?,
    text: CharSequence?,
): Boolean {
    if (flags and Notification.FLAG_GROUP_SUMMARY != 0) return false
    // An app that predates channels can't turn dots off for its ongoing notifications, so they don't get one.
    if (channel == NotificationChannel.DEFAULT_CHANNEL_ID && flags and Notification.FLAG_ONGOING_EVENT != 0) return false
    return !title.isNullOrEmpty() || !text.isNullOrEmpty()
}

internal class DotTable {
    private class Entry(
        val owner: DotKey,
        var shows: Boolean,
    ) {
        val app = if (owner.shortcut == null) owner else owner.copy(shortcut = null)
    }

    private val entries = HashMap<String, Entry>()
    private val counts = HashMap<DotKey, Int>()
    private var cached = emptySet<DotKey>()
    private var dirty = false

    fun post(
        key: String,
        owner: DotKey,
        shows: Boolean,
    ) {
        val previous = entries[key]
        if (previous?.owner == owner) {
            setShows(previous, shows)
            return
        }
        if (previous != null) setShows(previous, false)
        val next = Entry(owner, false)
        entries[key] = next
        setShows(next, shows)
    }

    fun remove(key: String) {
        entries.remove(key)?.let { setShows(it, false) }
    }

    fun clear() {
        entries.clear()
        counts.clear()
        cached = emptySet()
        dirty = false
    }

    fun rank(shows: (String) -> Boolean) {
        for ((key, entry) in entries) setShows(entry, shows(key))
    }

    fun dots(): Set<DotKey> {
        if (dirty) {
            cached = buildSet { addAll(counts.keys) }
            dirty = false
        }
        return cached
    }

    private fun setShows(entry: Entry, shows: Boolean) {
        if (entry.shows == shows) return
        entry.shows = shows
        update(entry.app, shows)
        if (entry.owner.shortcut != null) update(entry.owner, shows)
    }

    private fun update(key: DotKey, add: Boolean) {
        val before = counts[key] ?: 0
        if (add) {
            counts[key] = before + 1
            if (before == 0) dirty = true
        } else if (before == 1) {
            counts.remove(key)
            dirty = true
        } else {
            check(before > 1)
            counts[key] = before - 1
        }
    }
}

object NotificationDots {
    private val worker = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1) + CoroutineExceptionHandler { _, e -> Log.w("widgets", "notification dots", e) })

    private val table = DotTable()

    private var current by mutableStateOf(emptySet<DotKey>())

    fun has(
        packageName: String,
        profile: Long?,
        shortcut: String? = null,
    ): Boolean {
        val dots = current
        return dots.isNotEmpty() && DotKey(packageName, profile, shortcut) in dots
    }

    fun connected(listener: NotificationListenerService) =
        update {
            val active = runCatching { listener.activeNotifications }.getOrNull().orEmpty()
            val ranking = runCatching { listener.currentRanking }.getOrNull()
            table.clear()
            if (ranking != null) for (sbn in active) put(listener, sbn, ranking)
        }

    fun posted(
        listener: Context,
        sbn: StatusBarNotification,
        ranking: RankingMap,
    ) = update { put(listener, sbn, ranking) }

    fun removed(key: String) = update { table.remove(key) }

    fun ranked(ranking: RankingMap) =
        update {
            val out = Ranking()
            table.rank { ranking.getRanking(it, out) && out.canShowBadge() }
        }

    fun disconnected() = update { table.clear() }

    private fun update(change: () -> Unit) {
        worker.launch {
            change()
            current = table.dots()
        }
    }

    private fun put(
        context: Context,
        sbn: StatusBarNotification,
        ranking: RankingMap,
    ) {
        val out = Ranking()
        val ranked = ranking.getRanking(sbn.key, out)
        val n = sbn.notification
        // Another app's extras can fail to unparcel; such a notification just gets no dot.
        val counts = runCatching { countsForDot(n.flags, out.channel?.id, n.extras.getCharSequence(Notification.EXTRA_TITLE), n.extras.getCharSequence(Notification.EXTRA_TEXT)) }.getOrDefault(false)
        if (counts) {
            table.post(sbn.key, DotKey(sbn.packageName, profileOf(context, sbn.user), n.shortcutId), ranked && out.canShowBadge())
        } else {
            table.remove(sbn.key)
        }
    }

    private fun profileOf(
        context: Context,
        user: UserHandle,
    ): Long? = if (user == Process.myUserHandle()) null else context.getSystemService(UserManager::class.java).getSerialNumberForUser(user)
}
