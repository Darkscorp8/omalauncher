package dev.omalauncher.backup

import android.content.Context
import android.content.SharedPreferences

internal object BackupPreferences {
    fun open(
        context: Context,
        name: String,
    ): SharedPreferences {
        check(BackupSections.all.any { it.prefsName == name }) { "the backup registry names no preferences $name" }
        return context.getSharedPreferences(name, Context.MODE_PRIVATE)
    }
}
