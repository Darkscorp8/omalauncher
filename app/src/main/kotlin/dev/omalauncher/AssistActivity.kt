package dev.omalauncher

import android.app.Activity
import android.os.Bundle
import dev.omalauncher.actions.LauncherWord
import dev.omalauncher.ui.home.GestureAction
import dev.omalauncher.ui.home.GestureSlot

class AssistActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val runtime = (application as App).runtime
        if (GestureAction.of(runtime.gestures[GestureSlot.ASSISTANT]) == GestureAction.Launcher(LauncherWord.Voice)) {
            runtime.whenLinux(run = runtime::openVoice)
        } else {
            startActivity(MainActivity.gesture(this, GestureSlot.ASSISTANT))
        }
        finish()
    }
}
