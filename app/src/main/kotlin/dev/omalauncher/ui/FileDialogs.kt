package dev.omalauncher.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import dev.omalauncher.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import dev.omalauncher.graphics.decodeForScreen
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.kit.Confirm
import dev.omalauncher.ui.kit.DialogWindow
import dev.omalauncher.ui.kit.Input
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

@Deprecated(
    message = "Use dev.omalauncher.ui.kit.DialogWindow",
    replaceWith = ReplaceWith("DialogWindow(onDismiss, start) { content() }", "dev.omalauncher.ui.kit.DialogWindow"),
)
@Composable
internal fun DialogFrame(
    onDismiss: () -> Unit,
    start: FocusRequester? = null,
    content: @Composable () -> Unit,
) {
    DialogWindow(onDismiss, start) { content() }
}

@Deprecated(
    message = "Use dev.omalauncher.ui.kit.Input",
    replaceWith = ReplaceWith("Input(title, onDismiss, onConfirm, initial = initial, message = hint, confirm = confirm, cancel = cancel)", "dev.omalauncher.ui.kit.Input"),
)
@Composable
internal fun TextDialog(
    title: String,
    initial: String,
    confirm: String,
    hint: String? = null,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    Input(
        title = title,
        onDismiss = onDismiss,
        onConfirm = onConfirm,
        initial = initial,
        message = hint,
        confirm = confirm,
        cancel = stringResource(R.string.files_cancel),
    )
}

@Deprecated(
    message = "Use dev.omalauncher.ui.kit.Confirm",
    replaceWith = ReplaceWith("Confirm(title, message, onDismiss, onConfirm, confirm = confirm, danger = true, tint = confirmColor)", "dev.omalauncher.ui.kit.Confirm"),
)
@Composable
internal fun ConfirmDialog(
    title: String,
    message: String,
    confirm: String,
    onDismiss: () -> Unit,
    confirmColor: Color = Palette.red,
    onConfirm: () -> Unit,
) {
    Confirm(
        title = title,
        message = message,
        onDismiss = onDismiss,
        onConfirm = onConfirm,
        confirm = confirm,
        cancel = stringResource(R.string.files_cancel),
        danger = true,
        tint = confirmColor,
    )
}

@Composable
internal fun ImageViewer(
    file: File,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val bitmap by produceState<ImageBitmap?>(null, file) {
        value = withContext(Dispatchers.IO) { runCatching { decodeForScreen(file, context)?.asImageBitmap() }.getOrNull() }
    }
    ImageViewer(bitmap, file.name, onClose)
}

@Composable
internal fun ImageViewer(
    bitmap: ImageBitmap?,
    title: String?,
    onClose: () -> Unit,
) {
    HideStatusBar()
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) { detectTapGestures(onTap = { onClose() }) }
            .holdsKeys()
            .keyActivated(onClose, null),
        contentAlignment = Alignment.Center,
    ) {
        bitmap?.let { Image(it, title, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
        title?.let {
            BasicText(
                it,
                Modifier.align(Alignment.TopStart).safeDrawingPadding().padding(16.dp),
                style = Mono.copy(color = Color.White),
            )
        }
    }
}

@Composable
private fun HideStatusBar() {
    val activity = LocalActivity.current ?: return
    DisposableEffect(activity) {
        val shown = ViewCompat.getRootWindowInsets(activity.window.decorView)?.isVisible(WindowInsetsCompat.Type.statusBars()) != false
        showStatusBar(activity, false)
        onDispose { if (shown) showStatusBar(activity, true) }
    }
}
