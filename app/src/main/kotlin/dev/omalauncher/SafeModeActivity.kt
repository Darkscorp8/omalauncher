package dev.omalauncher

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import dev.omalauncher.storage.LauncherData
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.applySystemBars
import dev.omalauncher.ui.recovery.SafeModeScreen

class SafeModeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as App
        applySystemBars(this, Palette.isLight)
        setContent {
            SafeModeScreen(
                recovery = app.recovery,
                widgetsDir = LauncherData.widgetsDir(this),
                crashes = app.recovery.startup.snapshot().failures,
                onStart = {
                    app.recovery.startup.clear()
                    app.leaveSafeMode()
                    startActivity(Intent(this, MainActivity::class.java))
                    finish()
                },
            )
        }
    }
}
