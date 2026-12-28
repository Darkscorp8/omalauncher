package dev.omalauncher.ui.store

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.net.httpGet
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.Confirm
import dev.omalauncher.ui.kit.DialogWindow
import dev.omalauncher.ui.kit.Divider
import dev.omalauncher.ui.kit.Input
import dev.omalauncher.ui.kit.Switch
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.widgets.MarketSource
import dev.omalauncher.widgets.MarketSources
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class Asked(
    val at: String,
    val key: String?,
)

private fun asked(link: String): Asked {
    val uri = Uri.parse(link)
    if (uri.scheme != SOURCE_SCHEME) return Asked(link, null)
    return Asked(uri.getQueryParameter("at").orEmpty(), uri.getQueryParameter("key"))
}

internal const val SOURCE_SCHEME = "omalauncher"

internal const val SOURCE_HOST = "source"

@Composable
internal fun AddSource(
    sources: MarketSources,
    link: String,
    onDone: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var found by remember(link) { mutableStateOf<MarketSource?>(null) }
    var failed by remember(link) { mutableStateOf<String?>(null) }
    LaunchedEffect(link) {
        try {
            found =
                withContext(Dispatchers.IO) {
                    val wanted = asked(link)
                    sources.load()
                    sources.probe(wanted.at, wanted.key) { httpGet(it) }
                }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed = e.message ?: e.toString()
        }
    }
    val source = found
    val why = failed
    when {
        source != null ->
            Confirm(
                title = stringResource(R.string.store_source_trust, source.host),
                message = "${source.at}\n\n${trust(source)}",
                confirm = stringResource(R.string.store_add),
                onDismiss = onDone,
                onConfirm = {
                    scope.launch {
                        withContext(Dispatchers.IO) { sources.add(source) }
                        onDone()
                    }
                },
                danger = source.key == null,
                verbatim = true,
            )
        else ->
            DialogWindow(onDone) {
                Text(
                    why?.let { stringResource(R.string.store_source_failed, it) } ?: stringResource(R.string.settings_checking),
                    tone = if (why != null) TextTone.Danger else TextTone.Muted,
                    verbatim = true,
                )
                Button(stringResource(R.string.kit_close), onDone)
            }
    }
}

@Composable
private fun trust(source: MarketSource) =
    source.fingerprint?.let { stringResource(R.string.store_source_signed, it) } ?: stringResource(R.string.store_source_unsigned)

@Composable
internal fun SourcesDialog(
    sources: MarketSources,
    onChanged: () -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var typing by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<MarketSource?>(null) }
    val change = { work: () -> Unit ->
        scope.launch {
            withContext(Dispatchers.IO) { work() }
            onChanged()
        }
        Unit
    }
    DialogWindow(onDismiss) {
        Text(stringResource(R.string.store_sources), size = TextSize.Title)
        Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for ((i, source) in sources.list.withIndex()) {
                SourceRow(
                    source,
                    first = i == 0,
                    last = i == sources.list.lastIndex,
                    onTurn = { on -> change { sources.turn(source.at, on) } },
                    onMove = { by -> change { sources.move(source.at, by) } },
                    onRemove = { removing = source },
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(stringResource(R.string.store_source_add), { typing = true }, variant = ButtonVariant.Primary)
            Button(stringResource(R.string.kit_close), onDismiss)
        }
    }
    if (typing) {
        Input(
            title = stringResource(R.string.store_source_add),
            onDismiss = { typing = false },
            onConfirm = {
                typing = false
                adding = it
            },
            placeholder = stringResource(R.string.store_source_address),
        )
    }
    adding?.let { link ->
        AddSource(sources, link) {
            adding = null
            onChanged()
        }
    }
    removing?.let { source ->
        Confirm(
            title = stringResource(R.string.store_remove),
            message = stringResource(R.string.store_source_remove, source.host),
            confirm = stringResource(R.string.store_remove),
            onDismiss = { removing = null },
            onConfirm = {
                removing = null
                change { sources.remove(source.at) }
            },
            danger = true,
        )
    }
}

@Composable
private fun SourceRow(
    source: MarketSource,
    first: Boolean,
    last: Boolean,
    onTurn: (Boolean) -> Unit,
    onMove: (Int) -> Unit,
    onRemove: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(source.host, Modifier.weight(1f), verbatim = true)
            Switch(source.on, onTurn, stringResource(R.string.kit_on), stringResource(R.string.kit_off))
        }
        Text(source.at, tone = TextTone.Muted, size = TextSize.Small, verbatim = true)
        if (source.at != MarketSource.STORE) Text(trust(source), tone = TextTone.Muted, size = TextSize.Small, verbatim = true)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val up = stringResource(R.string.store_source_up)
            val down = stringResource(R.string.store_source_down)
            if (!first) Button("↑", { onMove(-1) }, Modifier.semantics { contentDescription = up }, verbatim = true)
            if (!last) Button("↓", { onMove(1) }, Modifier.semantics { contentDescription = down }, verbatim = true)
            if (source.at != MarketSource.STORE) Button(stringResource(R.string.store_remove), onRemove, variant = ButtonVariant.Danger)
        }
        Divider(Modifier.padding(top = 4.dp))
    }
}
