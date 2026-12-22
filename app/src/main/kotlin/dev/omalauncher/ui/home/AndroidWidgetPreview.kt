package dev.omalauncher.ui.home

import android.widget.RemoteViews
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.drawable.toBitmap
import dev.omalauncher.widgets.android.AndroidWidgetProvider
import dev.omalauncher.widgets.android.AndroidWidgets
import dev.omalauncher.widgets.android.WidgetPicture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private sealed interface Shown {
    class Live(val views: RemoteViews?) : Shown

    class Still(val image: ImageBitmap) : Shown
}

@Composable
internal fun AndroidWidgetPreview(
    widgets: AndroidWidgets,
    provider: AndroidWidgetProvider,
    modifier: Modifier = Modifier,
    sample: RemoteViews? = null,
) {
    val context = LocalContext.current
    val shown by produceState<Shown?>(null, provider.provider, provider.profile, sample) {
        value =
            sample?.let { Shown.Live(it) } ?: withContext(Dispatchers.IO) {
                when (val picture = widgets.pictureOf(provider)) {
                    is WidgetPicture.Views -> Shown.Live(picture.views)
                    WidgetPicture.Layout -> Shown.Live(null)
                    is WidgetPicture.Still -> runCatching { Shown.Still(picture.drawable.toBitmap().asImageBitmap()) }.getOrNull()
                    null -> null
                }
            }
    }
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        when (val picture = shown) {
            is Shown.Still -> Image(picture.image, null, Modifier.size(maxWidth, maxHeight), contentScale = ContentScale.Fit)
            is Shown.Live -> {
                val (width, height) = naturalSize(provider.defaultSize)
                val fit = minOf(maxWidth / width, maxHeight / height, 1f)
                Box(Modifier.requiredSize(width, height).scale(fit)) {
                    key(provider.provider, provider.profile, picture) {
                        AndroidView({ widgets.previewView(it, provider, picture.views) }, Modifier.requiredSize(width, height))
                    }
                }
            }
            null -> {}
        }
    }
}

@Composable
internal fun AppIcon(
    provider: AndroidWidgetProvider,
    size: Dp,
) {
    val context = LocalContext.current
    val icon by produceState<ImageBitmap?>(null, provider.provider.packageName, provider.profile) {
        value = withContext(Dispatchers.IO) { runCatching { provider.loadAppIcon(context).toBitmap().asImageBitmap() }.getOrNull() }
    }
    Box(Modifier.size(size)) { icon?.let { Image(it, null, Modifier.size(size)) } }
}

internal fun naturalSize(cells: Pair<Int, Int>): Pair<Dp, Dp> = CELL_WIDTH * cells.first to CELL_HEIGHT * cells.second

private val CELL_WIDTH = 80.dp

private val CELL_HEIGHT = 90.dp
