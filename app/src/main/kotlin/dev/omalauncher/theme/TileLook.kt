package dev.omalauncher.theme

import androidx.compose.runtime.Immutable

@Immutable
data class TileLook(
    val glass: Boolean? = null,
    val background: String? = null,
    val opacity: Double? = null,
    val frost: Boolean? = null,
    val border: String? = null,
    val borderWidth: Double? = null,
    val shape: String? = null,
    val corners: Double? = null,
    val padding: Double? = null,
) {
    val isEmpty: Boolean get() = this == NONE

    companion object {
        val NONE = TileLook()

        val GLASS = Setting.Flag("glass", true, "The tile's glass: false draws no backdrop, frost or outline, only the focus frame. A widget has it, an Android widget hasn't, until a look says so.")
        val BACKGROUND = Setting.Color("background", "The glass's color: \"theme\" is the theme's background, like the other tiles.")
        val OPACITY = Setting.Number("opacity", Style.TILE_OPACITY.default, Style.TILE_OPACITY.range, "How much the glass covers the wallpaper: 0 clear, 1 solid; without it widgets.opacity.")
        val FROST = Setting.Flag("frost", false, "The wallpaper behind the tile blurred; without it widgets.frost.")
        val BORDER = Setting.Color("border", "The outline's color: \"theme\" is the theme's border color; without it widgets.border.")
        val BORDER_WIDTH = Setting.Number("border-width", Style.TILE_BORDER_WIDTH.default, Style.TILE_BORDER_WIDTH.range, "How thick the outline is, in dp; without it widgets.border-width.")
        val SHAPE = Setting.Choice("shape", TileShape.Rounded.id, TileShape.entries.map { it.id }, "The tile's outline: rounded, none (nothing is cut, an Android widget keeps the shape it draws), a capsule, a leaf with two sharper corners opposite each other, or a drop with one.")
        val CORNERS = Setting.Number("corners", Style.CORNER_SCALE.default, Style.CORNER_SCALE.range, "The corners as a multiplier, 0 square to 2; without it corners.scale.")
        val PADDING = Setting.Number("padding", 0.0, 0.0..24.0, "Space in dp between the glass's edge and what the tile shows.")

        val ALL: List<Setting<*>> = listOf(GLASS, BACKGROUND, OPACITY, FROST, BORDER, BORDER_WIDTH, SHAPE, CORNERS, PADDING)

        private val KEYS = ALL.map { it.key }

        fun decode(
            table: Map<*, *>,
            where: String,
            problems: MutableList<String>,
        ): TileLook {
            for (k in table.keys) if (k !in KEYS) problems += "$where: look.$k isn't a look's; it takes ${KEYS.joinToString(", ")}"

            fun <T> read(setting: Setting<T>): T? =
                table[setting.key]?.let { v ->
                    try {
                        setting.decode(v)
                    } catch (e: IllegalArgumentException) {
                        problems += "$where: look.${setting.key} ${e.message}; following settings › style"
                        null
                    }
                }
            return TileLook(read(GLASS), read(BACKGROUND), read(OPACITY), read(FROST), read(BORDER), read(BORDER_WIDTH), read(SHAPE), read(CORNERS), read(PADDING))
        }

        fun encode(look: TileLook): Map<String, Any> {
            val out = LinkedHashMap<String, Any>()
            look.glass?.let { out[GLASS.key] = it }
            look.background?.let { out[BACKGROUND.key] = it }
            look.opacity?.let { out[OPACITY.key] = it }
            look.frost?.let { out[FROST.key] = it }
            look.border?.let { out[BORDER.key] = it }
            look.borderWidth?.let { out[BORDER_WIDTH.key] = it }
            look.shape?.let { out[SHAPE.key] = it }
            look.corners?.let { out[CORNERS.key] = it }
            look.padding?.let { out[PADDING.key] = it }
            return out
        }
    }
}
