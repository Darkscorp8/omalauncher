package dev.omalauncher.widgets.runtime

import android.app.Service
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.os.SharedMemory
import android.system.OsConstants

internal object ImageWorkerProtocol {
    const val DESCRIPTOR = "dev.omalauncher.widgets.runtime.IImageWorker"
    const val TRANSACT_DECODE = IBinder.FIRST_CALL_TRANSACTION
    const val INPUT_BYTES = 0
    const val INPUT_FD = 1
    const val STATUS_OK = 0
    const val STATUS_INVALID_IMAGE = 1
    const val STATUS_OVERSIZED_INPUT = 2
    const val STATUS_OVERSIZED_OUTPUT = 3
}

class ImageWorkerService : Service() {
    private val binder =
        object : Binder() {
            override fun onTransact(
                code: Int,
                data: Parcel,
                reply: Parcel?,
                flags: Int,
            ): Boolean {
                if (code != ImageWorkerProtocol.TRANSACT_DECODE) {
                    return super.onTransact(code, data, reply, flags)
                }
                data.enforceInterface(ImageWorkerProtocol.DESCRIPTOR)
                val sample = data.readInt().coerceAtLeast(1)
                val maxWidth = data.readInt()
                val maxHeight = data.readInt()
                val maxInputBytes = data.readLong()
                val maxOutputBytes = data.readLong()
                val inputType = data.readInt()
                val bytes =
                    if (inputType == ImageWorkerProtocol.INPUT_FD) {
                        val fd = ParcelFileDescriptor.CREATOR.createFromParcel(data)
                        fd.use { readBoundedFd(it, maxInputBytes) }
                    } else {
                        val raw = data.createByteArray()
                        if (raw != null && raw.size.toLong() <= maxInputBytes) raw else null
                    }
                if (reply == null) return true
                if (bytes == null) {
                    reply.writeNoException()
                    reply.writeInt(ImageWorkerProtocol.STATUS_OVERSIZED_INPUT)
                    return true
                }
                decodeAndWrite(bytes, sample, maxWidth, maxHeight, maxOutputBytes, reply)
                return true
            }
        }

    override fun onBind(intent: Intent?): IBinder = binder

    private fun decodeAndWrite(
        bytes: ByteArray,
        sample: Int,
        maxWidth: Int,
        maxHeight: Int,
        maxOutputBytes: Long,
        reply: Parcel,
    ) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val rawW = bounds.outWidth
        val rawH = bounds.outHeight
        if (rawW <= 0 || rawH <= 0) {
            reply.writeNoException()
            reply.writeInt(ImageWorkerProtocol.STATUS_INVALID_IMAGE)
            return
        }
        val sampledW = (rawW + sample - 1) / sample
        val sampledH = (rawH + sample - 1) / sample
        if (rawW > maxWidth || rawH > maxHeight || 4L * sampledW * sampledH > maxOutputBytes) {
            reply.writeNoException()
            reply.writeInt(ImageWorkerProtocol.STATUS_OVERSIZED_OUTPUT)
            return
        }
        val opts =
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        val bitmap =
            if (decoded != null && decoded.config != Bitmap.Config.ARGB_8888) {
                decoded.copy(Bitmap.Config.ARGB_8888, false).also { decoded.recycle() }
            } else {
                decoded
            }
        if (bitmap == null || bitmap.width <= 0 || bitmap.height <= 0) {
            bitmap?.recycle()
            reply.writeNoException()
            reply.writeInt(ImageWorkerProtocol.STATUS_INVALID_IMAGE)
            return
        }
        val byteCount = bitmap.byteCount
        if (byteCount <= 0 || byteCount.toLong() > maxOutputBytes) {
            bitmap.recycle()
            reply.writeNoException()
            reply.writeInt(ImageWorkerProtocol.STATUS_OVERSIZED_OUTPUT)
            return
        }
        val shm = SharedMemory.create("owl-img", byteCount)
        try {
            val buffer = shm.mapReadWrite()
            try {
                bitmap.copyPixelsToBuffer(buffer)
            } finally {
                SharedMemory.unmap(buffer)
            }
            shm.setProtect(OsConstants.PROT_READ)
            reply.writeNoException()
            reply.writeInt(ImageWorkerProtocol.STATUS_OK)
            reply.writeInt(bitmap.width)
            reply.writeInt(bitmap.height)
            reply.writeLong(byteCount.toLong())
            shm.writeToParcel(reply, 0)
        } finally {
            bitmap.recycle()
            shm.close()
        }
    }
}
