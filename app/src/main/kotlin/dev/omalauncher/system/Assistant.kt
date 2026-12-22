package dev.omalauncher.system

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.provider.Settings

object Assistant {
    fun offered(context: Context): Boolean = context.getSystemService(RoleManager::class.java).isRoleAvailable(RoleManager.ROLE_ASSISTANT)

    fun held(context: Context): Boolean = context.getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_ASSISTANT)

    /** Android has no request dialog for the assistant role: the user picks it on this page. */
    fun settings(): Intent = Intent(Settings.ACTION_VOICE_INPUT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
