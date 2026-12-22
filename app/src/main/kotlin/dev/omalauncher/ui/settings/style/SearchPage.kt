package dev.omalauncher.ui.settings.style

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.search.SearchUrls
import dev.omalauncher.system.hasPermission
import dev.omalauncher.theme.Setting
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.StyleStore
import dev.omalauncher.ui.kit.SearchField
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.Chip
import dev.omalauncher.ui.kit.Note

@StringRes
internal fun searchSourceLabel(id: String): Int =
    when (id) {
        "actions" -> R.string.search_source_actions
        "windows" -> R.string.search_source_windows
        "workspaces" -> R.string.search_source_workspaces
        "settings" -> R.string.search_source_settings
        "calculator" -> R.string.search_source_calculator
        "contacts" -> R.string.search_source_contacts
        "files" -> R.string.search_source_files
        "answers" -> R.string.search_source_answers
        "suggest" -> R.string.search_source_suggest
        "packages" -> R.string.search_source_packages
        "web" -> R.string.search_source_web
        else -> error("no chip label for search source \"$id\"")
    }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SourceChips(store: StyleStore) {
    val context = LocalContext.current
    val askContacts =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) {
                store.update { s ->
                    val now = s[Style.SEARCH_SOURCES]
                    s.with(Style.SEARCH_SOURCES, Style.SEARCH_SOURCES.options.filter { it in now && it != "contacts" })
                }
            }
        }
    val picked = store.style[Style.SEARCH_SOURCES]
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (id in Style.SEARCH_SOURCES.options) {
            val on = id in picked
            Chip(
                label = stringResource(searchSourceLabel(id)),
                selected = on,
                onClick = {
                    val turningOn = !on
                    store.update { s ->
                        val now = s[Style.SEARCH_SOURCES]
                        s.with(Style.SEARCH_SOURCES, Style.SEARCH_SOURCES.options.filter { (it in now) != (it == id) })
                    }
                    if (turningOn && id == "contacts" && !context.hasPermission(Manifest.permission.READ_CONTACTS)) {
                        askContacts.launch(Manifest.permission.READ_CONTACTS)
                    }
                },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EnginePicker(
    store: StyleStore,
    setting: Setting.Text,
    presets: List<SearchUrls.Engine>,
    @StringRes hint: Int,
) {
    val saved = store.style[setting]
    var engine by remember(saved) { mutableStateOf(saved) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (preset in presets) {
            val on = engine.trim() == preset.template
            Chip(
                label = preset.name,
                selected = on,
                onClick = {
                    engine = if (on) "" else preset.template
                    store.update { s -> s.with(setting, engine) }
                },
            )
        }
    }
    SearchField(
        query = engine,
        onChange = {
            engine = it
            store.update { s -> s.with(setting, it.trim()) }
        },
        onGo = {},
        placeholder = stringResource(hint),
    )
}

private val sourcesRow = StyleRow(listOf(Style.SEARCH_SOURCES), Always) { env -> SourceChips(env.runtime.style) }

private val engineRow =
    StyleRow(listOf(Style.SEARCH_WEB_ENGINE), Always) { env ->
        EnginePicker(env.runtime.style, Style.SEARCH_WEB_ENGINE, SearchUrls.ENGINES, R.string.style_search_web_engine_hint)
    }

private val aiEngineRow =
    StyleRow(listOf(Style.SEARCH_AI_ENGINE), Always) { env ->
        EnginePicker(env.runtime.style, Style.SEARCH_AI_ENGINE, SearchUrls.AI_ENGINES, R.string.style_search_ai_engine_hint)
    }

private val resetUsageRow =
    StyleRow(emptyList(), Always) { env ->
        var cleared by remember { mutableStateOf(false) }
        Button(
            label = stringResource(if (cleared) R.string.style_search_reset_usage_done else R.string.style_search_reset_usage),
            onClick = {
                env.runtime.usage.reset()
                cleared = true
            },
        )
    }

internal val SEARCH_GROUPS =
    listOf(
        StyleGroup(
            null,
            listOf(
                choiceRow(
                    R.string.style_search_input_mode,
                    Style.SEARCH_INPUT_MODE,
                    mapOf(
                        Style.INPUT_MODE_AUTO to R.string.style_search_input_auto,
                        Style.INPUT_MODE_WEB to R.string.prompt_web,
                        Style.INPUT_MODE_AI to R.string.prompt_ai,
                        Style.INPUT_MODE_EXPLICIT to R.string.style_search_input_explicit,
                    ),
                    R.string.style_search_input_hint,
                ),
            ),
        ),
        StyleGroup(
            R.string.style_search_sources,
            listOf(
                sourcesRow,
                StyleRow(emptyList(), Always) { _ -> Note(stringResource(R.string.style_search_sources_note)) },
                StyleRow(emptyList(), Always) { _ -> Note(stringResource(R.string.style_search_online_note)) },
            ),
        ),
        searchAppsGroup,
        StyleGroup(R.string.style_search_web_engine, listOf(engineRow)),
        StyleGroup(R.string.style_search_ai_engine, listOf(aiEngineRow)),
        StyleGroup(null, listOf(resetUsageRow)),
    )

internal val searchPage = StylePage(R.string.style_search_section, SEARCH_GROUPS)
