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
import dev.omalauncher.net.NextOpportunity
import dev.omalauncher.net.TrafficCategory
import dev.omalauncher.net.TrafficMode
import dev.omalauncher.net.TrafficUnits
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.Group
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.uiString
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.widgets.runtime.ConnectivityState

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
            Group(card = true) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.traffic_network_section), size = TextSize.Item)
                    val transport =
                        connectivity.transport?.let { name -> transportLabelRes(name)?.let { stringResource(it) } ?: name }
                            ?: stringResource(R.string.traffic_unknown)
                    val metered =
                        when (connectivity.metered) {
                            true -> stringResource(R.string.traffic_metered)
                            false -> stringResource(R.string.traffic_unmetered)
                            null -> stringResource(R.string.traffic_unknown)
                        }
                    Text("${stringResource(connectivity.state.labelRes())} · $transport · $metered", tone = TextTone.Muted, size = TextSize.Small, verbatim = true)
                    if (connectivity.vpn) {
                        Text(stringResource(R.string.traffic_vpn_uncertainty), tone = TextTone.Accent, size = TextSize.Small)
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            label =
                                stringResource(R.string.traffic_allow_unknown) +
                                    if (config.allowUnknownOnRestricted) " [on]" else " [off]",
                            onClick = {
                                runtime.trafficPolicyStore.setAllowUnknownOnRestricted(!config.allowUnknownOnRestricted)
                            },
                            variant = if (config.allowUnknownOnRestricted) ButtonVariant.Primary else ButtonVariant.Text,
                        )
                    }
                }
            }

            Text(stringResource(R.string.traffic_policies_section), size = TextSize.Item)
            for (category in TrafficCategory.entries) {
                val policy = config.policyFor(category)
                val usage = usageMap[category] ?: runtime.trafficUsageStore.snapshot(category, policy.resetPeriod)
                Group(card = true) {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(category.labelRes()), size = TextSize.Item)
                        Text(
                            uiString(R.string.traffic_usage_line, TrafficUnits.formatBytes(usage.usedBytes), usage.requests.toInt()),
                            tone = TextTone.Muted,
                            size = TextSize.Small,
                            verbatim = true,
                        )
                        if (category == TrafficCategory.WIDGETS && usage.sharedAvoidedRequests > 0L) {
                            Text(
                                stringResource(
                                    R.string.traffic_shared_saved,
                                    TrafficUnits.formatBytes(usage.sharedAvoidedBytes),
                                    usage.sharedAvoidedRequests.toInt(),
                                ),
                                tone = TextTone.Muted,
                                size = TextSize.Small,
                            )
                        }
                        val noLimit = uiString(R.string.traffic_no_limit)
                        val capText = policy.capBytes?.let(TrafficUnits::formatBytes) ?: noLimit
                        val warnText = policy.warnBytes?.let(TrafficUnits::formatBytes) ?: noLimit
                        val periodText = uiString(policy.resetPeriod.labelRes())
                        Text(
                            uiString(R.string.traffic_cap_line, capText, warnText, periodText),
                            tone = TextTone.Muted,
                            size = TextSize.Small,
                            verbatim = true,
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (mode in TrafficMode.entries) {
                                Button(
                                    label = stringResource(mode.labelRes()),
                                    onClick = {
                                        runtime.trafficPolicyStore.setCategoryPolicy(category, policy.copy(mode = mode))
                                    },
                                    variant = if (policy.mode == mode) ButtonVariant.Primary else ButtonVariant.Text,
                                )
                            }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (period in BudgetResetPeriod.entries) {
                                Button(
                                    label = stringResource(period.labelRes()),
                                    onClick = {
                                        runtime.trafficPolicyStore.setCategoryPolicy(category, policy.copy(resetPeriod = period))
                                    },
                                    variant = if (policy.resetPeriod == period) ButtonVariant.Primary else ButtonVariant.Text,
                                )
                            }
                            if (category != TrafficCategory.AGENTS) {
                                val nextCap = nextCapPreset(policy.capBytes)
                                val capLabel = nextCap?.let(TrafficUnits::formatBytes) ?: noLimit
                                Button(stringResource(R.string.traffic_cap_button, capLabel), onClick = {
                                    val nextWarn = nextCap?.let { (it * 4L) / 5L }
                                    runtime.trafficPolicyStore.setCategoryPolicy(
                                        category,
                                        policy.copy(capBytes = nextCap, warnBytes = nextWarn),
                                    )
                                }, variant = ButtonVariant.Text)
                            }
                            Button(stringResource(R.string.traffic_reset_usage), onClick = {
                                runtime.trafficUsageStore.resetCategory(category, policy.resetPeriod)
                            }, variant = ButtonVariant.Text)
                        }
                    }
                }
            }

            Text(stringResource(R.string.traffic_deferred_section), size = TextSize.Item)
            if (deferred.isEmpty()) {
                Text(stringResource(R.string.traffic_deferred_empty), tone = TextTone.Muted, size = TextSize.Small)
            } else {
                for (item in deferred) {
                    Group(card = true) {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            BasicText(item.label, style = Mono.copy(fontSize = TextSize.Item))
                            Text(
                                "${stringResource(item.category.labelRes())} · ${stringResource(item.reason.label())} -> ${stringResource(item.nextOpportunity.labelRes())}",
                                tone = TextTone.Muted,
                                size = TextSize.Small,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 2.dp)) {
                                Button(stringResource(R.string.traffic_run_once), onClick = {
                                    runtime.deferredTransfers.overrideOnce(item.id)
                                }, variant = ButtonVariant.Primary)
                                Button(stringResource(R.string.traffic_cancel), onClick = {
                                    runtime.deferredTransfers.cancel(item.id)
                                }, variant = ButtonVariant.Text)
                            }
                        }
                    }
                }
            }

            Group(card = true) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.traffic_coverage_section), size = TextSize.Item)
                    Text(stringResource(R.string.traffic_coverage_managed), tone = TextTone.Muted, size = TextSize.Small)
                    Text(stringResource(R.string.traffic_coverage_agents), tone = TextTone.Muted, size = TextSize.Small)
                    Text(stringResource(R.string.traffic_coverage_uncontrolled), tone = TextTone.Muted, size = TextSize.Small)
                }
            }
        }
    }
}

private fun TrafficCategory.labelRes(): Int =
    when (this) {
        TrafficCategory.WIDGETS -> R.string.traffic_cat_widgets
        TrafficCategory.AGENTS -> R.string.traffic_cat_agents
        TrafficCategory.UPDATES -> R.string.traffic_cat_updates
    }

private fun ConnectivityState.labelRes(): Int =
    when (this) {
        ConnectivityState.NONE -> R.string.traffic_state_none
        ConnectivityState.UNKNOWN -> R.string.traffic_unknown
        ConnectivityState.REACHABLE -> R.string.traffic_state_reachable
        ConnectivityState.VALIDATED -> R.string.traffic_state_validated
    }

private fun NextOpportunity.labelRes(): Int =
    when (this) {
        NextOpportunity.WHEN_ONLINE -> R.string.traffic_next_online
        NextOpportunity.WHEN_UNMETERED -> R.string.traffic_next_unmetered
        NextOpportunity.WHEN_WIFI -> R.string.traffic_next_wifi
        NextOpportunity.NEXT_BUDGET_RESET -> R.string.traffic_next_budget_reset
        NextOpportunity.MANUAL_OVERRIDE -> R.string.traffic_next_manual
    }

private fun transportLabelRes(transport: String): Int? =
    when (transport) {
        "wifi" -> R.string.traffic_transport_wifi
        "cellular" -> R.string.traffic_transport_cellular
        "ethernet" -> R.string.traffic_transport_ethernet
        "vpn" -> R.string.traffic_transport_vpn
        else -> null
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
