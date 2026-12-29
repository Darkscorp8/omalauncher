package dev.omalauncher.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.node.AssistantNode
import dev.omalauncher.node.NodeBridge
import dev.omalauncher.node.NodeDevice
import dev.omalauncher.system.copyText
import dev.omalauncher.ui.LocalPanelScrollEnd
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.Group
import dev.omalauncher.ui.kit.SwitchRow
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextField
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.ui.rememberAskPermissions
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray

private const val LOOK_EVERY_MS = 2000L

@Composable
fun NodeScreen(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var on by remember { mutableStateOf(NodeBridge.isOn(context) && NodeBridge.permitted(context)) }
    var refused by remember { mutableStateOf(false) }
    val failure by NodeBridge.failure.collectAsState()
    val turn = { wanted: Boolean ->
        NodeBridge.set(context, wanted)
        on = wanted
    }
    val ask =
        rememberAskPermissions(NodeBridge.permissions) { granted ->
            refused = !granted
            if (granted) turn(true)
        }
    val connected by produceState(emptyList<String>(), on) {
        while (on) {
            val peers = JSONArray(NodeBridge.call(context) { AssistantNode.peers() })
            value = List(peers.length()) { peers.getJSONObject(it).getString("name") }
            delay(LOOK_EVERY_MS)
        }
        value = emptyList()
    }
    OverlayPanel(stringResource(R.string.node_title), onDismiss, contentWidth = ReadingWidth, scrollsUnderBars = true) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(LocalPanelScrollEnd.current), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.node_about), tone = TextTone.Muted, size = TextSize.Body)
            Group(card = true) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SwitchRow(
                        stringResource(R.string.node_bridge),
                        on,
                        { wanted -> if (wanted && !NodeBridge.permitted(context)) ask() else turn(wanted) },
                        stringResource(R.string.kit_on),
                        stringResource(R.string.kit_off),
                        subtitle =
                            when {
                                !on -> null
                                connected.isEmpty() -> stringResource(R.string.node_nobody)
                                else -> stringResource(R.string.node_connected, connected.joinToString())
                            },
                    )
                    if (refused) Text(stringResource(R.string.node_needs_bluetooth), tone = TextTone.Danger, size = TextSize.Body)
                    failure?.let { Text(it, tone = TextTone.Danger, size = TextSize.Body, verbatim = true) }
                }
            }
            Devices()
            Relays()
        }
    }
}

@Composable
private fun Devices() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val folder = remember { NodeBridge.folder(context) }
    var changes by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf<String?>(null) }
    val own by produceState("") {
        value = runCatching { NodeBridge.call(context) { AssistantNode.id(folder, NodeBridge.name) } }.getOrElse { it.message.orEmpty() }
    }
    val devices by produceState(emptyList<NodeDevice>(), changes) {
        runCatching { NodeBridge.call(context) { NodeDevice.list(AssistantNode.nodes(folder, NodeBridge.name)) } }
            .onSuccess { value = it }
            .onFailure { failed = it.message }
    }
    val change = { then: () -> Unit, block: () -> Unit ->
        scope.launch {
            val result = runCatching { NodeBridge.call(context, block) }
            failed = result.exceptionOrNull()?.message
            if (result.isSuccess) then()
            changes++
        }
        Unit
    }
    Group(card = true) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.node_this_phone), size = TextSize.Item)
            SelectionContainer { BasicText(own, style = Mono.copy(fontSize = TextSize.Small)) }
            Button(stringResource(R.string.files_copy), { context.copyText("id", own) }, variant = ButtonVariant.Text)
        }
    }
    if (devices.isNotEmpty()) {
        Group(card = true) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (device in devices) {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            BasicText(device.name, Modifier.weight(1f), style = Mono.copy(fontSize = TextSize.Item))
                            Button(stringResource(R.string.home_remove), {
                                change({}) { AssistantNode.removeNode(folder, device.id) }
                            }, variant = ButtonVariant.Danger)
                        }
                        if (device.bluetooth) Text(stringResource(R.string.node_over_bluetooth), tone = TextTone.Muted, size = TextSize.Small)
                        BasicText(device.id, style = Mono.copy(fontSize = TextSize.Small))
                        for (address in device.addresses) BasicText(address, style = Mono.copy(fontSize = TextSize.Small))
                    }
                }
            }
        }
    }
    var name by remember { mutableStateOf("") }
    var id by remember { mutableStateOf("") }
    var address by remember { mutableStateOf("") }
    var bluetooth by remember { mutableStateOf(true) }
    Group(card = true) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.node_add_title), size = TextSize.Item)
            TextField(name, { name = it }, placeholder = stringResource(R.string.node_name), autoCorrect = false)
            TextField(id, { id = it }, placeholder = stringResource(R.string.node_id), autoCorrect = false)
            TextField(address, { address = it }, placeholder = stringResource(R.string.node_address), autoCorrect = false)
            SwitchRow(
                stringResource(R.string.node_bluetooth),
                bluetooth,
                { bluetooth = it },
                stringResource(R.string.kit_on),
                stringResource(R.string.kit_off),
            )
            Button(stringResource(R.string.store_add), {
                val added = name.trim()
                val of = id.trim()
                val at = address.trim()
                val over = bluetooth
                if (added.isNotEmpty() && of.isNotEmpty()) {
                    change({
                        name = ""
                        id = ""
                        address = ""
                    }) { AssistantNode.addNode(folder, NodeBridge.name, added, of, at, over) }
                }
            }, variant = ButtonVariant.Primary)
            failed?.let { Text(it, tone = TextTone.Danger, size = TextSize.Body, verbatim = true) }
        }
    }
}

@Composable
private fun Relays() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val folder = remember { NodeBridge.folder(context) }
    var relays by remember { mutableStateOf("") }
    var failed by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        runCatching { NodeBridge.call(context) { JSONArray(AssistantNode.relays(folder, NodeBridge.name)) } }
            .onSuccess { list -> relays = List(list.length()) { list.getString(it) }.joinToString(" ") }
            .onFailure { failed = it.message }
    }
    Group(card = true) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.node_relay), size = TextSize.Item)
            Text(stringResource(R.string.node_relay_about), tone = TextTone.Muted, size = TextSize.Small)
            TextField(relays, { relays = it }, placeholder = stringResource(R.string.node_relay_example), autoCorrect = false)
            Button(stringResource(R.string.editor_save), {
                val wanted = relays.trim()
                scope.launch { failed = runCatching { NodeBridge.call(context) { AssistantNode.setRelays(folder, NodeBridge.name, wanted) } }.exceptionOrNull()?.message }
            }, variant = ButtonVariant.Primary)
            failed?.let { Text(it, tone = TextTone.Danger, size = TextSize.Body, verbatim = true) }
        }
    }
}
