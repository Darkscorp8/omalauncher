package dev.omalauncher.widgets.render

internal class BoundedIdentityCache<V : Any>(
    private val maxEntries: Int,
    private val maxBytes: Long,
    private val weight: (V) -> Long,
) {
    private class Key(val value: Any) {
        override fun equals(other: Any?) = other is Key && value === other.value
        override fun hashCode() = System.identityHashCode(value)
    }

    private data class Entry<V>(val value: V, val bytes: Long)

    private val kept = LinkedHashMap<Key, Entry<V>>(16, 0.75f, true)
    private var used = 0L

    init {
        require(maxEntries >= 0 && maxBytes >= 0L)
    }

    @Synchronized
    fun getOrCreate(identity: Any, make: () -> V?): V? {
        val key = Key(identity)
        kept[key]?.let { return it.value }
        val value = make() ?: return null
        val bytes = weight(value).coerceAtLeast(0L)
        if (maxEntries == 0 || bytes > maxBytes) return value
        trim(maxBytes - bytes, maxEntries - 1)
        kept[key] = Entry(value, bytes)
        used += bytes
        return value
    }

    @Synchronized
    fun bytes() = used

    @Synchronized
    fun entries() = kept.size

    @Synchronized
    fun reclaim(targetBytes: Long, aggressive: Boolean = false): Long {
        val before = used
        trim(if (aggressive) 0L else targetBytes.coerceAtLeast(0L), if (aggressive) 0 else maxEntries)
        return before - used
    }

    private fun trim(bytes: Long, entries: Int) {
        val it = kept.entries.iterator()
        while ((used > bytes || kept.size > entries) && it.hasNext()) {
            used -= it.next().value.bytes
            it.remove()
        }
    }
}

internal data class ResolvedTexture<R : Any, S : Any>(val raster: R, val shader: S)

internal class TextureCache<R : Any, S : Any>(
    maxEntries: Int,
    maxBytes: Long,
    weight: (R) -> Long,
    private val shader: (R, Boolean) -> S,
) {
    private class Raster<R : Any, S : Any>(val raster: R) {
        private var native: ResolvedTexture<R, S>? = null
        private var normalized: ResolvedTexture<R, S>? = null

        @Synchronized
        fun resolve(unit: Boolean, make: (R, Boolean) -> S): ResolvedTexture<R, S> {
            val cached = if (unit) normalized else native
            if (cached != null) return cached
            return ResolvedTexture(raster, make(raster, unit)).also {
                if (unit) normalized = it else native = it
            }
        }
    }

    private val rasters = BoundedIdentityCache<Raster<R, S>>(maxEntries, maxBytes) { weight(it.raster) }

    fun resolve(identity: Any, unit: Boolean, make: () -> R?): ResolvedTexture<R, S>? =
        rasters.getOrCreate(identity) { make()?.let { Raster<R, S>(it) } }?.resolve(unit, shader)

    fun bytes() = rasters.bytes()
    fun entries() = rasters.entries()
    fun reclaim(targetBytes: Long, aggressive: Boolean = false) = rasters.reclaim(targetBytes, aggressive)
}
