package dev.omalauncher.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import dev.omalauncher.graphics.decodeForScreen
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background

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
