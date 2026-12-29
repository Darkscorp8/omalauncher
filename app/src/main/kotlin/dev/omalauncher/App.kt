package dev.omalauncher

import android.app.Activity
import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.Bundle
import android.os.StrictMode
import android.util.Log
import android.os.Handler
import android.os.Looper
import androidx.annotation.AnyThread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import dev.omalauncher.backup.Backup
import dev.omalauncher.backup.RecoverySnapshot
import dev.omalauncher.node.NodeBridge
import dev.omalauncher.recovery.Recovery
import dev.omalauncher.recovery.SourceRevisions
import dev.omalauncher.recovery.StartupGuard
import dev.omalauncher.system.AppLanguage
import dev.omalauncher.system.CrashJournal
import dev.omalauncher.system.exitsOf
import dev.omalauncher.system.noteVersionForExits
import dev.omalauncher.widgets.WidgetIdentity
import dev.omalauncher.widgets.lang.MeshKernels
import dev.omalauncher.widgets.render.NativeMeshKernel
import java.io.File
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

class App : Application() {
    val recovery by lazy {
        val revisions = SourceRevisions(File(filesDir, "widget-revisions"))
        Recovery(
            startup = StartupGuard(File(filesDir, "recovery.json")),
            revisions = revisions,
            identity = WidgetIdentity(File(filesDir, WidgetIdentity.FILE_NAME), File(filesDir, "widget-state"), revisions.dir),
        )
    }

    private val started = CountDownLatch(1)

    val starting: Boolean get() = started.count > 0

    suspend fun awaitStarted() = withContext(Dispatchers.IO) { started.await() }

    @AnyThread
    fun whenStarted(block: (Runtime) -> Unit) {
        if (!starting) return block(runtime)
        thread(name = "await-start") {
            started.await()
            Handler(Looper.getMainLooper()).post { block(runtime) }
        }
    }

    private val runtimeHolder = lazy {
        started.await()
        Runtime(this, recovery)
    }
    val runtime by runtimeHolder

    @Volatile var safeMode = false
        private set

    fun leaveSafeMode() {
        safeMode = false
    }

    private fun isMainProcess(context: Context): Boolean =
        getProcessName() == context.packageName

    val crashes by lazy {
        CrashJournal(
            File(filesDir, CrashJournal.DIR),
            "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
            "android: ${Build.VERSION.RELEASE} (sdk ${Build.VERSION.SDK_INT})\n" +
                "device: ${Build.MANUFACTURER} ${Build.MODEL}",
        )
    }

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 30) noteVersionForExits(this, crashes.version)
        val system = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                crashes.recordCrash(thread, error, getProcessName())
            } catch (e: Throwable) {
                Log.e(TAG, "can't record the crash", e)
            }
            system?.uncaughtException(thread, error)
        }
        if (!isMainProcess(this)) {
            started.countDown()
            return
        }
        registerActivityLifecycleCallbacks(
            object : Application.ActivityLifecycleCallbacks {
                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
                override fun onActivityStarted(activity: Activity) {
                    if (runtimeHolder.isInitialized()) runtime.memory.onUiVisible()
                }
                override fun onActivityResumed(activity: Activity) = Unit
                override fun onActivityPaused(activity: Activity) = Unit
                override fun onActivityStopped(activity: Activity) = Unit
                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
                override fun onActivityDestroyed(activity: Activity) = Unit
            },
        )
        MeshKernels.kernel = NativeMeshKernel
        NodeBridge.resume(this)
        val snapshot = RecoverySnapshot.forApp(this)
        if (snapshot.due()) {
            thread(name = "recovery-copy") {
                try {
                    snapshot.atStart()
                } finally {
                    finishStart()
                }
            }
        } else {
            finishStart()
        }
        if (BuildConfig.DEBUG) {
            StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.Builder().detectDiskReads().detectDiskWrites().detectCustomSlowCalls().penaltyLog().build())
        }
    }

    private fun finishStart() {
        val startup = recovery.startup
        safeMode = startup.begin() == StartupGuard.Mode.SAFE
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            startup.crashed()
            previous?.uncaughtException(thread, error)
        }
        started.countDown()
        if (Build.VERSION.SDK_INT >= 30) {
            thread(name = "crash-exits") {
                try {
                    crashes.recordExits(exitsOf(this))
                } catch (e: Exception) {
                    Log.w(TAG, "can't read why the launcher stopped before", e)
                }
            }
        }
    }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        if (isMainProcess(base)) {
            Backup.applyPending(base)
            AppLanguage.load(this, base)
        }
    }

    override fun getResources(): Resources {
        val base = super.getResources()
        return if (isMainProcess(baseContext)) AppLanguage.resources(baseContext, base) else base
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (runtimeHolder.isInitialized()) {
            if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
                runtime.androidApps.pauseSpeculativeIcons()
                runtime.looks.pauseSpeculativeIcons()
            }
            runtime.memory.onTrimMemory(level)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onLowMemory() {
        super.onLowMemory()
        if (runtimeHolder.isInitialized()) {
            runtime.androidApps.pauseSpeculativeIcons()
            runtime.looks.pauseSpeculativeIcons()
            runtime.memory.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        // Android has set the default Locale back to the phone's.
        if (isMainProcess(this)) AppLanguage.applyDefault()
        super.onConfigurationChanged(newConfig)
    }

    private companion object {
        const val TAG = "app"
    }
}
