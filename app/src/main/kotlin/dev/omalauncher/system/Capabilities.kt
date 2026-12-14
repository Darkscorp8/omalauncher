package dev.omalauncher.system

import android.Manifest
import android.annotation.SuppressLint
import android.app.WallpaperManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.Value
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge

enum class Capability(
    val wire: String,
    val permission: String? = null,
) {
    LINUX("linux"),
    GPU("gpu"),
    SPEECH("speech", Manifest.permission.RECORD_AUDIO),
    EXTERNAL_DISPLAY("display.external"),
    @SuppressLint("InlinedApi")
    AIRPODS("airpods", Manifest.permission.BLUETOOTH_CONNECT),
    LOCATION("location", Manifest.permission.ACCESS_COARSE_LOCATION),
    CALENDAR("calendar", Manifest.permission.READ_CALENDAR),
    CALLS("calls", Manifest.permission.READ_CALL_LOG),
    SMS("sms", Manifest.permission.READ_SMS),
    SYSTEM_ACTIONS("system.actions"),
    WALLPAPER("wallpaper", Manifest.permission.SET_WALLPAPER),
    ;

    companion object {
        fun named(wire: String): Capability? = entries.firstOrNull { it.wire == wire }
    }
}

enum class CapabilityState(
    val wire: String,
) {
    AVAILABLE("available"),

    UNSUPPORTED("unsupported"),

    DISABLED("disabled"),

    BLOCKED("blocked"),

    UNKNOWN("unknown"),
}

enum class CapabilityReason(
    val wire: String,
) {
    NOT_INSTALLED("not-installed"),
    STOPPED("stopped"),
    BUSY("busy"),
    FAILED("failed"),
    OFF("off"),
    NOT_CONNECTED("not-connected"),
    NO_HARDWARE("no-hardware"),
    NO_SERVICE("no-service"),
    OS("os"),
    BUILD("build"),
    PERMISSION("permission"),
    CHECKING("checking"),
}

data class CapabilityFact(
    val state: CapabilityState,
    val reason: CapabilityReason?,
) {
    init {
        require((state == CapabilityState.AVAILABLE) == (reason == null)) { "$state needs ${if (reason == null) "a reason" else "no reason"}" }
    }

    companion object {
        val AVAILABLE = CapabilityFact(CapabilityState.AVAILABLE, null)
    }
}

interface CapabilityProvider {
    fun read(): CapabilityFact

    fun changes(): Flow<Unit> = emptyFlow()
}

class Capabilities(
    private val providers: Map<Capability, CapabilityProvider>,
) {
    init {
        val missing = Capability.entries.filter { it !in providers }
        require(missing.isEmpty()) { "no provider for ${missing.joinToString { it.wire }}" }
    }

    private val refreshes = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    fun refresh() {
        refreshes.tryEmit(Unit)
    }

    fun read(capability: Capability): CapabilityFact = providers.getValue(capability).read()

    fun readAll(): Map<Capability, CapabilityFact> = Capability.entries.associateWith(::read)

    fun observe(capability: Capability): Flow<CapabilityFact> {
        val provider = providers.getValue(capability)
        return merge(flowOf(Unit), refreshes, provider.changes()).map { provider.read() }.distinctUntilChanged()
    }

    fun observeAll(): Flow<Map<Capability, CapabilityFact>> =
        combine(Capability.entries.map(::observe)) { facts -> Capability.entries.zip(facts).toMap() }
}

fun CapabilityFact.value(): Value =
    Obj(buildMap {
        put("state", Str(state.wire))
        reason?.let { put("reason", Str(it.wire)) }
    })

fun capabilitiesValue(facts: Map<Capability, CapabilityFact>): Value = Obj(facts.entries.associate { (capability, fact) -> capability.wire to fact.value() })

fun permissionFact(
    declared: Boolean,
    granted: Boolean,
): CapabilityFact =
    when {
        !declared -> CapabilityFact(CapabilityState.UNSUPPORTED, CapabilityReason.BUILD)
        !granted -> CapabilityFact(CapabilityState.BLOCKED, CapabilityReason.PERMISSION)
        else -> CapabilityFact.AVAILABLE
    }

fun wallpaperFact(
    declared: Boolean,
    supported: Boolean,
    allowed: Boolean,
): CapabilityFact =
    when {
        !declared -> CapabilityFact(CapabilityState.UNSUPPORTED, CapabilityReason.BUILD)
        !supported -> CapabilityFact(CapabilityState.UNSUPPORTED, CapabilityReason.OS)
        !allowed -> CapabilityFact(CapabilityState.BLOCKED, CapabilityReason.PERMISSION)
        else -> CapabilityFact.AVAILABLE
    }

class WallpaperCapability(
    private val context: Context,
) : CapabilityProvider {
    override fun read(): CapabilityFact {
        val wallpapers = WallpaperManager.getInstance(context)
        return wallpaperFact(
            context.declares(Manifest.permission.SET_WALLPAPER),
            wallpapers.isWallpaperSupported,
            wallpapers.isSetWallpaperAllowed,
        )
    }
}

class PermissionCapability(
    private val context: Context,
    private val capability: Capability,
) : CapabilityProvider {
    private val permission = requireNotNull(capability.permission) { "${capability.wire} needs no permission" }

    override fun read(): CapabilityFact = permissionFact(context.declares(permission), context.hasPermission(permission))
}

fun Context.broadcasts(filter: IntentFilter): Flow<Unit> =
    callbackFlow {
        val receiver = registerNotExported(filter) { trySend(Unit) }
        awaitClose { unregisterReceiver(receiver) }
    }

fun Context.packageChanges(): Flow<Unit> =
    broadcasts(
        IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addDataScheme("package")
        },
    )
