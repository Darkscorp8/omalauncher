package dev.omalauncher.widgets.runtime

import dev.omalauncher.theme.Style
import dev.omalauncher.theme.UiLook
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.Value

internal fun lookValue(
    name: String,
    look: UiLook,
): Value? =
    when (name) {
        "buttonStyle" -> Str(look.buttonStyle.name.lowercase())
        "chipStyle" -> Str(look.chipStyle.name.lowercase())
        "switchStyle" -> Str(look.switchStyle.name.lowercase())
        "groupStyle" -> Str(look.groupStyle.name.lowercase())
        "panelStyle" -> Str(look.panelStyle.name.lowercase())
        "density" -> Str(look.density.name.lowercase())
        "uiFont" -> Str(look.fontFamily ?: Style.SAME)
        "textScale" -> Num(look.textScale.toDouble())
        "controlCorners" -> Num((look.controlCorners * look.cornerScale).value.toDouble())
        else -> null
    }
