package dev.omalauncher.widgets.render

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal data class FrostPixels(val width: Int, val height: Int, val pixels: IntArray) {
    init {
        require(width > 0 && height > 0 && width.toLong() * height == pixels.size.toLong())
    }

    val bytes: Long get() = pixels.size.toLong() * 4L
}

internal data class FrostValue<V : Any>(val value: V, val bytes: Long)

private class RasterMemo<K : Any, V : Any>(
    private val maxEntries: Int,
    private val maxBytes: Long,
    private val generation: AtomicLong,
    private val discard: (V) -> Unit = {},
) {
    data class Borrow<V>(val value: V, val shared: Boolean)
    private class Slot(val mutex: Mutex = Mutex(), var users: Int = 0)

    private val lock = Any()
    private val entries = LinkedHashMap<K, FrostValue<V>>(16, 0.75f, true)
    private val slots = HashMap<K, Slot>()
    private var bytes = 0L

    suspend fun get(key: K, epoch: Long, make: suspend () -> FrostValue<V>?): Borrow<V>? {
        val slot = synchronized(lock) { slots.getOrPut(key) { Slot() }.also { it.users++ } }
        return try {
            slot.mutex.withLock {
                synchronized(lock) { entries[key]?.let { return@withLock Borrow(it.value, true) } }
                val made = make() ?: return@withLock null
                var delivered = false
                try {
                    currentCoroutineContext().ensureActive()
                    val shared = synchronized(lock) {
                        if (generation.get() != epoch || made.bytes <= 0 || made.bytes > maxBytes) false
                        else {
                            entries[key] = made
                            bytes += made.bytes
                            while (entries.size > maxEntries || bytes > maxBytes) bytes -= entries.remove(entries.keys.first())!!.bytes
                            true
                        }
                    }
                    delivered = true
                    Borrow(made.value, shared)
                } finally {
                    if (!delivered) discard(made.value)
                }
            }
        } finally {
            synchronized(lock) {
                if (--slot.users == 0) slots.remove(key)
            }
        }
    }

    fun bytes(): Long = synchronized(lock) { bytes }

    fun entries(): Int = synchronized(lock) { entries.size }

    fun clear(): Long = synchronized(lock) {
        val before = bytes
        entries.clear()
        bytes = 0L
        before
    }
}

internal class FrostRasters<K : Any, V : Any>(
    private val decode: (K) -> FrostPixels?,
    private val make: (FrostPixels, Int) -> FrostValue<V>?,
    discard: (V) -> Unit = {},
    baseEntries: Int = 8,
    baseBytes: Long = 8L * 1024 * 1024,
    variantEntries: Int = 48,
    variantBytes: Long = 24L * 1024 * 1024,
    maxWorkers: Int = 2,
) {
    private val generation = AtomicLong()
    private val bases = RasterMemo<K, FrostPixels>(baseEntries, baseBytes, generation)
    private val variants = RasterMemo<Pair<K, Int>, V>(variantEntries, variantBytes, generation, discard)
    private val permits = Semaphore(maxWorkers)

    init {
        require(baseEntries > 0 && baseBytes > 0 && variantEntries > 0 && variantBytes > 0)
    }

    suspend fun get(key: K, radius: Int): V? {
        val epoch = generation.get()
        return variants.get(key to radius, epoch) {
            permits.withPermit {
                currentCoroutineContext().ensureActive()
                val base = bases.get(key, epoch) { decode(key)?.let { FrostValue(it, it.bytes) } } ?: return@withPermit null
                val pixels = if (base.shared) base.value.copy(pixels = base.value.pixels.copyOf()) else base.value
                make(pixels, radius)
            }
        }?.value
    }

    fun bytes(): Long = bases.bytes() + variants.bytes()

    fun entries(): Int = bases.entries() + variants.entries()

    fun trim(): Long {
        generation.incrementAndGet()
        return bases.clear() + variants.clear()
    }
}

internal fun frostTarget(width: Int, height: Int, side: Int): Pair<Int, Int>? {
    if (width <= 0 || height <= 0 || side < 0) return null
    val factor = side.toFloat() / min(width, height)
    val w = max(1, (width * factor).roundToInt())
    val h = max(1, (height * factor).roundToInt())
    return (w to h).takeIf { w.toLong() * h <= Int.MAX_VALUE }
}

internal fun blurFrostPixels(
    px: IntArray,
    w: Int,
    h: Int,
    radius: Int,
) {
    val tmp = IntArray(w * h)
    repeat(3) {
        box(px, tmp, w, h, radius, 1, w)
        box(tmp, px, h, w, radius, w, 1)
    }
}

private fun box(
    src: IntArray,
    dst: IntArray,
    len: Int,
    lines: Int,
    r: Int,
    step: Int,
    stride: Int,
) {
    val n = 2 * r + 1
    for (line in 0 until lines) {
        val base = line * stride
        var a = 0
        var red = 0
        var g = 0
        var b = 0
        for (i in -r..r) {
            val c = src[base + i.coerceIn(0, len - 1) * step]
            a += c ushr 24
            red += (c shr 16) and 0xFF
            g += (c shr 8) and 0xFF
            b += c and 0xFF
        }
        for (i in 0 until len) {
            dst[base + i * step] = ((a / n) shl 24) or ((red / n) shl 16) or ((g / n) shl 8) or (b / n)
            val out = src[base + (i - r).coerceIn(0, len - 1) * step]
            val inn = src[base + (i + r + 1).coerceIn(0, len - 1) * step]
            a += (inn ushr 24) - (out ushr 24)
            red += ((inn shr 16) and 0xFF) - ((out shr 16) and 0xFF)
            g += ((inn shr 8) and 0xFF) - ((out shr 8) and 0xFF)
            b += (inn and 0xFF) - (out and 0xFF)
        }
    }
}
