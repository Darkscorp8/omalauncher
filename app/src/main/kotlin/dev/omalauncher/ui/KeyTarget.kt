package dev.omalauncher.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

interface KeyTarget {
    fun key(
        code: Int,
        pressed: Boolean,
    )

    fun typeCodePoint(cp: Int)

    fun paste(text: String)

    fun composing(text: CharSequence) = Unit
}
