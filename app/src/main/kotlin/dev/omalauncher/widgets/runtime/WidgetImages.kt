package dev.omalauncher.widgets.runtime

import android.os.ParcelFileDescriptor
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntSize
import dev.omalauncher.graphics.ChangedImageSource
import dev.omalauncher.graphics.Dimensions
import dev.omalauncher.graphics.ImageFileSource
import dev.omalauncher.graphics.imageFileRevision
import dev.omalauncher.graphics.decodeAt
import dev.omalauncher.graphics.imageDimensions
import dev.omalauncher.system.AdmissionRefused
import dev.omalauncher.system.WorkPriority
import dev.omalauncher.system.readUpTo
import dev.omalauncher.widgets.lang.Program
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

internal class WidgetImages(
    private val program: Program,
    private val services: Services,
    private val report: (String) -> Unit,
    private val retract: (String) -> Unit = {},
    private val decoded: DecodedImages<WidgetImage.Raster>,
    private val priority: () -> WorkPriority,
    private val imageDecoder: ImageDecodeCoordinator? = null,
    private val ownerId: String = "",
    private val pickedFile: (String) -> File? = { null },
) {
    var scope: CoroutineScope? = null

    private val version = mutableIntStateOf(0)

    private val assetIdentities = ConcurrentHashMap<String, Pair<ByteArray, String>>()

    private val requests = HashSet<String>()

    private val wanted = HashMap<String, IntSize>()

    private val loaded = HashMap<String, Loaded>()

    private val used = HashMap<String, Long>()

    private val shown = HashMap<String, Int>()

    private val waiting = LinkedHashSet<String>()

    private val demands = ImageDemandGate(maxPending = MAX_IMAGES + MAX_VECTORS, maxFailures = MAX_IMAGES + MAX_VECTORS)

    @Volatile private var closed = false

    private var reportedFull = false

    private var checked = 0L

    private class Loaded(
        val metadata: ImageMetadata?,
        val sample: Int,
        val key: String?,
        val vector: WidgetImage.Vector?,
        val target: IntSize,
    ) {
        val identity get() = metadata?.identity
    }

    private class Source(
        val identity: String,
        val file: ImageFileSource?,
        val bytes: ByteArray?,
    )

    fun show(src: String) {
        val n = (shown[src] ?: 0) + 1
        shown[src] = n
        if (n == 1) loaded[src]?.key?.let(decoded::hold)
    }

    fun hide(src: String) {
        val n = (shown[src] ?: 1) - 1
        if (n > 0) {
            shown[src] = n
            return
        }
        shown.remove(src)
        loaded[src]?.key?.let { decoded.release(it, obsolete = false) }
        waiting.remove(src)
        dropUntracked(src)
        if (waiting.isEmpty()) return
        scope?.launch {
            delay(UNUSED_MS)
            for (w in waiting.toList()) {
                if (w !in shown || w in requests) {
                    waiting.remove(w)
                    dropUntracked(w)
                } else {
                    load(w, recheck = true)
                }
            }
        }
    }

    fun image(
        src: String,
        want: IntSize,
    ): WidgetImage? {
        if (src.isEmpty()) return null
        if (src.startsWith("app:")) return services.appIcon(src.removePrefix("app:"))?.let { WidgetImage.Raster(it) }
        if (src.startsWith("icon:")) return services.launcherIcon(src.removePrefix("icon:"))?.let { WidgetImage.Raster(it) }
        if (src.startsWith("mask:")) return services.launcherMask(src.removePrefix("mask:"))?.let { WidgetImage.Raster(it) }
        if (src.startsWith("pixel:")) return services.pixelIcon(src.removePrefix("pixel:"))?.let { WidgetImage.Pixels(it) }
        if (src.startsWith("media:") || src.startsWith("notif:")) {
            val art = services.androidImage(src) ?: return null
            if (src.startsWith("media:")) {
                mediaArt?.takeIf { it.first === art }?.let { return it.second }
                return WidgetImage.Raster(art.asImageBitmap()).also { mediaArt = art to it }
            }
            return WidgetImage.Raster(art.asImageBitmap())
        }
        version.intValue
        used[src] = android.os.SystemClock.uptimeMillis()
        val need = ImageSizing.needed(src, want)
        wanted[src] = need
        val current = loaded[src]
        val raster = current?.key?.let { decoded.peek(it)?.value }
        if (src !in requests || !ImageSizing.covers(current?.target, need) || current?.key != null && raster == null) {
            load(src)
            dropUntracked(src)
        }
        return current?.vector ?: raster
    }

    private fun dropUntracked(src: String) {
        if (src !in requests && src !in waiting && !demands.pending(src)) {
            wanted.remove(src)
            used.remove(src)
        }
    }

    private fun makeRoom(src: String): Boolean {
        val vector = isVector(src)
        val kept = requests.filter { isVector(it) == vector }
        if (kept.size < if (vector) MAX_VECTORS else MAX_IMAGES) return true
        val now = android.os.SystemClock.uptimeMillis()
        if (used.size > 4 * MAX_VECTORS) used.keys.retainAll(requests + shown.keys)
        val unused = kept.filter { it !in shown && !demands.pending(it) && now - (used[it] ?: 0L) >= UNUSED_MS }.minByOrNull { used[it] ?: 0L }
        if (unused != null) {
            forget { it == unused }
            return true
        }
        if (!reportedFull) {
            reportedFull = true
            report("more than ${if (vector) MAX_VECTORS else MAX_IMAGES} ${if (vector) "SVGs" else "images"} on show at once: the rest aren't drawn")
        }
        return false
    }

    private fun isVector(src: String) = loaded[src]?.let { it.identity != null && it.key == null } ?: src.substringBefore('?').endsWith(".svg", ignoreCase = true)

    private fun forget(which: (String) -> Boolean) {
        val gone = requests.filter(which)
        requests.removeAll(gone.toSet())
        for (src in gone) {
            demands.forget(src)
            loaded.remove(src)
            wanted.remove(src)
            used.remove(src)
        }
    }

    private var mediaArt: Pair<android.graphics.Bitmap, WidgetImage.Raster>? = null

    private fun load(src: String, recheck: Boolean = false) {
        val scope = scope ?: return
        if (closed) return
        val ticket = demands.begin(src, android.os.SystemClock.uptimeMillis(), recheck) ?: return
        val job = scope.launch {
            if (closed) return@launch
            if (src !in requests) {
                if (!makeRoom(src)) {
                    if (src in shown && waiting.size < MAX_IMAGES + MAX_VECTORS) waiting.add(src)
                    demands.complete(ticket, succeeded = false, needsLarger = false, trackFailure = true, now = android.os.SystemClock.uptimeMillis())
                    dropUntracked(src)
                    return@launch
                }
                waiting.remove(src)
                requests.add(src)
            }
            val succeeded = loadNow(src)
            val need = wanted[src]
            val again = demands.complete(
                ticket,
                succeeded = succeeded,
                needsLarger = need != null && !ImageSizing.covers(loaded[src]?.target, need),
                trackFailure = true,
                now = android.os.SystemClock.uptimeMillis(),
            )
            dropUntracked(src)
            if (again) load(src)
        }
        job.invokeOnCompletion { demands.finish(ticket) }
    }

    private suspend fun loadNow(src: String): Boolean {
        val need = wanted[src] ?: return true
        val before = loaded[src]
        if (
            src.startsWith("https://") && before?.identity != null && ImageSizing.covers(before.target, need) &&
            (before.vector != null || before.key?.let { decoded.peek(it)?.value } != null)
        ) return true
        val prio = priority()
        val (source, metadata) = withContext(Dispatchers.IO) {
            runCatching {
                val source = locate(src) ?: return@runCatching null
                val metadata = ImageMetadata.resolve(source.identity, before?.metadata) { kindOf(source) } ?: return@runCatching null
                source to metadata
            }.getOrNull()
        } ?: return failedLoad(src, need, before)
        return when (val kind = metadata.kind) {
            is ImageKind.Vector -> vectorLoad(src, need, before, source, metadata)
            is ImageKind.Raster -> rasterLoad(src, need, before, source, metadata, kind.size, prio)
        }
    }

    private suspend fun vectorLoad(
        src: String,
        need: IntSize,
        before: Loaded?,
        source: Source,
        metadata: ImageMetadata,
    ): Boolean {
        val sameSource = before != null && before.identity == source.identity
        if (before != null && sameSource && before.vector != null) {
            keep(src, Loaded(metadata, 1, null, before.vector, ImageSizing.union(before.target, need)))
            return true
        }
        val vector = withContext(Dispatchers.IO) { runCatching { vectorOf(source) }.getOrNull() } ?: return failedLoad(src, need, before)
        retract(failureMessage(src))
        settle(src, before, Loaded(metadata, 1, null, vector, ImageSizing.union(if (sameSource) before?.target else null, need)))
        return true
    }

    private suspend fun rasterLoad(
        src: String,
        need: IntSize,
        before: Loaded?,
        source: Source,
        metadata: ImageMetadata,
        size: Dimensions,
        prio: WorkPriority,
    ): Boolean {
        val sameSource = before != null && before.identity == source.identity
        val target = ImageSizing.union(if (sameSource) before?.target else null, need)
        val sample = ImageSizing.sample(size, target)
        if (before != null && sameSource && before.key != null && before.sample <= sample && decoded.peek(before.key)?.value != null) {
            keep(src, Loaded(metadata, before.sample, before.key, null, target))
            return true
        }
        val key = "${source.identity}#$sample"
        val intrinsic = ImageSizing.intrinsic(size, src)
        val raster: WidgetImage.Raster? =
            try {
                decoded.load(key, prio) {
                    try {
                        decodeRaster(src, source, size, sample, intrinsic)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: ChangedImageSource) {
                        throw e
                    } catch (e: Exception) {
                        if (source.file?.current() == false) throw ChangedImageSource()
                        null
                    }
                }
            } catch (_: ChangedImageSource) {
                return failedLoad(src, need, before)
            } catch (refusal: AdmissionRefused) {
                if (before == null) requests.remove(src)
                return false
            }
        if (raster == null || source.file != null && !withContext(Dispatchers.IO) { source.file.current() }) return failedLoad(src, need, before)
        retract(failureMessage(src))
        settle(src, before, Loaded(metadata, sample, key, null, target))
        return true
    }

    private fun failedLoad(
        src: String,
        need: IntSize,
        before: Loaded?,
    ): Boolean {
        if (closed) return false
        report(failureMessage(src))
        if (before == null || before.key == null && before.vector == null) {
            settle(src, before, Loaded(null, 1, null, null, need))
        }
        return false
    }

    private fun keep(
        src: String,
        now: Loaded,
    ) {
        if (!closed) loaded[src] = now
    }

    private fun settle(
        src: String,
        before: Loaded?,
        now: Loaded,
    ) {
        if (closed) return
        swapHold(src, before?.key, now.key)
        loaded[src] = now
        version.intValue++
    }

    private fun swapHold(
        src: String,
        old: String?,
        new: String?,
    ) {
        if (old == new) return
        val held = src in shown
        if (new != null && held) decoded.hold(new)
        if (old != null) {
            if (held) decoded.release(old, obsolete = true) else decoded.discard(old)
        }
    }

    private fun failureMessage(src: String) =
        if (src.startsWith("https://")) "image '$src' couldn't be downloaded, or isn't an image" else "image '$src' couldn't be loaded"

    private suspend fun locate(src: String): Source? {
        val remote = src.startsWith("https://")
        val file =
            when {
                src.startsWith("asset:") || remote -> null
                src.startsWith(PickedImages.PREFIX) -> pickedFile(src) ?: return null
                else -> services.guestFile(src)
            }
        if (file != null) return fileSource(file) {
            if (src.startsWith(PickedImages.PREFIX)) pickedFile(src) else services.guestFile(src)
        }
        if (remote) {
            if (program.level < 8) return null
            return services.remoteFile(src)?.let { fileSource(it) }
        }
        val bytes = program.asset(src.removePrefix("asset:")) ?: return null
        return Source(assetIdentity(src, bytes), null, bytes)
    }

    private fun fileSource(file: File, resolve: (() -> File?)? = null): Source? {
        val revision = imageFileRevision(file) ?: return null
        if (revision.size !in 0 until MAX_FILE_BYTES.toLong()) return null
        val source = ImageFileSource(file, revision, readPath = { path ->
            if (resolve == null || resolve()?.path == path.path) imageFileRevision(path) else null
        })
        return Source(source.identity, source, null)
    }

    private fun assetIdentity(
        name: String,
        bytes: ByteArray,
    ): String {
        assetIdentities[name]?.takeIf { it.first === bytes }?.let { return it.second }
        return ImageSizing.contentIdentity(bytes).also { assetIdentities[name] = bytes to it }
    }

    private fun kindOf(source: Source): ImageKind? {
        val file = source.file
        if (file != null) {
            return file.inspect(::isSvg) { imageDimensions(it.fd) }
        }
        val bytes = source.bytes ?: return null
        if (isSvg(bytes.copyOf(minOf(HEAD_BYTES, bytes.size)))) return ImageKind.Vector
        return imageDimensions(bytes)?.let { ImageKind.Raster(it) }
    }

    private fun vectorOf(source: Source): WidgetImage.Vector? {
        val file = source.file
        if (file != null && file.revision.size > MAX_SVG_BYTES) return null
        val bytes = if (file != null) file.read { it.readUpTo(MAX_SVG_BYTES + 1) } else source.bytes
        if (bytes == null || bytes.size > MAX_SVG_BYTES) return null
        val vector = decodeSvg(bytes)?.let { WidgetImage.Vector(it) } ?: return null
        return vector.takeIf { file == null || file.current() }
    }

    private suspend fun decodeRaster(
        src: String,
        source: Source,
        size: Dimensions,
        sample: Int,
        intrinsic: Size,
    ): Decoded<WidgetImage.Raster>? {
        val coordinator = imageDecoder
        if (coordinator != null) {
            val revision = coordinator.nextRevision(ownerId, src)
            val outcome =
                when {
                    source.file != null -> {
                        if (!source.file.current()) throw ChangedImageSource()
                        ParcelFileDescriptor.open(source.file.file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                            if (!source.file.opened(fd.fileDescriptor)) throw ChangedImageSource()
                            coordinator.decode(
                                ImageDecodeRequest(
                                    owner = ownerId,
                                    revision = revision,
                                    inputIdentity = source.identity,
                                    input = ImageInput.Fd(fd),
                                    sample = sample,
                                    maxOutputBytes = MAX_IMAGE_BYTES.toLong(),
                                ),
                                slotKey = src,
                                allow = { !closed },
                                isCancelled = { closed },
                            ).let { result ->
                                if (!source.file.opened(fd.fileDescriptor) || !source.file.current()) {
                                    (result as? ImageDecodeOutcome.Success)?.payload?.bitmap?.recycle()
                                    throw ChangedImageSource()
                                }
                                result
                            }
                        }
                    }
                    source.bytes != null ->
                        coordinator.decode(
                            ImageDecodeRequest(
                                owner = ownerId,
                                revision = revision,
                                inputIdentity = source.identity,
                                input = ImageInput.Bytes(source.bytes),
                                sample = sample,
                                maxOutputBytes = MAX_IMAGE_BYTES.toLong(),
                            ),
                            slotKey = src,
                            allow = { !closed },
                            isCancelled = { closed },
                        )
                    else -> return null
                }
            val bitmap = (outcome as? ImageDecodeOutcome.Success)?.payload?.bitmap ?: return null
            if (bitmap.byteCount > MAX_IMAGE_BYTES) {
                bitmap.recycle()
                return null
            }
            return Decoded(WidgetImage.Raster(bitmap.asImageBitmap(), intrinsic), bitmap.byteCount.toLong())
        }
        val bitmap =
            source.file?.read(discard = android.graphics.Bitmap::recycle, changed = { throw ChangedImageSource() }) { decodeAt(it.fd, size, sample, MAX_IMAGE_BYTES.toLong()) }
                ?: source.bytes?.let { decodeAt(it, size, sample, MAX_IMAGE_BYTES.toLong()) }
                ?: return null
        if (bitmap.byteCount > MAX_IMAGE_BYTES) {
            bitmap.recycle()
            return null
        }
        return Decoded(WidgetImage.Raster(bitmap.asImageBitmap(), intrinsic), bitmap.byteCount.toLong())
    }

    fun recheck(kind: String) {
        val now = android.os.SystemClock.elapsedRealtime()
        val due = now - checked >= if (kind == "cmd" || kind == "file") 0 else if (kind == "stream") STREAM_RECHECK_MS else RECHECK_MS
        if (due) {
            checked = now
            for (src in requests) if (!src.startsWith("asset:")) load(src, recheck = true)
        }
    }

    fun close() {
        closed = true
        demands.clear()
        if (ownerId.isNotEmpty()) imageDecoder?.cancelOwner(ownerId)
        for ((src, l) in loaded) {
            val key = l.key ?: continue
            if (src in shown) decoded.release(key, obsolete = true) else decoded.discard(key)
        }
        loaded.clear()
        requests.clear()
        wanted.clear()
        used.clear()
        shown.clear()
        waiting.clear()
    }

    private companion object {
        private const val RECHECK_MS = 5_000L

        private const val STREAM_RECHECK_MS = 1_000L

        private const val MAX_IMAGES = 64

        private const val ANIMATED_LEVEL = 31

        private const val UNUSED_MS = 2_000L

        private const val MAX_VECTORS = 128

        private const val MAX_SVG_BYTES = 1 shl 20

        private const val MAX_FILE_BYTES = 8 shl 20

        private const val HEAD_BYTES = 64

        /** Android refuses to draw a bitmap past 100 MB. */
        private const val MAX_IMAGE_BYTES = 32 shl 20
    }
}
