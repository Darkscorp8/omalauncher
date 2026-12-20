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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.lifecycle.lifecycleScope
import dev.omalauncher.linux.LinuxApp
import dev.omalauncher.linux.LinuxAssociationsStore
import dev.omalauncher.linux.Proot
import dev.omalauncher.linux.appsForMime
import dev.omalauncher.linux.appsForScheme
import dev.omalauncher.linux.isValidExternalArgument
import dev.omalauncher.linux.supportsMime
import dev.omalauncher.linux.supportsScheme
import dev.omalauncher.storage.Conflict
import dev.omalauncher.storage.IncomingSide
import dev.omalauncher.storage.LocalSide
import dev.omalauncher.system.AppLanguage
import dev.omalauncher.system.EXTRA_FROM_LAUNCHER
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.theme.LauncherStyle
import dev.omalauncher.ui.Mono
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.TextSize
import dev.omalauncher.storage.mimeOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

class OpenInLinuxActivity : ComponentActivity() {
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
        val req =
            validateInboundRequest(
                intent = intent,
                linuxWanted = runtime.bootstrap.wanted,
                openWithEnabled = runtime.linuxAssociations.openWithEnabled,
                linkOpenEnabled = runtime.linuxAssociations.linkOpenEnabled,
            ) ?: return finish()

        when (req) {
            is InboundRequest.Link -> handleLink(runtime, req)
            is InboundRequest.Document -> handleDocument(runtime, req)
        }
    }

    private fun handleLink(
        runtime: Runtime,
        req: InboundRequest.Link,
    ) {
        val preferredId = runtime.linuxAssociations.preferredAppForScheme(req.scheme)
        val remembered =
            preferredId?.let { id ->
                runtime.linuxApps.apps.firstOrNull { it.id == id && it.supportsScheme(req.scheme) }
            }
        if (remembered != null) {
            runtime.whenLinux(run = { runtime.launch(remembered, listOf(req.uri.toString()), isUri = true) })
            finish()
            return
        }
        var rememberChoice by mutableStateOf(false)
        var showAllApps by mutableStateOf(false)
        setContent {
            val allApps = runtime.linuxApps.apps
            val matching = appsForScheme(allApps, req.scheme)
            val shownApps = if (showAllApps || matching.isEmpty()) allApps else matching
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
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
                        stringResource(R.string.open_link_in_linux_label),
                        style = Mono.copy(fontSize = TextSize.Item, color = Palette.accent),
                    )
                    Text(
                        req.uri.toString(),
                        tone = TextTone.Muted,
                        size = TextSize.Small,
                        verbatim = true,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { rememberChoice = !rememberChoice }.padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BasicText(if (rememberChoice) "[x]" else "[ ]", style = Mono.copy(color = Palette.accent))
                        BasicText(stringResource(R.string.open_in_remember), style = Mono.copy(fontSize = TextSize.Small))
                    }
                    for (app in shownApps.take(12)) {
                        Button(app.name, onClick = {
                            if (rememberChoice) runtime.linuxAssociations.setPreferredAppForScheme(req.scheme, app.id)
                            runtime.whenLinux(run = { runtime.launch(app, listOf(req.uri.toString()), isUri = true) })
                            finish()
                        }, variant = ButtonVariant.Primary, verbatim = true)
                    }
                    if (!showAllApps && matching.isNotEmpty() && allApps.size > matching.size) {
                        Button(stringResource(R.string.share_in_all_apps), onClick = { showAllApps = true }, variant = ButtonVariant.Text)
                    }
                    Button(stringResource(R.string.linux_cancel), onClick = { finish() }, variant = ButtonVariant.Text)
                }
            }
        }
    }

    private fun handleDocument(
        runtime: Runtime,
        req: InboundRequest.Document,
    ) {
        var stagedFile by mutableStateOf<StagedDocument?>(null)
        var rememberChoice by mutableStateOf(false)
        var showAllApps by mutableStateOf(false)
        var launchedForWriteBack by mutableStateOf(false)
        var confirmWriteBack by mutableStateOf(false)
        var savingWriteBack by mutableStateOf(false)

        setContent {
            val staged = stagedFile
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (staged == null) {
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
                    val allApps = runtime.linuxApps.apps
                    val matching = appsForMime(allApps, staged.mime)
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
                            stringResource(R.string.open_in_linux_label),
                            style = Mono.copy(fontSize = TextSize.Item, color = Palette.accent),
                        )
                        Text(
                            staged.fileName,
                            tone = TextTone.Muted,
                            size = TextSize.Small,
                            verbatim = true,
                        )
                        BasicText(
                            stringResource(R.string.open_in_copy_note),
                            style = Mono.copy(fontSize = TextSize.Small, color = Palette.muted),
                        )
                        if (!launchedForWriteBack) {
                            if (!staged.mime.isNullOrBlank()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().clickable { rememberChoice = !rememberChoice }.padding(vertical = 4.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    BasicText(if (rememberChoice) "[x]" else "[ ]", style = Mono.copy(color = Palette.accent))
                                    BasicText(stringResource(R.string.open_in_remember), style = Mono.copy(fontSize = TextSize.Small))
                                }
                            }
                            for (app in shownApps.take(12)) {
                                Button(app.name, onClick = {
                                    if (rememberChoice && !staged.mime.isNullOrBlank()) {
                                        runtime.linuxAssociations.setPreferredAppForMime(staged.mime, app.id)
                                    }
                                    runtime.whenLinux(run = { runtime.launch(app, listOf(staged.guestPath), isUri = false) })
                                    if (req.canWriteBack) {
                                        launchedForWriteBack = true
                                    } else {
                                        finish()
                                    }
                                }, variant = ButtonVariant.Primary, verbatim = true)
                            }
                            if (!showAllApps && matching.isNotEmpty() && allApps.size > matching.size) {
                                Button(stringResource(R.string.share_in_all_apps), onClick = { showAllApps = true }, variant = ButtonVariant.Text)
                            }
                            Button(stringResource(R.string.linux_cancel), onClick = { finish() }, variant = ButtonVariant.Text)
                        } else {
                            if (!confirmWriteBack) {
                                Button(stringResource(R.string.open_in_save_back), onClick = {
                                    confirmWriteBack = true
                                }, variant = ButtonVariant.Primary)
                            } else {
                                BasicText(stringResource(R.string.open_in_save_back_confirm), style = Mono.copy(fontSize = TextSize.Small))
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Button(stringResource(R.string.open_in_save_back), onClick = {
                                        if (savingWriteBack) return@Button
                                        savingWriteBack = true
                                        lifecycleScope.launch {
                                            val ok = withContext(Dispatchers.IO) { writeBackToSource(req.uri, staged.hostFile) }
                                            Toast.makeText(
                                                this@OpenInLinuxActivity,
                                                if (ok) R.string.open_in_save_back_ok else R.string.open_in_save_back_failed,
                                                Toast.LENGTH_LONG,
                                            ).show()
                                            savingWriteBack = false
                                            finish()
                                        }
                                    }, variant = ButtonVariant.Primary)
                                    Button(stringResource(R.string.linux_cancel), onClick = {
                                        confirmWriteBack = false
                                    }, variant = ButtonVariant.Text)
                                }
                            }
                            Button(stringResource(R.string.share_in_done), onClick = { finish() }, variant = ButtonVariant.Text)
                        }
                    }
                }
            }
        }

        lifecycleScope.launch {
            val loaded =
                try {
                    withContext(Dispatchers.IO) {
                        val dir =
                            runtime.proot.guestFile(Proot.GUEST_DOWNLOADS)?.takeIf { it.isDirectory || it.mkdirs() }
                                ?: throw IOException("no ${Proot.GUEST_DOWNLOADS}")
                        val incoming = IncomingSide(listOf(runtime.phoneFolders.incoming(req.uri)))
                        val written =
                            runtime.transfer.runAndReport(
                                incoming,
                                incoming.picks,
                                LocalSide,
                                dir.path,
                                move = false,
                                conflict = Conflict.RENAME,
                            ).written
                        val name = written.firstOrNull() ?: return@withContext null
                        val hostFile = File(dir, name)
                        val mime = resolveEffectiveMime(contentResolver.getType(req.uri), req.declaredMime, name)
                        StagedDocument(
                            fileName = name,
                            hostFile = hostFile,
                            guestPath = "${Proot.GUEST_DOWNLOADS}/$name",
                            mime = mime,
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "couldn't read opened document", e)
                    null
                }

            if (loaded == null) {
                Toast.makeText(this@OpenInLinuxActivity, R.string.open_in_grant_failed, Toast.LENGTH_LONG).show()
                finish()
                return@launch
            }

            val preferredId = runtime.linuxAssociations.preferredAppForMime(loaded.mime)
            val remembered =
                preferredId?.let { id ->
                    val m = loaded.mime
                    runtime.linuxApps.apps.firstOrNull { it.id == id && (m == null || it.supportsMime(m)) }
                }
            if (remembered != null && !req.canWriteBack) {
                runtime.whenLinux(run = { runtime.launch(remembered, listOf(loaded.guestPath), isUri = false) })
                finish()
            } else {
                stagedFile = loaded
            }
        }
    }

    private fun writeBackToSource(
        uri: Uri,
        draft: File,
    ): Boolean =
        runCatching {
            if (!draft.isFile) return false
            val out = contentResolver.openOutputStream(uri, "wt") ?: contentResolver.openOutputStream(uri, "w") ?: return false
            out.use { dst ->
                draft.inputStream().use { src -> src.copyTo(dst) }
            }
            true
        }.getOrDefault(false)

    private data class StagedDocument(
        val fileName: String,
        val hostFile: File,
        val guestPath: String,
        val mime: String?,
    )

    internal sealed interface InboundRequest {
        data class Document(
            val uri: Uri,
            val declaredMime: String?,
            val canWriteBack: Boolean,
        ) : InboundRequest

        data class Link(
            val uri: Uri,
            val scheme: String,
        ) : InboundRequest
    }

    internal companion object {
        private const val TAG = "open-in-linux"
        val ALLOWED_LINK_SCHEMES = setOf("http", "https", "mailto", "magnet")

        private val OPEN_FILE_ALIAS = ComponentName(BuildConfig.APPLICATION_ID, "dev.omalauncher.OpenFileInLinux")
        private val OPEN_LINK_ALIAS = ComponentName(BuildConfig.APPLICATION_ID, "dev.omalauncher.OpenLinkInLinux")

        fun listedInOpenWith(
            context: Context,
            linuxInstalled: Boolean,
            openWithEnabled: Boolean,
            linkOpenEnabled: Boolean,
        ) {
            val fileState =
                if (linuxInstalled && openWithEnabled) {
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                } else {
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                }
            val linkState =
                if (linuxInstalled && linkOpenEnabled) {
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                } else {
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                }
            context.packageManager.setComponentEnabledSetting(OPEN_FILE_ALIAS, fileState, PackageManager.DONT_KILL_APP)
            context.packageManager.setComponentEnabledSetting(OPEN_LINK_ALIAS, linkState, PackageManager.DONT_KILL_APP)
        }

        fun validateInboundRequest(
            intent: Intent,
            linuxWanted: Boolean,
            openWithEnabled: Boolean,
            linkOpenEnabled: Boolean,
        ): InboundRequest? {
            if (!linuxWanted) return null
            if (intent.action != Intent.ACTION_VIEW) return null
            if (intent.getBooleanExtra(EXTRA_FROM_LAUNCHER, false)) return null
            val uri = intent.data ?: return null
            val scheme = uri.scheme?.lowercase() ?: return null
            return when {
                scheme == "content" && openWithEnabled ->
                    InboundRequest.Document(
                        uri = uri,
                        declaredMime = intent.type,
                        canWriteBack = (intent.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION) != 0,
                    )
                scheme in ALLOWED_LINK_SCHEMES && linkOpenEnabled && isValidExternalArgument(uri.toString(), isUri = true) ->
                    InboundRequest.Link(uri = uri, scheme = scheme)
                else -> null
            }
        }

        fun resolveEffectiveMime(
            resolverMime: String?,
            intentMime: String?,
            fileName: String?,
            guessMime: (String) -> String? = ::mimeOf,
        ): String? {
            val candidates =
                listOfNotNull(
                    LinuxAssociationsStore.normalizeMime(resolverMime).takeIf { it.isNotEmpty() },
                    LinuxAssociationsStore.normalizeMime(intentMime).takeIf { it.isNotEmpty() },
                    fileName?.let { LinuxAssociationsStore.normalizeMime(guessMime(it)) }?.takeIf { it.isNotEmpty() },
                )
            return candidates.firstOrNull { it != "*/*" && it != "application/octet-stream" } ?: candidates.firstOrNull()
        }
    }
}
