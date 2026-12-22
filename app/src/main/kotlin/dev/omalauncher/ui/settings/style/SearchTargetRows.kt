package dev.omalauncher.ui.settings.style

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.apps.AndroidApp
import dev.omalauncher.apps.AppLinks
import dev.omalauncher.search.SearchTarget
import dev.omalauncher.search.SearchTargets
import dev.omalauncher.search.TargetKind
import dev.omalauncher.search.newSearchTargetPrompt
import dev.omalauncher.theme.Style
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.home.targetKindLabel
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.Chip
import dev.omalauncher.ui.kit.DialogWindow
import dev.omalauncher.ui.kit.NavRow
import dev.omalauncher.ui.kit.Note
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.ui.settings.DialogField
import dev.omalauncher.ui.settings.FieldLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val LINK_PAUSE_MS = 400L
private const val ANY_SITE = "https://example.com/"

private fun Runtime.offeredTargets(): Map<TargetKind, List<SearchTarget>> =
    searchTargets.targets.filter { it.suggest && it.reachable(searchTargets::installed) }.groupBy { it.kind }.toSortedMap()

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TargetChips(runtime: Runtime) {
    val store = runtime.style
    val off = store.style[Style.SEARCH_APPS_OFF]
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((kind, targets) in runtime.offeredTargets()) {
            FieldLabel(stringResource(targetKindLabel(kind)))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (target in targets) {
                    Chip(
                        label = target.name,
                        selected = target.id !in off,
                        onClick = { store.update { s -> s.with(Style.SEARCH_APPS_OFF, s[Style.SEARCH_APPS_OFF].let { if (target.id in it) it - target.id else it + target.id }) } },
                        verbatim = true,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OwnTargets(env: StyleEnv) {
    val runtime = env.runtime
    var editing by remember { mutableStateOf<SearchTarget?>(null) }
    var adding by remember { mutableStateOf(false) }
    val agentTitle = stringResource(R.string.search_app_agent_title)
    Column {
        for (target in runtime.searchTargets.targets.filter { !it.builtIn && it.url != null }) {
            NavRow(target.name, { editing = target }, value = target.codes.firstOrNull()?.let { "!$it" }, verbatim = true)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(stringResource(R.string.search_app_add), { adding = true })
            if (env.linux) Button(stringResource(R.string.home_create_with_an_agent), { env.onAgent(agentTitle, ::newSearchTargetPrompt) }, variant = ButtonVariant.Primary)
        }
    }
    if (adding) TargetDialog(runtime, null) { adding = false }
    editing?.let { target -> TargetDialog(runtime, target) { editing = null } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TargetDialog(
    runtime: Runtime,
    target: SearchTarget?,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(target?.name.orEmpty()) }
    var url by remember { mutableStateOf(target?.url.orEmpty()) }
    var code by remember { mutableStateOf(target?.codes?.firstOrNull().orEmpty()) }
    var pkg by remember { mutableStateOf(target?.pkg) }
    val valid = SearchTargets.linkProblem(url.trim()) == null
    val openers by produceState(emptyList<AndroidApp>(), url) {
        value = emptyList()
        if (!valid) return@produceState
        delay(LINK_PAUSE_MS)
        val link = SearchTargets.fill(url.trim(), "a")
        val apps = runtime.androidApps.shownApps.filter { it.profile == null }.distinctBy { it.component.packageName }
        value =
            withContext(Dispatchers.IO) {
                val links = AppLinks(context)
                apps.filter { links.opens(it.component.packageName, link) && !links.opens(it.component.packageName, ANY_SITE) }
            }
    }

    fun finish(change: () -> Unit) {
        scope.launch {
            withContext(Dispatchers.IO) { change() }
            onDismiss()
        }
    }

    DialogWindow(onDismiss) {
        Text(stringResource(if (target == null) R.string.search_app_agent_title else R.string.search_app_edit), size = TextSize.Item)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            DialogField(stringResource(R.string.projects_name_label), name) { name = it }
            DialogField(stringResource(R.string.search_app_link), url) {
                url = it
                pkg = null
            }
            if (url.isNotBlank() && !valid) Text(stringResource(R.string.search_app_link_bad), tone = TextTone.Danger, size = TextSize.Small)
            if (openers.isNotEmpty()) {
                FieldLabel(stringResource(R.string.search_app_opens_in))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip(stringResource(R.string.search_app_any), pkg == null, { pkg = null })
                    for (app in openers) Chip(app.label, pkg == app.component.packageName, { pkg = app.component.packageName }, verbatim = true)
                }
            }
            DialogField(stringResource(R.string.search_app_code), code) { typed -> code = typed.filter { it.isLetterOrDigit() } }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(
                    stringResource(R.string.jobs_save),
                    { if (valid && name.isNotBlank()) finish { runtime.searchTargets.save(name, url, pkg, code, target) } },
                    variant = ButtonVariant.Positive,
                )
                Button(stringResource(R.string.jobs_cancel), onDismiss, variant = ButtonVariant.Text)
                if (target != null) Button(stringResource(R.string.jobs_delete), { finish { runtime.searchTargets.remove(target) } }, variant = ButtonVariant.Danger)
            }
        }
    }
}

internal val searchAppsGroup =
    StyleGroup(
        R.string.search_apps,
        listOf(
            flagRow(R.string.search_apps_row, R.string.style_shown, R.string.style_hidden, Style.SEARCH_APPS, hint = R.string.search_apps_hint),
            StyleRow(listOf(Style.SEARCH_APPS_OFF), { style, _ -> style[Style.SEARCH_APPS] }) { env -> TargetChips(env.runtime) },
            StyleRow(emptyList(), Always) { env -> OwnTargets(env) },
            StyleRow(emptyList(), Always) { Note(stringResource(R.string.search_apps_note)) },
        ),
    )
