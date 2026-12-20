package dev.omalauncher.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.unit.dp
import dev.omalauncher.theme.LauncherStyle

/** Material glyphs, Apache 2.0. */
private fun icon(
    name: String,
    path: String,
): ImageVector =
    ImageVector
        .Builder(name, 24.dp, 24.dp, 24f, 24f)
        .addPath(PathParser().parsePathString(path).toNodes(), fill = SolidColor(Color.White))
        .build()

private object SmoothIcons {
    val Gear by lazy {
        icon(
            "gear",
            "M19.14,12.94c0.04,-0.3 0.06,-0.61 0.06,-0.94c0,-0.32 -0.02,-0.64 -0.07,-0.94l2.03,-1.58c0.18,-0.14 0.23,-0.41 " +
                "0.12,-0.61l-1.92,-3.32c-0.12,-0.22 -0.37,-0.29 -0.59,-0.22l-2.39,0.96c-0.5,-0.38 -1.03,-0.7 -1.62,-0.94L14.4,2.81" +
                "c-0.04,-0.24 -0.24,-0.41 -0.48,-0.41h-3.84c-0.24,0 -0.43,0.17 -0.47,0.41L9.25,5.35C8.66,5.59 8.12,5.92 7.63,6.29" +
                "L5.24,5.33c-0.22,-0.08 -0.47,0 -0.59,0.22L2.74,8.87C2.62,9.08 2.66,9.34 2.86,9.48l2.03,1.58C4.84,11.36 4.8,11.69 " +
                "4.8,12s0.02,0.64 0.07,0.94l-2.03,1.58c-0.18,0.14 -0.23,0.41 -0.12,0.61l1.92,3.32c0.12,0.22 0.37,0.29 0.59,0.22" +
                "l2.39,-0.96c0.5,0.38 1.03,0.7 1.62,0.94l0.36,2.54c0.05,0.24 0.24,0.41 0.48,0.41h3.84c0.24,0 0.44,-0.17 0.47,-0.41" +
                "l0.36,-2.54c0.59,-0.24 1.13,-0.56 1.62,-0.94l2.39,0.96c0.22,0.08 0.47,0 0.59,-0.22l1.92,-3.32c0.12,-0.22 0.07,-0.47 " +
                "-0.12,-0.61L19.14,12.94zM12,15.6c-1.98,0 -3.6,-1.62 -3.6,-3.6s1.62,-3.6 3.6,-3.6s3.6,1.62 3.6,3.6S13.98,15.6 12,15.6z",
        )
    }
    val Folder by lazy {
        icon("folder", "M10,4H4c-1.1,0 -1.99,0.9 -1.99,2L2,18c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2V8c0,-1.1 -0.9,-2 -2,-2h-8l-2,-2z")
    }
    val File by lazy {
        icon("file", "M6,2c-1.1,0 -1.99,0.9 -1.99,2L4,20c0,1.1 0.89,2 1.99,2H18c1.1,0 2,-0.9 2,-2V8l-6,-6H6zM13,9V3.5L18.5,9H13z")
    }
    val TextFile by lazy {
        icon(
            "text",
            "M14,2H6c-1.1,0 -1.99,0.9 -1.99,2L4,20c0,1.1 0.89,2 1.99,2H18c1.1,0 2,-0.9 2,-2V8l-6,-6zM16,18H8v-2h8v2z" +
                "M16,14H8v-2h8v2zM13,9V3.5L18.5,9H13z",
        )
    }
    val Image by lazy {
        icon(
            "image",
            "M21,19V5c0,-1.1 -0.9,-2 -2,-2H5c-1.1,0 -2,0.9 -2,2v14c0,1.1 0.9,2 2,2h14c1.1,0 2,-0.9 2,-2z" +
                "M8.5,13.5l2.5,3.01L14.5,12l4.5,6H5l3.5,-4.5z",
        )
    }
    val Attach by lazy {
        icon(
            "attach",
            "M16.5,6v11.5c0,2.21 -1.79,4 -4,4s-4,-1.79 -4,-4V5c0,-1.38 1.12,-2.5 2.5,-2.5s2.5,1.12 2.5,2.5v10.5c0,0.55 -0.45,1 -1,1s-1,-0.45 -1,-1V6H10v9.5c0,1.38 1.12,2.5 2.5,2.5s2.5,-1.12 2.5,-2.5V5c0,-2.21 -1.79,-4 -4,-4S7,2.79 7,5v12.5c0,3.04 2.46,5.5 5.5,5.5s5.5,-2.46 5.5,-5.5V6h-1.5z",
        )
    }
    val X by lazy { icon("x", "M18.901,1.153h3.68l-8.04,9.19L24,22.846h-7.406l-5.8,-7.584l-6.638,7.584H0.474l8.6,-9.83L0,1.154h7.594l5.243,6.932zM17.61,20.644h2.039L6.486,3.24H4.298z") }
    val GitHub by lazy {
        icon(
            "github",
            "M12,0.297c-6.63,0 -12,5.373 -12,12c0,5.303 3.438,9.8 8.205,11.385c0.6,0.113 0.82,-0.258 0.82,-0.577c0,-0.285 -0.01,-1.04 " +
                "-0.015,-2.04c-3.338,0.724 -4.042,-1.61 -4.042,-1.61C4.422,18.07 3.633,17.7 3.633,17.7c-1.087,-0.744 0.084,-0.729 0.084,-0.729" +
                "c1.205,0.084 1.838,1.236 1.838,1.236c1.07,1.835 2.809,1.305 3.495,0.998c0.108,-0.776 0.417,-1.305 0.76,-1.605" +
                "c-2.665,-0.3 -5.466,-1.332 -5.466,-5.93c0,-1.31 0.465,-2.38 1.235,-3.22c-0.135,-0.303 -0.54,-1.523 0.105,-3.176" +
                "c0,0 1.005,-0.322 3.3,1.23c0.96,-0.267 1.98,-0.399 3,-0.405c1.02,0.006 2.04,0.138 3,0.405c2.28,-1.552 3.285,-1.23 3.285,-1.23" +
                "c0.645,1.653 0.24,2.873 0.12,3.176c0.765,0.84 1.23,1.91 1.23,3.22c0,4.61 -2.805,5.625 -5.475,5.92c0.42,0.36 0.81,1.096 0.81,2.22" +
                "c0,1.606 -0.015,2.896 -0.015,3.286c0,0.315 0.21,0.69 0.825,0.57C20.565,22.092 24,17.592 24,12.297c0,-6.627 -5.373,-12 -12,-12z",
        )
    }
    val Plus by lazy { icon("plus", "M19,13h-6v6h-2v-6H5v-2h6V5h2v6h6v2z") }
    val Close by lazy { icon("close", "M19,6.41L17.59,5 12,10.59 6.41,5 5,6.41 10.59,12 5,17.59 6.41,19 12,13.41 17.59,19 19,17.59 13.41,12z") }
    val Refresh by lazy {
        icon(
            "refresh",
            "M17.65,6.35C16.2,4.9 14.21,4 12,4c-4.42,0 -7.99,3.58 -7.99,8s3.57,8 7.99,8c3.73,0 6.84,-2.55 7.73,-6h-2.08" +
                "c-0.82,2.33 -3.04,4 -5.65,4 -3.31,0 -6,-2.69 -6,-6s2.69,-6 6,-6c1.66,0 3.14,0.69 4.22,1.78L13,11h7V4l-2.35,2.35z",
        )
    }
    val More by lazy {
        icon(
            "more",
            "M12,8c1.1,0 2,-0.9 2,-2s-0.9,-2 -2,-2 -2,0.9 -2,2 0.9,2 2,2zM12,10c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 " +
                "-0.9,-2 -2,-2zM12,16c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2z",
        )
    }
    val Search by lazy {
        icon(
            "search",
            "M15.5,14h-0.79l-0.28,-0.27C15.41,12.59 16,11.11 16,9.5 16,5.91 13.09,3 9.5,3S3,5.91 3,9.5 5.91,16 9.5,16" +
                "c1.61,0 3.09,-0.59 4.23,-1.57l0.27,0.28v0.79l5,4.99L20.49,19l-4.99,-5zM9.5,14C7.01,14 5,11.99 5,9.5S7.01,5 " +
                "9.5,5 14,7.01 14,9.5 11.99,14 9.5,14z",
        )
    }

    val Undo by lazy {
        icon(
            "undo",
            "M12.5,8c-2.65,0 -5.05,0.99 -6.9,2.6L2,7v9h9l-3.62,-3.62c1.39,-1.16 3.16,-1.88 5.12,-1.88 3.54,0 6.55,2.31 " +
                "7.6,5.5l2.37,-0.78C21.08,11.03 17.15,8 12.5,8z",
        )
    }
    val Redo by lazy {
        icon(
            "redo",
            "M18.4,10.6C16.55,8.99 14.15,8 11.5,8c-4.65,0 -8.58,3.03 -9.96,7.22L3.9,16c1.05,-3.19 4.05,-5.5 7.6,-5.5 " +
                "1.95,0 3.73,0.72 5.12,1.88L13,16h9V7l-3.6,3.6z",
        )
    }

    val Chevron by lazy { icon("chevron", "M7.41,15.41L12,10.83l4.59,4.58L18,14l-6,-6 -6,6z") }

    val Edit by lazy {
        icon(
            "edit",
            "M3,17.25V21h3.75L17.81,9.94l-3.75,-3.75L3,17.25zM20.71,7.04c0.39,-0.39 0.39,-1.02 " +
                "0,-1.41l-2.34,-2.34c-0.39,-0.39 -1.02,-0.39 -1.41,0l-1.83,1.83 3.75,3.75 1.83,-1.83z",
        )
    }

    val Voice by lazy {
        icon(
            "voice",
            "M3.3,11.2a1.2,1.2 0 0 1 2.4,0V12.8a1.2,1.2 0 0 1 -2.4,0zM7.05,8.2a1.2,1.2 0 0 1 2.4,0V15.8a1.2,1.2 0 " +
                "0 1 -2.4,0zM10.8,4.7a1.2,1.2 0 0 1 2.4,0V19.3a1.2,1.2 0 0 1 -2.4,0zM14.55,8.2a1.2,1.2 0 0 1 " +
                "2.4,0V15.8a1.2,1.2 0 0 1 -2.4,0zM18.3,11.2a1.2,1.2 0 0 1 2.4,0V12.8a1.2,1.2 0 0 1 -2.4,0z",
        )
    }

    val Title by lazy {
        icon("title", "M5,4v3h5.5v12h3V7H19V4z")
    }

    val Palette by lazy {
        icon(
            "palette",
            "M12,3c-4.97,0 -9,4.03 -9,9s4.03,9 9,9c0.83,0 1.5,-0.67 1.5,-1.5c0,-0.39 -0.15,-0.74 -0.39,-1.01 " +
                "-0.23,-0.26 -0.38,-0.61 -0.38,-0.99 0,-0.83 0.67,-1.5 1.5,-1.5H16c2.76,0 5,-2.24 5,-5 0,-4.42 " +
                "-4.03,-8 -9,-8zM6.5,12c-0.83,0 -1.5,-0.67 -1.5,-1.5S5.67,9 6.5,9 8,9.67 8,10.5 7.33,12 " +
                "6.5,12zM9.5,8C8.67,8 8,7.33 8,6.5S8.67,5 9.5,5s1.5,0.67 1.5,1.5S10.33,8 9.5,8zM14.5,8c-0.83,0 " +
                "-1.5,-0.67 -1.5,-1.5S13.67,5 14.5,5s1.5,0.67 1.5,1.5S15.33,8 14.5,8zM17.5,12c-0.83,0 -1.5,-0.67 " +
                "-1.5,-1.5S16.67,9 17.5,9s1.5,0.67 1.5,1.5S18.33,12 17.5,12z",
        )
    }

    val Layers by lazy {
        icon(
            "layers",
            "M11.99,18.54l-7.37,-5.73L3,14.07l9,7 9,-7 -1.63,-1.27 -7.38,5.74zM12,16l7.36,-5.73L21,9 12,2 " +
                "3,9l1.63,1.27L12,16z",
        )
    }

    val Pin by lazy {
        icon(
            "pin",
            "M16,9V4h1c0.55,0 1,-0.45 1,-1s-0.45,-1 -1,-1H7c-0.55,0 -1,0.45 -1,1s0.45,1 1,1h1v5c0,1.66 -1.34,3 " +
                "-3,3v2h5.97v7l1,1 1,-1v-7H19v-2c-1.66,0 -3,-1.34 -3,-3z",
        )
    }

    val Timer by lazy {
        icon(
            "timer",
            "M15,1H9v2h6V1zm-4,13h2V8h-2v6zm8.03,-6.61l1.42,-1.42 -1.42,-1.42 -1.42,1.42C16.07,4.74 14.12,4 " +
                "12,4c-4.97,0 -9,4.03 -9,9s4.03,9 9,9 9,-4.03 9,-9c0,-2.12 -0.74,-4.07 -1.97,-5.61zM12,20c-3.87,0 " +
                "-7,-3.13 -7,-7s3.13,-7 7,-7 7,3.13 7,7 -3.13,7 -7,7z",
        )
    }

    val Eye by lazy {
        icon(
            "eye",
            "M12,4.5C7,4.5 2.73,7.61 1,12c1.73,4.39 6,7.5 11,7.5s9.27,-3.11 11,-7.5c-1.73,-4.39 -6,-7.5 " +
                "-11,-7.5zM12,17c-2.76,0 -5,-2.24 -5,-5s2.24,-5 5,-5 5,2.24 5,5 -2.24,5 -5,5zm0,-8c-1.66,0 -3,1.34 " +
                "-3,3s1.34,3 3,3 3,-1.34 3,-3 -1.34,-3 -3,-3z",
        )
    }

    val Fullscreen by lazy {
        icon("fullscreen", "M7,14H5v5h5v-2H7v-3zm-2,-4h2V7h3V5H5v5zm12,7h-3v2h5v-5h-2v3zM14,5v2h3v3h2V5h-5z")
    }

    val Share by lazy {
        icon(
            "share",
            "M18,16.08c-0.76,0 -1.44,0.3 -1.96,0.77L8.91,12.7c0.05,-0.23 0.09,-0.46 0.09,-0.7s-0.04,-0.47 " +
                "-0.09,-0.7l7.05,-4.11c0.54,0.5 1.25,0.81 2.04,0.81 1.66,0 3,-1.34 3,-3s-1.34,-3 -3,-3 -3,1.34 " +
                "-3,3c0,0.24 0.04,0.47 0.09,0.7L8.04,9.81C7.5,9.31 6.79,9 6,9c-1.66,0 -3,1.34 -3,3s1.34,3 3,3c0.79,0 " +
                "1.5,-0.31 2.04,-0.81l7.12,4.16c-0.05,0.21 -0.08,0.43 -0.08,0.65 0,1.61 1.31,2.92 2.92,2.92 1.61,0 " +
                "2.92,-1.31 2.92,-2.92s-1.31,-2.92 -2.92,-2.92z",
        )
    }

    val Tune by lazy {
        icon("tune", "M3,17v2h6v-2H3zM3,5v2h10V5H3zm10,16v-2h8v-2h-8v-2h-2v6h2zM7,9v2H3v2h4v2h2V9H7zm14,4v-2H11v2h10zm-6,-4h2V7h4V5h-4V3h-2v6z")
    }

    val Pause by lazy {
        icon("pause", "M6,19h4V5H6v14zm8,-14v14h4V5h-4z")
    }

    val Play by lazy {
        icon("play", "M8,5v14l11,-7z")
    }

    val Usage by lazy {
        icon("usage", "M5,9.2h3V19H5zM10.6,5h2.8v14h-2.8zm5.6,8H19v6h-2.8z")
    }

    val Shield by lazy {
        icon(
            "shield",
            "M12,1L3,5v6c0,5.55 3.84,10.74 9,12 5.16,-1.26 9,-6.45 9,-12V5l-9,-4zm0,10.99h7c-0.53,4.12 -3.28,7.79 " +
                "-7,8.94V12H5V6.3l7,-3.12v8.81z",
        )
    }

    val Restart by lazy {
        icon(
            "restart",
            "M12,5V1L7,6l5,5V7c3.31,0 6,2.69 6,6s-2.69,6 -6,6 -6,-2.69 -6,-6H4c0,4.42 3.58,8 8,8s8,-3.58 8,-8 " +
                "-3.58,-8 -8,-8z",
        )
    }

    val Delete by lazy {
        icon("delete", "M6,19c0,1.1 0.9,2 2,2h8c1.1,0 2,-0.9 2,-2V7H6v12zM19,4h-3.5l-1,-1h-5l-1,1H5v2h14V4z")
    }

    val Widget by lazy {
        icon("widget", "M3,13h8V3H3v10zm0,8h8v-6H3v6zm10,0h8V11h-8v10zm0,-18v6h8V3h-8z")
    }

    val App by lazy {
        icon(
            "app",
            "M4,8h4V4H4v4zm6,12h4v-4h-4v4zm-6,0h4v-4H4v4zm0,-6h4v-4H4v4zm6,0h4v-4h-4v4zm6,-10v4h4V4h-4zm-6,4h4V4h-4v4zm6,6h4v-4h-4v4zm0,6h4v-4h-4v4z",
        )
    }

    val Panel by lazy {
        icon("panel", "M3,5v14h18V5H3zm1.5,1.5h15v11h-15v-11z")
    }
}

@Composable
private fun painter(
    smooth: ImageVector,
    pixel: String,
): Painter = if (LauncherStyle.pixelIcons) rememberPixelPainter(pixel) else rememberVectorPainter(smooth)

object Icons {
    val Gear: Painter
        @Composable get() = painter(SmoothIcons.Gear, "gear")

    val Folder: Painter
        @Composable get() = painter(SmoothIcons.Folder, "folder")

    val File: Painter
        @Composable get() = painter(SmoothIcons.File, "file")

    val TextFile: Painter
        @Composable get() = painter(SmoothIcons.TextFile, "text")

    val Image: Painter
        @Composable get() = painter(SmoothIcons.Image, "image")

    val Attach: Painter
        @Composable get() = painter(SmoothIcons.Attach, "attach")

    val X: Painter
        @Composable get() = painter(SmoothIcons.X, "x")

    val GitHub: Painter
        @Composable get() = painter(SmoothIcons.GitHub, "github")

    val Plus: Painter
        @Composable get() = painter(SmoothIcons.Plus, "plus")

    val Close: Painter
        @Composable get() = painter(SmoothIcons.Close, "close")

    val Refresh: Painter
        @Composable get() = painter(SmoothIcons.Refresh, "refresh")

    val More: Painter
        @Composable get() = painter(SmoothIcons.More, "more")

    val Search: Painter
        @Composable get() = painter(SmoothIcons.Search, "search")

    val Undo: Painter
        @Composable get() = painter(SmoothIcons.Undo, "undo")

    val Redo: Painter
        @Composable get() = painter(SmoothIcons.Redo, "redo")

    val Chevron: Painter
        @Composable get() = painter(SmoothIcons.Chevron, "up")

    val Edit: Painter
        @Composable get() = painter(SmoothIcons.Edit, "edit")

    val Voice: Painter
        @Composable get() = painter(SmoothIcons.Voice, "voice")

    val Title: Painter
        @Composable get() = painter(SmoothIcons.Title, "title")

    val Palette: Painter
        @Composable get() = painter(SmoothIcons.Palette, "palette")

    val Layers: Painter
        @Composable get() = painter(SmoothIcons.Layers, "layers")

    val Pin: Painter
        @Composable get() = painter(SmoothIcons.Pin, "pin")

    val Timer: Painter
        @Composable get() = painter(SmoothIcons.Timer, "timer")

    val Eye: Painter
        @Composable get() = painter(SmoothIcons.Eye, "eye")

    val Fullscreen: Painter
        @Composable get() = painter(SmoothIcons.Fullscreen, "fullscreen")

    val Share: Painter
        @Composable get() = painter(SmoothIcons.Share, "share")

    val Tune: Painter
        @Composable get() = painter(SmoothIcons.Tune, "tune")

    val Pause: Painter
        @Composable get() = painter(SmoothIcons.Pause, "pause")

    val Play: Painter
        @Composable get() = painter(SmoothIcons.Play, "play")

    val Usage: Painter
        @Composable get() = painter(SmoothIcons.Usage, "usage")

    val Shield: Painter
        @Composable get() = painter(SmoothIcons.Shield, "shield")

    val Restart: Painter
        @Composable get() = painter(SmoothIcons.Restart, "restart")

    val Delete: Painter
        @Composable get() = painter(SmoothIcons.Delete, "delete")

    val Widget: Painter
        @Composable get() = painter(SmoothIcons.Widget, "widget")

    val App: Painter
        @Composable get() = painter(SmoothIcons.App, "app")

    val Panel: Painter
        @Composable get() = painter(SmoothIcons.Panel, "panel")
}
