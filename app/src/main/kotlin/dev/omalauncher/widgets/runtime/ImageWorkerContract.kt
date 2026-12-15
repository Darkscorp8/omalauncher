package dev.omalauncher.widgets.runtime

import android.graphics.Bitmap
import android.os.ParcelFileDescriptor

object ImageWorkerLimits {
    const val DEFAULT_MAX_INPUT_BYTES = 8L shl 20
    const val DEFAULT_MAX_OUTPUT_BYTES = 32L shl 20
    const val DEFAULT_TIMEOUT_MS = 5_000L
    const val DEFAULT_MAX_SIDE = 4096
    const val MAX_RESTARTS_IN_WINDOW = 3
    const val RESTART_WINDOW_MS = 60_000L
    const val REPEAT_FAILURE_THRESHOLD = 3
}

sealed interface ImageInput {
    class Bytes(val data: ByteArray) : ImageInput

    class Fd(val fd: ParcelFileDescriptor) : ImageInput
}

data class ImageDecodeRequest(
    val owner: String,
    val revision: Long,
    val inputIdentity: String,
    val input: ImageInput,
    val sample: Int,
    val maxWidth: Int = ImageWorkerLimits.DEFAULT_MAX_SIDE,
    val maxHeight: Int = ImageWorkerLimits.DEFAULT_MAX_SIDE,
    val maxInputBytes: Long = ImageWorkerLimits.DEFAULT_MAX_INPUT_BYTES,
    val maxOutputBytes: Long = ImageWorkerLimits.DEFAULT_MAX_OUTPUT_BYTES,
    val timeoutMs: Long = ImageWorkerLimits.DEFAULT_TIMEOUT_MS,
)

data class ImageDecodePayload(
    val width: Int,
    val height: Int,
    val byteCount: Long,
    val bitmap: Bitmap? = null,
)

enum class ImageWorkerFailure {
    CANCELLED,
    STALE_REVISION,
    TIMEOUT,
    DISCONNECTED,
    OVERSIZED_INPUT,
    OVERSIZED_OUTPUT,
    INVALID_IMAGE,
    PERMISSION_DENIED,
    CIRCUIT_OPEN,
    UNAVAILABLE,
}

sealed interface ImageDecodeOutcome {
    val owner: String
    val revision: Long

    data class Success(
        override val owner: String,
        override val revision: Long,
        val payload: ImageDecodePayload,
    ) : ImageDecodeOutcome

    data class Failure(
        override val owner: String,
        override val revision: Long,
        val reason: ImageWorkerFailure,
        val crashLike: Boolean = false,
    ) : ImageDecodeOutcome
}

interface ImageWorkerTransport {
    suspend fun decode(
        request: ImageDecodeRequest,
        isCancelled: () -> Boolean = { false },
    ): ImageDecodeOutcome

    fun cancelOwner(owner: String) {}

    fun close() {}
}
