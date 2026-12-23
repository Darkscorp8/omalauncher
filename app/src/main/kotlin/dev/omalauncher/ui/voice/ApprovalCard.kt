package dev.omalauncher.ui.voice

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.ui.CodeBlock
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.kit.BlockButton
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.Group
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.voice.Act
import dev.omalauncher.voice.VoiceSession

@Composable
internal fun ApprovalCard(
    session: VoiceSession,
    a: VoiceSession.Approval,
    agentName: String,
) {
    val choices = a.choices
    if (choices != null) {
        Group(modifier = Modifier.padding(12.dp), card = true, cardPadding = 16.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.voice_asks, agentName), tone = TextTone.Muted, size = TextSize.Small, verbatim = true)
                Box(Modifier.heightIn(max = 160.dp).verticalScroll(rememberScrollState())) {
                    Text(a.label, tone = TextTone.Foreground, size = TextSize.Item, verbatim = true)
                }
                for (choice in choices) Row { BlockButton(choice, { session.ask(choice) }, Modifier.weight(1f), ButtonVariant.Primary, verbatim = true) }
                Row { BlockButton(stringResource(R.string.voice_skip), { session.reply(a.id, null) }, Modifier.weight(1f), ButtonVariant.Text) }
                Text(stringResource(if (session.typing) R.string.voice_or_type_answer else R.string.voice_or_say_answer), tone = TextTone.Muted, size = TextSize.Small)
            }
        }
        return
    }
    Group(modifier = Modifier.padding(12.dp), card = true, cardPadding = 16.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val showDetail = a.detail.isNotEmpty() && a.detail != a.label
            val what =
                if (showDetail && a.act.verb == Act.Verb.Run && a.act.what.isNotEmpty() && a.detail.startsWith(a.act.what)) {
                    stringResource(R.string.voice_do_command)
                } else {
                    a.said
                }
            Text(stringResource(R.string.voice_wants, agentName, what), tone = TextTone.Foreground, size = TextSize.Item, verbatim = true)
            if (showDetail) Box(Modifier.heightIn(max = 120.dp).verticalScroll(rememberScrollState())) { CodeBlock(a.detail) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BlockButton(stringResource(R.string.voice_allow), { session.allow(a.id) }, Modifier.weight(1f), ButtonVariant.Positive, filled = true)
                if (a.key != null) BlockButton(stringResource(R.string.voice_always), { session.allow(a.id, always = true) }, Modifier.weight(1f), ButtonVariant.Primary)
                BlockButton(stringResource(R.string.voice_deny), { session.answer(a.id, false) }, Modifier.weight(1f), ButtonVariant.Danger)
            }
            Text(stringResource(if (session.typing) R.string.voice_or_type else R.string.voice_or_say), tone = TextTone.Muted, size = TextSize.Small)
        }
    }
}
