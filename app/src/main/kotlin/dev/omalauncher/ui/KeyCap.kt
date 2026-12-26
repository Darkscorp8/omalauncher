package dev.omalauncher.ui

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.kit.Frame
import dev.omalauncher.ui.kit.FrameFill
import dev.omalauncher.ui.kit.FrameLine

@Composable
internal fun RepeatingKeyCap(
    label: String,
    icon: Painter?,
    rotation: Float,
    repeats: Boolean,
    modifier: Modifier,
    onPress: () -> Unit,
) {
    val view = LocalView.current
    val press by rememberUpdatedState(onPress)
    var pressed by remember { mutableStateOf(false) }
    Frame(
        modifier.pointerInput(label, repeats) {
            presses { scope ->
                pressed = true
                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                val job =
                    scope.launch {
                        press()
                        if (!repeats) return@launch
                        delay(RepeatDelay)
                        while (true) {
                            press()
                            delay(RepeatInterval)
                        }
                    }
                waitForUpOrCancellation()
                job.cancel()
                pressed = false
            }
        },
        radius = 8.dp,
        line = FrameLine.None,
        fill = if (pressed) FrameFill.Accent else FrameFill.Surface,
        contentAlignment = Alignment.Center,
    ) {
        val color = if (pressed) Palette.background else Palette.foreground
        if (icon != null) {
            Image(icon, label, Modifier.size(20.dp).rotate(rotation), colorFilter = ColorFilter.tint(color))
        } else {
            BasicText(label, style = Mono.copy(color = color), maxLines = 1)
        }
    }
}

internal suspend fun PointerInputScope.presses(press: suspend AwaitPointerEventScope.(CoroutineScope) -> Unit) =
    coroutineScope {
        val scope = this
        awaitEachGesture {
            awaitFirstDown()
            press(scope)
        }
    }

internal val FrameWidth = 2.dp

internal const val RepeatDelay = 400L

internal const val RepeatInterval = 50L
