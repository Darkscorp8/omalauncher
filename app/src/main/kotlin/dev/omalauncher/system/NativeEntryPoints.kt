package dev.omalauncher.system

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import dev.omalauncher.App
import dev.omalauncher.MainActivity
import dev.omalauncher.R
import dev.omalauncher.linux.LinuxApp
import dev.omalauncher.linux.LinuxAssociationsStore

const val EXTRA_LAUNCHER_ACTION = "dev.omalauncher.extra.LAUNCHER_ACTION"
const val EXTRA_LINUX_APP_ID = "dev.omalauncher.extra.LINUX_APP_ID"
const val ACTION_RUN_JOB = "dev.omalauncher.action.RUN_JOB"
const val EXTRA_JOB_TOKEN = "token"
const val EXTRA_JOB_NONCE = "nonce"
const val EXTRA_JOB_ID = "job"
const val EXTRA_JOB_PROMPT = "prompt"

class ActivityTileService : TileService() {
    override fun onStartListening() {
        val runtime = (application as? App)?.runtime
        val active = runtime?.taskCenter?.activeCount() ?: 0
        qsTile?.apply {
            label = getString(R.string.qs_tile_activity)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                subtitle = if (active > 0) "$active" else null
            }
            state = if (active > 0) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            updateTile()
        }
    }

    override fun onClick() {
        val intent =
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(EXTRA_LAUNCHER_ACTION, "activity")
        startTileActivity(intent)
    }
}

class AskAgentTileService : TileService() {
    override fun onStartListening() {
        qsTile?.apply {
            label = getString(R.string.qs_tile_ask_agent)
            state = Tile.STATE_INACTIVE
            updateTile()
        }
    }

    override fun onClick() {
        val intent =
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(EXTRA_LAUNCHER_ACTION, "agents")
        startTileActivity(intent)
    }
}

@SuppressLint("StartActivityAndCollapseDeprecated")
private fun TileService.startTileActivity(intent: Intent) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        val pi = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        startActivityAndCollapse(pi)
    } else {
        @Suppress("DEPRECATION")
        startActivityAndCollapse(intent)
    }
}

class RunJobReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (intent.action != ACTION_RUN_JOB) return
        val runtime = (context.applicationContext as? App)?.runtime ?: return
        val token = intent.getStringExtra(EXTRA_JOB_TOKEN)
        val nonce = intent.getStringExtra(EXTRA_JOB_NONCE)
        if (!runtime.automationTokens.validate(token, nonce)) return
        val jobId = intent.getStringExtra(EXTRA_JOB_ID)?.takeIf { it.isNotBlank() } ?: return
        val entry = runtime.jobStore.find(jobId) ?: return
        if (entry.paused || !entry.approved) return
        runtime.jobRunner.startJob(entry.spec, source = dev.omalauncher.jobs.RunSource.CLI)
    }
}

object LauncherShortcuts {
    private val conversations = LinkedHashMap<String, ShortcutInfo>()
    private var shares = emptyList<ShortcutInfo>()
    private var linux = emptyList<Pair<LinuxApp, Bitmap?>>()

    private data class LinuxShortcutKey(
        val id: String,
        val label: String,
        val bitmap: Bitmap?,
        val generation: Int?,
    )

    private data class Desired(
        val activityLabel: String,
        val agentLabel: String,
        val linux: List<LinuxShortcutKey>,
    )

    private val publication = ShortcutPublishMemo<Desired>()

    private fun observe(manager: ShortcutManager): List<PublishedShortcut>? =
        runCatching {
            manager.dynamicShortcuts.map { PublishedShortcut(it.id, it.shortLabel.toString(), it.rank) }
        }.getOrNull()

    @Synchronized
    fun publishShares(
        context: Context,
        shortcuts: List<ShortcutInfo>,
    ) {
        shares = shortcuts
        publication.invalidate()
        publish(context, linux)
    }

    @Synchronized
    fun addConversation(
        context: Context,
        shortcut: ShortcutInfo,
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        publication.invalidate()
        if (conversations.put(shortcut.id, shortcut) != null) return
        val mgr = context.getSystemService(ShortcutManager::class.java) ?: return
        runCatching { mgr.pushDynamicShortcut(shortcut) }
    }

    @Synchronized
    fun removeConversation(
        context: Context,
        id: String,
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || conversations.remove(id) == null) return
        publication.invalidate()
        val mgr = context.getSystemService(ShortcutManager::class.java) ?: return
        runCatching {
            mgr.removeDynamicShortcuts(listOf(id))
            mgr.removeLongLivedShortcuts(listOf(id))
        }
    }

    @Synchronized
    fun publishCurrent(context: Context) = publish(context, linux)

    @Synchronized
    fun publish(
        context: Context,
        linuxApps: List<Pair<LinuxApp, Bitmap?>> = emptyList(),
        skipUnchanged: Boolean = false,
    ) {
        linux = linuxApps
        val mgr = context.getSystemService(ShortcutManager::class.java) ?: run {
            publication.invalidate()
            return
        }
        val activityLabel = context.getString(R.string.shortcut_activity)
        val agentLabel = context.getString(R.string.shortcut_ask_agent)
        val limit = (mgr.maxShortcutCountPerActivity - 2 - conversations.size - shares.size).coerceIn(0, LinuxAssociationsStore.MAX_PINNED_SHORTCUTS)
        val selected = linuxApps.take(limit)
        val desired = Desired(activityLabel, agentLabel, selected.map { (app, bitmap) -> LinuxShortcutKey(app.id, app.name, bitmap, bitmap?.generationId) })
        if (skipUnchanged && publication.unchanged(desired) { observe(mgr) }) return
        publication.invalidate()
        val activityShortcut =
            ShortcutInfo.Builder(context, "activity")
                .setShortLabel(activityLabel)
                .setIcon(Icon.createWithResource(context, R.drawable.ic_notification))
                .setIntent(
                    Intent(context, MainActivity::class.java)
                        .setAction(Intent.ACTION_VIEW)
                        .putExtra(EXTRA_LAUNCHER_ACTION, "activity"),
                )
                .build()
        val agentShortcut =
            ShortcutInfo.Builder(context, "ask-agent")
                .setShortLabel(agentLabel)
                .setIcon(Icon.createWithResource(context, R.drawable.ic_notification))
                .setIntent(
                    Intent(context, MainActivity::class.java)
                        .setAction(Intent.ACTION_VIEW)
                        .putExtra(EXTRA_LAUNCHER_ACTION, "agents"),
                )
                .build()
        val pinnedShortcuts =
            selected.map { (app, bitmap) ->
                val icon = bitmap?.let(Icon::createWithBitmap) ?: Icon.createWithResource(context, R.drawable.ic_notification)
                ShortcutInfo.Builder(context, "linux:${app.id}")
                    .setShortLabel(app.name)
                    .setIcon(icon)
                    .setIntent(
                        Intent(context, MainActivity::class.java)
                            .setAction(Intent.ACTION_VIEW)
                            .putExtra(EXTRA_LINUX_APP_ID, app.id),
                    )
                    .build()
            }
        val shortcuts = listOf(activityShortcut, agentShortcut) + conversations.values + shares + pinnedShortcuts
        val succeeded = runCatching { mgr.setDynamicShortcuts(shortcuts) }.getOrDefault(false)
        publication.remember(desired, shortcuts.map { it.id to it.shortLabel.toString() }, succeeded) { observe(mgr) }
    }
}
