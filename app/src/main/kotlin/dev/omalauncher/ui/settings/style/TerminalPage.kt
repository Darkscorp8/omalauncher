package dev.omalauncher.ui.settings.style

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.omalauncher.R
import dev.omalauncher.linux.TerminalFont
import dev.omalauncher.linux.TerminalText
import dev.omalauncher.system.SystemBubbleSupport
import dev.omalauncher.system.systemBubbleSettings
import dev.omalauncher.system.systemBubbleSupport
import dev.omalauncher.terminal.TerminalLibrary
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.StyleStore
import dev.omalauncher.ui.LeftToRight
import dev.omalauncher.ui.PanelPadding
import dev.omalauncher.ui.bleed
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.FullScreenDialog
import dev.omalauncher.ui.kit.MenuEntry
import dev.omalauncher.ui.kit.NavRow
import dev.omalauncher.ui.kit.Note
import dev.omalauncher.ui.kit.PickTile
import dev.omalauncher.ui.kit.PickerRow
import dev.omalauncher.ui.kit.SegmentedRow
import dev.omalauncher.ui.kit.TerminalSample
import dev.omalauncher.ui.terminal.AsciiArt
import dev.omalauncher.ui.terminal.SplashLoop
import dev.omalauncher.ui.terminal.SplashThumbnail

@Composable
private fun BuiltInPicker(store: StyleStore) {
    val foot = stringResource(R.string.style_terminal_foot)
    val own = stringResource(R.string.style_terminal_omaterminal)
    val selected = if (store.style[Style.TERMINAL_BUILT_IN]) own else foot
    PickerRow(
        label = stringResource(R.string.style_terminal_opens_in),
        value = selected,
        entries =
            listOf(foot, own).map { name ->
                MenuEntry.Item(name, onClick = { store.update { it.with(Style.TERMINAL_BUILT_IN, name == own) } }, current = name == selected)
            },
        subtitle = stringResource(R.string.style_terminal_built_in_hint),
    )
}

@Composable
private fun SplashRow(env: StyleEnv) {
    val store = env.runtime.style
    val picked = store.style[Style.TERMINAL_SPLASH]
    val agent = env.runtime.agents.default?.name ?: stringResource(R.string.prompt_agent)
    var previewing by remember { mutableStateOf<AsciiArt.Kind?>(null) }
    Note(stringResource(R.string.style_terminal_splash))
    LazyRow(
        Modifier.bleed(PanelPadding),
        contentPadding = PaddingValues(horizontal = PanelPadding),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(AsciiArt.ALL, key = { it.name }) { kind ->
            val on = kind.name in picked
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                PickTile(
                    selected = on,
                    modifier = Modifier.width(120.dp).aspectRatio(4f / 3f),
                    onClick = {
                        store.update { s ->
                            val now = s[Style.TERMINAL_SPLASH]
                            s.with(Style.TERMINAL_SPLASH, Style.TERMINAL_SPLASH.options.filter { (it in now) != (it == kind.name) })
                        }
                    },
                ) {
                    SplashThumbnail(kind, Modifier.fillMaxSize())
                }
                Button(
                    label = stringResource(R.string.style_preview),
                    onClick = { previewing = kind },
                    variant = ButtonVariant.Text,
                )
            }
        }
    }
    previewing?.let { kind ->
        FullScreenDialog(onDismiss = { previewing = null }) { SplashLoop(agent, kind) }
    }
}

@Composable
private fun TerminalSampleRow(env: StyleEnv) {
    val font = env.runtime.terminalFont
    val family by produceState<FontFamily?>(null, font.family) { value = env.runtime.launcherFont.family(font.family) }
    Note(stringResource(R.string.style_preview))
    LeftToRight { TerminalSample(family, font.emPx, font.padPx) }
}

@Composable
private fun terminalSizeNote(env: StyleEnv): String {
    val font = env.runtime.terminalFont
    val metrics = LocalResources.current.displayMetrics
    val columns = font.columns(minOf(metrics.widthPixels, metrics.heightPixels))
    return pluralStringResource(R.plurals.style_terminal_size, columns, TerminalFont.format(font.size).removeSuffix(".0"), columns)
}

private val builtInRow =
    StyleRow(listOf(Style.TERMINAL_BUILT_IN), { _, _ -> TerminalLibrary.available }) { env -> BuiltInPicker(env.runtime.style) }

private val splashRow =
    StyleRow(listOf(Style.TERMINAL_SPLASH), { style, _ -> TerminalLibrary.available && style[Style.TERMINAL_BUILT_IN] }) { env -> SplashRow(env) }

@Composable
private fun BubblesPicker(env: StyleEnv) {
    val context = LocalContext.current
    val store = env.runtime.style
    val options = Style.TERMINAL_BUBBLES.options
    val picked = store.style[Style.TERMINAL_BUBBLES]
    var support by remember { mutableStateOf(systemBubbleSupport(context)) }
    LifecycleResumeEffect(Unit) {
        support = systemBubbleSupport(context)
        onPauseOrDispose {}
    }
    val missing = support.takeIf { picked == Style.TERMINAL_BUBBLES_SYSTEM && it != SystemBubbleSupport.READY }
    val why =
        when (missing) {
            SystemBubbleSupport.UNSUPPORTED -> stringResource(R.string.style_terminal_bubbles_unsupported)
            SystemBubbleSupport.NO_NOTIFICATIONS -> stringResource(R.string.style_terminal_bubbles_no_notifications)
            SystemBubbleSupport.NOT_ALLOWED -> stringResource(R.string.style_terminal_bubbles_not_allowed)
            SystemBubbleSupport.READY, null -> null
        }
    SegmentedRow(
        label = stringResource(R.string.style_terminal_bubbles),
        options =
            listOf(
                stringResource(R.string.style_terminal_bubbles_own),
                stringResource(R.string.style_terminal_bubbles_system),
                stringResource(R.string.style_off),
            ),
        selected = options.indexOf(picked),
        onSelect = { i -> store.update { it.with(Style.TERMINAL_BUBBLES, options[i]) } },
        subtitle = hints(stringResource(R.string.style_terminal_bubbles_hint), why),
    )
    if (missing != null && missing != SystemBubbleSupport.UNSUPPORTED) {
        NavRow(stringResource(R.string.style_terminal_bubbles_allow), { runCatching { context.startActivity(systemBubbleSettings(context, missing)) } })
    }
}

private val bubblesRow =
    StyleRow(listOf(Style.TERMINAL_BUBBLES), { style, _ -> TerminalLibrary.available && style[Style.TERMINAL_BUILT_IN] }) { env -> BubblesPicker(env) }

private val sampleRow = StyleRow(emptyList(), Always) { env -> TerminalSampleRow(env) }

internal val TERMINAL_GROUPS =
    listOf(
        StyleGroup(
            null,
            listOf(
                builtInRow,
                splashRow,
                bubblesRow,
                fontRow(R.string.style_font, Style.TERMINAL_FONT, { env -> env.runtime.terminalFont.families }, hint = R.string.style_terminal_hint),
                presetRow(
                    R.string.style_text,
                    Style.TERMINAL_TEXT,
                    TerminalText.entries.map { it.label to it.em.toDouble() },
                    unit = " dp",
                    note = { env -> terminalSizeNote(env) },
                ),
                sliderRow(R.string.style_terminal_opacity, Style.TERMINAL_OPACITY, hint = R.string.style_terminal_opacity_hint),
            ),
        ),
        StyleGroup(
            null,
            listOf(
                flagRow(
                    R.string.style_keyboard_suggestions,
                    R.string.style_on,
                    R.string.style_off,
                    Style.TERMINAL_SUGGESTIONS,
                    hint = R.string.style_keyboard_suggestions_hint,
                ),
                flagRow(
                    R.string.style_keyboard_button,
                    R.string.style_shown,
                    R.string.style_hidden,
                    Style.KEYBOARD_BUTTON,
                    hint = R.string.style_keyboard_button_hint,
                ),
                flagRow(
                    R.string.style_primary_selection,
                    R.string.style_on,
                    R.string.style_off,
                    Style.CLIPBOARD_PRIMARY,
                    hint = R.string.style_primary_selection_hint,
                ),
            ),
        ),
        StyleGroup(
            null,
            listOf(
                choiceRow(
                    R.string.style_gamepad,
                    Style.GAMEPAD,
                    mapOf(Style.GAMEPAD_OFF to R.string.style_gamepad_off, Style.GAMEPAD_KEYBOARD to R.string.style_gamepad_keys),
                    hint = R.string.style_gamepad_hint,
                ),
                choiceRow(
                    R.string.style_external_display,
                    Style.EXTERNAL_DISPLAY,
                    mapOf(
                        Style.EXTERNAL_DISPLAY_OFF to R.string.style_external_display_off,
                        Style.EXTERNAL_DISPLAY_AUTO to R.string.style_external_display_auto,
                    ),
                    hint = R.string.style_external_display_hint,
                ),
            ),
        ),
        StyleGroup(null, listOf(sampleRow)),
    )

internal val terminalPage = StylePage(R.string.style_terminal, TERMINAL_GROUPS, monospaceFamilies = true, linuxOnly = true)
