package dev.omalauncher.wayland

import android.view.PointerIcon

/** Android draws the pointer itself, so a client's cursor image has no Android equivalent and shows as the arrow. */
enum class GuestCursor(
    val shape: Int,
    val pointer: Int,
) {
    HIDDEN(0, PointerIcon.TYPE_NULL),
    DEFAULT(1, PointerIcon.TYPE_ARROW),
    CONTEXT_MENU(2, PointerIcon.TYPE_CONTEXT_MENU),
    HELP(3, PointerIcon.TYPE_HELP),
    POINTER(4, PointerIcon.TYPE_HAND),
    PROGRESS(5, PointerIcon.TYPE_WAIT),
    WAIT(6, PointerIcon.TYPE_WAIT),
    CELL(7, PointerIcon.TYPE_CELL),
    CROSSHAIR(8, PointerIcon.TYPE_CROSSHAIR),
    TEXT(9, PointerIcon.TYPE_TEXT),
    VERTICAL_TEXT(10, PointerIcon.TYPE_VERTICAL_TEXT),
    ALIAS(11, PointerIcon.TYPE_ALIAS),
    COPY(12, PointerIcon.TYPE_COPY),
    MOVE(13, PointerIcon.TYPE_ALL_SCROLL),
    NO_DROP(14, PointerIcon.TYPE_NO_DROP),
    NOT_ALLOWED(15, PointerIcon.TYPE_NO_DROP),
    GRAB(16, PointerIcon.TYPE_GRAB),
    GRABBING(17, PointerIcon.TYPE_GRABBING),
    E_RESIZE(18, PointerIcon.TYPE_HORIZONTAL_DOUBLE_ARROW),
    N_RESIZE(19, PointerIcon.TYPE_VERTICAL_DOUBLE_ARROW),
    NE_RESIZE(20, PointerIcon.TYPE_TOP_RIGHT_DIAGONAL_DOUBLE_ARROW),
    NW_RESIZE(21, PointerIcon.TYPE_TOP_LEFT_DIAGONAL_DOUBLE_ARROW),
    S_RESIZE(22, PointerIcon.TYPE_VERTICAL_DOUBLE_ARROW),
    SE_RESIZE(23, PointerIcon.TYPE_TOP_LEFT_DIAGONAL_DOUBLE_ARROW),
    SW_RESIZE(24, PointerIcon.TYPE_TOP_RIGHT_DIAGONAL_DOUBLE_ARROW),
    W_RESIZE(25, PointerIcon.TYPE_HORIZONTAL_DOUBLE_ARROW),
    EW_RESIZE(26, PointerIcon.TYPE_HORIZONTAL_DOUBLE_ARROW),
    NS_RESIZE(27, PointerIcon.TYPE_VERTICAL_DOUBLE_ARROW),
    NESW_RESIZE(28, PointerIcon.TYPE_TOP_RIGHT_DIAGONAL_DOUBLE_ARROW),
    NWSE_RESIZE(29, PointerIcon.TYPE_TOP_LEFT_DIAGONAL_DOUBLE_ARROW),
    COL_RESIZE(30, PointerIcon.TYPE_HORIZONTAL_DOUBLE_ARROW),
    ROW_RESIZE(31, PointerIcon.TYPE_VERTICAL_DOUBLE_ARROW),
    ALL_SCROLL(32, PointerIcon.TYPE_ALL_SCROLL),
    ZOOM_IN(33, PointerIcon.TYPE_ZOOM_IN),
    ZOOM_OUT(34, PointerIcon.TYPE_ZOOM_OUT),
    ;

    companion object {
        fun ofShape(shape: Int): GuestCursor = entries.firstOrNull { it.shape == shape && it != HIDDEN } ?: DEFAULT
    }
}

class CursorShapeManager(
    client: Client,
    id: Int,
    version: Int,
) : Resource(client, id, version) {
    override val iface = "wp_cursor_shape_manager_v1"

    override fun request(
        opcode: Int,
        args: Args,
    ) {
        when (opcode) {
            0 -> destroy()
            1 -> {
                client.register(CursorShapeDevice(client, args.newId(), version))
                args.obj()
            }
        }
    }
}

class CursorShapeDevice(
    client: Client,
    id: Int,
    version: Int,
) : Resource(client, id, version) {
    override val iface = "wp_cursor_shape_device_v1"

    override fun request(
        opcode: Int,
        args: Args,
    ) {
        when (opcode) {
            0 -> destroy()
            1 -> {
                args.uint()
                val shape = args.uint()
                client.server.postInput { setCursor(client, GuestCursor.ofShape(shape)) }
            }
        }
    }
}
