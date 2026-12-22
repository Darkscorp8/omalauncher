package dev.omalauncher.system

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import dev.omalauncher.MainActivity
import dev.omalauncher.ProcessTextActivity

/** Android 12+ refuses to start an activity from a broadcast a notification sent. */
class NotificationTapActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getIntExtra(NotificationActionReceiver.EXTRA_NOTIFY_ID, -1)
        val actionId = intent.getStringExtra(NotificationActionReceiver.EXTRA_ACTION_ID)
        val autoCancel = intent.getBooleanExtra(NotificationActionReceiver.EXTRA_AUTO_CANCEL, true)
        val handled =
            if (actionId == null) {
                Notify.hub.dispatchTap(id)
            } else {
                Notify.hub.dispatchAction(AndroidNotifyBackend(applicationContext), id, actionId, autoCancel)
            }
        if (!handled) openLauncher()
        finish()
    }

    private fun openLauncher() {
        val word = intent.getStringExtra(ProcessTextActivity.EXTRA_LAUNCHER_WORD)
        startActivity(
            Intent(this, MainActivity::class.java).apply {
                if (word != null) putExtra(ProcessTextActivity.EXTRA_LAUNCHER_WORD, word)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            },
        )
    }

    companion object {
        fun tap(
            context: Context,
            notifyId: Int,
        ): Intent =
            Intent(context, NotificationTapActivity::class.java)
                .putExtra(NotificationActionReceiver.EXTRA_NOTIFY_ID, notifyId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        fun action(
            context: Context,
            notifyId: Int,
            action: NotifyAction,
            autoCancel: Boolean,
        ): Intent =
            tap(context, notifyId)
                .putExtra(NotificationActionReceiver.EXTRA_ACTION_ID, action.id)
                .putExtra(NotificationActionReceiver.EXTRA_AUTO_CANCEL, autoCancel)
                .putExtra(ProcessTextActivity.EXTRA_LAUNCHER_WORD, action.launcherWord)
    }
}
