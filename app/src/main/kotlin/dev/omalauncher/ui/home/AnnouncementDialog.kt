package dev.omalauncher.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.LocalDensity
import java.util.Locale
import androidx.compose.runtime.produceState
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.unit.sp
import dev.omalauncher.net.Announcements
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.delay
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.system.openUrl
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.DialogWindow
import dev.omalauncher.ui.kit.FrameLine
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.ui.kit.framed

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AnnouncementDialog(runtime: Runtime) {
    val news = runtime.announcements
    val message = news.current ?: return
    val context = LocalContext.current
    var off by remember(message.id) { mutableStateOf(false) }
    fun close() = if (off) news.turnOff() else news.dismiss(message)
    DialogWindow(::close) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(message.title, tone = TextTone.Accent, size = TextSize.Title, verbatim = true)
                message.countdown?.let { CountdownBlock(it) }
                if (message.body.isNotEmpty()) BasicText(message.body, style = Mono.copy(fontSize = TextSize.Large))
                if (message.buttons.isNotEmpty()) {
                    FlowRow {
                        for (b in message.buttons) {
                            Button(b.label, variant = ButtonVariant.Primary, verbatim = true, onClick = {
                                close()
                                context.openUrl(b.url)
                            })
                        }
                    }
                }
            }
            Row(
                Modifier
                    .toggleable(off, role = Role.Checkbox) { off = it }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(if (off) "[x] " else "[ ] ", tone = if (off) TextTone.Accent else TextTone.Muted)
                Text(stringResource(R.string.home_news_off), tone = if (off) TextTone.Foreground else TextTone.Muted)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Button(stringResource(R.string.home_news_close), ::close, variant = ButtonVariant.Secondary)
            }
        }
    }
}

@Composable
private fun CountdownBlock(countdown: Announcements.Countdown) {
    val left by produceState(Duration.between(Instant.now(), countdown.to), countdown) {
        while (true) {
            value = Duration.between(Instant.now(), countdown.to)
            delay(1000 - System.currentTimeMillis() % 1000)
        }
    }
    val s = left.seconds.coerceAtLeast(0)
    val fontScale = LocalDensity.current.fontScale
    val digits = 32.sp * (minOf(fontScale, 1.3f) / fontScale)
    Column(
        Modifier.fillMaxWidth().framed(line = FrameLine.Accent, radius = 16.dp).padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (countdown.label.isNotEmpty()) Text(countdown.label, tone = TextTone.Muted, verbatim = true)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            for ((n, unit) in listOf(
                s / 86400 to R.string.home_news_days,
                s / 3600 % 24 to R.string.home_news_hours,
                s / 60 % 60 to R.string.home_news_minutes,
                s % 60 to R.string.home_news_seconds,
            )) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    BasicText(String.format(Locale.ROOT, "%02d", n), style = Mono.copy(color = Palette.accent, fontSize = digits))
                    Text(stringResource(unit), tone = TextTone.Muted, size = TextSize.Small)
                }
            }
        }
    }
}
