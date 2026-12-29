package dev.omalauncher.wayland

/**
 * An Android surface has a few buffers that take turns, so the one a frame draws into shows the window as it was a
 * frame or two ago. Android may free a buffer and put a new, empty one at the same address.
 */
internal class BufferDamage {
    private val ids = LongArray(SIZE)
    private val canaries = LongArray(SIZE)

    private val pending = Array(SIZE) { DamageRegion() }

    private val used = LongArray(SIZE)
    private var clock = 0L

    fun repaint(
        id: Long,
        canary: Long,
        dirty: DamageRegion,
        width: Int,
        height: Int,
    ) {
        var at = -1
        for (i in 0 until SIZE) {
            if (used[i] == 0L) continue
            pending[i].add(dirty)
            if (ids[i] == id) at = i
        }
        if (at >= 0 && canaries[at] == canary) {
            dirty.copyFrom(pending[at])
        } else {
            if (at < 0) at = (0 until SIZE).minBy { used[it] }
            ids[at] = id
            dirty.reset(0, 0, width, height)
        }
        pending[at].clear()
        used[at] = ++clock
    }

    fun drawn(
        id: Long,
        canary: Long,
    ) {
        for (i in 0 until SIZE) if (used[i] != 0L && ids[i] == id) canaries[i] = canary
    }

    private companion object {
        /** Android usually gives a surface three buffers, so eight slots also hold the buffers it replaces. */
        const val SIZE = 8
    }
}
