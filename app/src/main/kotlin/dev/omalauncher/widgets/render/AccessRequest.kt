package dev.omalauncher.widgets.render

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.TextSize
import dev.omalauncher.widgets.WidgetPermissions
import dev.omalauncher.widgets.runtime.WidgetInstance

class AccessRequests(
    val permissions: WidgetPermissions,
    val ask: (widgetId: String) -> Unit,
)

val LocalAccessRequests = staticCompositionLocalOf<AccessRequests?> { null }

@Composable
internal fun AccessRequest(
    inst: WidgetInstance,
    modifier: Modifier = Modifier,
) {
    val requests = LocalAccessRequests.current ?: return
    val id = inst.widgetId
    val decision by remember(requests, id) { requests.permissions.observeDecision(id) }.collectAsState(requests.permissions.decision(id))
    if (decision?.needsReview != true) return
    Row(
        modifier
            .fillMaxWidth()
            .background(Palette.surface.copy(alpha = 0.94f))
            .clickable { requests.ask(id) }
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(
            stringResource(R.string.widgets_access_needed),
            Modifier.weight(1f).padding(end = 8.dp),
            style = Mono.copy(color = Palette.accent, fontSize = TextSize.Small),
        )
        BasicText(
            "[ ${stringResource(R.string.home_widget_permissions)} ]",
            style = Mono.copy(color = Palette.accent, fontSize = TextSize.Small),
            softWrap = false,
        )
    }
}
