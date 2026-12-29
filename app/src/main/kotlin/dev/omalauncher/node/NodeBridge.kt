package dev.omalauncher.node

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.content.edit
import dev.omalauncher.system.declares
import dev.omalauncher.system.hasPermission
import dev.omalauncher.widgets.MarketSource
import java.io.File
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class NodeDevice(
    val id: String,
    val name: String,
    val addresses: List<String>,
    val bluetooth: Boolean,
) {
    companion object {
        fun list(json: String): List<NodeDevice> {
            val array = JSONArray(json)
            return List(array.length()) { i ->
                val device = array.getJSONObject(i)
                val addresses = device.getJSONArray("addresses")
                NodeDevice(device.getString("id"), device.getString("name"), List(addresses.length()) { addresses.getString(it) }, device.getBoolean("bluetooth"))
            }
        }
    }
}

object NodeBridge {
    private const val PREFS = "node"
    private const val ON = "on"
    private const val TAG = "NodeBridge"
    private const val LIBRARY = "assistant_phone"

    private val thread = Executors.newSingleThreadExecutor { Thread(it, "node") }
    private var loaded = false

    val failure = MutableStateFlow<String?>(null)

    @SuppressLint("InlinedApi")
    val permissions: List<String> =
        if (Build.VERSION.SDK_INT >= 31) {
            listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            listOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

    @SuppressLint("InlinedApi")
    fun available(context: Context): Boolean =
        context.declares(Manifest.permission.BLUETOOTH_SCAN) &&
            File(context.applicationInfo.nativeLibraryDir, System.mapLibraryName(LIBRARY)).exists()

    fun permitted(context: Context): Boolean = permissions.all { context.hasPermission(it) }

    fun isOn(context: Context): Boolean = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(ON, false)

    fun set(
        context: Context,
        on: Boolean,
    ) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean(ON, on) }
        val service = Intent(context, NodeService::class.java)
        if (on) start(context) else runCatching { context.startService(service) }
    }

    fun resume(context: Context) {
        if (isOn(context) && available(context)) start(context)
    }

    private fun start(context: Context) {
        if (!permitted(context)) return
        runCatching { context.startForegroundService(Intent(context, NodeService::class.java)) }
            .onFailure { Log.w(TAG, "the bridge can't start", it) }
    }

    fun widgetSources(sources: List<MarketSource>): String =
        JSONArray(sources.filter { it.on }.map { JSONObject().put("at", it.at).putOpt("key", it.key) }).toString()

    fun folder(context: Context): String = File(context.filesDir, "node").path

    val name: String get() = Build.MODEL

    suspend fun <T> call(
        context: Context,
        block: () -> T,
    ): T =
        withContext(thread.asCoroutineDispatcher()) {
            load(context)
            block()
        }

    fun post(
        context: Context,
        block: () -> Unit,
    ) {
        val app = context.applicationContext
        thread.execute {
            failure.value =
                runCatching {
                    load(app)
                    block()
                }.exceptionOrNull()?.also { Log.w(TAG, "the node failed", it) }?.message
        }
    }

    private fun load(context: Context) {
        if (loaded) return
        AssistantNode.init(context.applicationContext)
        loaded = true
    }
}
