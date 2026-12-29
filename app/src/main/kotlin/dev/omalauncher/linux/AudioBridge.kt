package dev.omalauncher.linux

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock
import android.util.Log
import java.io.File
import kotlin.concurrent.thread

private const val TAG = "audio"
private const val RATE = 48000
private const val FRAME_BYTES = 4

private const val MAX_BACKOFF_MS = 60_000L

/**
 * Plays guest audio: PulseAudio in the guest renders into a FIFO in the shared
 * runtime dir (module-pipe-sink) and we copy that stream into an AudioTrack.
 */
class AudioBridge(
    private val proot: Proot,
    private val onPlayingChanged: (Boolean) -> Unit = {},
) {
    private val fifo = File(proot.runtimeDir, "audio.fifo")
    private val runtimeDir = Proot.GUEST_RUNTIME_DIR

    private val config =
        """
        load-module module-native-protocol-unix auth-anonymous=1 socket=$runtimeDir/pulse/native
        load-module module-pipe-sink file=$runtimeDir/${fifo.name} format=s16le rate=$RATE channels=2 sink_name=android sink_properties=device.description=Android use_system_clock_for_timing=1
        load-module module-suspend-on-idle timeout=1
        set-default-sink android
        """.trimIndent() + "\n"

    private val lock = Object()
    private var playing = false

    @Volatile
    private var lastData = 0L

    private val track by lazy {
        val minBuffer = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        AudioTrack
            .Builder()
            .setAudioAttributes(
                AudioAttributes
                    .Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            ).setAudioFormat(
                AudioFormat
                    .Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build(),
            ).setBufferSizeInBytes(maxOf(minBuffer, RATE * FRAME_BYTES / 10))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    private val runGate = AudioRunGate()
    private val pipeEvents = AudioPipeEvents()
    private var started = false

    fun start() {
        if (started) {
            runGate.start()
            pipeEvents.signal()
            return
        }
        proot.hostFile("/tmp/pulse.pa").writeText(config)
        File(proot.runtimeDir, "pulse").mkdirs()
        started = true
        runGate.start()
        thread(name = "pulseaudio", isDaemon = true) { superviseDaemon() }
        thread(name = "audio-bridge", isDaemon = true) { pump() }
        thread(name = "audio-idle", isDaemon = true) { pauseWhenIdle() }
    }

    fun stop() {
        runGate.stop()
        pipeEvents.signal()
    }

    /** Keeps PulseAudio running; it runs as the (fake) root under proot, which it warns about harmlessly. */
    private fun superviseDaemon() {
        var backoff = 1000L
        var previousRun = 0L
        while (true) {
            val run = runGate.awaitRunning()
            if (run != previousRun) {
                backoff = 1000L
                previousRun = run
            }
            val started = SystemClock.elapsedRealtime()
            val code =
                runCatching {
                    proot.run("exec pulseaudio -n -F /tmp/pulse.pa --daemonize=no --use-pid-file=no --exit-idle-time=-1 --disable-shm=yes", GuestOwner.System(Subsystem.AUDIO)) {
                        Log.i(TAG, "[pulseaudio] $it")
                    }
                }.getOrElse { -1 }
            pipeEvents.signal()
            if (!runGate.isCurrent(run)) continue
            if (SystemClock.elapsedRealtime() - started > MAX_BACKOFF_MS) backoff = 1000L
            Log.w(TAG, "pulseaudio exited $code; restarting in ${backoff / 1000} s")
            if (runGate.retryAfter(run, backoff)) backoff = (backoff * 2).coerceAtMost(MAX_BACKOFF_MS)
        }
    }

    /** Copies the sink's FIFO into the track; PulseAudio (re)creates the FIFO when it loads the sink. */
    private fun pump() {
        val pump = AudioPipePump(runGate, pipeEvents, FRAME_BYTES, RATE * FRAME_BYTES / 50)
        while (true) {
            val run = runGate.awaitRunning()
            try {
                AndroidAudioPipe(fifo, pipeEvents).use { session ->
                    pump.transfer(run, session) { bytes, count -> writePcm(run, bytes, count) }
                }
            } catch (e: Exception) {
                if (runGate.isCurrent(run)) {
                    Log.w(TAG, "audio pipe failed", e)
                    runGate.retryAfter(run, 1000)
                }
            }
        }
    }

    private fun writePcm(run: Long, bytes: ByteArray, count: Int) {
        if (!runGate.isCurrent(run)) return
        lastData = SystemClock.uptimeMillis()
        synchronized(lock) {
            if (!runGate.isCurrent(run)) return
            if (!playing) {
                track.play()
                playing = true
                onPlayingChanged(true)
                lock.notify()
            }
        }
        var offset = 0
        while (offset < count && runGate.isCurrent(run)) {
            val written = track.write(bytes, offset, count - offset)
            if (written <= 0 || written > count - offset) {
                if (runGate.isCurrent(run)) Log.w(TAG, "audio track write failed: $written")
                return
            }
            offset += written
        }
    }

    private fun pauseWhenIdle() {
        while (true) {
            synchronized(lock) { while (!playing) lock.wait() }
            Thread.sleep(500)
            synchronized(lock) {
                if (playing && SystemClock.uptimeMillis() - lastData > 1000) {
                    track.pause()
                    playing = false
                    onPlayingChanged(false)
                }
            }
        }
    }
}
