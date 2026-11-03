package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer

class VisualYuvPixelsTest {
    @Test fun cachedPlaneDescriptorsPreservePaddedInterleavedBuffersAndEveryOrientation() {
        for (direct in listOf(false, true)) for (chromaStride in listOf(1, 2)) {
            fun buffer(size: Int) = if (direct) ByteBuffer.allocateDirect(size) else ByteBuffer.allocate(size)
            val y = buffer(8 * 8 + 5).apply { position(5) }
            val shared = buffer(8 * 4 + 8)
            val u = (if (chromaStride == 2) shared.duplicate() else buffer(8 * 4 + 3)).apply { position(3) }
            val vOrigin = if (chromaStride == 2) 4 else 7
            val v = (if (chromaStride == 2) shared.duplicate() else buffer(8 * 4 + 7)).apply { position(vOrigin) }
            for (row in 0 until 8) for (x in 0 until 6) y.put(5 + row * 8 + x, (30 + row * 15 + x * 8).toByte())
            for (row in 0 until 4) for (x in 0 until 3) {
                u.put(3 + row * 8 + x * chromaStride, (95 + row * 5 + x * 4).toByte())
                v.put(vOrigin + row * 8 + x * chromaStride, (160 - row * 4 - x * 5).toByte())
            }
            val planes = listOf(VisualYuvPlane(y, 8, 1), VisualYuvPlane(u, 8, chromaStride), VisualYuvPlane(v, 8, chromaStride))
            for (rotation in listOf(0, 90, 180, 270)) {
                val rgba = buffer(4 * 4 * 6)
                assertTrue(convertVisualYuvToRgba(planes, 1, 1, 4, 6, rotation, rgba) { false })
                val width = if (rotation in listOf(90, 270)) 6 else 4
                val height = if (rotation in listOf(90, 270)) 4 else 6
                for (cy in 0 until 6) for (cx in 0 until 4) {
                    val sx = cx + 1; val sy = cy + 1
                    val expected = visualYuvRgb(y.get(5 + sy * 8 + sx).toInt() and 255,
                        u.get(3 + sy / 2 * 8 + sx / 2 * chromaStride).toInt() and 255,
                        v.get(vOrigin + sy / 2 * 8 + sx / 2 * chromaStride).toInt() and 255)
                    val ox: Int
                    val oy: Int
                    when (rotation) {
                        0 -> { ox = cx; oy = cy }
                        90 -> { ox = 5 - cy; oy = cx }
                        180 -> { ox = 3 - cx; oy = 5 - cy }
                        else -> { ox = cy; oy = 3 - cx }
                    }
                    val offset = ((height - 1 - oy) * width + ox) * 4
                    assertEquals(expected shr 16 and 255, rgba.get(offset).toInt() and 255)
                    assertEquals(expected shr 8 and 255, rgba.get(offset + 1).toInt() and 255)
                    assertEquals(expected and 255, rgba.get(offset + 2).toInt() and 255)
                    assertEquals(255, rgba.get(offset + 3).toInt() and 255)
                }
            }
            assertEquals(5, y.position()); assertEquals(3, u.position()); assertEquals(vOrigin, v.position())
        }
    }

    @Test fun conversionCancellationNeverPublishesPartialPixelsAsACompleteFrame() {
        val planes = List(3) { VisualYuvPlane(ByteBuffer.allocate(16), 4, 1) }
        val output = ByteBuffer.allocate(64)
        var rows = 0
        assertFalse(convertVisualYuvToRgba(planes, 0, 0, 4, 4, 0, output) { ++rows > 1 })
        assertEquals(2, rows)
    }
}
