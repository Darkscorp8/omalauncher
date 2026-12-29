package dev.omalauncher.widgets.render

import android.util.Log
import dev.omalauncher.widgets.lang.SceneKernel
import dev.omalauncher.widgets.lang.Scene3d

internal val scene3dLoaded by lazy {
    try {
        System.loadLibrary("scene3d")
        true
    } catch (e: UnsatisfiedLinkError) {
        Log.w("owl", "scenes and meshes are worked out without scene3d", e)
        false
    }
}

object SceneNative {
    @JvmStatic external fun create(): Long

    @JvmStatic external fun destroy(scene: Long)

    @JvmStatic external fun reset(scene: Long)

    @JvmStatic external fun add(
        scene: Long,
        v: FloatArray,
        color: Int,
        flags: Int,
        texIndex: Int,
        triangles: Int,
        points: FloatArray,
        tris: IntArray,
        faceNormals: FloatArray,
        cornerNormals: FloatArray?,
        uvs: FloatArray?,
        colorIndex: IntArray?,
        palette: IntArray?,
        planes: FloatArray?,
        nodes: IntArray?,
        ex: Float,
        ey: Float,
        ez: Float,
    ): Int

    @JvmStatic external fun finish(
        scene: Long,
        verts: FloatArray,
        texs: FloatArray,
        colors: IntArray,
        batches: IntArray,
    ): Int
}

class NativeKernel internal constructor(
    private var scene: Long,
) : SceneKernel, AutoCloseable {
    private fun handle(): Long = scene.also { check(it != 0L) { "Scene kernel is closed" } }

    @Synchronized
    override fun reset() = SceneNative.reset(handle())

    @Synchronized
    override fun add(
        v: FloatArray,
        color: Int,
        flags: Int,
        texIndex: Int,
        triangles: Int,
        points: FloatArray,
        tris: IntArray,
        faceNormals: FloatArray,
        cornerNormals: FloatArray?,
        uvs: FloatArray?,
        colorIndex: IntArray?,
        palette: IntArray?,
        planes: FloatArray?,
        nodes: IntArray?,
        ex: Float,
        ey: Float,
        ez: Float,
    ) = SceneNative.add(handle(), v, color, flags, texIndex, triangles, points, tris, faceNormals, cornerNormals, uvs, colorIndex, palette, planes, nodes, ex, ey, ez)

    @Synchronized
    override fun finish(
        verts: FloatArray,
        texs: FloatArray,
        colors: IntArray,
        batches: IntArray,
    ) = SceneNative.finish(handle(), verts, texs, colors, batches)

    @Synchronized
    override fun close() {
        val ptr = scene
        scene = 0L
        if (ptr != 0L) SceneNative.destroy(ptr)
    }

    protected fun finalize() = close()

    companion object {
        fun create(): NativeKernel? = if (scene3dLoaded) SceneNative.create().takeIf { it != 0L }?.let(::NativeKernel) else null
    }
}


internal class CanvasScene(private val createKernel: () -> NativeKernel? = { NativeKernel.create() }) : AutoCloseable {
    private var kernel: NativeKernel? = null
    private var retained: Scene3d? = null
    private var closed = false

    @Synchronized
    fun get(): Scene3d? {
        if (closed) return null
        retained?.let { return it }
        val made = createKernel()
        return try {
            Scene3d(made).also {
                kernel = made
                retained = it
            }
        } catch (failure: Throwable) {
            made?.close()
            throw failure
        }
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        retained = null
        val old = kernel
        kernel = null
        old?.close()
    }
}
