package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test

class VisualGeometryTest {
    @Test fun everyRotationMirrorCanvasAndFitModeHasNonsingularPixelCenterRoundTrip() {
        for (aspect in CanvasAspect.entries) for (rotation in listOf(0, 90, 180, 270))
            for (mirrorX in listOf(false, true)) for (mirrorY in listOf(false, true))
                for (fit in VisualFitMode.entries) for (scale in listOf(.1, 1.0, 4.0)) {
                    val geometry = VisualGeometry(1280, 720, CanvasVisual(aspect),
                        ClipVisual(NormalizedCrop(.1, .2, .9, .8), rotation, mirrorX, mirrorY, .125, -.25, scale, fit))
                    for (point in listOf(VisualPoint(128.5, 144.5), VisualPoint(640.5, 360.5), VisualPoint(1151.5, 575.5))) {
                        val canvas = geometry.sourceToCanvas(point.x, point.y)
                        val original = geometry.canvasToSource(canvas.x, canvas.y)
                        assertEquals(point.x, original.x, 1e-8)
                        assertEquals(point.y, original.y, 1e-8)
                        val matrix = geometry.inverseMatrix()
                        assertEquals(point.x, matrix[0] * canvas.x + matrix[3] * canvas.y + matrix[6], .01)
                        assertEquals(point.y, matrix[1] * canvas.x + matrix[4] * canvas.y + matrix[7], .01)
                    }
                }
    }

    @Test fun independentlyKnownClockwiseMirrorFitAndFillCornersMatch() {
        val canvas = CanvasVisual(CanvasAspect.SQUARE)
        val fit = VisualGeometry(1280, 720, canvas, ClipVisual())
        assertEquals(VisualPoint(0.0, 157.5), fit.sourceToCanvas(0.0, 0.0))
        assertEquals(VisualPoint(720.0, 562.5), fit.sourceToCanvas(1280.0, 720.0))
        val rotated = VisualGeometry(1280, 720, canvas, ClipVisual(rotationDegrees = 90))
        assertEquals(VisualPoint(562.5, 0.0), rotated.sourceToCanvas(0.0, 0.0))
        val mirrored = VisualGeometry(1280, 720, canvas, ClipVisual(rotationDegrees = 90, mirrorX = true))
        assertEquals(VisualPoint(562.5, 720.0), mirrored.sourceToCanvas(0.0, 0.0))
        val fill = VisualGeometry(1280, 720, canvas, ClipVisual(fitMode = VisualFitMode.FILL))
        assertEquals(VisualPoint(-280.0, 0.0), fill.sourceToCanvas(0.0, 0.0))
        assertEquals(VisualPoint(1000.0, 720.0), fill.sourceToCanvas(1280.0, 720.0))
    }

    @Test fun onePixelCropIsAllowedButSubpixelCropIsRejected() {
        VisualGeometry(1280, 720, CanvasVisual(), ClipVisual(crop = NormalizedCrop(0.0, 0.0, 1.0 / 1280, 1.0 / 720)))
        VisualGeometry(1280, 720, CanvasVisual(), ClipVisual(crop = NormalizedCrop(.1, .1, .1 + 1.0 / 1280, .1 + 1.0 / 720)))
        assertThrows(IllegalArgumentException::class.java) {
            VisualGeometry(1280, 720, CanvasVisual(), ClipVisual(crop = NormalizedCrop(0.0, 0.0, .5 / 1280, 1.0)))
        }
    }
}
