package dev.omalauncher.ui.store

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import dev.omalauncher.R
import dev.omalauncher.widgets.StoreMessage
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone

@StringRes
internal fun kindPlural(kind: OwlKind) =
    when (kind) {
        OwlKind.Widget -> R.string.store_kind_widgets
        OwlKind.Face -> R.string.store_kind_faces
        OwlKind.App -> R.string.store_kind_apps
        OwlKind.Panel -> R.string.store_kind_panels
        OwlKind.Keybar -> R.string.store_kind_keybars
        OwlKind.Strip -> R.string.store_kind_strips
        OwlKind.Wallpaper -> R.string.store_kind_wallpapers
    }

@StringRes
internal fun kindName(kind: OwlKind) =
    when (kind) {
        OwlKind.Widget -> R.string.store_kind_widget
        OwlKind.Face -> R.string.store_kind_face
        OwlKind.App -> R.string.store_kind_app
        OwlKind.Panel -> R.string.store_kind_panel
        OwlKind.Keybar -> R.string.store_kind_keybar
        OwlKind.Strip -> R.string.store_kind_strip
        OwlKind.Wallpaper -> R.string.store_kind_wallpaper
    }

@Composable
internal fun StoreMessage.resolve() = if (arg == null) stringResource(text) else stringResource(text, arg)

@Composable
internal fun Caption(
    text: String,
    verbatim: Boolean = false,
) = Text(text, tone = TextTone.Muted, size = TextSize.Small, verbatim = verbatim)
