package dev.omalauncher.ui.settings.style

import android.os.Build
import androidx.compose.ui.res.stringResource
import dev.omalauncher.R
import dev.omalauncher.theme.Style
import dev.omalauncher.ui.kit.Note
import dev.omalauncher.ui.kit.SegmentedRow

private val animationNames =
    mapOf(
        "none" to R.string.style_off,
        "reveal" to R.string.style_animation_reveal,
        "scale" to R.string.style_animation_scale,
        "fade" to R.string.style_animation_fade,
    )

private fun activePreset(style: Style): String {
    val preset = style[Style.ANIMATION_PRESET]
    return if (preset == "none" && style[Style.APP_ANIMATION]) "reveal" else preset
}

private val animated: (Style, Boolean) -> Boolean = { style, _ -> activePreset(style) != "none" }

private val presetRow =
    StyleRow(listOf(Style.ANIMATION_PRESET, Style.APP_ANIMATION), Always) { env ->
        val store = env.runtime.style
        val options = Style.ANIMATION_PRESET.options
        SegmentedRow(
            label = stringResource(R.string.style_animation_preset),
            options = options.map { stringResource(animationNames.getValue(it)) },
            selected = options.indexOf(activePreset(store.style)),
            onSelect = { i ->
                val picked = options[i]
                store.update { it.with(Style.ANIMATION_PRESET, picked).with(Style.APP_ANIMATION, picked != "none") }
            },
        )
    }

private val foreignNote =
    StyleRow(emptyList(), animated) { _ -> Note(stringResource(R.string.style_animation_foreign_note)) }

internal val ANIMATION_GROUPS =
    listOf(
        StyleGroup(
            null,
            listOf(
                presetRow,
                sliderRow(R.string.style_animation_speed, Style.ANIMATION_SPEED).onlyWhen(animated),
                sliderRow(R.string.style_animation_radius, Style.ANIMATION_RADIUS).onlyWhen(animated),
                sliderRow(R.string.style_animation_dim, Style.ANIMATION_DIM).onlyWhen(animated),
                sliderRow(R.string.style_animation_blur, Style.ANIMATION_BLUR).onlyWhen { style, _ ->
                    animated(style, true) && Build.VERSION.SDK_INT >= 31
                },
                foreignNote,
            ),
        ),
    )

internal val animationPage = StylePage(R.string.style_page_animation, ANIMATION_GROUPS)
