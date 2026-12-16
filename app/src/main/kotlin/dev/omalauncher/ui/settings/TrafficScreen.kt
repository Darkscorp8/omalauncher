package dev.omalauncher.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.net.BudgetResetPeriod
import dev.omalauncher.net.TrafficCategory
import dev.omalauncher.net.TrafficMode
import dev.omalauncher.net.TrafficUnits
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.card

@Composable
fun TrafficScreen(
    runtime: Runtime,
    onDismiss: () -> Unit,
) {
    val config by runtime.trafficPolicyStore.config.collectAsState()
    val usageMap by runtime.trafficUsageStore.usageFlow.collectAsState()
    val deferred by runtime.deferredTransfers.items.collectAsState()
    val connectivity = runtime.trafficPolicy.currentConnectivity()

    OverlayPanel(stringResource(R.string.settings_traffic), onDismiss, contentWidth = ReadingWidth) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.fillMaxWidth().card(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                BasicText(stringResource(R.string.traffic_network_section), style = Mono.copy(fontSize = TextSize.Item))
                val transport = connectivity.transport ?: "unknown"
                val metered =
                    when (connectivity.metered) {
                        true -> "metered"
                        false -> "unmetered"
                        null -> "unknown"
                    }
                BasicText(
                    "${connectivity.state.wire} · $transport · $metered",
                    style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                )
                if (connectivity.vpn) {
                    BasicText(
                        stringResource(R.string.traffic_vpn_uncertainty),
                        style = Mono.copy(color = Palette.accent, fontSize = TextSize.Small),
                    )
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BracketAction(
                        label =
                            stringResource(R.string.traffic_allow_unknown) +
                                if (config.allowUnknownOnRestricted) " [on]" else " [off]",
                        color = if (config.allowUnknownOnRestricted) Palette.accent else Palette.muted,
                    ) {
                        runtime.trafficPolicyStore.setAllowUnknownOnRestricted(!config.allowUnknownOnRestricted)
                    }
                }
            }

            BasicText(stringResource(R.string.traffic_policies_section), style = Mono.copy(fontSize = TextSize.Item))
            for (category in TrafficCategory.entries) {
                val policy = config.policyFor(category)
                val usage = usageMap[category] ?: runtime.trafficUsageStore.snapshot(category, policy.resetPeriod)
                val titleRes =
                    when (category) {
                        TrafficCategory.WIDGETS -> R.string.traffic_cat_widgets
                        TrafficCategory.AGENTS -> R.string.traffic_cat_agents
                        TrafficCategory.UPDATES -> R.string.traffic_cat_updates
                    }
                Column(Modifier.fillMaxWidth().card(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    BasicText(stringResource(titleRes), style = Mono.copy(fontSize = TextSize.Item))
                    BasicText(
                        stringResource(R.string.traffic_usage_line, TrafficUnits.formatBytes(usage.usedBytes), usage.requests.toInt()),
                        style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                    )
                    if (category == TrafficCategory.WIDGETS && usage.sharedAvoidedRequests > 0L) {
                        BasicText(
                            stringResource(
                                R.string.traffic_shared_saved,
                                TrafficUnits.formatBytes(usage.sharedAvoidedBytes),
                                usage.sharedAvoidedRequests.toInt(),
                            ),
                            style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                        )
                    }
                    val noLimit = stringResource(R.string.traffic_no_limit)
                    val capText = policy.capBytes?.let(TrafficUnits::formatBytes) ?: noLimit
                    val warnText = policy.warnBytes?.let(TrafficUnits::formatBytes) ?: noLimit
                    val periodText = stringResource(policy.resetPeriod.labelRes())
                    BasicText(
                        stringResource(R.string.traffic_cap_line, capText, warnText, periodText),
                        style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (mode in TrafficMode.entries) {
                            BracketAction(
                                label = stringResource(mode.labelRes()),
                                color = if (policy.mode == mode) Palette.accent else Palette.muted,
                            ) {
                                runtime.trafficPolicyStore.setCategoryPolicy(category, policy.copy(mode = mode))
                            }
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (period in BudgetResetPeriod.entries) {
                            BracketAction(
                                label = stringResource(period.labelRes()),
                                color = if (policy.resetPeriod == period) Palette.accent else Palette.muted,
                            ) {
                                runtime.trafficPolicyStore.setCategoryPolicy(category, policy.copy(resetPeriod = period))
                            }
                        }
                        if (category != TrafficCategory.AGENTS) {
                            val nextCap = nextCapPreset(policy.capBytes)
                            val capLabel = nextCap?.let(TrafficUnits::formatBytes) ?: noLimit
                            BracketAction(stringResource(R.string.traffic_cap_button, capLabel), Palette.muted) {
                                val nextWarn = nextCap?.let { (it * 4L) / 5L }
                                runtime.trafficPolicyStore.setCategoryPolicy(
                                    category,
                                    policy.copy(capBytes = nextCap, warnBytes = nextWarn),
                                )
                            }
                        }
                        BracketAction(stringResource(R.string.traffic_reset_usage), Palette.muted) {
                            runtime.trafficUsageStore.resetCategory(category, policy.resetPeriod)
                        }
                    }
                }
            }

            BasicText(stringResource(R.string.traffic_deferred_section), style = Mono.copy(fontSize = TextSize.Item))
            if (deferred.isEmpty()) {
                BasicText(
                    stringResource(R.string.traffic_deferred_empty),
                    style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                )
            } else {
                for (item in deferred) {
                    Column(Modifier.fillMaxWidth().card(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        BasicText(item.label, style = Mono.copy(fontSize = TextSize.Item))
                        BasicText(
                            "${item.category.wire} · ${item.reason.wire} -> ${item.nextOpportunity.wire}",
                            style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 2.dp)) {
                            BracketAction(stringResource(R.string.traffic_run_once), Palette.accent) {
                                runtime.deferredTransfers.overrideOnce(item.id)
                            }
                            BracketAction(stringResource(R.string.traffic_cancel), Palette.muted) {
                                runtime.deferredTransfers.cancel(item.id)
                            }
                        }
                    }
                }
            }

            Column(Modifier.fillMaxWidth().card(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                BasicText(stringResource(R.string.traffic_coverage_section), style = Mono.copy(fontSize = TextSize.Item))
                BasicText(
                    stringResource(R.string.traffic_coverage_managed),
                    style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                )
                BasicText(
                    stringResource(R.string.traffic_coverage_agents),
                    style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                )
                BasicText(
                    stringResource(R.string.traffic_coverage_uncontrolled),
                    style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                )
            }
        }
    }
}

private fun TrafficMode.labelRes(): Int =
    when (this) {
        TrafficMode.UNRESTRICTED -> R.string.traffic_mode_unrestricted
        TrafficMode.UNMETERED_ONLY -> R.string.traffic_mode_unmetered
        TrafficMode.WIFI_ONLY -> R.string.traffic_mode_wifi
    }

private fun BudgetResetPeriod.labelRes(): Int =
    when (this) {
        BudgetResetPeriod.DAILY -> R.string.traffic_period_daily
        BudgetResetPeriod.WEEKLY -> R.string.traffic_period_weekly
        BudgetResetPeriod.MONTHLY -> R.string.traffic_period_monthly
    }

private fun nextCapPreset(current: Long?): Long? =
    when (current) {
        null -> 50L * TrafficUnits.MIB
        50L * TrafficUnits.MIB -> 250L * TrafficUnits.MIB
        250L * TrafficUnits.MIB -> 1L * TrafficUnits.GIB
        else -> null
    }
