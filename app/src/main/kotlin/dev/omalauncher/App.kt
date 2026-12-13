package dev.omalauncher

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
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

    override fun onCreate() {
        super.onCreate()
        RecoverySnapshot.forApp(this).atStart()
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
        AppLanguage.load(this, base)
    }

    override fun getResources(): Resources = AppLanguage.resources(baseContext, super.getResources())

    override fun onConfigurationChanged(newConfig: Configuration) {
        // Android has set the default Locale back to the phone's.
        AppLanguage.applyDefault()
        super.onConfigurationChanged(newConfig)
    }
}
