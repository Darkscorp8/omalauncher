package dev.omalauncher.wayland

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import android.util.Log
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import dev.omalauncher.system.readUpTo
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.concurrent.thread

private const val TAG = "wl.clipboard"

private val TEXT_MIMES = listOf("text/plain;charset=utf-8", "UTF8_STRING", "text/plain", "TEXT", "STRING")

/**
 * Android's clipboard limit is a binder transaction (1 MB, shared with the process's other calls); larger copies stay
 * inside Linux. The text travels as UTF-16, two bytes for each byte of ASCII read here, so this is a quarter of it.
 */
private const val MAX_MIRROR_BYTES = 256 * 1024

interface SystemClipboard {
    fun text(): String?

    fun setText(text: String)

    fun stageImage(
        content: InputStream,
        mime: String,
    ): File?

    fun setImage(image: File)

    fun stamp(): Long
}

private sealed interface Mirrored {
    fun publish(system: SystemClipboard)

    class Text(
        private val text: String,
    ) : Mirrored {
        override fun publish(system: SystemClipboard) = system.setText(text)
    }

    class Image(
        private val image: File,
    ) : Mirrored {
        override fun publish(system: SystemClipboard) = system.setImage(image)
    }
}

class Selection(
    private val server: WaylandServer,
) {
    var system: SystemClipboard? = null

    private var source: DataSource? = null

    private var once: String? = null

    private var stamp = 0L

    fun set(source: DataSource?) {
        if (source === this.source) return
        once = null
        this.source?.cancel()
        this.source = source
        stamp = system?.stamp() ?: 0L
        if (source != null) mirror(source)
        offerToFocus()
    }

    fun sourceDestroyed(source: DataSource) {
        if (this.source !== source) return
        this.source = null
        offerToFocus()
    }

    fun systemChanged() {
        if (!refresh()) offerToFocus()
    }

    fun focusChanged(client: Client) {
        once = null
        refresh()
        offer(client)
    }

    private fun refresh(): Boolean {
        val src = source ?: return false
        if (system?.stamp() == stamp) return true
        source = null
        src.cancel()
        return false
    }

    fun insert(text: String) {
        once = text
        offerToFocus()
    }

    fun inserted() {
        once = null
        offerToFocus()
    }

    fun offerToFocus() {
        server.input.keyboardFocus?.let { offer(it.client) }
    }

    fun offer(client: Client) {
        val devices = client.all(DataDevice::class.java)
        if (devices.isEmpty()) return
        val once = once
        val src = source.takeIf { once == null }
        // Android hides whether its clipboard has text from a window that's just getting focus.
        val mimes =
            when {
                once != null -> TEXT_MIMES
                src != null -> src.mimes.toList()
                system != null -> TEXT_MIMES
                else -> null
            }
        for (d in devices) {
            if (mimes == null) {
                d.send(d.event(5).obj(0))
                continue
            }
            val offer = client.register(DataOffer(client, client.newServerId(), d.version, src, this, once))
            d.send(d.event(0).int(offer.id))
            for (m in mimes) offer.send(offer.event(0).string(m))
            d.send(d.event(5).obj(offer.id))
        }
    }

    private fun mirror(source: DataSource) {
        val system = system ?: return
        val text = TEXT_MIMES.firstOrNull { it in source.mimes }
        val mime = text ?: ClipboardImages.pick(source.mimes) ?: return
        val (read, write) = ParcelFileDescriptor.createPipe()
        source.send(source.event(1).string(mime).fd(write.detachFd(), close = true))
        thread(name = "wl-clip-read", isDaemon = true) {
            val mirrored =
                try {
                    ParcelFileDescriptor.AutoCloseInputStream(read).use { input ->
                        if (text != null) readText(input) else system.stageImage(input, mime)?.let { Mirrored.Image(it) }
                    }
                } catch (e: IOException) {
                    Log.w(TAG, "reading the selection failed", e)
                    return@thread
                }
            if (mirrored == null) return@thread
            synchronized(server) {
                if (this.source !== source) return@thread
                // A transaction too large for a busy binder buffer throws here.
                try {
                    mirrored.publish(system)
                } catch (e: RuntimeException) {
                    Log.w(TAG, "the selection didn't fit Android's clipboard", e)
                    return@thread
                }
                stamp = system.stamp()
            }
        }
    }

    private fun readText(input: InputStream): Mirrored.Text? {
        val bytes = input.readUpTo(MAX_MIRROR_BYTES + 1)
        return if (bytes.isEmpty() || bytes.size > MAX_MIRROR_BYTES) null else Mirrored.Text(String(bytes, Charsets.UTF_8))
    }

    fun paste(
        fd: Int,
        text: String? = null,
    ) {
        val system = system
        thread(name = "wl-clip-write", isDaemon = true) {
            ParcelFileDescriptor.AutoCloseOutputStream(ParcelFileDescriptor.adoptFd(fd)).use { out ->
                val text = text ?: runCatching { system?.text() }.getOrNull() ?: return@thread
                // The client may stop reading early (EPIPE).
                runCatching { out.write(text.toByteArray()) }
            }
        }
    }
}

private const val DND_ACTION_NONE = 0
private const val DND_ACTION_COPY = 1
private const val DND_ACTION_MOVE = 2

class WaylandDrag(
    private val server: WaylandServer,
) {
    private var activeOffer: DataOffer? = null
    private var activeSurface: Surface? = null
    private var activeSource: DataSource? = null
    private var acceptedMime: String? = null
    private var finished = false
    private var acceptWaiter: CompletableDeferred<String?>? = null

    @Synchronized
    fun beginExternalDrag(
        surface: Surface,
        mimes: List<String>,
        x: Float,
        y: Float,
        onReceive: (mime: String, out: java.io.OutputStream) -> Unit,
    ): Boolean {
        cancelExternalDrag()
        val client = surface.client
        val devices = client.all(DataDevice::class.java)
        if (devices.isEmpty() || mimes.isEmpty()) return false
        val device = devices.first()
        val offer =
            client.register(
                DataOffer(
                    client = client,
                    id = client.newServerId(),
                    version = device.version,
                    source = null,
                    selection = server.selection,
                    onExternalReceive = onReceive,
                    onAccept = { mime -> onOfferAccepted(mime) },
                    onFinish = { onOfferFinished() },
                ),
            )
        activeOffer = offer
        activeSurface = surface
        acceptedMime = null
        finished = false
        acceptWaiter = CompletableDeferred()
        device.send(device.event(0).int(offer.id))
        for (m in mimes) offer.send(offer.event(0).string(m))
        if (offer.version >= 3) {
            offer.send(offer.event(1).int(DND_ACTION_COPY))
            offer.send(offer.event(2).int(DND_ACTION_COPY))
        }
        val serial = server.nextSerial()
        device.send(device.event(1).int(serial).obj(surface.id).fixed(x).fixed(y).obj(offer.id))
        return true
    }

    @Synchronized
    fun updateExternalDrag(
        x: Float,
        y: Float,
        timeMs: Int = (System.currentTimeMillis() and 0x7FFFFFFF).toInt(),
    ) {
        val surface = activeSurface ?: return
        val device = surface.client.all(DataDevice::class.java).firstOrNull() ?: return
        device.send(device.event(3).int(timeMs).fixed(x).fixed(y))
    }

    @Synchronized
    fun dropExternalDrag(): Boolean {
        val surface = activeSurface ?: return false
        val device = surface.client.all(DataDevice::class.java).firstOrNull()
        val accepted = acceptedMime != null && device != null
        if (accepted && device != null) {
            device.send(device.event(4))
        } else {
            device?.send(device.event(2))
        }
        activeSurface = null
        activeOffer = null
        acceptWaiter?.complete(acceptedMime)
        acceptWaiter = null
        return accepted
    }

    @Synchronized
    fun cancelExternalDrag() {
        val surface = activeSurface ?: return
        val device = surface.client.all(DataDevice::class.java).firstOrNull()
        device?.send(device.event(2))
        activeSurface = null
        activeOffer = null
        acceptedMime = null
        acceptWaiter?.complete(null)
        acceptWaiter = null
    }

    suspend fun awaitExternalAcceptance(timeoutMs: Long = 250L): String? {
        val waiter =
            synchronized(this) {
                if (acceptedMime != null) return acceptedMime
                acceptWaiter
            } ?: return null
        return withTimeoutOrNull(timeoutMs) { waiter.await() }
    }

    @Synchronized
    fun startClientDrag(
        source: DataSource?,
        origin: Surface?,
    ) {
        activeSource?.cancel()
        activeSource = source
        if (source == null || origin == null || origin.destroyed) {
            source?.cancel()
            activeSource = null
            return
        }
        val target = server.input.pointerFocus ?: origin
        val client = target.client
        val device = client.all(DataDevice::class.java).firstOrNull()
        if (device == null) {
            source.cancel()
            activeSource = null
            return
        }
        val offer =
            client.register(
                DataOffer(
                    client = client,
                    id = client.newServerId(),
                    version = device.version,
                    source = source,
                    selection = server.selection,
                    onAccept = { mime ->
                        acceptedMime = mime
                        source.send(source.event(0).string(mime))
                    },
                    onFinish = {
                        if (source.version >= 3) source.send(source.event(4))
                    },
                ),
            )
        activeOffer = offer
        activeSurface = target
        acceptedMime = null
        device.send(device.event(0).int(offer.id))
        for (m in source.mimes) offer.send(offer.event(0).string(m))
        if (offer.version >= 3) {
            val actions = source.actions.takeIf { it != 0 } ?: DND_ACTION_COPY
            offer.send(offer.event(1).int(actions))
            offer.send(offer.event(2).int(DND_ACTION_COPY))
        }
        val serial = server.nextSerial()
        device.send(device.event(1).int(serial).obj(target.id).fixed(0f).fixed(0f).obj(offer.id))
    }

    @Synchronized
    private fun onOfferAccepted(mime: String?) {
        acceptedMime = mime
        if (mime != null) acceptWaiter?.complete(mime)
    }

    @Synchronized
    private fun onOfferFinished() {
        finished = true
        acceptWaiter?.complete(null)
    }

    @Synchronized
    fun isAccepted(): Boolean = acceptedMime != null
}

class DataDeviceManager(
    client: Client,
    id: Int,
    version: Int,
) : Resource(client, id, version) {
    override val iface = "wl_data_device_manager"

    override fun request(
        opcode: Int,
        args: Args,
    ) {
        when (opcode) {
            0 -> client.register(DataSource(client, args.newId(), version))
            1 -> {
                client.register(DataDevice(client, args.newId(), version))
                val selection = client.server.selection
                if (client.server.input.keyboardFocus?.client === client) selection.offer(client)
            }
        }
    }
}

class DataSource(
    client: Client,
    id: Int,
    version: Int,
) : Resource(client, id, version) {
    override val iface = "wl_data_source"

    val mimes = LinkedHashSet<String>()

    var actions = DND_ACTION_NONE
        private set

    var cancelled = false
        private set

    override fun request(
        opcode: Int,
        args: Args,
    ) {
        when (opcode) {
            0 -> args.string()?.let { mimes += it }
            1 -> destroy()
            2 -> actions = args.int()
        }
    }

    fun cancel() {
        if (cancelled) return
        cancelled = true
        send(event(2))
    }

    override fun onDestroy() {
        cancelled = true
        client.server.selection.sourceDestroyed(this)
    }
}

class DataDevice(
    client: Client,
    id: Int,
    version: Int,
) : Resource(client, id, version) {
    override val iface = "wl_data_device"

    override fun request(
        opcode: Int,
        args: Args,
    ) {
        when (opcode) {
            0 -> {
                val source = args.obj().takeIf { it != 0 }?.let { client.get<DataSource>(it) }
                val origin = args.obj().takeIf { it != 0 }?.let { client.get<Surface>(it) }
                args.obj()
                args.int()
                client.server.drag.startClientDrag(source, origin)
            }
            1 -> {
                val source = args.obj().takeIf { it != 0 }?.let { client.get<DataSource>(it) ?: return }
                client.server.selection.set(source)
            }
            2 -> destroy()
        }
    }
}

class DataOffer(
    client: Client,
    id: Int,
    version: Int,
    private val source: DataSource?,
    private val selection: Selection,
    private val text: String? = null,
    private val onExternalReceive: ((String, java.io.OutputStream) -> Unit)? = null,
    private val onAccept: ((String?) -> Unit)? = null,
    private val onFinish: (() -> Unit)? = null,
) : Resource(client, id, version) {
    override val iface = "wl_data_offer"

    override fun request(
        opcode: Int,
        args: Args,
    ) {
        when (opcode) {
            0 -> {
                args.int()
                onAccept?.invoke(args.string())
            }
            1 -> {
                val mime = args.string()
                val fd = args.fd()
                if (fd < 0) return
                val ext = onExternalReceive
                when {
                    ext != null -> {
                        val m = mime ?: "text/plain"
                        thread(name = "wl-dnd-write", isDaemon = true) {
                            ParcelFileDescriptor.AutoCloseOutputStream(ParcelFileDescriptor.adoptFd(fd)).use { out ->
                                runCatching { ext.invoke(m, out) }
                            }
                        }
                    }
                    text != null -> {
                        selection.paste(fd, text)
                        selection.inserted()
                    }
                    source == null -> selection.paste(fd)
                    source.cancelled -> Native.close(fd)
                    else -> source.send(source.event(1).string(mime).fd(fd, close = true))
                }
            }
            2 -> destroy()
            3 -> onFinish?.invoke()
            4 -> {
                val dndActions = args.int()
                val preferred = args.int()
                val chosen = if ((dndActions and preferred) != 0) preferred else if ((dndActions and DND_ACTION_COPY) != 0) DND_ACTION_COPY else DND_ACTION_NONE
                if (version >= 3) send(event(2).int(chosen))
            }
        }
    }
}

/** opencode and Claude Code attach a pasted image path as an image. */
class GuestImages(
    private val context: Context,
    val dir: File,
    private val guestPath: (File) -> String?,
    private val prefix: String = "clipboard",
) {
    fun save(
        uri: Uri,
        mime: String? = null,
    ): File? {
        val type = mime ?: runCatching { context.contentResolver.getType(uri) }.getOrNull()
        val ext = type?.let(MimeTypeMap.getSingleton()::getExtensionFromMimeType) ?: "img"
        val name = "$prefix-${LocalDateTime.now().format(NAME_TIME)}"
        val file = generateSequence(1) { it + 1 }.map { File(dir, if (it == 1) "$name.$ext" else "$name-$it.$ext") }.first { !it.exists() }
        try {
            dir.mkdirs()
            context.contentResolver.openInputStream(uri)?.use { input -> file.outputStream().use { input.copyTo(it) } } ?: return null
        } catch (e: Exception) {
            Log.w(TAG, "saving the image failed", e)
            file.delete()
            return null
        }
        return file
    }

    fun guestPath(file: File) = guestPath.invoke(file)

    private companion object {
        val NAME_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
    }
}

class AndroidClipboard(
    private val context: Context,
    private val images: GuestImages,
    onChange: () -> Unit,
) : SystemClipboard {
    private val manager = context.getSystemService(ClipboardManager::class.java)
    private val clips = ClipboardImageStore(File(context.cacheDir, "clipboard"))

    private var savedStamp = 0L
    private var saved: File? = null

    init {
        manager.addPrimaryClipChangedListener { onChange() }
    }

    override fun text(): String? {
        val item = manager.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0) ?: return null
        return imagePath(item) ?: item.coerceToText(context)?.toString()
    }

    @Synchronized
    private fun imagePath(item: ClipData.Item): String? {
        val uri = item.uri ?: return null
        val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()?.takeIf { it.startsWith("image/") } ?: return null
        val stamp = stamp()
        val file = saved?.takeIf { stamp == savedStamp && it.exists() } ?: images.save(uri, mime) ?: return null
        savedStamp = stamp
        saved = file
        return images.guestPath(file)
    }

    override fun setText(text: String) = manager.setPrimaryClip(ClipData.newPlainText("Linux", text))

    override fun stageImage(
        content: InputStream,
        mime: String,
    ): File? = clips.store(content, mime)

    override fun setImage(image: File) {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", image)
        manager.setPrimaryClip(ClipData.newUri(context.contentResolver, "Linux", uri))
    }

    override fun stamp() = manager.primaryClipDescription?.timestamp ?: 0L
}
