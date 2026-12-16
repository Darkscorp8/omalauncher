package dev.omalauncher.widgets.runtime

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.IntSize
import dev.omalauncher.graphics.Dimensions
import dev.omalauncher.graphics.sampleSize
import dev.omalauncher.widgets.lang.sha256Hex

internal object ImageSizing {
    private const val LEGACY_SIDE = 540

    fun legacyBox(src: String): IntSize = if (src.startsWith("asset:")) IntSize(Int.MAX_VALUE, Int.MAX_VALUE) else IntSize(LEGACY_SIDE, LEGACY_SIDE)

    fun needed(
        src: String,
        want: IntSize,
    ): IntSize = if (want.width > 0 && want.height > 0) want else legacyBox(src)

    fun covers(
        target: IntSize?,
        need: IntSize,
    ): Boolean = target != null && need.width <= target.width && need.height <= target.height

    fun union(
        target: IntSize?,
        need: IntSize,
    ): IntSize = if (target == null) need else IntSize(maxOf(target.width, need.width), maxOf(target.height, need.height))

    fun sample(
        size: Dimensions,
        need: IntSize,
    ): Int = sampleSize(size, need.width, need.height)

    fun intrinsic(
        size: Dimensions,
        src: String,
    ): Size {
        val sample = sample(size, legacyBox(src))
        return Size(ceilDiv(size.width, sample).toFloat(), ceilDiv(size.height, sample).toFloat())
    }

    fun contentIdentity(bytes: ByteArray): String = "sha256:" + sha256Hex(bytes)

    private fun ceilDiv(
        a: Int,
        b: Int,
    ) = (a + b - 1) / b
}
