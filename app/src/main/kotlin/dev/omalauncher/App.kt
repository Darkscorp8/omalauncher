package dev.omalauncher

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.StrictMode
import dev.omalauncher.backup.RecoverySnapshot
import dev.omalauncher.recovery.Recovery
import dev.omalauncher.recovery.SourceRevisions
import dev.omalauncher.recovery.StartupGuard
import dev.omalauncher.system.AppLanguage
import dev.omalauncher.widgets.WidgetIdentity
import dev.omalauncher.widgets.lang.MeshKernels
import dev.omalauncher.widgets.render.NativeMeshKernel
import java.io.File

class App : Application() {
    val recovery by lazy {
        val revisions = SourceRevisions(File(filesDir, "widget-revisions"))
        Recovery(
            startup = StartupGuard(File(filesDir, "recovery.json")),
            revisions = revisions,
            identity = WidgetIdentity(File(filesDir, WidgetIdentity.FILE_NAME), File(filesDir, "widget-state"), revisions.dir),
        )
    }

    val runtime by lazy { Runtime(this, recovery) }

    var safeMode = false
        private set

    fun leaveSafeMode() {
        safeMode = false
    }

    private fun isMainProcess(context: Context): Boolean =
        getProcessName() == context.packageName

    override fun onCreate() {
        super.onCreate()
        if (!isMainProcess(this)) return
        RecoverySnapshot.forApp(this).atStart()
        if (BuildConfig.DEBUG) {
            StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.Builder().detectDiskReads().detectDiskWrites().detectCustomSlowCalls().penaltyLog().build())
        }
        MeshKernels.kernel = NativeMeshKernel
        val startup = recovery.startup
        safeMode = startup.begin() == StartupGuard.Mode.SAFE
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            startup.crashed()
            previous?.uncaughtException(thread, error)
        }
    }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        if (isMainProcess(base)) AppLanguage.load(this, base)
    }

    override fun getResources(): Resources {
        val base = super.getResources()
        return if (isMainProcess(baseContext)) AppLanguage.resources(baseContext, base) else base
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        // Android has set the default Locale back to the phone's.
        if (isMainProcess(this)) AppLanguage.applyDefault()
        super.onConfigurationChanged(newConfig)
    }
}
