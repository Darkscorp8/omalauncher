package dev.omalauncher.ui.voice

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.system.ScreenApps
import dev.omalauncher.theme.LauncherStyle
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.ui.kit.PlainButton

@Composable
fun AnswerCard(
    text: String,
    onOpen: () -> Unit,
    onClose: () -> Unit,
) = OverlayCard(Modifier.clickable(onClick = onOpen)) {
    Text(text, maxLines = ANSWER_LINES, overflow = TextOverflow.Ellipsis, verbatim = true)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
        PlainButton(stringResource(R.string.home_news_close), onClose, tone = TextTone.Muted)
        PlainButton(stringResource(R.string.home_back_to_voice), onOpen, tone = TextTone.Accent)
    }
}

private const val ANSWER_LINES = 8

@Composable
fun ScreenAskCard(
    app: String,
    onReply: (ScreenApps.Reply) -> Unit,
) = OverlayCard {
    Text(stringResource(R.string.screen_ask_title, app), tone = TextTone.Foreground, size = TextSize.Item, verbatim = true)
    Text(stringResource(R.string.screen_ask_detail), tone = TextTone.Muted, size = TextSize.Small)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
        PlainButton(stringResource(R.string.screen_ask_no), { onReply(ScreenApps.Reply.No) }, tone = TextTone.Muted)
        PlainButton(stringResource(R.string.screen_ask_always), { onReply(ScreenApps.Reply.Always) })
        PlainButton(stringResource(R.string.screen_ask_allow), { onReply(ScreenApps.Reply.Allow) }, tone = TextTone.Accent)
    }
}

@Composable
private fun OverlayCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = LauncherStyle.shape(12.dp)
    Column(
        Modifier
            .navigationBarsPadding()
            .padding(12.dp)
            .fillMaxWidth()
            .clip(shape)
            .background(Palette.background)
            .border(1.dp, Palette.accent, shape)
            .then(modifier)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}
