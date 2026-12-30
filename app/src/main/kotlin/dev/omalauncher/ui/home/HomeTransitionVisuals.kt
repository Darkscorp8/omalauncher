package dev.omalauncher.ui.home

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp

internal const val HOME_BLUR_THRESHOLD = 0.5f
internal const val HOME_DIM_THRESHOLD = 0.005f

internal class HomeTransitionVisuals(
    private val density: Density,
    private val blurRadiusDp: Float?,
    private val dim: Float?,
    private val progress: () -> Float,
) {
    fun blurPx(): Float = with(density) { (blurRadiusDp?.let { it * progress() } ?: 0f).dp.toPx() }

    fun dimAlpha(): Float = dim?.let { it * progress() } ?: 0f

    val blurVisible = derivedStateOf(structuralEqualityPolicy()) { blurPx() > HOME_BLUR_THRESHOLD }
    val dimVisible = derivedStateOf(structuralEqualityPolicy()) { dimAlpha() > HOME_DIM_THRESHOLD }
}
