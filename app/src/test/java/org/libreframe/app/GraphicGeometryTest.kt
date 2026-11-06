package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class GraphicGeometryTest {
    @Test fun fractionalBoxFitsBothCanvasDimensionsAndRotatedAspect() {
        val base = overlay()
        val landscape = GraphicGeometry(200, 100, 1280, 720, base)
        assertEquals(.25, landscape.width, 1e-12)
        assertEquals(160.0 / 720, landscape.height, 1e-12)
        val turned = GraphicGeometry(200, 100, 1280, 720, base.copy(rotationDegrees = 90))
        assertEquals(90.0 / 1280, turned.width, 1e-12)
        assertEquals(.25, turned.height, 1e-12)
        val portrait = GraphicGeometry(200, 100, 720, 1280, base)
        assertEquals(.25, portrait.width, 1e-12)
        assertEquals(90.0 / 1280, portrait.height, 1e-12)
    }

    @Test fun clockwiseQuarterTurnsShareExactTopLeftSamplingAndEndExclusiveBounds() {
        val points = listOf(.75 to .25, .25 to .25, .25 to .75, .75 to .75)
        listOf(0, 90, 180, 270).forEachIndexed { index, rotation ->
            val geometry = GraphicGeometry(16, 16, 720, 720, overlay().copy(rotationDegrees = rotation))
            val uv = requireNotNull(geometry.sourceUv(.5 + geometry.width * .25, .5 - geometry.height * .25))
            assertEquals(points[index].first, uv.first, 1e-12)
            assertEquals(points[index].second, uv.second, 1e-12)
            assertNull(geometry.sourceUv(.5 + geometry.width / 2, .5))
            assertNull(geometry.sourceUv(.5, .5 + geometry.height / 2))
        }
    }

    @Test fun edgePlacementClipsButDoesNotRepositionOrDestroyTransparentNodes() {
        val layer = overlay().copy(centerX = 0.0, centerY = 1.0, opacity = 0.0)
        val geometry = GraphicGeometry(16, 16, 1280, 720, layer)
        assertEquals(0.0, geometry.centerX, 0.0); assertEquals(1.0, geometry.centerY, 0.0)
        assertNotNull(geometry.sourceUv(0.0, 1.0))
        assertTrue(graphicVisibleAt(layer, layer.startUs))
        assertFalse(graphicVisibleAt(layer, layer.endUs))
        assertFalse(graphicVisibleAt(layer.copy(visible = false), layer.startUs))
        assertFalse(graphicVisibleAt(layer, layer.startUs - 1))
    }

    @Test fun normalAlphaUsesLinearLightAndAppliesCoverageAndOpacityOnlyOnce() {
        for (background in listOf(0.0, .18, 1.0)) {
            assertEquals(background, graphicNormalAlpha(background, 1.0, 1.0, 0.0), 0.0)
            assertEquals(1.0, graphicNormalAlpha(background, 1.0, 1.0, 1.0), 0.0)
            assertEquals(background * .5 + .5, graphicNormalAlpha(background, 1.0, 1.0, .5), 1e-12)
            assertEquals(background * .75 + .25, graphicNormalAlpha(background, 1.0, .5, .5), 1e-12)
            assertEquals(background, graphicNormalAlpha(background, .8, 0.0, 1.0), 0.0)
        }
        assertEquals(.21404114048223255, graphicSrgbToLinear(.5), 1e-12)
        assertNotEquals(.5, graphicNormalAlpha(0.0, .5, 1.0, 1.0), 1e-12)
        val firstThenSecond = graphicNormalAlpha(graphicNormalAlpha(0.0, 1.0, 1.0, 1.0), 0.0, 1.0, .5)
        val reversed = graphicNormalAlpha(graphicNormalAlpha(0.0, 0.0, 1.0, .5), 1.0, 1.0, 1.0)
        assertEquals(.5, firstThenSecond, 1e-12); assertEquals(1.0, reversed, 1e-12)
    }

    @Test fun rasterOwnershipHasIndependentBoundedBitmapAndTextureBudgets() {
        repeat(3) { GraphicRasterBudget.acquireBitmap(GraphicLimits.PIXELS); GraphicRasterBudget.acquireTexture(GraphicLimits.PIXELS) }
        try {
            assertEquals(GraphicLimits.TOTAL_PIXELS, GraphicRasterBudget.snapshot().pixels)
            assertThrows(IllegalArgumentException::class.java) { GraphicRasterBudget.acquireBitmap(1) }
            assertThrows(IllegalArgumentException::class.java) { GraphicRasterBudget.acquireTexture(1) }
        } finally {
            repeat(3) { GraphicRasterBudget.releaseTexture(GraphicLimits.PIXELS); GraphicRasterBudget.releaseBitmap(GraphicLimits.PIXELS) }
        }
        assertEquals(GraphicRasterResources(0, 0, 0, 0), GraphicRasterBudget.snapshot())
    }

    private fun overlay() = GraphicOverlay(UUID.randomUUID().toString(), UUID.randomUUID().toString(), 10, 100)
}
