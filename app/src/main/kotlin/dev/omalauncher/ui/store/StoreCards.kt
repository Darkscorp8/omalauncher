package dev.omalauncher.ui.store

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import dev.omalauncher.R
import dev.omalauncher.widgets.Market
import dev.omalauncher.widgets.MarketSource
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.market.CatalogEntry
import java.util.Locale
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.kit.BadgeTone
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.Frame
import dev.omalauncher.ui.kit.FrameFill
import dev.omalauncher.ui.kit.FrameLine
import dev.omalauncher.ui.kit.Group
import dev.omalauncher.ui.kit.StatusBadge
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp

private val CardIconSize = 32.dp

@Composable
internal fun rememberPreview(
    market: Market,
    e: CatalogEntry,
    theme: String?,
): ImageBitmap? {
    val preview by produceState<ImageBitmap?>(null, e.previewFor(theme)) { value = market.preview(e, theme) }
    return preview
}

@Composable
private fun rememberIcon(
    market: Market,
    e: CatalogEntry,
    size: Dp,
): ImageBitmap? {
    val px = with(LocalDensity.current) { size.roundToPx() }
    val accent = Palette.accent.toArgb()
    val icon by produceState<ImageBitmap?>(null, e.icon, e.iconFile, px, accent) { value = market.icon(e, px, accent) }
    return icon
}

@Composable
private fun rememberCardPreview(
    market: Market,
    e: CatalogEntry,
    theme: String?,
    portrait: Float? = null,
    width: Dp = CardPreviewWidth,
): ImageBitmap? {
    val density = LocalDensity.current
    val w = with(density) { width.roundToPx() }
    val (h, top) =
        when {
            portrait != null -> (w * portrait).toInt() to portrait
            else -> with(density) { CardPreviewHeight.roundToPx() } to (if (market.kind == OwlKind.Widget) null else CardPreviewHeight / CardPreviewMinWidth)
        }
    val preview by produceState<ImageBitmap?>(null, e.previewFor(theme), w, h) { value = market.thumbnail(e, theme, w, h, top) }
    return preview
}

private val CardPreviewHeight = 104.dp

private val CardPreviewMinWidth = 150.dp - 16.dp

private val CardPreviewWidth = 150.dp * 2 + 8.dp - 16.dp

@Composable
internal fun Card(
    market: Market,
    e: CatalogEntry,
    theme: String?,
    linux: Boolean,
    stars: Double?,
    selected: Boolean,
    onOpen: () -> Unit,
) {
    val preview = rememberCardPreview(market, e, theme)
    CardFrame(selected, onOpen) {
        Box(Modifier.fillMaxWidth().height(CardPreviewHeight), contentAlignment = Alignment.Center) {
            if (preview != null && market.kind != OwlKind.Widget) {
                Image(preview, null, Modifier.fillMaxSize(), alignment = Alignment.TopCenter, contentScale = ContentScale.FillWidth)
            } else if (preview != null) {
                Image(preview, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            } else {
                Frame(Modifier.fillMaxSize(), line = FrameLine.None, fill = FrameFill.Surface, radius = 0.dp) {
                    Text(e.name, Modifier.align(Alignment.Center), tone = TextTone.Muted, size = TextSize.Small, verbatim = true)
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            EntryIcon(market, e, CardIconSize)
            CardLabel(market, e, linux, stars, Modifier.weight(1f))
        }
    }
}

@Composable
private fun CardFrame(
    selected: Boolean,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier.fillMaxWidth(),
    padding: Dp = 8.dp,
    gap: Dp = 4.dp,
    content: @Composable ColumnScope.() -> Unit,
) = Box(modifier) {
    Group(card = true, cardPadding = padding, selected = selected, onClick = onOpen) {
        Column(verticalArrangement = Arrangement.spacedBy(gap), content = content)
    }
}

@Composable
internal fun EntryIcon(
    market: Market,
    e: CatalogEntry,
    size: Dp,
) {
    if (e.icon == null && e.iconFile == null) return
    val icon = rememberIcon(market, e, size)
    Box(Modifier.size(size)) { icon?.let { Image(it, null, Modifier.fillMaxSize()) } }
}

@Composable
private fun ScreenTop(
    preview: ImageBitmap?,
    name: String,
    top: Float,
) = Frame(Modifier.fillMaxWidth().aspectRatio(1 / top), line = FrameLine.None, fill = FrameFill.Surface, radius = 8.dp) {
    preview?.let { Image(it, null, Modifier.fillMaxSize(), alignment = Alignment.TopCenter, contentScale = ContentScale.FillWidth) }
        ?: Text(name, Modifier.align(Alignment.Center), tone = TextTone.Muted, size = TextSize.Small, verbatim = true)
}

@Composable
private fun CardLabel(
    market: Market,
    e: CatalogEntry,
    linux: Boolean,
    stars: Double?,
    modifier: Modifier = Modifier,
    shape: Boolean = true,
    description: String? = null,
) {
    val (status, tone) = cardStatus(market, e, linux, shape)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(e.name, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis, verbatim = true)
            if (e.new) NewBadge()
        }
        description?.let { Text(it, size = TextSize.Small, maxLines = 2, overflow = TextOverflow.Ellipsis, verbatim = true) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(status, Modifier.weight(1f), tone = tone, size = TextSize.Small, maxLines = 1, overflow = TextOverflow.Ellipsis, verbatim = true)
            stars?.let { stars ->
                val label = stringResource(R.string.store_ai_stars, starsText(stars))
                Text(
                    "${starsText(stars)} ★",
                    Modifier.clearAndSetSemantics { contentDescription = label },
                    tone = TextTone.Muted,
                    size = TextSize.Small,
                    maxLines = 1,
                )
            }
        }
    }
}

internal fun sourceText(e: CatalogEntry) = e.source?.let { " · ${MarketSource(it).host}" }.orEmpty()

internal fun starsText(stars: Double) = String.format(Locale.getDefault(), "%.1f", stars)

@Composable
private fun cardStatus(
    market: Market,
    e: CatalogEntry,
    linux: Boolean,
    shape: Boolean = true,
): Pair<String, TextTone> {
    val busy = market.busy[e.key]
    return when {
        busy != null -> stringResource(busy) to TextTone.Accent
        market.hasUpdate(e) -> stringResource(R.string.store_update_available) to TextTone.Accent
        market.installedVersion(e) != null -> stringResource(R.string.store_installed) to TextTone.Positive
        !e.supported -> stringResource(R.string.store_needs_newer) to TextTone.Danger
        !linux && e.needsLinux -> stringResource(R.string.store_needs_linux) to TextTone.Muted
        else -> "${category(e)}${if (shape) shapeText(market, e) else pagesText(e)}${sourceText(e)}" to TextTone.Muted
    }
}

@Composable
internal fun FullScreenCard(
    market: Market,
    e: CatalogEntry,
    theme: String?,
    linux: Boolean,
    stars: Double?,
    selected: Boolean,
    onOpen: () -> Unit,
) {
    val preview = rememberCardPreview(market, e, theme, portrait = FullScreenPreviewTop)
    CardFrame(selected, onOpen) {
        ScreenTop(preview, e.name, FullScreenPreviewTop)
        CardLabel(market, e, linux, stars, shape = false)
    }
}

private const val FullScreenPreviewTop = 2f

private val FeaturedWidth = 168.dp

private const val FeaturedTop = 1.7f

internal val AppRowMinWidth = 320.dp

private val AppRowIconSize = 56.dp

@Composable
internal fun FeaturedCard(
    market: Market,
    e: CatalogEntry,
    theme: String?,
    linux: Boolean,
    stars: Double?,
    selected: Boolean,
    onOpen: () -> Unit,
) {
    val preview = rememberCardPreview(market, e, theme, portrait = FeaturedTop, width = FeaturedWidth)
    CardFrame(selected, onOpen, Modifier.width(FeaturedWidth), padding = 6.dp, gap = 6.dp) {
        ScreenTop(preview, e.name, FeaturedTop)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            EntryIcon(market, e, CardIconSize)
            CardLabel(market, e, linux, stars, Modifier.weight(1f), shape = false)
        }
    }
}

@Composable
internal fun AppRow(
    market: Market,
    e: CatalogEntry,
    linux: Boolean,
    stars: Double?,
    selected: Boolean,
    onOpen: () -> Unit,
    onOpenApp: (String) -> Unit,
) = Group(card = true, cardPadding = 10.dp, selected = selected, onClick = onOpen) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        EntryIcon(market, e, AppRowIconSize)
        CardLabel(market, e, linux, stars, Modifier.weight(1f), shape = false, description = e.description)
        val installed = market.installedVersion(e)
        if (installed != null && market.busy[e.key] == null && !market.hasUpdate(e) && (linux || !e.needsLinux)) {
            Button(stringResource(R.string.store_open), { onOpenApp(installed.file) }, variant = ButtonVariant.Primary)
        }
    }
}

@Composable
internal fun NewBadge() = StatusBadge(stringResource(R.string.store_badge_new), tone = BadgeTone.Accent, outlined = true)
