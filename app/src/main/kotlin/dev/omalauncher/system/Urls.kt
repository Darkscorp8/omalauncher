package dev.omalauncher.system

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import java.io.File

const val EXTRA_FROM_LAUNCHER = "dev.omalauncher.extra.FROM_LAUNCHER"

fun Context.openUrl(url: String): Boolean =
    try {
        val intent =
            Intent(Intent.ACTION_VIEW, url.toUri())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(EXTRA_FROM_LAUNCHER, true)
        val resolved = packageManager.resolveActivity(intent, 0)?.activityInfo?.packageName
        if (resolved == packageName) {
            val external =
                packageManager
                    .queryIntentActivities(intent, 0)
                    .firstOrNull { it.activityInfo.packageName != packageName }
                    ?.activityInfo
                    ?: return false
            intent.setClassName(external.packageName, external.name)
        }
        startActivity(intent)
        true
    } catch (e: ActivityNotFoundException) {
        false
    }

fun Context.copyText(
    label: String,
    text: String,
) = getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, text))

fun Context.clipboardText(max: Int): String =
    getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString().orEmpty().take(max)

fun Context.shareTextFile(
    name: String,
    text: String,
    chooserTitle: String? = null,
) {
    val dir = File(cacheDir, "share").apply { mkdirs() }
    val file = File(dir, name).apply { writeText(text) }
    val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
    val send =
        Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = ClipData.newRawUri(name, uri)
    startActivity(Intent.createChooser(send, chooserTitle).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

fun Context.shareText(
    text: String,
    subject: String? = null,
    chooserTitle: String? = null,
) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    subject?.let { send.putExtra(Intent.EXTRA_SUBJECT, it) }
    startActivity(Intent.createChooser(send, chooserTitle).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
