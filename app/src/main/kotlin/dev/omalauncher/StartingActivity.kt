package dev.omalauncher

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.LauncherDirection
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.applySystemBars
import kotlinx.coroutines.launch

class StartingActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as App
        applySystemBars(this, Palette.isLight)
        setContent {
            LauncherDirection {
                BasicText(
                    stringResource(R.string.starting_recovery_copy),
                    Modifier.fillMaxSize().background(Palette.background).padding(24.dp),
                    style = Mono.copy(color = Palette.foreground, fontSize = TextSize.Body),
                )
            }
        }
        lifecycleScope.launch {
            app.awaitStarted()
            startActivity(Intent(this@StartingActivity, MainActivity::class.java))
            finish()
        }
    }
}
