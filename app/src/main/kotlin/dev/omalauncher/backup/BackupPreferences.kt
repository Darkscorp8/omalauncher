package dev.omalauncher.backup

import android.content.Context
import android.content.SharedPreferences

internal object BackupPreferences {
    fun open(
        context: Context,
        name: String,
    ): SharedPreferences =
        when (name) {
            "launcher" -> context.getSharedPreferences("launcher", Context.MODE_PRIVATE)
            "widget_grid" -> context.getSharedPreferences("widget_grid", Context.MODE_PRIVATE)
            "shortcuts" -> context.getSharedPreferences("shortcuts", Context.MODE_PRIVATE)
            "themes" -> context.getSharedPreferences("themes", Context.MODE_PRIVATE)
            "modes" -> context.getSharedPreferences("modes", Context.MODE_PRIVATE)
            "editor" -> context.getSharedPreferences("editor", Context.MODE_PRIVATE)
            "announcements" -> context.getSharedPreferences("announcements", Context.MODE_PRIVATE)
            "speech" -> context.getSharedPreferences("speech", Context.MODE_PRIVATE)
            "github" -> context.getSharedPreferences("github", Context.MODE_PRIVATE)
            "app_usage" -> context.getSharedPreferences("app_usage", Context.MODE_PRIVATE)
            "link" -> context.getSharedPreferences("link", Context.MODE_PRIVATE)
            "calls" -> context.getSharedPreferences("calls", Context.MODE_PRIVATE)
            "permissions_refused" -> context.getSharedPreferences("permissions_refused", Context.MODE_PRIVATE)
            else -> error("the backup registry names preferences $name that the launcher does not store")
        }
}
