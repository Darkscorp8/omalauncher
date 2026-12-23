package dev.omalauncher.voice

import android.media.AudioAttributes
import android.media.MediaPlayer
import androidx.annotation.MainThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.IOException

@MainThread
internal class SamplePlayer {
    var playing by mutableStateOf<String?>(null)
        private set

    var failed by mutableStateOf<String?>(null)
        private set

    private var player: MediaPlayer? = null

    fun play(url: String) {
        stop()
        val next = MediaPlayer()
        player = next
        playing = url
        next.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        next.setOnPreparedListener { it.start() }
        next.setOnCompletionListener { stop() }
        next.setOnErrorListener { _, _, _ ->
            fail(url)
            true
        }
        try {
            next.setDataSource(url)
            next.prepareAsync()
        } catch (_: IOException) {
            fail(url)
        }
    }

    fun stop() {
        player?.release()
        player = null
        playing = null
        failed = null
    }

    private fun fail(url: String) {
        stop()
        failed = url
    }
}
