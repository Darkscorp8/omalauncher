package dev.omalauncher.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.TextSize
import java.time.DayOfWeek
import java.time.format.TextStyle

@Composable
internal fun TaskScheduleEditor(
    draft: ScheduleDraft,
    onChange: (ScheduleDraft) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ChoiceRow(
            options =
                listOf(
                    ScheduleKind.BY_HAND to R.string.tasks_by_hand,
                    ScheduleKind.EVERY to R.string.tasks_every,
                    ScheduleKind.DAILY to R.string.tasks_daily,
                    ScheduleKind.WEEKLY to R.string.tasks_weekly,
                ),
            selected = draft.kind,
            onPick = { onChange(draft.copy(kind = it)) },
        )
        when (draft.kind) {
            ScheduleKind.BY_HAND -> Unit
            ScheduleKind.EVERY -> EveryFields(draft, onChange)
            ScheduleKind.DAILY -> DialogField(stringResource(R.string.tasks_time_field), draft.time) { onChange(draft.copy(time = it)) }
            ScheduleKind.WEEKLY -> WeeklyFields(draft, onChange)
            ScheduleKind.OTHER ->
                BasicText(
                    stringResource(R.string.tasks_other_kept, draft.other),
                    style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                )
        }
    }
}

@Composable
private fun EveryFields(
    draft: ScheduleDraft,
    onChange: (ScheduleDraft) -> Unit,
) {
    DialogField(stringResource(R.string.tasks_every_field), draft.every) { onChange(draft.copy(every = it)) }
    ChoiceRow(
        options = listOf(EveryUnit.MINUTES to R.string.tasks_every_minutes, EveryUnit.HOURS to R.string.tasks_every_hours),
        selected = draft.unit,
        onPick = { onChange(draft.copy(unit = it)) },
    )
}

@Composable
private fun WeeklyFields(
    draft: ScheduleDraft,
    onChange: (ScheduleDraft) -> Unit,
) {
    DialogField(stringResource(R.string.tasks_time_field), draft.time) { onChange(draft.copy(time = it)) }
    FieldLabel(stringResource(R.string.tasks_days_field))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val locale = LocalConfiguration.current.locales[0]
        for (day in DayOfWeek.entries) {
            val on = day in draft.days
            BracketAction(day.getDisplayName(TextStyle.SHORT, locale), if (on) Palette.accent else Palette.muted) {
                onChange(draft.copy(days = if (on) draft.days - day else draft.days + day))
            }
        }
    }
}
