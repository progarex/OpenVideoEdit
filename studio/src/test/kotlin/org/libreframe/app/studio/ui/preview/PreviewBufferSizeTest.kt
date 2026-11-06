package org.libreframe.app.studio.ui.preview

import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.model.AspectRatio
import kotlin.math.abs
import kotlin.math.min

class PreviewBufferSizeTest {
    @Test
    fun standardRatiosGetTheNamedSizes() {
        assertEquals(IntSize(1280, 720), previewBufferSize(AspectRatio.R16_9))
        assertEquals(IntSize(720, 1280), previewBufferSize(AspectRatio.R9_16))
        assertEquals(IntSize(720, 720), previewBufferSize(AspectRatio.R1_1))
        assertEquals(IntSize(960, 720), previewBufferSize(AspectRatio.R4_3))
        assertEquals(IntSize(720, 960), previewBufferSize(AspectRatio.R3_4))
        assertEquals(IntSize(720, 900), previewBufferSize(AspectRatio.R4_5))
        assertEquals(IntSize(1680, 720), previewBufferSize(AspectRatio.R21_9))
    }

    @Test
    fun everyRatioKeepsItsShapeWithEvenSides() {
        AspectRatio.entries.forEach { aspect ->
            val size = previewBufferSize(aspect)
            assertEquals("${aspect.label} short side", PREVIEW_BUFFER_SHORT_SIDE_PX, min(size.width, size.height))
            assertEquals("${aspect.label} width even", 0, size.width % 2)
            assertEquals("${aspect.label} height even", 0, size.height % 2)
            val shape = size.width.toFloat() / size.height
            assertTrue("${aspect.label} shape $shape vs ${aspect.ratio}", abs(shape - aspect.ratio) < 0.01f)
        }
    }
}
