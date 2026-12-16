package dev.omalauncher.widgets.runtime

import android.os.ParcelFileDescriptor
import dev.omalauncher.graphics.decodeAt
import dev.omalauncher.graphics.imageDimensions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

class InProcessImageWorker : ImageWorkerTransport {
    override suspend fun decode(
        request: ImageDecodeRequest,
        isCancelled: () -> Boolean,
    ): ImageDecodeOutcome =
        withContext(Dispatchers.IO) {
            if (isCancelled()) {
                return@withContext ImageDecodeOutcome.Failure(request.owner, request.revision, ImageWorkerFailure.CANCELLED)
            }
            val bytes =
                when (val input = request.input) {
                    is ImageInput.Bytes -> {
                        if (input.data.size.toLong() > request.maxInputBytes) {
                            return@withContext ImageDecodeOutcome.Failure(
                                request.owner,
                                request.revision,
                                ImageWorkerFailure.OVERSIZED_INPUT,
                            )
                        }
                        input.data
                    }
                    is ImageInput.Fd -> {
                        readBoundedFd(input.fd, request.maxInputBytes)
                            ?: return@withContext ImageDecodeOutcome.Failure(
                                request.owner,
                                request.revision,
                                ImageWorkerFailure.OVERSIZED_INPUT,
                            )
                    }
                }
            if (isCancelled()) {
                return@withContext ImageDecodeOutcome.Failure(request.owner, request.revision, ImageWorkerFailure.CANCELLED)
            }
            val size =
                imageDimensions(bytes)
                    ?: return@withContext ImageDecodeOutcome.Failure(
                        request.owner,
                        request.revision,
                        ImageWorkerFailure.INVALID_IMAGE,
                    )
            if (size.width > request.maxWidth || size.height > request.maxHeight) {
                return@withContext ImageDecodeOutcome.Failure(
                    request.owner,
                    request.revision,
                    ImageWorkerFailure.OVERSIZED_OUTPUT,
                )
            }
            val bitmap =
                decodeAt(bytes, size, request.sample.coerceAtLeast(1), request.maxOutputBytes)
                    ?: return@withContext ImageDecodeOutcome.Failure(
                        request.owner,
                        request.revision,
                        ImageWorkerFailure.INVALID_IMAGE,
                    )
            if (bitmap.byteCount.toLong() > request.maxOutputBytes) {
                bitmap.recycle()
                return@withContext ImageDecodeOutcome.Failure(
                    request.owner,
                    request.revision,
                    ImageWorkerFailure.OVERSIZED_OUTPUT,
                )
            }
            ImageDecodeOutcome.Success(
                owner = request.owner,
                revision = request.revision,
                payload = ImageDecodePayload(bitmap.width, bitmap.height, bitmap.byteCount.toLong(), bitmap),
            )
        }
}

internal fun readBoundedFd(
    fd: ParcelFileDescriptor,
    maxBytes: Long,
): ByteArray? {
    val out = ByteArrayOutputStream()
    val buf = ByteArray(16 * 1024)
    var total = 0L
    ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.dup(fd.fileDescriptor)).use { stream ->
        while (true) {
            val n = stream.read(buf)
            if (n <= 0) break
            total += n
            if (total > maxBytes) return null
            out.write(buf, 0, n)
        }
    }
    return out.toByteArray()
}
