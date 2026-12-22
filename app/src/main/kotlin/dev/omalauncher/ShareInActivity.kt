package dev.omalauncher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ShortcutManager
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import dev.omalauncher.linux.LinuxApp
import dev.omalauncher.linux.Proot
import dev.omalauncher.linux.appsForMime
import dev.omalauncher.storage.Conflict
import dev.omalauncher.storage.IncomingFile
import dev.omalauncher.storage.IncomingSide
import dev.omalauncher.storage.LocalSide
import dev.omalauncher.system.AppLanguage
import dev.omalauncher.system.ShareTarget
import dev.omalauncher.system.postLinuxNotification
import dev.omalauncher.storage.mimeOf
import dev.omalauncher.theme.LauncherStyle
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.TextSize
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
        var savedFiles by mutableStateOf<List<String>?>(null)
        var showAllApps by mutableStateOf(false)
        setContent {
            val saved = savedFiles
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (saved == null) {
                    BasicText(
                        stringResource(R.string.share_in_saving),
                        modifier =
                            Modifier
                                .clip(LauncherStyle.shape(12.dp))
                                .background(Palette.overlay)
                                .padding(horizontal = 20.dp, vertical = 14.dp),
                        style = Mono,
                    )
                } else {
                    val guestPaths = saved.map { "${Proot.GUEST_DOWNLOADS}/$it" }
                    val mime = intent.type ?: saved.firstOrNull()?.let { mimeOf(it) }
                    val allApps = runtime.linuxApps.apps
                    val matching = appsForMime(allApps, mime)
                    val shownApps: List<LinuxApp> = if (showAllApps || matching.isEmpty()) allApps else matching
                    Column(
                        modifier =
                            Modifier
                                .widthIn(max = 360.dp)
                                .fillMaxWidth(0.9f)
                                .clip(LauncherStyle.shape(12.dp))
                                .background(Palette.overlay)
                                .padding(20.dp)
                                .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        BasicText(
                            stringResource(R.string.share_in_saved),
                            style = Mono.copy(fontSize = TextSize.Item, color = Palette.accent),
                        )
                        Text(
                            saved.joinToString(", "),
                            tone = TextTone.Muted,
                            size = TextSize.Small,
                            verbatim = true,
                        )
                        if (shownApps.isNotEmpty()) {
                            BasicText(
                                stringResource(R.string.share_in_open_with),
                                style = Mono.copy(fontSize = TextSize.Small),
                            )
                            for (app in shownApps.take(12)) {
                                Button(app.name, onClick = {
                                    runtime.whenLinux(run = { runtime.launch(app, guestPaths) })
                                    finish()
                                }, variant = ButtonVariant.Primary, verbatim = true)
                            }
                            if (!showAllApps && matching.isNotEmpty() && allApps.size > matching.size) {
                                Button(stringResource(R.string.share_in_all_apps), onClick = {
                                    showAllApps = true
                                }, variant = ButtonVariant.Text)
                            }
                        }
                        Button(stringResource(R.string.share_in_done), onClick = {
                            if (!postLinuxNotification(getString(R.string.activity_linux), getString(R.string.share_in_saved))) {
                                Toast.makeText(this@ShareInActivity, R.string.share_in_saved, Toast.LENGTH_SHORT).show()
                            }
                            finish()
                        }, variant = ButtonVariant.Text)
                    }
                }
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
                finish()
            } else if (intent.component?.className?.endsWith(".ShareToAgent") == true) {
                val target = ShareTarget.of(runCatching { intent.getStringExtra(Intent.EXTRA_SHORTCUT_ID) }.getOrNull())
                target?.let { getSystemService(ShortcutManager::class.java)?.reportShortcutUsed(it.shortcutId) }
                val project =
                    when (target) {
                        is ShareTarget.ToProject -> runtime.projectStore.find(target.id)
                        is ShareTarget.ToAgent -> null
                        null -> runtime.projectStore.selected()
                    }
                val agentBin = runtime.projectStore.resolveAgentFor(project?.id, (target as? ShareTarget.ToAgent)?.bin, runtime.agents.default?.bin.orEmpty())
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
                    runtime.jobRunner.startRun(
                        source = dev.omalauncher.jobs.RunSource.SHARE,
                        agent = agent.bin,
                        projectId = project?.id,
                        prompt = prompt,
                        mode = dev.omalauncher.jobs.JobMode.ASK,
                        attachments = attachments,
                        title = project?.name?.let { getString(R.string.agent_title_share, it) } ?: getString(R.string.agent_title_shared),
                    )
                }
                finish()
            } else {
                savedFiles = saved
            }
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
            shareToLinux: Boolean = listed,
        ) {
            val sheetState = if (listed && shareToLinux) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            val agentState = if (listed) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            context.packageManager.setComponentEnabledSetting(SHARE_SHEET, sheetState, PackageManager.DONT_KILL_APP)
            context.packageManager.setComponentEnabledSetting(SHARE_AGENT, agentState, PackageManager.DONT_KILL_APP)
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
