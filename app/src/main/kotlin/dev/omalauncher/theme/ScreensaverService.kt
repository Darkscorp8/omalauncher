package dev.omalauncher.theme

import android.service.dreams.DreamService
import dev.omalauncher.App
import dev.omalauncher.widgets.render.OffscreenOwner
import dev.omalauncher.widgets.render.ScreensaverContent
import dev.omalauncher.widgets.render.hostedView

class ScreensaverService : DreamService() {
    private var owner: OffscreenOwner? = null

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = false
        isFullscreen = true
        val shownBy = OffscreenOwner().also { owner = it }
        setContentView(hostedView(this, shownBy) { ScreensaverContent(application as App) })
        shownBy.adopt(window)
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        owner?.shown(true)
    }

    override fun onDreamingStopped() {
        owner?.shown(false)
        super.onDreamingStopped()
    }

    override fun onDetachedFromWindow() {
        owner?.destroy()
        owner = null
        super.onDetachedFromWindow()
    }
}
