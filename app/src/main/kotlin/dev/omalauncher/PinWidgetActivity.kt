package dev.omalauncher

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.pm.LauncherApps
import android.os.Build
import android.os.Bundle
import android.widget.RemoteViews
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.remember
import dev.omalauncher.system.AppLanguage
import dev.omalauncher.ui.KeyIndicated
import dev.omalauncher.ui.LauncherDirection
import dev.omalauncher.ui.home.PinWidgetDialog
import dev.omalauncher.widgets.android.PendingAndroidWidgetBind

class PinWidgetActivity : ComponentActivity() {
    private val runtime get() = (application as App).runtime
    private var request: LauncherApps.PinItemRequest? = null
    private var pending: PendingAndroidWidgetBind? = null

    private val consent =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val asked = pending ?: return@registerForActivityResult
            if (result.resultCode == RESULT_OK) add(asked) else runtime.androidWidgets.cancelBind(asked.appWidgetId)
            finish()
        }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        AppLanguage.applyTo(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (application !is App) {
            finish()
            return
        }
        val asked =
            getSystemService(LauncherApps::class.java)
                .getPinItemRequest(intent)
                ?.takeIf { it.requestType == LauncherApps.PinItemRequest.REQUEST_TYPE_APPWIDGET && it.isValid }
        val info = asked?.getAppWidgetProviderInfo(this)
        if (info == null) {
            finish()
            return
        }
        request = asked
        setContent {
            if (!runtime.widgets.allLoaded) return@setContent
            val widget = remember { runtime.androidWidgets.describe(info) }
            KeyIndicated {
                LauncherDirection {
                    PinWidgetDialog(
                        widgets = runtime.androidWidgets,
                        widget = widget,
                        sample = asked.extras?.sample(),
                        onAdd = { bind(runtime.androidWidgets.newPlacement(widget, runtime.widgets.activePage)) },
                        onDismiss = ::finish,
                    )
                }
            }
        }
    }

    private fun bind(placement: PendingAndroidWidgetBind) {
        if (pending != null) return
        pending = placement
        val widgets = runtime.androidWidgets
        if (widgets.tryBind(placement.appWidgetId, placement.provider, placement.profile)) {
            add(placement)
            finish()
        } else {
            consent.launch(widgets.bindIntent(placement.appWidgetId, placement.provider, placement.profile))
        }
    }

    private fun add(placement: PendingAndroidWidgetBind) {
        val widgets = runtime.androidWidgets
        val id = Bundle().apply { putInt(AppWidgetManager.EXTRA_APPWIDGET_ID, placement.appWidgetId) }
        if (request?.accept(id) != true) {
            widgets.cancelBind(placement.appWidgetId)
            return
        }
        widgets.commitBind(placement.placementId, placement.appWidgetId, placement.provider, placement.profile)
        widgets.addToHome(widgets.findRoom(placement))
    }

    @Suppress("DEPRECATION")
    private fun Bundle.sample(): RemoteViews? =
        if (Build.VERSION.SDK_INT >= 33) {
            getParcelable(AppWidgetManager.EXTRA_APPWIDGET_PREVIEW, RemoteViews::class.java)
        } else {
            getParcelable(AppWidgetManager.EXTRA_APPWIDGET_PREVIEW)
        }
}
