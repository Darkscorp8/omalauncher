package dev.omalauncher.widgets.render

import dev.omalauncher.HostNative
import dev.omalauncher.widgets.lang.Camera
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.MAX_SCENE_TRIANGLES
import dev.omalauncher.widgets.lang.Mesh
import dev.omalauncher.widgets.lang.Meshes
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Scene3d
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.WidgetError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.BeforeClass
import org.junit.Test
import java.util.Random
import kotlin.random.Random as KotlinRandom

class SceneNativeTest {
    private fun kernel() = NativeKernel(SceneNative.create())

    private class Model(
        val mesh: Mesh,
        val at: FloatArray,
        val turn: FloatArray,
        val scale: FloatArray,
        val color: Int,
        val palette: IntArray?,
        val ambient: Float,
        val smooth: Boolean,
        val twoSided: Boolean,
        val texture: Any?,
    )

    private fun v(vararg d: Double) = Lst(d.map(::Num))

    private fun cross(): Mesh {
        val obj = StringBuilder()
        for (b in 0..1) {
            for (i in 0..7) {
                val x = (i and 1) * (if (b == 0) 2.0 else 0.6) - (if (b == 0) 1.0 else 0.3)
                val y = ((i shr 1) and 1) * (if (b == 0) 0.6 else 2.0) - (if (b == 0) 0.3 else 1.0)
                obj.append("v $x $y ${((i shr 2) and 1) - 0.5}\n")
            }
        }
        for (b in 0..1) {
            for (q in listOf(listOf(1, 2, 4, 3), listOf(5, 7, 8, 6), listOf(1, 5, 6, 2), listOf(3, 4, 8, 7), listOf(1, 3, 7, 5), listOf(2, 6, 8, 4))) {
                obj.append("f ${q.joinToString(" ") { (it + 8 * b).toString() }}\n")
            }
        }
        return Meshes.parseObj(obj.toString(), Null)
    }

    private val meshes by lazy {
        val heights = Lst(List(31) { i -> Lst(List(31) { j -> Num(Math.sin(i * 0.5) * Math.cos(j * 0.4) * 2) }) })
        val colors = Lst(List(30) { i -> Lst(List(30) { j -> Str(if ((i + j) % 2 == 0) "#336633" else "#553311") }) })
        listOf(Meshes.cube(), Meshes.plane(4), Meshes.sphere(24), Meshes.cylinder(12, false), Meshes.cylinder(12, true), Meshes.terrain(heights, colors), cross())
    }

    private fun draw(
        s: Scene3d,
        cam: Camera,
        fog: Int?,
        models: List<Model>,
    ) {
        s.begin(cam, 411f, 890f, floatArrayOf(0.4f, 1f, 0.6f), 0.35f, fog)
        for (m in models) s.add(m.mesh, m.at, m.turn, m.scale, m.color, m.palette, m.ambient, m.smooth, m.twoSided, m.texture, 64f, 48f)
        s.finish()
    }

    private fun assertSame(
        name: String,
        a: Scene3d,
        b: Scene3d,
    ) {
        assertEquals("$name: triangles", a.triangles, b.triangles)
        assertEquals("$name: batches", a.batches, b.batches)
        for (i in 0 until a.batches) {
            assertEquals("$name: batch $i starts", a.batchStart[i], b.batchStart[i])
            assertEquals("$name: batch $i count", a.batchCount[i], b.batchCount[i])
            assertEquals("$name: batch $i texture", a.batchTexture[i], b.batchTexture[i])
        }
        for (i in 0 until 6 * a.triangles) {
            if (a.verts[i].toRawBits() != b.verts[i].toRawBits()) fail("$name: vertex ${i / 2} is ${a.verts[i]} in Kotlin, ${b.verts[i]} in C")
            if (a.texs[i] != b.texs[i]) fail("$name: texture place ${i / 2} is ${a.texs[i]} in Kotlin, ${b.texs[i]} in C")
        }
        for (i in 0 until 3 * a.triangles) if (a.colors[i] != b.colors[i]) fail("$name: color $i is ${a.colors[i].toUInt().toString(16)} in Kotlin, ${b.colors[i].toUInt().toString(16)} in C")
    }

    @Test fun sameTrianglesAsKotlin() {
        val rnd = Random(22)
        val textures = listOf(Any(), Any())
        val kotlin = Scene3d()
        val c = Scene3d(kernel())
        var drawn = 0
        var cut = false
        for (round in 0 until 300) {
            fun spread(by: Float) = (rnd.nextFloat() - 0.5f) * by
            val eye = if (round % 4 == 0) v(spread(6f).toDouble(), 1.0, -20.0 + spread(6f)) else v(spread(10f).toDouble(), 2.0 + rnd.nextFloat() * 6, 10.0)
            val cam = Camera.of(Obj(mapOf("eye" to eye, "look" to v(spread(8f).toDouble(), 0.0, -22.0), "fov" to Num(40.0 + rnd.nextInt(50)), "far" to Num(if (round % 3 == 0) 60.0 else 400.0))))
            val models =
                List(1 + rnd.nextInt(60)) {
                    val mesh = meshes[rnd.nextInt(meshes.size)]
                    val s = 0.3f + rnd.nextFloat() * 3
                    Model(
                        mesh,
                        floatArrayOf(spread(40f), spread(4f), -20f + spread(40f)),
                        floatArrayOf(spread(360f), spread(360f), spread(360f)),
                        when (rnd.nextInt(5)) {
                            0 -> floatArrayOf(s, s * 3, s)
                            1 -> floatArrayOf(-s, s, s)
                            else -> floatArrayOf(s, s, s)
                        },
                        rnd.nextInt(),
                        if (mesh.palette.isEmpty() || rnd.nextInt(4) == 0) null else IntArray(mesh.palette.size) { rnd.nextInt() },
                        if (rnd.nextBoolean()) Float.NaN else rnd.nextFloat(),
                        rnd.nextBoolean(),
                        rnd.nextInt(3) == 0,
                        if (rnd.nextBoolean()) textures[rnd.nextInt(2)] else null,
                    )
                }
            val fog = if (rnd.nextBoolean()) rnd.nextInt() else null
            draw(kotlin, cam, fog, models)
            draw(c, cam, fog, models)
            assertSame("round $round", kotlin, c)
            drawn += kotlin.triangles
            cut = cut || round % 4 == 0 && kotlin.triangles > 0
        }
        assertTrue("only $drawn triangles drawn", drawn > 100_000)
        assertTrue(cut)
    }

    @Test fun sameOrderForEqualDepths() {
        val cam = Camera.of(Obj(mapOf("eye" to v(0.0, 0.0, 5.0), "look" to v(0.0, 0.0, 0.0))))
        val plane = Meshes.plane(1)
        for (count in listOf(3, 40, 500)) {
            val models = List(count) { Model(plane, floatArrayOf(0f, 0f, 0f), floatArrayOf(90f, 0f, 0f), floatArrayOf(1f, 1f, 1f), 0xff000000.toInt() or it, null, 1f, false, true, null) }
            val kotlin = Scene3d()
            val c = Scene3d(kernel())
            draw(kotlin, cam, null, models)
            draw(c, cam, null, models)
            assertEquals(2 * count, kotlin.triangles)
            assertSame("$count planes", kotlin, c)
        }
    }

    @Test fun sceneReusesOrderedAndScrambledDepthPathsWithoutChangingTextureRuns() {
        val cam = Camera.of(Obj(mapOf("eye" to v(0.0, 0.0, 5.0), "look" to v(0.0, 0.0, 0.0))))
        val plane = Meshes.plane(1)
        val textures = List(3) { Any() }
        val sorted = List(600) { index ->
            Model(
                plane,
                floatArrayOf(0f, 0f, -4f + (index / 3) * 0.02f),
                floatArrayOf(90f, 0f, 0f),
                floatArrayOf(0.4f, 0.4f, 0.4f),
                0xff000000.toInt() or index,
                null,
                1f,
                false,
                true,
                textures[index % textures.size],
            )
        }
        val kotlin = Scene3d()
        kernel().use { native ->
            val c = Scene3d(native)
            for ((i, models) in listOf(sorted, sorted.shuffled(KotlinRandom(721)), sorted, sorted.asReversed(), sorted).withIndex()) {
                draw(kotlin, cam, null, models)
                draw(c, cam, null, models)
                assertEquals(1200, c.triangles)
                assertTrue(c.batches > 300)
                assertSame("ordered/random reuse $i", kotlin, c)
            }
        }
    }

    @Test fun finishRetryKeepsEqualDepthBatchOrderAndResetsBetweenFrames() {
        val transform = FloatArray(Scene3d.KERNEL_FLOATS).apply {
            this[0] = 1f; this[4] = 1f; this[8] = 1f
            this[12] = 1f; this[16] = 1f; this[20] = 1f
            this[21] = 1f; this[22] = 20f; this[23] = 1f; this[24] = 1f
            this[25] = 300f; this[26] = 800f; this[27] = 600f
            this[30] = 1f; this[31] = 1f; this[36] = 32f; this[37] = 32f
        }
        val points = floatArrayOf(0f, 0f, 3f, 0.1f, 0f, 3f, 0f, 0.1f, 3f)
        val tris = intArrayOf(0, 1, 2)
        val normals = floatArrayOf(0f, 0f, -1f)
        val uv = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f)
        val colorIndex = intArrayOf(0)
        val palette = intArrayOf(0xff224466.toInt())
        kernel().use { native ->
            val verts = FloatArray(24)
            val texs = FloatArray(24)
            val colors = IntArray(12)
            val batches = IntArray(12)
            val textures = listOf(0, 0, -1, 1)
            repeat(3) {
                native.reset()
                textures.forEachIndexed { i, texture ->
                    val size = native.add(
                        transform, 0xff102030.toInt() or i, Scene3d.KERNEL_TWO_SIDED,
                        texture, 1, points, tris, normals, null, uv, colorIndex,
                        if (i == 2) null else palette, null, null, 0f, 0f, 0f,
                    )
                    assertEquals(i + 1, size)
                }
                assertEquals(-1, native.finish(FloatArray(0), texs, colors, batches))
                assertEquals(3, native.finish(verts, texs, colors, IntArray(0)))
                val firstVerts = verts.copyOf()
                val firstTexs = texs.copyOf()
                val firstColors = colors.copyOf()
                assertEquals(3, native.finish(verts, texs, colors, batches))
                org.junit.Assert.assertArrayEquals(intArrayOf(0, 2, 0, 2, 1, -1, 3, 1, 1), batches.copyOf(9))
                org.junit.Assert.assertArrayEquals(firstVerts, verts, 0f)
                org.junit.Assert.assertArrayEquals(firstTexs, texs, 0f)
                org.junit.Assert.assertArrayEquals(firstColors, colors)
                assertEquals(0xff102032.toInt(), colors[6])
                assertEquals(0xff224466.toInt(), colors[9])
                assertEquals(0f, texs[12], 0f)
                assertEquals(32f, texs[20], 0f)
            }
        }
    }

    @Test fun sharedTextureCacheKeepsIdenticalGeometryAndCoalescesBatches() {
        val cam = Camera.of(Obj(mapOf("eye" to v(0.0, 0.0, 5.0), "look" to v(0.0, 0.0, 0.0))))
        val plane = Meshes.plane(1)
        val source = Any()
        val cache = TextureCache<Any, Any>(64, 8L * 1024 * 1024, { 256L * 256 * 4 }) { _, _ -> Any() }
        var made = 0
        fun models(shared: Boolean) = List(40) {
            val texture = if (shared) checkNotNull(cache.resolve(source, false) { made++; Any() }).shader else Any()
            Model(plane, floatArrayOf(0f, 0f, 0f), floatArrayOf(90f, 0f, 0f), floatArrayOf(1f, 1f, 1f), 0xff000000.toInt() or it, null, 1f, false, true, texture)
        }
        val separate = Scene3d()
        draw(separate, cam, null, models(false))
        val sharedModels = models(true)
        val kotlin = Scene3d()
        val c = Scene3d(kernel())
        draw(kotlin, cam, null, sharedModels)
        draw(c, cam, null, sharedModels)
        assertSame("shared cached texture", kotlin, c)
        assertEquals(80, separate.triangles)
        assertEquals(separate.triangles, kotlin.triangles)
        assertTrue(separate.batches in 40..80)
        assertEquals(1, kotlin.batches)
        assertEquals(1, made)
        for (i in 0 until kotlin.triangles * 6) {
            assertEquals(separate.verts[i].toRawBits(), kotlin.verts[i].toRawBits())
            assertEquals(separate.texs[i].toRawBits(), kotlin.texs[i].toRawBits())
        }
        for (i in 0 until kotlin.triangles * 3) assertEquals(separate.colors[i], kotlin.colors[i])
    }

    @Test fun sameDepthsForATreeOfManyFaces() {
        val obj = StringBuilder()
        val slabs = 6
        for (b in 0 until slabs) {
            val along = b % 2 == 0
            val off = (b / 2 - 1) * 0.5
            for (i in 0..7) {
                val long = (i and 1) * 2.0 - 1.0
                val thin = ((i shr 1) and 1) * 0.2 - 0.1 + off
                obj.append("v ${if (along) long else thin} ${if (along) thin else long} ${((i shr 2) and 1) - 0.5}\n")
            }
        }
        for (b in 0 until slabs) {
            for (q in listOf(listOf(1, 2, 4, 3), listOf(5, 7, 8, 6), listOf(1, 5, 6, 2), listOf(3, 4, 8, 7), listOf(1, 3, 7, 5), listOf(2, 6, 8, 4))) {
                obj.append("f ${q.joinToString(" ") { (it + 8 * b).toString() }}\n")
            }
        }
        val mesh = Meshes.parseObj(obj.toString(), Null)
        assertTrue("${mesh.bsp?.mesh?.triangles} faces in the tree", (mesh.bsp?.mesh?.triangles ?: 0) > 100)
        val rnd = Random(7)
        val kotlin = Scene3d()
        val c = Scene3d(kernel())
        for (round in 0 until 40) {
            val far = if (round % 5 == 0) 0.4 else 6.0
            val eye = v((rnd.nextDouble() - 0.5) * far, (rnd.nextDouble() - 0.5) * far, (rnd.nextDouble() - 0.5) * far)
            val cam = Camera.of(Obj(mapOf("eye" to eye, "look" to v(0.0, 0.0, 0.0))))
            val models = List(3) { Model(mesh, floatArrayOf(it * 0.7f, 0f, 0f), floatArrayOf(it * 31f, round * 17f, 0f), floatArrayOf(1f, 1f, 1f), -1, null, 0.5f, false, it == 1, null) }
            draw(kotlin, cam, null, models)
            draw(c, cam, null, models)
            assertSame("round $round", kotlin, c)
        }
    }

    @Test fun disposingUnusedCanvasDoesNotAllocateKernel() {
        var created = 0
        val owner = CanvasScene { created++; kernel() }
        owner.close()
        owner.close()
        assertNull(owner.get())
        assertEquals(0, created)
    }

    @Test fun nativeCanvasDisposalReleasesKernelAndNeverRecreatesIt() {
        val cam = Camera.of(Obj(mapOf("eye" to v(0.0, 30.0, 0.1), "look" to v(0.0, 0.0, 0.0))))
        val plane = Meshes.plane(32)
        val models = listOf(Model(plane, floatArrayOf(0f, 0f, 0f), floatArrayOf(0f, 0f, 0f), floatArrayOf(10f, 10f, 10f), -1, null, 1f, false, true, null))
        val reference = Scene3d()
        draw(reference, cam, null, models)
        assertEquals(plane.triangles, reference.triangles)
        var created = 0
        lateinit var native: NativeKernel
        var prior: Scene3d? = null
        repeat(48) {
            val owner = CanvasScene {
                created++
                kernel().also { native = it }
            }
            val scene = checkNotNull(owner.get())
            assertNotSame(prior, scene)
            assertTrue(scene === owner.get())
            draw(scene, cam, null, models)
            assertSame("lifecycle $it", reference, scene)
            owner.close()
            owner.close()
            native.close()
            assertNull(owner.get())
            assertNull(owner.get())
            try {
                native.reset()
                fail("closed native kernel accepted reset")
            } catch (_: IllegalStateException) {
            }
            try {
                native.finish(FloatArray(0), FloatArray(0), IntArray(0), IntArray(0))
                fail("closed native kernel accepted finish")
            } catch (_: IllegalStateException) {
            }
            prior = scene
        }
        assertEquals(48, created)
    }

    @Test fun kotlinCanvasFallbackUsesSameLazyLifecycle() {
        var created = 0
        val owner = CanvasScene { created++; null }
        val scene = checkNotNull(owner.get())
        assertTrue(scene === owner.get())
        assertEquals(1, created)
        owner.close()
        assertNull(owner.get())
        assertEquals(1, created)
    }

    @Test fun tooManyTrianglesIsAnError() {
        val cam = Camera.of(Obj(mapOf("eye" to v(0.0, 30.0, 0.1), "look" to v(0.0, 0.0, 0.0))))
        val plane = Meshes.plane(128)
        val one = Model(plane, floatArrayOf(0f, 0f, 0f), floatArrayOf(0f, 0f, 0f), floatArrayOf(10f, 10f, 10f), -1, null, 1f, false, true, null)
        assertTrue(2 * plane.triangles > MAX_SCENE_TRIANGLES)
        for (scene in listOf(Scene3d(), Scene3d(kernel()))) {
            try {
                draw(scene, cam, null, listOf(one, one))
                fail("drew ${scene.triangles} triangles")
            } catch (e: WidgetError) {
                assertTrue(e.message!!.contains("$MAX_SCENE_TRIANGLES"))
            }
            draw(scene, cam, null, listOf(one))
            assertEquals(plane.triangles, scene.triangles)
        }
    }

    companion object {
        @BeforeClass
        @JvmStatic
        fun build() {
            HostNative.load("scene3d.c", "mesh3d.c")
        }
    }
}
