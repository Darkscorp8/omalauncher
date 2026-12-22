package dev.omalauncher.apps

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherActivityInfo
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import androidx.annotation.WorkerThread
import androidx.core.content.IntentCompat

class AppArchive(
    private val context: Context,
) {
    /** Android archives only what its installer can bring back, which the Play Store and few others can. */
    @WorkerThread
    fun canArchive(packageName: String): Boolean =
        Build.VERSION.SDK_INT >= 35 && runCatching { context.packageManager.isAppArchivable(packageName) }.getOrDefault(false)

    fun archive(packageName: String) {
        if (Build.VERSION.SDK_INT < 35) return
        val answer =
            PendingIntent.getBroadcast(
                context,
                0,
                Intent(context, AppArchiveReceiver::class.java),
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        runCatching { context.packageManager.packageInstaller.requestArchive(packageName, answer.intentSender) }
            .onFailure { Log.w(TAG, "cannot archive $packageName", it) }
    }

    companion object {
        fun archived(info: LauncherActivityInfo): Boolean = Build.VERSION.SDK_INT >= 35 && info.applicationInfo.isArchived
    }
}

class AppArchiveReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val ask = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java) ?: return
                runCatching { context.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onFailure { Log.w(TAG, "cannot ask to archive", it) }
            }
            PackageInstaller.STATUS_SUCCESS -> Unit
            else -> Log.w(TAG, "not archived: $status ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
        }
    }
}

private const val TAG = "archive"
