package dev.omalauncher.ui.voice

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.bubble.BubbleSize
import dev.omalauncher.voice.Speaker
import dev.omalauncher.voice.Speech
import dev.omalauncher.voice.VoiceSession

@Composable
internal fun BubbleOrb(
    session: VoiceSession,
    speech: Speech,
    speaker: Speaker,
    pressed: Boolean,
    modifier: Modifier = Modifier,
) = Orb(
    session = session,
    speech = speech,
    speaker = speaker,
    pressed = pressed,
    margin = 0.dp,
    cell = 2.dp,
    rest = 0.6f,
    frame = Palette.accent,
    modifier = modifier.size(BubbleSize.ORB),
)
