package dev.omalauncher.system

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import dev.omalauncher.MainActivity
import dev.omalauncher.R
import dev.omalauncher.jobs.AgentProject
import dev.omalauncher.linux.Agent

sealed interface ShareTarget {
    val shortcutId: String

    data class ToAgent(
        val bin: String,
    ) : ShareTarget {
        override val shortcutId get() = AGENT + bin
    }

    data class ToProject(
        val id: String,
    ) : ShareTarget {
        override val shortcutId get() = PROJECT + id
    }

    companion object {
        private const val AGENT = "share:agent:"
        private const val PROJECT = "share:project:"

        fun of(shortcutId: String?): ShareTarget? =
            when {
                shortcutId == null -> null
                shortcutId.startsWith(AGENT) -> ToAgent(shortcutId.removePrefix(AGENT))
                shortcutId.startsWith(PROJECT) -> ToProject(shortcutId.removePrefix(PROJECT))
                else -> null
            }
    }
}

data class OfferedShareTarget(
    val target: ShareTarget,
    val label: String,
    val agent: String?,
)

internal const val MAX_SHARE_PROJECTS = 3
internal const val MAX_SHARE_AGENTS = 2

internal fun shareTargets(
    projects: List<AgentProject>,
    selected: String?,
    agents: List<Agent>,
    default: Agent?,
): List<OfferedShareTarget> {
    if (agents.isEmpty()) return emptyList()
    val byUse = projects.sortedWith(compareByDescending<AgentProject> { it.id == selected }.thenByDescending { it.updatedAtMs })
    return byUse.take(MAX_SHARE_PROJECTS).map { OfferedShareTarget(ShareTarget.ToProject(it.id), it.name, it.preferredAgent ?: default?.bin) } +
        agents.sortedByDescending { it.bin == default?.bin }.take(MAX_SHARE_AGENTS).map { OfferedShareTarget(ShareTarget.ToAgent(it.bin), it.name, it.bin) }
}

internal fun OfferedShareTarget.shortcut(
    context: Context,
    rank: Int,
    icon: Bitmap?,
): ShortcutInfo =
    ShortcutInfo
        .Builder(context, target.shortcutId)
        .setShortLabel(label)
        .setIcon(icon?.let(Icon::createWithBitmap) ?: Icon.createWithResource(context, R.drawable.ic_notification))
        .setCategories(setOf(SHARE_CATEGORY))
        .setLongLived(true)
        .setRank(rank)
        .setIntent(
            Intent(context, MainActivity::class.java)
                .setAction(Intent.ACTION_VIEW)
                .putExtra(EXTRA_LAUNCHER_ACTION, "agents"),
        ).build()

private const val SHARE_CATEGORY = "dev.omalauncher.category.SHARE_TO_AGENT"
