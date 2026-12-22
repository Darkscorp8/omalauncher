package dev.omalauncher

import dev.omalauncher.ui.kit.ButtonRow
import android.content.Context
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import dev.omalauncher.actions.runOnHome
import dev.omalauncher.actions.SelectedTextBinding
import dev.omalauncher.actions.SelectedTextChoice
import dev.omalauncher.actions.SelectedTextInput
import dev.omalauncher.actions.SelectedTextOutcome
import dev.omalauncher.actions.SelectedTextRouter
import dev.omalauncher.actions.SelectedTextTargetKind
import dev.omalauncher.linux.AgentPrompt
import dev.omalauncher.system.AppLanguage
import dev.omalauncher.system.copyText
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.ui.kit.FrameFill
import dev.omalauncher.ui.kit.FrameLine
import dev.omalauncher.ui.kit.uiString
import dev.omalauncher.ui.Mono
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.TextSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.dp
import dev.omalauncher.ui.kit.framed
import dev.omalauncher.terminal.WhenDone

class ProcessTextActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        AppLanguage.applyTo(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(RESULT_CANCELED)
        val runtime = (application as? App)?.runtime ?: return finish()
        val input = SelectedTextInput.parse(intent)
        if (input == null) {
            Toast.makeText(this, R.string.process_text_empty, Toast.LENGTH_SHORT).show()
            return finish()
        }
        val copyLabel = getString(R.string.process_text_copy)
        val router =
            SelectedTextRouter(
                bindings = {
                    listOf(SelectedTextBinding("_copy", copyLabel, SelectedTextTargetKind.COPY, "")) +
                        runtime.selectedTextActions.list()
                },
                linuxAvailable = { runtime.isLinuxInstalled },
                copyToClipboard = { copyText("selected_text", it) },
                appendToFile = runtime::appendSelectedTextToFile,
                runLauncher = { word -> runOnHome(word) },
                runAgent = { destination, inertPrompt ->
                    val agent =
                        destination.takeIf { it.isNotBlank() && it != "default" }
                            ?.let { bin -> runtime.agents.installed.firstOrNull { it.bin == bin } }
                            ?: runtime.agents.default
                            ?: return@SelectedTextRouter false
                    runtime.runAgentInTerminal(agent, AgentPrompt(inertPrompt), agent.name, dev.omalauncher.jobs.RunSource.SHARE, projectId = null)
                    true
                },
                runLinuxCommand = { command, inertInput ->
                    if (!runtime.isLinuxInstalled) return@SelectedTextRouter false
                    val quoted = "'" + inertInput.replace("'", "'\\''") + "'"
                    runtime.terminal("printf %s $quoted | $command", command.substringBefore(' '), whenDone = WhenDone.KEEP)
                    true
                },
                runAppAction = runtime::runBoundAppAction,
                appActionAvailable = runtime::isBoundAppActionAvailable,
            )

        setContent {
            var draft by remember { mutableStateOf(input.text) }
            var pendingConfirm by remember { mutableStateOf<SelectedTextOutcome.NeedsConfirmation?>(null) }
            val choices = remember { router.choices() }

            fun dispatch(
                choice: SelectedTextChoice,
                confirmed: Boolean,
            ) {
                val activeInput = if (input.readOnly) input else input.copy(text = draft)
                when (val outcome = router.execute(choice.binding.id, activeInput, confirmed)) {
                    is SelectedTextOutcome.NeedsConfirmation -> pendingConfirm = outcome
                    is SelectedTextOutcome.Done -> {
                        val msg =
                            if (choice.binding.kind == SelectedTextTargetKind.COPY) {
                                getString(R.string.process_text_copied)
                            } else {
                                getString(R.string.process_text_done, outcome.destination)
                            }
                        Toast.makeText(this@ProcessTextActivity, msg, Toast.LENGTH_SHORT).show()
                        finish()
                    }
                    is SelectedTextOutcome.Unavailable -> {
                        Toast.makeText(this@ProcessTextActivity, getString(R.string.process_text_failed, choice.binding.label), Toast.LENGTH_SHORT).show()
                    }
                }
            }

            Box(
                Modifier
                    .fillMaxSize()
                    .background(Palette.overlay)
                    .clickable { finish() }
                    .padding(20.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    Modifier
                        .widthIn(max = 460.dp)
                        .fillMaxWidth()
                        .framed(fill = FrameFill.Background, radius = 14.dp)
                        .clickable(enabled = false) {}
                        .padding(16.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        BasicText(stringResource(R.string.process_text_title), Modifier.weight(1f), style = Mono.copy(color = Palette.accent, fontSize = TextSize.Title))
                        if (input.readOnly) {
                            BasicText(stringResource(R.string.process_text_readonly), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
                        }
                    }

                    Box(
                        Modifier
                            .fillMaxWidth()
                            .framed(fill = FrameFill.Surface, radius = 8.dp)
                            .padding(10.dp),
                    ) {
                        if (input.readOnly) {
                            Text(input.text, tone = TextTone.Foreground, size = TextSize.Small, maxLines = 6, overflow = TextOverflow.Ellipsis, verbatim = true)
                        } else {
                            BasicTextField(
                                value = draft,
                                onValueChange = { draft = it },
                                textStyle = Mono.copy(color = Palette.foreground, fontSize = TextSize.Small),
                                cursorBrush = SolidColor(Palette.accent),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }

                    val confirm = pendingConfirm
                    if (confirm != null) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .framed(line = FrameLine.Accent, fill = FrameFill.Surface, radius = 8.dp)
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                uiString(R.string.process_text_confirm_title, confirm.choice.binding.destination.ifBlank { confirm.choice.binding.label }),
                                tone = TextTone.Accent,
                                size = TextSize.Item,
                                verbatim = true,
                            )
                            Text(confirm.preview, tone = TextTone.Muted, size = TextSize.Small, maxLines = 4, overflow = TextOverflow.Ellipsis, verbatim = true)
                            ButtonRow(Modifier.fillMaxWidth(), align = Alignment.End) {
                                Button(stringResource(R.string.process_text_cancel), onClick = { pendingConfirm = null }, variant = ButtonVariant.Text)
                                Button(stringResource(R.string.process_text_send), onClick = {
                                    pendingConfirm = null
                                    dispatch(confirm.choice, confirmed = true)
                                }, variant = ButtonVariant.Primary)
                            }
                        }
                    } else {
                        for (choice in choices) {
                            val b = choice.binding
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .alpha(if (choice.available) 1f else 0.45f)
                                    .framed(fill = FrameFill.Surface, radius = 8.dp)
                                    .clickable(enabled = choice.available) { dispatch(choice, confirmed = false) }
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(b.label, Modifier.weight(1f), tone = TextTone.Foreground, size = TextSize.Item, maxLines = 1, overflow = TextOverflow.Ellipsis, verbatim = true)
                                val sub =
                                    when {
                                        !choice.available && b.kind.needsLinux -> stringResource(R.string.process_text_no_linux)
                                        b.destination.isNotBlank() -> b.destination
                                        else -> ""
                                    }
                                if (sub.isNotEmpty()) {
                                    Text(sub, tone = TextTone.Muted, size = TextSize.Small, maxLines = 1, overflow = TextOverflow.Ellipsis, verbatim = true)
                                }
                            }
                        }
                    }

                    ButtonRow(Modifier.fillMaxWidth(), align = Alignment.End) {
                        Button(stringResource(R.string.process_text_cancel), onClick = { finish() }, variant = ButtonVariant.Text)
                        if (!input.readOnly) {
                            Button(stringResource(R.string.process_text_replace), onClick = {
                                setResult(RESULT_OK, SelectedTextInput.resultIntent(draft))
                                finish()
                            }, variant = ButtonVariant.Primary)
                        }
                    }
                }
            }
        }
    }

    companion object {
        const val EXTRA_LAUNCHER_WORD = "dev.omalauncher.extra.LAUNCHER_WORD"
    }
}
