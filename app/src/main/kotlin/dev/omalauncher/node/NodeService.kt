package dev.omalauncher.node

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Resources
import android.os.IBinder
import androidx.compose.runtime.snapshotFlow
import dev.omalauncher.App
import dev.omalauncher.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class NodeService : Service() {
    private val scope = MainScope()
    private var sharing: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun getResources(): Resources = application?.resources ?: super.getResources()

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        val permitted = NodeBridge.permitted(this)
        // Android kills the app when a service started with startForegroundService() stops before it calls startForeground().
        if (permitted) startForeground(NOTIFICATION, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        if (!permitted || !NodeBridge.isOn(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        val folder = NodeBridge.folder(this)
        NodeBridge.post(this) { AssistantNode.start(folder, NodeBridge.name) }
        if (sharing == null) sharing = scope.launch { shareWidgetSources(folder) }
        return START_STICKY
    }

    private suspend fun shareWidgetSources(folder: String) {
        val app = application as App
        app.awaitStarted()
        if (app.safeMode) return
        val sources = app.runtime.widgets.sources
        withContext(Dispatchers.IO) { sources.load() }
        snapshotFlow { NodeBridge.widgetSources(sources.list) }.distinctUntilChanged().collect { shared ->
            NodeBridge.post(this) { AssistantNode.setWidgetSources(folder, NodeBridge.name, shared) }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        NodeBridge.post(this) { AssistantNode.stop() }
        super.onDestroy()
    }

    private fun notification(): Notification {
        val title = getString(R.string.node_title)
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, title, NotificationManager.IMPORTANCE_MIN))
        return Notification
            .Builder(this, CHANNEL)
            .setContentTitle(title)
            .setSmallIcon(R.drawable.ic_notification)
            .setOngoing(true)
            .build()
    }

    private companion object {
        const val CHANNEL = "node"
        const val NOTIFICATION = 0x6e6f6465
    }
}
