package dev.omalauncher.widgets.runtime

internal class MediaArtwork<K : Any, B : Any>(
    private val usable: (B) -> Boolean = { true },
    private val samePixels: (B, B) -> Boolean,
) {
    internal data class Published<K, B>(val key: K, val source: String, val bitmap: B)

    @Volatile
    private var current: Published<K, B>? = null
    private var serial = 0

    fun image(source: String): B? = current?.takeIf { it.source == source && usable(it.bitmap) }?.bitmap

    @Synchronized
    fun publish(key: K?, bitmap: B?): Published<K, B>? {
        if (key == null || bitmap == null || !usable(bitmap)) {
            current = null
            return null
        }
        val old = current
        if (old != null && old.key == key && usable(old.bitmap) &&
            (old.bitmap === bitmap || runCatching { samePixels(old.bitmap, bitmap) }.getOrDefault(false))
        ) {
            return old
        }
        return Published(key, "media:art:${++serial}", bitmap).also { current = it }
    }

    @Synchronized
    fun invalidateUnless(keep: (K) -> Boolean) {
        if (current?.key?.let(keep) != true) current = null
    }
}
