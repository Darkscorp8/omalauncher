package dev.omalauncher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import dev.omalauncher.linux.Proot
import dev.omalauncher.storage.Conflict
import dev.omalauncher.storage.IncomingFile
import dev.omalauncher.storage.IncomingSide
import dev.omalauncher.storage.LocalSide
import dev.omalauncher.system.AppLanguage
import dev.omalauncher.system.postLinuxNotification
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Palette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ShareInActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        AppLanguage.applyTo(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return finish()
        val runtime = (application as? App)?.runtime ?: return finish()
        if (!runtime.bootstrap.wanted) {
            Toast.makeText(this, R.string.share_in_no_linux, Toast.LENGTH_LONG).show()
            return finish()
        }
        // Another app's extras fail to read when it put a class of its own in them.
        val uris = runCatching { sharedUris(intent) }.getOrDefault(emptyList())
        val text = runCatching { intent.getCharSequenceExtra(Intent.EXTRA_TEXT) }.getOrNull()?.takeIf { uris.isEmpty() && it.isNotBlank() }
        if (uris.isEmpty() && text == null) {
            Toast.makeText(this, R.string.share_in_failed, Toast.LENGTH_LONG).show()
            return finish()
        }
        setContent {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                BasicText(
                    stringResource(R.string.share_in_saving),
                    modifier =
                        Modifier
                            .clip(LauncherStyle.shape(12.dp))
                            .background(Palette.overlay)
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                    style = Mono,
                )
            }
        }
        lifecycleScope.launch {
            val saved =
                try {
                    withContext(Dispatchers.IO) {
                        val dir =
                            runtime.proot.guestFile(Proot.GUEST_DOWNLOADS)?.takeIf { it.isDirectory || it.mkdirs() }
                                ?: throw IOException("no ${Proot.GUEST_DOWNLOADS}")
                        val incoming = IncomingSide(if (text != null) listOf(sharedText(text)) else uris.map(runtime.phoneFolders::incoming))
                        runtime.transfer.runAndReport(incoming, incoming.picks, LocalSide, dir.path, move = false, conflict = Conflict.RENAME).written.ifEmpty { null }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "couldn't save what was shared", e)
                    null
                }
            if (saved == null) {
                Toast.makeText(this@ShareInActivity, R.string.share_in_failed, Toast.LENGTH_LONG).show()
            } else if (intent.component?.className?.endsWith(".ShareToAgent") == true) {
                val project = runtime.projectStore.selected()
                val agentBin = runtime.projectStore.resolveAgentFor(project?.id, null, runtime.agents.default?.bin.orEmpty())
                val agent = runtime.agents.installed.firstOrNull { it.bin == agentBin } ?: runtime.agents.default
                if (agent == null) {
                    Toast.makeText(this@ShareInActivity, R.string.share_in_saved, Toast.LENGTH_SHORT).show()
                } else {
                    val dir = runtime.proot.guestFile(Proot.GUEST_DOWNLOADS)
                    val attachments =
                        if (dir != null) {
                            saved.mapNotNull { name ->
                                val f = File(dir, name)
                                if (f.isFile) dev.omalauncher.jobs.AttachmentSource(name) { f.inputStream() } else null
                            }
                        } else {
                            emptyList()
                        }
                    val prompt = text?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: "Review shared files"
                    val spec =
                        dev.omalauncher.jobs.JobSpec(
                            id = dev.omalauncher.jobs.JobSpec.sanitizeId("share-${System.currentTimeMillis()}"),
                            title = project?.name?.let { "$it share" } ?: "Shared to agent",
                            agent = agent.bin,
                            prompt = prompt,
                            workdir = project?.workdir,
                            projectId = project?.id,
                            mode = dev.omalauncher.jobs.JobMode.ASK,
                        )
                    runtime.jobStore.saveFromUi(spec, agent.bin, spec.mode)
                    runtime.jobRunner.startJob(
                        spec = spec,
                        source = dev.omalauncher.jobs.RunSource.SHARE,
                        projectId = project?.id,
                        attachments = attachments,
                    )
                }
            } else if (!postLinuxNotification(getString(R.string.activity_linux), getString(R.string.share_in_saved))) {
                Toast.makeText(this@ShareInActivity, R.string.share_in_saved, Toast.LENGTH_SHORT).show()
            }
            finish()
        }
    }

    internal companion object {
        const val TAG = "share"

        /** The manifest exports this alias to the share sheet, not the activity itself. */
        private val SHARE_SHEET = ComponentName(BuildConfig.APPLICATION_ID, "dev.omalauncher.ShareToLinux")
        private val SHARE_AGENT = ComponentName(BuildConfig.APPLICATION_ID, "dev.omalauncher.ShareToAgent")

        /** The manifest's alias starts off. */
        fun listedInShareSheet(
            context: Context,
            listed: Boolean,
        ) {
            val state = if (listed) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            context.packageManager.setComponentEnabledSetting(SHARE_SHEET, state, PackageManager.DONT_KILL_APP)
            context.packageManager.setComponentEnabledSetting(SHARE_AGENT, state, PackageManager.DONT_KILL_APP)
        }

        fun readableShare(scheme: String?) = scheme == "content"

        private fun sharedText(text: CharSequence): IncomingFile {
            val bytes = text.toString().toByteArray()
            val moment = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
            return IncomingFile("shared-$moment.txt", bytes.size.toLong(), System.currentTimeMillis()) { bytes.inputStream() }
        }

        fun sharedUris(intent: Intent): List<Uri> {
            val uris = ArrayList<Uri>()
            intent.clipData?.let { clip -> for (i in 0 until clip.itemCount) clip.getItemAt(i)?.uri?.let(uris::add) }
            if (uris.isEmpty()) {
                val streams =
                    if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
                        IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    } else {
                        IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let { arrayListOf(it) }
                    }
                streams?.let { uris += it }
            }
            return uris.filter { readableShare(it.scheme) }
        }
    }
}
