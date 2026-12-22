package dev.omalauncher.widgets.android

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.util.SizeF
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.RemoteViews
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.widgets.AndroidWidgetItem
import dev.omalauncher.widgets.AndroidWidgetSizing
import dev.omalauncher.widgets.Cell
import dev.omalauncher.widgets.WidgetEngine
import java.util.UUID
import kotlin.math.abs
import kotlin.math.ceil

data class AndroidWidgetProvider(
    val info: AppWidgetProviderInfo,
    val provider: ComponentName,
    val profile: Long?,
    val userHandle: UserHandle,
    val appLabel: String,
    val label: String,
    val description: String?,
    val defaultSize: Pair<Int, Int>,
    val minSize: Pair<Int, Int>,
    val resizable: Boolean,
    val hasConfigure: Boolean,
) {
    fun matches(query: String): Boolean = AndroidWidgets.matches(query, listOfNotNull(appLabel, label, description, provider.packageName))

    fun loadAppIcon(context: Context): Drawable =
        context.packageManager.getUserBadgedIcon(context.packageManager.getApplicationIcon(provider.packageName), userHandle)
}

sealed interface WidgetPicture {
    class Views(val views: RemoteViews) : WidgetPicture

    data object Layout : WidgetPicture

    class Still(val drawable: Drawable) : WidgetPicture
}

data class PendingAndroidWidgetBind(
    val placementId: String,
    val appWidgetId: Int,
    val provider: ComponentName,
    val profile: Long?,
    val label: String?,
    val page: Int,
    val size: Pair<Int, Int>,
    val minSize: Pair<Int, Int>,
    val resizable: Boolean,
    val isRebind: Boolean,
)

class LauncherAppWidgetHostView(
    context: Context,
) : AppWidgetHostView(context) {
    var inert: Boolean = false
    var onLongPress: (() -> Unit)? = null

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var longPressed = false
    private var told: Pair<SizeF, Float>? = null

    fun sized(
        size: SizeF,
        cornerDp: Float,
    ): Boolean {
        if (told == size to cornerDp) return false
        told = size to cornerDp
        return true
    }
    private val longPressCheck =
        Runnable {
            longPressed = true
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            onLongPress?.invoke()
        }

    override fun setAppWidget(
        appWidgetId: Int,
        info: AppWidgetProviderInfo?,
    ) {
        super.setAppWidget(appWidgetId, info)
        setPadding(0, 0, 0, 0)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean = !inert && super.dispatchTouchEvent(ev)

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (inert) return true
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                longPressed = false
                downX = ev.x
                downY = ev.y
                removeCallbacks(longPressCheck)
                postDelayed(longPressCheck, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> {
                if (abs(ev.x - downX) > touchSlop || abs(ev.y - downY) > touchSlop) {
                    removeCallbacks(longPressCheck)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPressCheck)
            }
        }
        return longPressed
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(longPressCheck)
        super.onDetachedFromWindow()
    }
}

class AndroidWidgets(
    private val context: Context,
    private val engine: WidgetEngine,
) {
    private val manager = AppWidgetManager.getInstance(context)
    private val userManager = context.getSystemService(UserManager::class.java)
    private val packageManager = context.packageManager
    private val ids = AndroidWidgetIds(AndroidWidgetIds.file(context))
    private val host =
        object : AppWidgetHost(context, HOST_ID) {
            override fun onCreateView(
                context: Context,
                appWidgetId: Int,
                appWidget: AppWidgetProviderInfo?,
            ): AppWidgetHostView = LauncherAppWidgetHostView(context)
        }

    var version by mutableIntStateOf(0)
        private set

    private var startedCount = 0
    private var reconciled = false

    init {
        engine.onAndroidWidgetRemoved = ::removePlacement
        engine.onAndroidWidgetsSynced = ::syncActivePlacements
        engine.androidWidgetInfo = ::sizingFor
    }

    fun startListening() {
        startedCount++
        if (startedCount == 1) {
            runCatching { host.startListening() }
            if (!reconciled && engine.loaded) {
                reconciled = true
                reconcile()
            }
        }
    }

    fun stopListening() {
        startedCount = (startedCount - 1).coerceAtLeast(0)
        if (startedCount == 0) {
            runCatching { host.stopListening() }
        }
    }

    fun reconcile() {
        val hostIds = runCatching { host.appWidgetIds.toSet() }.getOrElse { emptySet() }
        val active = if (engine.loaded) engine.allAndroidWidgetIds() else null
        val orphaned =
            ids.reconcile(
                hostIds = hostIds,
                boundInfo = { id ->
                    runCatching { manager.getAppWidgetInfo(id) }.getOrNull()?.let { info ->
                        BoundWidgetInfo(info.provider.flattenToShortString(), profileSerial(info.profile))
                    }
                },
                activePlacements = active,
            )
        for (id in orphaned) runCatching { host.deleteAppWidgetId(id) }
        if (orphaned.isNotEmpty()) version++
    }

    fun syncActivePlacements(activePlacements: Set<String>) {
        val removed = ids.unbindMissing(activePlacements)
        for (id in removed) runCatching { host.deleteAppWidgetId(id) }
        if (removed.isNotEmpty()) version++
    }

    fun bindingFor(placementId: String): AndroidWidgetBinding? = ids.binding(placementId)

    fun createView(
        placementId: String,
        expectedProvider: ComponentName,
        expectedProfile: Long?,
    ): LauncherAppWidgetHostView? {
        val binding = ids.binding(placementId) ?: return null
        if (binding.provider != expectedProvider.flattenToShortString() || binding.profile != expectedProfile) return null
        val info = runCatching { manager.getAppWidgetInfo(binding.appWidgetId) }.getOrNull() ?: return null
        return runCatching {
            host.createView(context, binding.appWidgetId, info) as? LauncherAppWidgetHostView
        }.getOrNull()
    }

    fun updateViewSize(
        view: AppWidgetHostView,
        widthDp: Float,
        heightDp: Float,
        cornerDp: Float,
    ) {
        if (widthDp <= 0f || heightDp <= 0f) return
        val size = SizeF(widthDp, heightDp)
        if (view is LauncherAppWidgetHostView && !view.sized(size, cornerDp)) return
        val w = widthDp.toInt().coerceAtLeast(1)
        val h = heightDp.toInt().coerceAtLeast(1)
        val opts =
            Bundle().apply {
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, w)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, w)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, h)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, h)
                putAll(OneUiWidgetOptions.of(widthDp, heightDp, cornerDp, context.resources))
                if (Build.VERSION.SDK_INT >= 31) putParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, arrayListOf(size))
            }
        runCatching { manager.updateAppWidgetOptions(view.appWidgetId, opts) }
    }

    fun canConfigure(placementId: String): Boolean {
        val id = ids.binding(placementId)?.appWidgetId ?: return false
        return runCatching { manager.getAppWidgetInfo(id)?.configure != null }.getOrDefault(false)
    }

    fun providers(columns: Int = 6): List<AndroidWidgetProvider> {
        val profiles = runCatching { userManager.userProfiles }.getOrElse { listOf(Process.myUserHandle()) }
        val out = ArrayList<AndroidWidgetProvider>()
        for (profile in profiles) {
            val list = runCatching { manager.getInstalledProvidersForProfile(profile) }.getOrElse { emptyList() }
            val serial = profileSerial(profile)
            for (info in list) if (offersItself(info.widgetFeatures)) out += describe(info, serial, columns)
        }
        return out.sortedWith(compareBy({ it.appLabel.lowercase() }, { it.label.lowercase() }))
    }

    fun provider(
        provider: ComponentName,
        profile: Long?,
    ): AndroidWidgetProvider? = installed(provider, profile)?.let { describe(it, profile, engine.layout.columns) }

    fun describe(info: AppWidgetProviderInfo): AndroidWidgetProvider = describe(info, profileSerial(info.profile), engine.layout.columns)

    private fun describe(
        info: AppWidgetProviderInfo,
        profile: Long?,
        columns: Int,
    ): AndroidWidgetProvider {
        val appLabel =
            runCatching {
                val ai = packageManager.getApplicationInfo(info.provider.packageName, 0)
                packageManager.getApplicationLabel(ai).toString()
            }.getOrElse { info.provider.packageName }
        val sizing = sizingOf(info, columns)
        return AndroidWidgetProvider(
            info = info,
            provider = info.provider,
            profile = profile,
            userHandle = info.profile,
            appLabel = appLabel,
            label = runCatching { info.loadLabel(packageManager) }.getOrElse { info.provider.shortClassName },
            description = if (Build.VERSION.SDK_INT >= 31) runCatching { info.loadDescription(context)?.toString() }.getOrNull()?.takeIf { it.isNotBlank() } else null,
            defaultSize = sizing.defaultSize,
            minSize = sizing.minSize,
            resizable = sizing.resizable,
            hasConfigure = info.configure != null,
        )
    }

    fun pictureOf(widget: AndroidWidgetProvider): WidgetPicture? {
        val info = widget.info
        if (Build.VERSION.SDK_INT >= 35 && info.generatedPreviewCategories and AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN != 0) {
            val views = runCatching { manager.getWidgetPreview(widget.provider, widget.userHandle, AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN) }.getOrNull()
            if (views != null) return WidgetPicture.Views(views)
        }
        if (Build.VERSION.SDK_INT >= 31 && info.previewLayout != 0) return WidgetPicture.Layout
        return runCatching { info.loadPreviewImage(context, 0) ?: info.loadIcon(context, 0) }.getOrNull()?.let { WidgetPicture.Still(it) }
    }

    fun previewView(
        context: Context,
        widget: AndroidWidgetProvider,
        views: RemoteViews?,
    ): AppWidgetHostView {
        val shown = widget.info.clone()
        if (views == null && Build.VERSION.SDK_INT >= 31) shown.initialLayout = shown.previewLayout
        return LauncherAppWidgetHostView(context).apply {
            inert = true
            setAppWidget(AppWidgetManager.INVALID_APPWIDGET_ID, shown)
            updateAppWidget(views)
        }
    }

    fun allocateId(): Int {
        val id = host.allocateAppWidgetId()
        ids.addPending(id)
        return id
    }

    fun tryBind(
        appWidgetId: Int,
        provider: ComponentName,
        profile: Long?,
    ): Boolean =
        runCatching {
            val handle = userHandleFor(profile)
            manager.bindAppWidgetIdIfAllowed(appWidgetId, handle, provider, null)
        }.getOrDefault(false)

    fun bindIntent(
        appWidgetId: Int,
        provider: ComponentName,
        profile: Long?,
    ): Intent =
        Intent(AppWidgetManager.ACTION_APPWIDGET_BIND).apply {
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, provider)
            if (profile != null) {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, userHandleFor(profile))
            }
        }

    fun needsConfigure(appWidgetId: Int): Boolean {
        val info = runCatching { manager.getAppWidgetInfo(appWidgetId) }.getOrNull() ?: return false
        if (info.configure == null) return false
        return if (Build.VERSION.SDK_INT >= 28) {
            (info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL) == 0
        } else {
            true
        }
    }

    fun startConfigure(
        activity: Activity,
        appWidgetId: Int,
        requestCode: Int,
    ): Boolean =
        runCatching {
            host.startAppWidgetConfigureActivityForResult(activity, appWidgetId, 0, requestCode, null)
            true
        }.getOrDefault(false)

    fun commitBind(
        placementId: String,
        appWidgetId: Int,
        provider: ComponentName,
        profile: Long?,
    ) {
        val previous = ids.bind(placementId, appWidgetId, provider.flattenToShortString(), profile)
        if (previous != null) runCatching { host.deleteAppWidgetId(previous) }
        version++
    }

    fun cancelBind(appWidgetId: Int) {
        ids.removePending(appWidgetId)
        runCatching { host.deleteAppWidgetId(appWidgetId) }
    }

    fun newPlacement(
        widget: AndroidWidgetProvider,
        page: Int,
    ) = PendingAndroidWidgetBind(
        placementId = "aw-" + UUID.randomUUID().toString().take(8),
        appWidgetId = allocateId(),
        provider = widget.provider,
        profile = widget.profile,
        label = widget.label,
        page = page,
        size = widget.defaultSize,
        minSize = widget.minSize,
        resizable = widget.resizable,
        isRebind = false,
    )

    fun findRoom(pending: PendingAndroidWidgetBind): AndroidWidgetItem {
        val layout = engine.layout
        val item =
            AndroidWidgetItem(
                id = pending.placementId,
                provider = pending.provider,
                profile = pending.profile,
                label = pending.label,
                page = pending.page,
                size = pending.size,
                minSize = pending.minSize,
                resizable = pending.resizable,
            )
        val free = layout.pageWithRoom(item, engine.pages, engine::itemsOn) ?: return item
        if (free == pending.page) return item
        if (layout.cell(item.key) == null) {
            layout.set(item.key, Cell(0, 0, pending.size.first.coerceIn(1, layout.columns), pending.size.second.coerceIn(1, 6)))
        }
        return item.copy(page = free)
    }

    fun addToHome(item: AndroidWidgetItem) = engine.addAndroidWidget(item, engine.layout.cell(item.key))

    private fun removePlacement(placementId: String) {
        val removed = ids.unbind(placementId) ?: return
        runCatching { host.deleteAppWidgetId(removed) }
        version++
    }

    private fun sizingFor(
        provider: ComponentName,
        profile: Long?,
    ): AndroidWidgetSizing? {
        val info = installed(provider, profile) ?: return null
        val label = runCatching { info.loadLabel(packageManager) }.getOrNull()
        return sizingOf(info, engine.layout.columns).copy(label = label)
    }

    private fun installed(
        provider: ComponentName,
        profile: Long?,
    ): AppWidgetProviderInfo? = runCatching { manager.getInstalledProvidersForProfile(userHandleFor(profile)).firstOrNull { it.provider == provider } }.getOrNull()

    private fun sizingOf(
        info: AppWidgetProviderInfo,
        columns: Int,
    ): AndroidWidgetSizing {
        val targetW = if (Build.VERSION.SDK_INT >= 31) info.targetCellWidth else 0
        val targetH = if (Build.VERSION.SDK_INT >= 31) info.targetCellHeight else 0
        return computeSizing(
            minWidthDp = info.minWidth,
            minHeightDp = info.minHeight,
            minResizeWidthDp = info.minResizeWidth,
            minResizeHeightDp = info.minResizeHeight,
            resizeMode = info.resizeMode,
            targetCellWidth = targetW,
            targetCellHeight = targetH,
            columns = columns,
        )
    }

    private fun profileSerial(handle: UserHandle): Long? =
        if (handle == Process.myUserHandle()) null else userManager.getSerialNumberForUser(handle).takeIf { it >= 0 }

    private fun userHandleFor(serial: Long?): UserHandle =
        if (serial == null) Process.myUserHandle()
        else userManager.getUserForSerialNumber(serial) ?: Process.myUserHandle()

    companion object {
        private const val HOST_ID = 0x4F4D4157
        private const val CELL_DP = 72f

        internal fun offersItself(widgetFeatures: Int): Boolean = widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_HIDE_FROM_PICKER == 0

        internal fun matches(
            query: String,
            texts: List<String>,
        ): Boolean = query.lowercase().split(' ').all { word -> texts.any { word in it.lowercase() } }

        internal fun computeSizing(
            minWidthDp: Int,
            minHeightDp: Int,
            minResizeWidthDp: Int,
            minResizeHeightDp: Int,
            resizeMode: Int,
            targetCellWidth: Int,
            targetCellHeight: Int,
            columns: Int,
        ): AndroidWidgetSizing {
            val cols = columns.coerceAtLeast(1)
            val defW =
                if (targetCellWidth > 0) targetCellWidth.coerceIn(1, cols)
                else ceil(minWidthDp / CELL_DP).toInt().coerceIn(1, cols)
            val defH =
                if (targetCellHeight > 0) targetCellHeight.coerceIn(1, 6)
                else ceil(minHeightDp / CELL_DP).toInt().coerceIn(1, 6)
            val resizable = resizeMode != AppWidgetProviderInfo.RESIZE_NONE
            val minW =
                if ((resizeMode and AppWidgetProviderInfo.RESIZE_HORIZONTAL) != 0) {
                    ceil(minResizeWidthDp / CELL_DP).toInt().coerceIn(1, defW)
                } else {
                    defW
                }
            val minH =
                if ((resizeMode and AppWidgetProviderInfo.RESIZE_VERTICAL) != 0) {
                    ceil(minResizeHeightDp / CELL_DP).toInt().coerceIn(1, defH)
                } else {
                    defH
                }
            return AndroidWidgetSizing(
                label = null,
                defaultSize = defW to defH,
                minSize = minW to minH,
                resizable = resizable,
            )
        }
    }
}
