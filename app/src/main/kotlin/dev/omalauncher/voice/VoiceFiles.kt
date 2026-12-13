package dev.omalauncher.voice

import dev.omalauncher.upgrade.Versioned
import java.io.File

internal object VoiceFiles {
    const val VERSION = 1

    fun encode(data: Any): String = Versioned.write(VERSION, data)

    fun decode(text: String?): Any? = Versioned.read(text, VERSION) { _, data -> data }

    fun readFile(file: File): Any? = decode(file.takeIf { it.isFile }?.readText())
}
