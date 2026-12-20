package dev.omalauncher.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.ui.Mono
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.kit.FrameLine
import dev.omalauncher.ui.kit.Segmented
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.ui.kit.framed

@Composable
internal fun DialogField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        FieldLabel(label)
        Box(
            Modifier
                .fillMaxWidth()
                .framed(line = FrameLine.Border, radius = 0.dp)
                .padding(8.dp),
        ) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                textStyle = Mono.copy(fontSize = TextSize.Item),
                cursorBrush = SolidColor(Palette.accent),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
internal fun FieldLabel(text: String) {
    Text(text, tone = TextTone.Muted, size = TextSize.Small)
}

@Composable
internal fun <T> ChoiceRow(
    options: List<Pair<T, Int>>,
    selected: T,
    onPick: (T) -> Unit,
) {
    Segmented(
        options = options.map { stringResource(it.second) },
        selected = options.indexOfFirst { it.first == selected },
        onSelect = { onPick(options[it].first) },
    )
}
