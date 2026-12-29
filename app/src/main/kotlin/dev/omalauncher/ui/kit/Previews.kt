package dev.omalauncher.ui.kit

import android.util.Log
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.omalauncher.apps.initials
import dev.omalauncher.graphics.Thumbnails
import dev.omalauncher.theme.LauncherStyle
import dev.omalauncher.theme.OmarchyTheme
import dev.omalauncher.theme.Palette
import dev.omalauncher.theme.TileLook
import dev.omalauncher.theme.hexColor
import dev.omalauncher.ui.EdgeGap
import dev.omalauncher.ui.HomeGap
import dev.omalauncher.ui.LocalTileLook
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.frame
import dev.omalauncher.ui.home.IconBadge
import dev.omalauncher.ui.menuLongPresses
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun ScreenPreview(
    opacity: Double?,
    content: @Composable ColumnScope.() -> Unit,
) {
    CompositionLocalProvider(LocalTileLook provides TileLook(opacity = opacity)) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(LauncherStyle.shape(12.dp))
                .background(Palette.surface)
                .padding(EdgeGap),
            verticalArrangement = Arrangement.spacedBy(HomeGap),
            content = content,
        )
    }
}

@Composable
internal fun PreviewIcon(
    label: String,
    icon: ImageBitmap?,
    size: Dp,
    strip: Boolean = false,
) {
    val mono = LauncherStyle.monochromeIcons
    when {
        LauncherStyle.bareAppIcons && (mono || icon == null) ->
            IconBadge(size) {
                if (icon != null) {
                    Image(icon, null, Modifier.size(size * 0.75f), colorFilter = ColorFilter.tint(Palette.accent))
                } else {
                    BasicText(initials(label), style = Mono.copy(color = Palette.accent, fontSize = TextSize.Body))
                }
            }
        icon != null -> Image(icon, null, Modifier.size(size * if (mono && strip) 0.85f else 1f), colorFilter = if (mono) ColorFilter.tint(Palette.accent) else null)
        else -> BasicText(initials(label), style = Mono.copy(color = Palette.accent, fontSize = TextSize.Large))
    }
}

@Composable
internal fun TerminalSample(
    family: FontFamily?,
    emPx: Float,
    padPx: Int,
) {
    val density = LocalDensity.current
    val style =
        TextStyle(
            fontFamily = family ?: FontFamily.Monospace,
            fontSize = with(density) { emPx.toSp() },
            color = Palette.foreground,
            fontFeatureSettings = "liga 0, calt 0",
        )
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .frame(2.dp, Palette.border, Palette.background, radius = 12.dp)
            .padding(with(density) { padPx.toDp() }),
    ) {
        val cell = remember(style) { measurer.measure("0".repeat(100), style).size.width / 100f }
        val columns = (constraints.maxWidth / cell).toInt().coerceAtLeast(1)
        val palette = Palette.current
        BasicText(remember(columns, palette) { terminalText(columns) }, style = style, softWrap = false)
    }
}

@Composable
internal fun PickTile(
    selected: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier
            .graphicsLayer { alpha = if (selected) 1f else 0.35f }
            .frame(2.dp, if (selected) Palette.accent else Palette.border, Palette.background, radius = 12.dp)
            .clickable(onClick = onClick),
        content = content,
    )
}

@Composable
internal fun ThemeCard(
    theme: OmarchyTheme,
    selected: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val bg = theme.colors["background"].toColor()
    Column(
        modifier
            .frame(2.dp, if (selected) Palette.accent else Palette.border, bg, radius = 12.dp)
            .clickable(onClick = onClick),
    ) {
        key(theme) {
            val preview by produceState<File?>(null) {
                value = withContext(Dispatchers.IO) {
                    runCatching { theme.preview }
                        .onFailure { Log.w("themes", "no preview for ${theme.name}", it) }
                        .getOrNull()
                }
            }
            Thumbnail(preview, selected = false, modifier = Modifier.fillMaxWidth().aspectRatio(16f / 10f), onClick = null)
        }
        Row(Modifier.padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
            BasicText(theme.title, Modifier.weight(1f), style = Mono.copy(color = theme.colors["foreground"].toColor(), fontSize = TextSize.Small), maxLines = 1)
            for (key in listOf("accent", "red", "green", "yellow")) {
                Box(Modifier.padding(start = 2.dp).size(8.dp).background(theme.colors[key].toColor()))
            }
        }
    }
}

@Composable
internal fun Thumbnail(
    file: File?,
    selected: Boolean,
    modifier: Modifier,
    onClick: (() -> Unit)?,
    onLongClick: (() -> Unit)? = null,
) {
    val haptics = LocalHapticFeedback.current
    Box(
        modifier
            .frame(2.dp, if (selected) Palette.accent else Color.Transparent, Palette.surface, radius = 12.dp)
            .then(
                if (onClick == null) {
                    Modifier
                } else {
                    Modifier.then(onLongClick?.let { Modifier.menuLongPresses(it) } ?: Modifier).combinedClickable(
                        onClick = onClick,
                        onLongClick =
                            onLongClick?.let {
                                {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    it()
                                }
                            },
                    )
                },
            ),
    ) {
        if (file != null) FileImage(file, Modifier.fillMaxSize())
    }
}

@Composable
internal fun FileImage(
    file: File,
    modifier: Modifier,
    scale: ContentScale = ContentScale.Crop,
) {
    key(file) {
        val image by produceState(Thumbnails.cached(file.path, 480)) {
            value = withContext(Dispatchers.IO) { Thumbnails.load(file.path, file, 480) }
        }
        image?.let { Image(it, null, modifier, contentScale = scale) }
    }
}

@Composable
internal fun FullScreenDialog(
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Palette.background)
                .systemBarsPadding()
                .clickable(remember { MutableInteractionSource() }, null, onClick = onDismiss),
        ) {
            content()
        }
    }
}

private class TerminalRun(
    val text: String,
    val color: String? = null,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val background: String? = null,
)

private val TERMINAL_PROMPT = listOf(TerminalRun("~", "green"), TerminalRun(" "), TerminalRun("❯", "blue"), TerminalRun(" "))

private val TERMINAL_SAMPLE =
    listOf(
        TERMINAL_PROMPT + TerminalRun("ls"),
        listOf(TerminalRun("Documents", "blue", bold = true), TerminalRun("  "), TerminalRun("Projects", "blue", bold = true), TerminalRun("  notes.md  "), TerminalRun("run.sh", "green")),
        TERMINAL_PROMPT + TerminalRun("cat greet.py"),
        listOf(TerminalRun("def", "magenta"), TerminalRun(" "), TerminalRun("greet", "blue"), TerminalRun("(name):  "), TerminalRun("# 0O 1lI {} [] <=", "color8")),
        listOf(TerminalRun("    "), TerminalRun("\"\"\"Say hi, nicely.\"\"\"", "green", italic = true)),
        listOf(TerminalRun("    "), TerminalRun("return", "magenta"), TerminalRun(" "), TerminalRun("f\"hi {name}\"", "green")),
        TERMINAL_PROMPT + TerminalRun("git status -s"),
        listOf(TerminalRun(" M", "red"), TerminalRun(" "), TerminalRun("greet.py", "cyan"), TerminalRun("  "), TerminalRun("??", "yellow"), TerminalRun(" "), TerminalRun("todo.txt", "cyan")),
        TERMINAL_PROMPT + TerminalRun(" ", "background", background = "cursor"),
    )

private fun terminalText(columns: Int) =
    buildAnnotatedString {
        TERMINAL_SAMPLE.forEachIndexed { i, line ->
            if (i > 0) append('\n')
            var column = 0
            for (run in line) {
                val style =
                    SpanStyle(
                        color = run.color?.let(Palette::named) ?: Color.Unspecified,
                        fontWeight = if (run.bold) FontWeight.Bold else null,
                        fontStyle = if (run.italic) FontStyle.Italic else null,
                        background = run.background?.let(Palette::named) ?: Color.Unspecified,
                    )
                withStyle(style) {
                    for (c in run.text) {
                        if (column == columns) {
                            append('\n')
                            column = 0
                        }
                        append(c)
                        column++
                    }
                }
            }
        }
    }

private fun String?.toColor(): Color = hexColor(this) ?: Color.Gray
