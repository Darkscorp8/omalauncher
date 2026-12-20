package dev.omalauncher.ui.settings

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.apps.AndroidApp
import dev.omalauncher.apps.Cover
import dev.omalauncher.apps.IconImages
import dev.omalauncher.apps.IconOverride
import dev.omalauncher.apps.IconPack
import dev.omalauncher.apps.IconProposal
import dev.omalauncher.apps.IconProposals
import dev.omalauncher.storage.LauncherData
import dev.omalauncher.theme.Style
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.card
import dev.omalauncher.ui.SearchField
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.Group
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.widgets.lang.matchScore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class PackOption(
    val pack: String,
    val label: String,
    val drawable: String,
)

@Composable
fun IconsScreen(
    runtime: Runtime,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val overrides = runtime.iconOverrides
    val apps = runtime.androidApps.apps.toList()
    val packName = runtime.style.style[Style.ICON_PACK]
    var query by remember { mutableStateOf("") }
    var showAll by remember { mutableStateOf(false) }
    var proposalRound by remember { mutableIntStateOf(0) }
    var failure by remember { mutableStateOf<String?>(null) }
    var target by remember { mutableStateOf<String?>(null) }
    var choosing by remember { mutableStateOf<String?>(null) }
    val badImage = stringResource(R.string.icons_bad_image)
    val unreadable = stringResource(R.string.icons_unreadable)

    val installed by produceState(emptyList<Pair<String, String>>()) {
        value = withContext(Dispatchers.IO) { IconPack.installed(context) }
    }
    val covers by produceState<Map<String, Cover>?>(null, packName, apps) {
        value =
            withContext(Dispatchers.IO) {
                when (packName) {
                    null -> emptyMap()
                    else -> runtime.iconPacks.get(packName)?.let { pack -> apps.associate { it.key to pack.covers(it.component) } }.orEmpty()
                }
            }
    }
    val scan by produceState<IconProposals.Scan?>(null, proposalRound) {
        value = withContext(Dispatchers.IO) { IconProposals.scan(LauncherData.iconProposalsDir(context)) }
    }
    val chosen = apps.firstOrNull { it.key == choosing }
    val options by produceState<List<PackOption>?>(null, chosen) {
        value = chosen?.let { app -> withContext(Dispatchers.IO) { packOptionsFor(runtime, context, app) } }
    }

    fun missing(app: AndroidApp): Boolean {
        if (packName == null || overrides.lookup(app.key) != null) return false
        val cover = covers?.get(app.key)
        return cover == Cover.NOT_IN_PACK || cover == Cover.FAILED
    }

    @Composable
    fun statusOf(app: AndroidApp): String? =
        when (val override = overrides.lookup(app.key)) {
            is IconOverride.Image -> stringResource(R.string.icons_status_image)
            is IconOverride.FromPack -> stringResource(R.string.icons_status_other_pack, installed.toMap()[override.pack] ?: override.pack)
            null ->
                when (covers?.get(app.key)) {
                    Cover.COVERED -> stringResource(R.string.icons_status_pack)
                    Cover.NOT_IN_PACK -> stringResource(R.string.icons_status_missing)
                    Cover.FAILED -> stringResource(R.string.icons_status_failed)
                    null -> null
                }
        }

    suspend fun storeAndSet(
        key: String,
        bytes: ByteArray?,
    ): Boolean {
        val stored = bytes?.let { withContext(Dispatchers.IO) { overrides.storeImage(it) } }
        failure =
            when {
                stored == null -> badImage
                !overrides.set(key, IconOverride.Image(stored)) -> unreadable
                else -> null
            }
        return failure == null
    }

    val pickImage =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
            val key = target
            if (uri != null && key != null) {
                scope.launch {
                    val bytes = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)?.use { IconImages.readLimited(it) } }
                    storeAndSet(key, bytes)
                }
            }
        }

    val filterMissing = packName != null && !showAll
    val missingCount = apps.count { missing(it) }
    val q = query.trim()
    val rows =
        apps
            .filter { q.isEmpty() || matchScore(it.label, q) > 0 }
            .filter { !filterMissing || missing(it) }
            .sortedWith(
                compareByDescending<AndroidApp> { missing(it) }
                    .thenByDescending { if (q.isEmpty()) 0 else matchScore(it.label, q) }
                    .thenBy { it.label.lowercase() },
            )

    OverlayPanel(stringResource(R.string.icons_title), onDismiss, contentWidth = ReadingWidth) {
        SearchField(query, onChange = { query = it }, onGo = {}, placeholder = stringResource(R.string.icons_search))
        Text(
            stringResource(R.string.icons_intro),
            Modifier.padding(vertical = 8.dp),
            tone = TextTone.Muted,
            size = TextSize.Small,
        )
        if (overrides.errors.isNotEmpty()) {
            Text(stringResource(R.string.icons_problems, overrides.errors.size), Modifier.padding(bottom = 4.dp), tone = TextTone.Danger)
            overrides.errors.forEach { Text(it, tone = TextTone.Muted, size = TextSize.Small, verbatim = true) }
        }
        failure?.let { Text(it, Modifier.padding(vertical = 4.dp), tone = TextTone.Danger) }
        if (packName != null) {
            Row(Modifier.padding(bottom = 6.dp)) {
                Button(
                    stringResource(R.string.icons_filter_missing, missingCount),
                    { showAll = false },
                    variant = if (filterMissing) ButtonVariant.Primary else ButtonVariant.Text,
                )
                Button(
                    stringResource(R.string.icons_filter_all, apps.size),
                    { showAll = true },
                    variant = if (filterMissing) ButtonVariant.Text else ButtonVariant.Primary,
                )
            }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val proposals = scan?.proposals.orEmpty()
            if (proposals.isNotEmpty()) {
                item(key = "proposals") {
                    Text(
                        stringResource(R.string.icons_proposals, proposals.size),
                        Modifier.padding(top = 6.dp),
                        tone = TextTone.Accent,
                    )
                }
                items(proposals, key = { it.id }) { proposal ->
                    val app = apps.firstOrNull { it.key == proposal.app }
                    ProposalRow(
                        proposal = proposal,
                        label = app?.label ?: proposal.app,
                        installed = app != null,
                        onApply = {
                            if (app != null) {
                                scope.launch {
                                    val bytes = withContext(Dispatchers.IO) { proposal.image.takeIf { it.isFile }?.readBytes() }
                                    if (storeAndSet(app.key, bytes)) {
                                        withContext(Dispatchers.IO) { IconProposals.discard(proposal) }
                                        proposalRound++
                                    }
                                }
                            }
                        },
                        onDismiss = {
                            scope.launch {
                                withContext(Dispatchers.IO) { IconProposals.discard(proposal) }
                                proposalRound++
                            }
                        },
                    )
                }
            }
            scan?.refused?.let { refused ->
                items(refused) { Text(stringResource(R.string.icons_proposal_refused, it), tone = TextTone.Muted, size = TextSize.Small, verbatim = true) }
            }
            items(rows, key = { it.key }) { app ->
                AppIconRow(
                    label = app.label,
                    status = statusOf(app),
                    overridden = overrides.lookup(app.key) != null,
                    choosing = choosing == app.key,
                    options = options.takeIf { choosing == app.key },
                    packsInstalled = installed.isNotEmpty(),
                    onImage = {
                        target = app.key
                        pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    onPack = { choosing = if (choosing == app.key) null else app.key },
                    onPick = { option ->
                        choosing = null
                        failure = if (overrides.set(app.key, IconOverride.FromPack(option.pack, option.drawable))) null else unreadable
                    },
                    onReset = {
                        failure = if (overrides.remove(app.key)) null else unreadable
                    },
                )
            }
            if (rows.isEmpty() && filterMissing) {
                item { Text(stringResource(R.string.icons_none_missing), Modifier.padding(top = 8.dp), tone = TextTone.Muted) }
            }
        }
    }
}

private fun packOptionsFor(
    runtime: Runtime,
    context: Context,
    app: AndroidApp,
): List<PackOption> =
    IconPack.installed(context).flatMap { (pack, label) ->
        runtime.iconPacks.get(pack)?.entries().orEmpty()
            .filter { it.packageName == app.component.packageName && it.className == app.component.className }
            .map { PackOption(pack, label, it.drawable) }
    }

@Composable
private fun AppIconRow(
    label: String,
    status: String?,
    overridden: Boolean,
    choosing: Boolean,
    options: List<PackOption>?,
    packsInstalled: Boolean,
    onImage: () -> Unit,
    onPack: () -> Unit,
    onPick: (PackOption) -> Unit,
    onReset: () -> Unit,
) {
    Group(card = true, cardPadding = 10.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                BasicText(label, style = Mono.copy(fontSize = TextSize.Item), maxLines = 1)
                status?.let { Text(it, tone = TextTone.Muted, size = TextSize.Small, verbatim = true) }
            }
            Button(stringResource(R.string.icons_image), onImage, variant = ButtonVariant.Primary)
            Button(stringResource(R.string.icons_pack), onPack, variant = ButtonVariant.Primary)
            if (overridden) Button(stringResource(R.string.icons_reset), onReset, variant = ButtonVariant.Danger)
        }
        if (choosing) {
            Text(stringResource(R.string.icons_pick_pack), Modifier.padding(top = 6.dp), tone = TextTone.Muted, size = TextSize.Small)
            when {
                options == null -> Text(stringResource(R.string.icons_loading), tone = TextTone.Muted)
                options.isEmpty() && !packsInstalled -> Text(stringResource(R.string.icons_packs_none), tone = TextTone.Muted)
                options.isEmpty() -> Text(stringResource(R.string.icons_status_missing), tone = TextTone.Muted)
                else -> options.forEach { option -> Button("${option.label}: ${option.drawable}", { onPick(option) }, variant = ButtonVariant.Primary, verbatim = true) }
            }
        }
    }
}

@Composable
private fun ProposalRow(
    proposal: IconProposal,
    label: String,
    installed: Boolean,
    onApply: () -> Unit,
    onDismiss: () -> Unit,
) {
    val preview by produceState<ImageBitmap?>(null, proposal.image) {
        value = withContext(Dispatchers.IO) { IconImages.decode(proposal.image)?.asImageBitmap() }
    }
    Group(card = true, cardPadding = 10.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            preview?.let { Image(it, null, Modifier.size(48.dp)) }
            Spacer(Modifier.padding(start = 10.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.icons_proposal_for, label), size = TextSize.Item, maxLines = 1, verbatim = true)
                if (proposal.note.isNotEmpty()) Text(proposal.note, tone = TextTone.Muted, size = TextSize.Small, maxLines = 2, verbatim = true)
                if (!installed) Text(stringResource(R.string.icons_proposal_not_installed), tone = TextTone.Muted, size = TextSize.Small)
            }
            if (installed) Button(stringResource(R.string.icons_proposal_apply), onApply, variant = ButtonVariant.Primary)
            Button(stringResource(R.string.icons_proposal_dismiss), onDismiss, variant = ButtonVariant.Text)
        }
    }
}
