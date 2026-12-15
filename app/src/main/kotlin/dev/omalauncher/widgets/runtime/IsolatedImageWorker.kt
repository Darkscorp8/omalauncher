package dev.omalauncher.widgets.runtime

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Bitmap
import android.os.DeadObjectException
import android.os.IBinder
import android.os.Parcel
import android.os.RemoteException
import android.os.SharedMemory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import java.util.Collections

class IsolatedImageWorker(
    private val context: Context,
) : ImageWorkerTransport {
    private val lock = Any()
    private var service: IBinder? = null
    private var pendingBind: CompletableDeferred<IBinder?>? = null
    private var bound = false
    private val inFlight = HashMap<String, MutableSet<Job>>()
    private val activeConnections = Collections.synchronizedSet(HashSet<CompletableDeferred<IBinder?>>())

    private val deathRecipient =
        IBinder.DeathRecipient {
            dropConnection()
        }

    private val connection =
        object : ServiceConnection {
            override fun onServiceConnected(
                name: ComponentName?,
                binder: IBinder?,
            ) {
                val waiter: CompletableDeferred<IBinder?>?
                synchronized(lock) {
                    service = binder
                    waiter = pendingBind
                    pendingBind = null
                }
                if (binder != null) {
                    runCatching { binder.linkToDeath(deathRecipient, 0) }
                }
                waiter?.complete(binder)
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                dropConnection()
            }

            override fun onBindingDied(name: ComponentName?) {
                dropConnection()
            }

            override fun onNullBinding(name: ComponentName?) {
                dropConnection()
            }
        }

    private fun dropConnection() {
        val waiter: CompletableDeferred<IBinder?>?
        val jobs: List<Job>
        synchronized(lock) {
            service?.let { runCatching { it.unlinkToDeath(deathRecipient, 0) } }
            service = null
            waiter = pendingBind
            pendingBind = null
            jobs = inFlight.values.flatten()
        }
        waiter?.complete(null)
        for (job in jobs) job.cancel()
    }

    private suspend fun ensureBinder(): IBinder? {
        val existing: IBinder?
        val deferred: CompletableDeferred<IBinder?>
        val shouldBind: Boolean
        synchronized(lock) {
            existing = service
            if (existing != null && existing.isBinderAlive) return existing
            val cur = pendingBind
            if (cur != null) {
                deferred = cur
                shouldBind = false
            } else {
                deferred = CompletableDeferred()
                pendingBind = deferred
                activeConnections.add(deferred)
                shouldBind = true
            }
        }
        if (shouldBind) {
            val intent = Intent(context, ImageWorkerService::class.java)
            val ok =
                runCatching {
                    context.bindService(intent, connection, Context.BIND_AUTO_CREATE)
                }.getOrDefault(false)
            synchronized(lock) { bound = ok }
            if (!ok) {
                synchronized(lock) {
                    if (pendingBind === deferred) pendingBind = null
                }
                deferred.complete(null)
                return null
            }
        }
        return deferred.await()
    }

    override suspend fun decode(
        request: ImageDecodeRequest,
        isCancelled: () -> Boolean,
    ): ImageDecodeOutcome =
        withContext(Dispatchers.IO) {
            if (isCancelled()) {
                return@withContext ImageDecodeOutcome.Failure(request.owner, request.revision, ImageWorkerFailure.CANCELLED)
            }
            val job = currentCoroutineContext()[Job]
            if (job != null) {
                synchronized(lock) { inFlight.getOrPut(request.owner) { HashSet() }.add(job) }
            }
            try {
                val binder =
                    ensureBinder()
                        ?: return@withContext ImageDecodeOutcome.Failure(
                            request.owner,
                            request.revision,
                            ImageWorkerFailure.UNAVAILABLE,
                        )
                if (isCancelled()) {
                    return@withContext ImageDecodeOutcome.Failure(request.owner, request.revision, ImageWorkerFailure.CANCELLED)
                }
                transactDecode(binder, request, isCancelled)
            } finally {
                if (job != null) {
                    synchronized(lock) {
                        inFlight[request.owner]?.let {
                            it.remove(job)
                            if (it.isEmpty()) inFlight.remove(request.owner)
                        }
                    }
                }
            }
        }

    private fun transactDecode(
        binder: IBinder,
        request: ImageDecodeRequest,
        isCancelled: () -> Boolean,
    ): ImageDecodeOutcome {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(ImageWorkerProtocol.DESCRIPTOR)
            data.writeInt(request.sample.coerceAtLeast(1))
            data.writeInt(request.maxWidth)
            data.writeInt(request.maxHeight)
            data.writeLong(request.maxInputBytes)
            data.writeLong(request.maxOutputBytes)
            when (val input = request.input) {
                is ImageInput.Bytes -> {
                    data.writeInt(ImageWorkerProtocol.INPUT_BYTES)
                    data.writeByteArray(input.data)
                }
                is ImageInput.Fd -> {
                    data.writeInt(ImageWorkerProtocol.INPUT_FD)
                    input.fd.writeToParcel(data, 0)
                }
            }
            val ok = binder.transact(ImageWorkerProtocol.TRANSACT_DECODE, data, reply, 0)
            if (!ok) {
                dropConnection()
                return ImageDecodeOutcome.Failure(
                    request.owner,
                    request.revision,
                    ImageWorkerFailure.DISCONNECTED,
                    crashLike = true,
                )
            }
            reply.readException()
            if (isCancelled()) {
                return ImageDecodeOutcome.Failure(request.owner, request.revision, ImageWorkerFailure.CANCELLED)
            }
            return when (reply.readInt()) {
                ImageWorkerProtocol.STATUS_OK -> readBitmapReply(request, reply, isCancelled)
                ImageWorkerProtocol.STATUS_OVERSIZED_INPUT ->
                    ImageDecodeOutcome.Failure(request.owner, request.revision, ImageWorkerFailure.OVERSIZED_INPUT)
                ImageWorkerProtocol.STATUS_OVERSIZED_OUTPUT ->
                    ImageDecodeOutcome.Failure(request.owner, request.revision, ImageWorkerFailure.OVERSIZED_OUTPUT)
                else ->
                    ImageDecodeOutcome.Failure(request.owner, request.revision, ImageWorkerFailure.INVALID_IMAGE)
            }
        } catch (_: DeadObjectException) {
            dropConnection()
            return ImageDecodeOutcome.Failure(
                request.owner,
                request.revision,
                ImageWorkerFailure.DISCONNECTED,
                crashLike = true,
            )
        } catch (_: RemoteException) {
            dropConnection()
            return ImageDecodeOutcome.Failure(
                request.owner,
                request.revision,
                ImageWorkerFailure.DISCONNECTED,
                crashLike = true,
            )
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    private fun readBitmapReply(
        request: ImageDecodeRequest,
        reply: Parcel,
        isCancelled: () -> Boolean,
    ): ImageDecodeOutcome {
        val width = reply.readInt()
        val height = reply.readInt()
        val byteCount = reply.readLong()
        val shm = SharedMemory.CREATOR.createFromParcel(reply)
        try {
            if (isCancelled()) {
                return ImageDecodeOutcome.Failure(request.owner, request.revision, ImageWorkerFailure.CANCELLED)
            }
            if (width <= 0 || height <= 0 || byteCount <= 0L || byteCount > request.maxOutputBytes || 4L * width * height > request.maxOutputBytes) {
                return ImageDecodeOutcome.Failure(request.owner, request.revision, ImageWorkerFailure.OVERSIZED_OUTPUT)
            }
            val buffer = shm.mapReadOnly()
            try {
                if (buffer.remaining() < 4 * width * height) {
                    return ImageDecodeOutcome.Failure(request.owner, request.revision, ImageWorkerFailure.INVALID_IMAGE)
                }
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                bitmap.copyPixelsFromBuffer(buffer)
                return ImageDecodeOutcome.Success(
                    owner = request.owner,
                    revision = request.revision,
                    payload = ImageDecodePayload(width, height, bitmap.byteCount.toLong(), bitmap),
                )
            } finally {
                SharedMemory.unmap(buffer)
            }
        } finally {
            shm.close()
        }
    }

    override fun cancelOwner(owner: String) {
        val jobs = synchronized(lock) { inFlight[owner]?.toList().orEmpty() }
        for (job in jobs) job.cancel()
    }

    override fun close() {
        val wasBound: Boolean
        synchronized(lock) {
            wasBound = bound
            bound = false
        }
        dropConnection()
        if (wasBound) {
            runCatching { context.unbindService(connection) }
        }
    }
}
