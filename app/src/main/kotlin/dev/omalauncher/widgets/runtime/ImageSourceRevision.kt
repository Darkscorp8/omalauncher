package dev.omalauncher.widgets.runtime

import dev.omalauncher.graphics.Dimensions
import dev.omalauncher.graphics.ImageFileSource
import java.io.FileInputStream

internal fun ImageFileSource.inspect(
    isVector: (ByteArray) -> Boolean,
    dimensions: (FileInputStream) -> Dimensions?,
): ImageKind? =
    read { input ->
        val buffer = ByteArray(64)
        if (isVector(buffer.copyOf(maxOf(0, input.read(buffer))))) return@read ImageKind.Vector
        input.channel.position(0)
        dimensions(input)?.let { ImageKind.Raster(it) }
    }

internal sealed interface ImageKind {
    data object Vector : ImageKind

    class Raster(val size: Dimensions) : ImageKind
}

internal data class ImageMetadata(val identity: String, val kind: ImageKind) {
    companion object {
        fun resolve(identity: String, previous: ImageMetadata?, inspect: () -> ImageKind?): ImageMetadata? =
            previous?.takeIf { it.identity == identity } ?: inspect()?.let { ImageMetadata(identity, it) }
    }
}
