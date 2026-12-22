package dev.omalauncher.system

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.os.Build
import android.provider.Settings
import androidx.core.net.toUri
import dev.omalauncher.LinuxWindowActivity

class NotifyBubble(
    val shortcutId: String,
    val label: String,
    val uri: String,
    val icon: () -> Bitmap,
    val onGone: () -> Unit,
) {
    fun intent(context: Context): Intent =
        Intent(context, LinuxWindowActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .setData(uri.toUri())

    fun shortcut(context: Context): ShortcutInfo =
        ShortcutInfo
            .Builder(context, shortcutId)
            .setShortLabel(label)
            .setIcon(Icon.createWithBitmap(icon()))
            .setIntent(intent(context))
            .setLongLived(true)
            .build()
}

enum class SystemBubbleSupport {
    READY,
    NO_NOTIFICATIONS,
    NOT_ALLOWED,
    UNSUPPORTED,
}

internal fun systemBubbleSupport(
    sdk: Int,
    notificationsEnabled: Boolean,
    bubblesEnabled: () -> Boolean,
    allAllowed: () -> Boolean,
): SystemBubbleSupport =
    when {
        sdk < Build.VERSION_CODES.S -> SystemBubbleSupport.UNSUPPORTED
        !notificationsEnabled -> SystemBubbleSupport.NO_NOTIFICATIONS
        !bubblesEnabled() || !allAllowed() -> SystemBubbleSupport.NOT_ALLOWED
        else -> SystemBubbleSupport.READY
    }

fun systemBubbleSupport(context: Context): SystemBubbleSupport {
    val nm = context.getSystemService(NotificationManager::class.java)
    return systemBubbleSupport(
        sdk = Build.VERSION.SDK_INT,
        notificationsEnabled = nm.areNotificationsEnabled(),
        bubblesEnabled = { Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && nm.areBubblesEnabled() },
        allAllowed = { Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && nm.bubblePreference == NotificationManager.BUBBLE_PREFERENCE_ALL },
    )
}

fun systemBubbleSettings(
    context: Context,
    support: SystemBubbleSupport,
): Intent =
    Intent(if (support == SystemBubbleSupport.NO_NOTIFICATIONS) Settings.ACTION_APP_NOTIFICATION_SETTINGS else Settings.ACTION_APP_NOTIFICATION_BUBBLE_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
