package dev.omalauncher.ui.voice

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleStartEffect
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.VoiceActivity
import dev.omalauncher.ui.bubble.BubbleEntry
import dev.omalauncher.ui.bubble.BubbleSize
import dev.omalauncher.ui.bubble.BubbleSource
import dev.omalauncher.ui.bubble.BubbleSpec
import dev.omalauncher.ui.bubble.BubbleSurface
import dev.omalauncher.voice.Speech
import dev.omalauncher.voice.VoiceSession

internal class VoiceBubbles(
    private val runtime: Runtime,
) : BubbleSource {
    override fun entries(surface: BubbleSurface): List<BubbleEntry> {
        val session = runtime.voice
        if (session.phase == VoiceSession.Phase.Off || !session.homeBubble) return emptyList()
        if (surface == BubbleSurface.OverApps && VoiceActivity.front != null) return emptyList()
        return listOf(BubbleEntry(ID, BubbleSize.ORB))
    }

    @Composable
    override fun spec(
        id: String,
        surface: BubbleSurface,
    ): BubbleSpec {
        val session = runtime.voice
        val context = LocalContext.current
        val speaker = runtime.speaker
        val speech = remember { Speech(context.applicationContext) { speaker.locale } }
        LifecycleStartEffect(speech) { onStopOrDispose { speech.cancel() } }
        val talk = rememberTalk(session, speech)
        return BubbleSpec(
            label = stringResource(R.string.activity_voice),
            tapLabel = stringResource(R.string.voice_tap),
            holdLabel = stringResource(R.string.home_back_to_voice),
            onTap = { if (session.typing) runtime.backToVoice() else talk() },
            onHold = runtime::backToVoice,
            onDrop = session::end,
            face = { pressed -> BubbleOrb(session, speech, speaker, pressed) },
        )
    }

    private companion object {
        const val ID = "voice"
    }
}
