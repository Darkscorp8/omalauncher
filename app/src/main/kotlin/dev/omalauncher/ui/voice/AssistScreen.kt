package dev.omalauncher.ui.voice

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.theme.LauncherStyle
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.FrameFill
import dev.omalauncher.ui.kit.FrameLine
import dev.omalauncher.ui.kit.Note
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.ui.kit.color
import dev.omalauncher.ui.kit.framed
import dev.omalauncher.ui.kit.screenFade
import dev.omalauncher.voice.Parakeet
import dev.omalauncher.voice.Speech
import dev.omalauncher.voice.answerTo
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

@Composable
fun AssistScreen(
    host: Runtime,
    opens: Int,
    shown: Boolean,
    earlier: Int,
    onClose: () -> Unit,
    onVoice: () -> Unit,
    onMore: () -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val session = host.voice
    val speaker = host.speaker
    val speech = remember { Speech(context.applicationContext) { speaker.locale } }
    val active by remember { derivedStateOf { speech.listening || speaker.speaking || session.busy || session.approvals.isNotEmpty() } }
    LifecycleResumeEffect(Unit) {
        Parakeet.keep(context, speaker.locale)
        speaker.warmUp()
        onPauseOrDispose { Parakeet.letGo() }
    }
    DisposableEffect(speech) { onDispose { speech.cancel() } }
    DisposableEffect(view, active) {
        view.keepScreenOn = active
        onDispose { view.keepScreenOn = false }
    }
    LaunchedEffect(shown) { if (!shown) speech.cancel() }
    LaunchedEffect(session.voiceAgents.map { it.bin }) { session.wake() }

    val talk = rememberTalk(session, speech)
    LaunchedEffect(opens) {
        if (opens == 0) return@LaunchedEffect
        val found = withTimeoutOrNull(AGENT_MS) { while (session.agent == null) delay(50) }
        if (found == null) onVoice() else if (!speech.listening) talk()
    }

    val outside = remember { MutableInteractionSource() }
    Box(
        Modifier
            .fillMaxSize()
            .screenFade()
            .clickable(interactionSource = outside, indication = null, onClick = onClose)
            .safeDrawingPadding(),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(Modifier.widthIn(max = 560.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            val ask = session.approvals.firstOrNull()
            if (ask != null) ApprovalCard(session, ask, session.agent?.name.orEmpty()) else AssistCard(host, speech, earlier, onMore)
            val touch = remember { MutableInteractionSource() }
            val pressed by touch.collectIsPressedAsState()
            Column(
                Modifier.clickable(interactionSource = touch, indication = null) { talk() }.padding(bottom = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Orb(session, speech, speaker, pressed, Modifier.size(ORB), margin = 0.dp, cell = 3.dp, rest = 0.6f, frame = TextTone.Accent.color())
                VoiceStatus(session, speech, speaker, typing = false, Modifier.padding(top = 4.dp).framed(line = FrameLine.None, fill = FrameFill.Background, radius = 8.dp).padding(horizontal = 12.dp, vertical = 4.dp))
            }
        }
    }
}

@Composable
private fun AssistCard(
    host: Runtime,
    speech: Speech,
    earlier: Int,
    onMore: () -> Unit,
) {
    val session = host.voice
    val trouble = session.notice ?: speech.error ?: host.speaker.problem
    val hearing = speech.text.takeIf { speech.listening && it.isNotBlank() }
    val said = session.transcript.drop(earlier)
    val text = hearing ?: session.reply.ifBlank { null } ?: answerTo(said) ?: said.lastOrNull { it.who == "you" }?.text
    if (text == null && trouble == null) return
    val shape = LauncherStyle.shape(12.dp)
    val scroll = rememberScrollState()
    LaunchedEffect(session.reply) { if (session.reply.isNotBlank()) scroll.scrollTo(scroll.maxValue) }
    Column(
        Modifier
            .padding(12.dp)
            .fillMaxWidth()
            .clip(shape)
            .framed(line = FrameLine.Accent, fill = FrameFill.Background, radius = 12.dp)
            .clickable(onClick = onMore)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (text != null) {
            Box(Modifier.heightIn(max = 280.dp).verticalScroll(scroll)) {
                Text(text, tone = if (hearing != null) TextTone.Muted else TextTone.Foreground, verbatim = true)
            }
        }
        if (trouble != null) Note(trouble, tone = TextTone.Danger, verbatim = true)
        val agent = session.agent
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            if (agent != null && session.needsLogin) {
                Button(stringResource(R.string.voice_log_in), onClick = {
                    speech.cancel()
                    session.loggingIn()
                    host.logIn(agent)
                })
            }
            if (!speech.listening && (session.busy || host.speaker.speaking)) {
                Button(stringResource(R.string.voice_stop), onClick = { session.stop() }, variant = ButtonVariant.Danger)
            }
            Button(stringResource(R.string.home_back_to_voice), onClick = onMore)
        }
    }
}

private val ORB = 168.dp

private const val AGENT_MS = 15_000L
