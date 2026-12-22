package dev.omalauncher.actions

import android.content.Context
import android.content.Intent
import dev.omalauncher.MainActivity
import dev.omalauncher.ProcessTextActivity

internal fun Context.runOnHome(word: LauncherWord) {
    startActivity(
        Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(ProcessTextActivity.EXTRA_LAUNCHER_WORD, word.wire),
    )
}

internal sealed interface LauncherWord {
    val wire: String

    data object Style : LauncherWord {
        override val wire = "style"
    }

    data object Agents : LauncherWord {
        override val wire = "agents"
    }

    data object Store : LauncherWord {
        override val wire = "store"
    }

    data object AppStore : LauncherWord {
        override val wire = "store:apps"
    }

    data object Linux : LauncherWord {
        override val wire = "linux"
    }

    data object Drawer : LauncherWord {
        override val wire = "drawer"
    }

    data object Settings : LauncherWord {
        override val wire = "settings"
    }

    data object Activity : LauncherWord {
        override val wire = "activity"
    }

    data object Lock : LauncherWord {
        override val wire = "lock"
    }

    data object Workspaces : LauncherWord {
        override val wire = "workspaces"
    }

    data object Widgets : LauncherWord {
        override val wire = "widgets"
    }

    data object Voice : LauncherWord {
        override val wire = "voice"
    }

    data class Workspace(
        val id: String,
    ) : LauncherWord {
        override val wire get() = "workspace:$id"
    }

    data class Page(
        val number: Int,
    ) : LauncherWord {
        override val wire get() = "page:$number"
    }

    companion object {
        fun of(word: String): LauncherWord? =
            when (word) {
                "style", "themes" -> Style
                "agents" -> Agents
                "store" -> Store
                "store:apps" -> AppStore
                "linux" -> Linux
                "drawer" -> Drawer
                "settings" -> Settings
                "activity" -> Activity
                "lock" -> Lock
                "workspaces" -> Workspaces
                "widgets" -> Widgets
                "voice" -> Voice
                else ->
                    when {
                        word.startsWith("workspace:") -> word.removePrefix("workspace:").takeIf { it.isNotEmpty() }?.let(::Workspace)
                        word.startsWith("page:") -> word.removePrefix("page:").toIntOrNull()?.let(::Page)
                        else -> null
                    }
            }
    }
}
