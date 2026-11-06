package org.libreframe.app.studio.ui.preview

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.model.AspectRatio
import org.libreframe.app.studio.domain.model.CropRect
import org.libreframe.app.studio.domain.model.Transform
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class TransformGeometryTest {
    /** 400 x 200 canvas (2:1) whose top-left corner sits at (100, 50) on the stage. */
    private val canvas = Rect(100f, 50f, 500f, 250f)
    private val full = ElementBox(1f, 1f)
    private val eps = 1e-3f

    private val metrics = HandleMetrics(touchRadius = 24f, cornerInnerRadius = 14f, bodyInflate = 10f, minHalfExtent = 24f)
    private val snapAll = SnapSpec(thresholdPx = 6f, rotation = true, x = true, y = true)

    private fun assertOffset(expected: Offset, actual: Offset, tolerance: Float = eps) {
        assertEquals("x", expected.x, actual.x, tolerance)
        assertEquals("y", expected.y, actual.y, tolerance)
    }

    // ---- canvas --------------------------------------------------------------------------------------------------

    @Test
    fun fitCanvas_letterboxesWideAspectInTallStage() {
        val rect = TransformGeometry.fitCanvas(400f, 1000f, 16f / 9f, padding = 16f)
        assertEquals(368f, rect.width, eps)
        assertEquals(368f * 9f / 16f, rect.height, eps)
        assertEquals(16f, rect.left, eps)
        assertEquals((1000f - rect.height) / 2f, rect.top, eps)
    }

    @Test
    fun fitCanvas_pillarboxesTallAspectInWideStage() {
        val rect = TransformGeometry.fitCanvas(1000f, 500f, 9f / 16f, padding = 0f)
        assertEquals(500f, rect.height, eps)
        assertEquals(500f * 9f / 16f, rect.width, eps)
        assertEquals((1000f - rect.width) / 2f, rect.left, eps)
        assertEquals(0f, rect.top, eps)
    }

    @Test
    fun fitCanvas_matchesEveryProjectAspectRatioAndStaysCentred() {
        for (aspect in AspectRatio.entries) {
            val rect = TransformGeometry.fitCanvas(640f, 360f, aspect.ratio, padding = 12f)
            assertEquals(aspect.label, aspect.ratio, rect.width / rect.height, 1e-3f)
            assertEquals(aspect.label, 320f, rect.center.x, eps)
            assertEquals(aspect.label, 180f, rect.center.y, eps)
            assertTrue(aspect.label, rect.width <= 640f - 24f + eps && rect.height <= 360f - 24f + eps)
        }
    }

    @Test
    fun fitCanvas_degenerateInputGivesEmptyRect() {
        assertEquals(Rect.Zero, TransformGeometry.fitCanvas(0f, 100f, 1f, 8f))
        assertEquals(Rect.Zero, TransformGeometry.fitCanvas(100f, 100f, 0f, 8f))
        assertEquals(Rect.Zero, TransformGeometry.fitCanvas(100f, 100f, Float.NaN, 8f))
        val oversizedPadding = TransformGeometry.fitCanvas(100f, 100f, 1f, padding = 500f)
        assertTrue(oversizedPadding.width > 0f && oversizedPadding.height > 0f)
    }

    @Test
    fun pixelAligned_roundsEveryEdge() {
        val aligned = TransformGeometry.pixelAligned(Rect(10.4f, 20.6f, 110.5f, 90.49f))
        assertEquals(Rect(10f, 21f, 111f, 90f), aligned)
    }

    // ---- element boxes -------------------------------------------------------------------------------------------

    @Test
    fun mediaNaturalBox_containFitsInsideCanvas() {
        val sameAspect = TransformGeometry.mediaNaturalBox(16f / 9f, CropRect.FULL, 16f / 9f)
        assertEquals(1f, sameAspect.widthFraction, eps)
        assertEquals(1f, sameAspect.heightFraction, eps)

        val wideInTall = TransformGeometry.mediaNaturalBox(16f / 9f, CropRect.FULL, 9f / 16f)
        assertEquals(1f, wideInTall.widthFraction, eps)
        assertEquals((9f / 16f) / (16f / 9f), wideInTall.heightFraction, eps)

        val tallInWide = TransformGeometry.mediaNaturalBox(9f / 16f, CropRect.FULL, 16f / 9f)
        assertEquals((9f / 16f) / (16f / 9f), tallInWide.widthFraction, eps)
        assertEquals(1f, tallInWide.heightFraction, eps)
    }

    @Test
    fun mediaNaturalBox_followsCropAspect() {
        val halfWidthCrop = CropRect(left = 0.25f, top = 0f, right = 0.75f, bottom = 1f)
        assertEquals(16f / 9f * 0.5f, TransformGeometry.cropAspect(16f / 9f, halfWidthCrop), eps)
        val box = TransformGeometry.mediaNaturalBox(16f / 9f, halfWidthCrop, 16f / 9f)
        assertEquals(0.5f, box.widthFraction, eps)
        assertEquals(1f, box.heightFraction, eps)
    }

    @Test
    fun cropAspect_survivesDegenerateInput() {
        val empty = CropRect(left = 0.5f, top = 0f, right = 0.5f, bottom = 1f)
        assertEquals(2f, TransformGeometry.cropAspect(2f, empty), eps)
        assertEquals(16f / 9f, TransformGeometry.cropAspect(0f, CropRect.FULL), eps)
        assertEquals(16f / 9f, TransformGeometry.cropAspect(Float.NaN, CropRect.FULL), eps)
    }

    @Test
    fun textNaturalBox_isNormalisedAndNeverCollapses() {
        val box = TransformGeometry.textNaturalBox(360f, 72f, 1280, 720)
        assertEquals(360f / 1280f, box.widthFraction, eps)
        assertEquals(0.1f, box.heightFraction, eps)
        val tiny = TransformGeometry.textNaturalBox(0f, 0f, 1280, 720)
        assertEquals(0.02f, tiny.widthFraction, eps)
        assertEquals(0.02f, tiny.heightFraction, eps)
    }

    @Test
    fun boxOf_placesCentreAndExtentsFromTheTransform() {
        val box = TransformGeometry.boxOf(Transform(x = 0.25f, y = -0.5f, scale = 0.5f), ElementBox(1f, 0.5f), canvas)
        assertOffset(Offset(300f + 100f, 150f - 100f), box.center)
        assertEquals(100f, box.halfWidth, eps)
        assertEquals(25f, box.halfHeight, eps)
        assertEquals(0f, box.rotationDegrees, eps)
    }

    @Test
    fun orientedBox_cornersRotateClockwiseOnScreen() {
        val box = OrientedBox(Offset(300f, 150f), halfWidth = 100f, halfHeight = 50f, rotationDegrees = 90f)
        val corners = box.corners()
        assertOffset(Offset(350f, 50f), corners[0])
        assertOffset(Offset(350f, 250f), corners[1])
        assertOffset(Offset(250f, 250f), corners[2])
        assertOffset(Offset(250f, 50f), corners[3])
    }

    @Test
    fun orientedBox_boundsOfRotatedBox() {
        val box = OrientedBox(Offset(300f, 150f), halfWidth = 100f, halfHeight = 50f, rotationDegrees = 45f)
        val half = (100f + 50f) * 0.70710678f
        val bounds = box.bounds()
        assertEquals(300f - half, bounds.left, eps)
        assertEquals(300f + half, bounds.right, eps)
        assertEquals(150f - half, bounds.top, eps)
        assertEquals(150f + half, bounds.bottom, eps)
        val upright = OrientedBox(Offset(0f, 0f), 30f, 10f, 0f).bounds()
        assertEquals(Rect(-30f, -10f, 30f, 10f), upright)
    }

    @Test
    fun orientedBox_worldAndLocalRoundTrip() {
        val box = OrientedBox(Offset(280f, 140f), 90f, 40f, 33f)
        val local = Offset(37f, -12f)
        assertOffset(local, box.toLocal(box.toWorld(local)), 1e-2f)
        assertOffset(box.center, box.toWorld(Offset.Zero))
    }

    @Test
    fun orientedBox_containsHonoursRotationAndMinimumExtent() {
        val bar = OrientedBox(Offset(300f, 150f), halfWidth = 100f, halfHeight = 10f, rotationDegrees = 90f)
        assertTrue(bar.contains(Offset(300f, 60f)))
        assertFalse(bar.contains(Offset(380f, 150f)))
        assertTrue(bar.contains(Offset(320f, 150f), minHalfExtent = 24f))
        assertFalse(bar.contains(Offset(330f, 150f), minHalfExtent = 24f))
        assertTrue(bar.contains(Offset(330f, 150f), minHalfExtent = 24f, inflate = 10f))
    }

    // ---- gesture maths -------------------------------------------------------------------------------------------

    @Test
    fun transformed_appliesPanZoomAndTwistFromTheStartValue() {
        val start = Transform(x = 0.1f, y = 0.2f, scale = 1f, rotationDegrees = 10f)
        val result = TransformGeometry.transformed(start, Offset(40f, -20f), zoom = 1.5f, rotationDegrees = 15f, canvas = canvas)
        assertEquals(0.2f, result.x, eps)
        assertEquals(0.1f, result.y, eps)
        assertEquals(1.5f, result.scale, eps)
        assertEquals(25f, result.rotationDegrees, eps)
    }

    @Test
    fun transformed_pinchAndTwistKeepTheElementCentre() {
        val start = Transform(x = 0.3f, y = -0.2f, scale = 0.8f, rotationDegrees = -20f)
        val result = TransformGeometry.transformed(start, Offset.Zero, zoom = 2f, rotationDegrees = 30f, canvas = canvas)
        assertEquals(start.x, result.x, 0f)
        assertEquals(start.y, result.y, 0f)
        val before = TransformGeometry.boxOf(start, full, canvas).center
        val after = TransformGeometry.boxOf(result, full, canvas).center
        assertOffset(before, after)
    }

    @Test
    fun scaledFromHandle_isTheRatioOfDistancesFromTheCentre() {
        val start = Transform(scale = 1.2f)
        val centre = Offset(300f, 150f)
        val doubled = TransformGeometry.scaledFromHandle(start, centre, Offset(400f, 150f), Offset(500f, 150f))
        assertEquals(2.4f, doubled.scale, eps)
        val halved = TransformGeometry.scaledFromHandle(start, centre, Offset(400f, 150f), Offset(350f, 150f))
        assertEquals(0.6f, halved.scale, eps)
        val diagonal = TransformGeometry.scaledFromHandle(start, centre, Offset(400f, 150f), Offset(300f, 250f))
        assertEquals(1.2f, diagonal.scale, eps)
    }

    @Test
    fun scaledFromHandle_toleratesGrabbingTheCentre() {
        val result = TransformGeometry.scaledFromHandle(Transform(), Offset(10f, 10f), down = Offset(10f, 10f), current = Offset(18f, 10f))
        assertTrue(result.scale.isFinite())
        assertEquals(2f, result.scale, eps)
    }

    @Test
    fun angles_followScreenClockwiseConvention() {
        val origin = Offset.Zero
        assertEquals(0f, TransformGeometry.angleDegrees(origin, Offset(1f, 0f)), eps)
        assertEquals(90f, TransformGeometry.angleDegrees(origin, Offset(0f, 1f)), eps)
        assertEquals(180f, abs(TransformGeometry.angleDegrees(origin, Offset(-1f, 0f))), eps)
        assertEquals(-90f, TransformGeometry.angleDegrees(origin, Offset(0f, -1f)), eps)
    }

    @Test
    fun angleDelta_takesTheShortestTurnAcrossTheSeam() {
        assertEquals(20f, TransformGeometry.angleDelta(170f, -170f), eps)
        assertEquals(-20f, TransformGeometry.angleDelta(-170f, 170f), eps)
        assertEquals(10f, TransformGeometry.angleDelta(20f, 30f), eps)
    }

    @Test
    fun rotated_addsToTheStartRotation() {
        assertEquals(75f, TransformGeometry.rotated(Transform(rotationDegrees = 30f), 45f).rotationDegrees, eps)
    }

    @Test
    fun normalizeDegrees_wrapsIntoHalfOpenRange() {
        assertEquals(-170f, TransformGeometry.normalizeDegrees(190f), eps)
        assertEquals(170f, TransformGeometry.normalizeDegrees(-190f), eps)
        assertEquals(180f, TransformGeometry.normalizeDegrees(180f), eps)
        assertEquals(180f, TransformGeometry.normalizeDegrees(-180f), eps)
        assertEquals(0f, TransformGeometry.normalizeDegrees(360f), eps)
        assertEquals(0.5f, TransformGeometry.normalizeDegrees(720.5f), eps)
        assertEquals(0f, TransformGeometry.normalizeDegrees(Float.NaN), 0f)
        assertEquals(0f, TransformGeometry.normalizeDegrees(Float.POSITIVE_INFINITY), 0f)
    }

    // ---- limits --------------------------------------------------------------------------------------------------

    @Test
    fun clamp_keepsScaleInsideTheContractRange() {
        assertEquals(Transform.MIN_SCALE, TransformGeometry.clamp(Transform(scale = 0.001f), full, canvas).scale, 0f)
        assertEquals(Transform.MAX_SCALE, TransformGeometry.clamp(Transform(scale = 50f), full, canvas).scale, 0f)
        assertEquals(1.7f, TransformGeometry.clamp(Transform(scale = 1.7f), full, canvas).scale, 0f)
    }

    @Test
    fun clamp_leavesValidPlacementUntouched() {
        val valid = Transform(x = 0.1f, y = -0.1f, scale = 2f, rotationDegrees = 15f)
        assertEquals(valid, TransformGeometry.clamp(valid, full, canvas))
    }

    @Test
    fun clamp_keepsAtLeastEightPercentOfTheBoundsOnTheCanvas() {
        // 400 x 200 element: 8 % of 400 = 32 px must stay inside, so the centre may reach 0.5 + 0.5 - 0.08 = 0.92.
        val far = TransformGeometry.clamp(Transform(x = 5f, y = -5f), full, canvas)
        assertEquals(0.92f, far.x, eps)
        assertEquals(-0.92f, far.y, eps)
        val small = TransformGeometry.clamp(Transform(x = -9f), ElementBox(0.1f, 0.1f), canvas)
        assertEquals(-(200f + 20f - 3.2f) / 400f, small.x, eps)
    }

    @Test
    fun clamp_usesTheRotatedBounds() {
        val bar = ElementBox(1f, 0.5f)
        val turned = TransformGeometry.clamp(Transform(x = 9f, y = 9f, rotationDegrees = 90f), bar, canvas)
        // Rotated 90 degrees the 400 x 100 bar occupies 100 x 400 pixels.
        assertEquals((200f + 50f - 8f) / 400f, turned.x, 1e-2f)
        assertEquals((100f + 200f - 32f) / 200f, turned.y, 1e-2f)
    }

    @Test
    fun clamp_alwaysLeavesTheMinimumVisibleOverlapOnEveryAxis() {
        val natural = ElementBox(0.6f, 0.3f)
        for (rotation in listOf(0f, 30f, 45f, 90f, 135f, -60f)) {
            for (scale in listOf(0.05f, 0.5f, 1f, 4f, 8f)) {
                for (offset in listOf(-9f, -1.5f, 0f, 2f, 9f)) {
                    val result = TransformGeometry.clamp(Transform(x = offset, y = -offset, scale = scale, rotationDegrees = rotation), natural, canvas)
                    val bounds = TransformGeometry.boxOf(result, natural, canvas).bounds()
                    val overlapX = min(bounds.right, canvas.right) - max(bounds.left, canvas.left)
                    val overlapY = min(bounds.bottom, canvas.bottom) - max(bounds.top, canvas.top)
                    val label = "rotation=$rotation scale=$scale offset=$offset"
                    assertTrue(label, overlapX >= min(0.08f * bounds.width, canvas.width) - 0.05f)
                    assertTrue(label, overlapY >= min(0.08f * bounds.height, canvas.height) - 0.05f)
                }
            }
        }
    }

    @Test
    fun clamp_replacesNonFiniteValues() {
        val result = TransformGeometry.clamp(Transform(x = Float.NaN, y = Float.POSITIVE_INFINITY, scale = Float.NaN, rotationDegrees = Float.NaN), full, canvas)
        assertEquals(0f, result.x, 0f)
        assertEquals(0f, result.y, 0f)
        assertEquals(1f, result.scale, 0f)
        assertEquals(0f, result.rotationDegrees, 0f)
    }

    @Test
    fun quantize_roundsToPersistedPrecisionAndNormalisesRotation() {
        val result = TransformGeometry.quantize(Transform(x = 0.123456f, y = -0.987654f, scale = 1.23449f, rotationDegrees = 190.04f))
        assertEquals(0.1235f, result.x, 1e-6f)
        assertEquals(-0.9877f, result.y, 1e-6f)
        assertEquals(1.234f, result.scale, 1e-6f)
        assertEquals(-170f, result.rotationDegrees, 1e-4f)
    }

    @Test
    fun quantize_isIdempotentAndNeverProducesNegativeZero() {
        val noisy = Transform(x = -0.00001f, y = 0.00004f, scale = 1.0004f, rotationDegrees = -0.04f)
        val once = TransformGeometry.quantize(noisy)
        assertEquals(once, TransformGeometry.quantize(once))
        assertEquals(0f.toRawBits(), once.x.toRawBits())
        assertEquals(0f.toRawBits(), once.y.toRawBits())
        assertEquals(0f.toRawBits(), once.rotationDegrees.toRawBits())
        assertEquals(1f, once.scale, 0f)
    }

    // ---- snapping ------------------------------------------------------------------------------------------------

    @Test
    fun snap_centresWithinTheThresholdOnly() {
        val half = ElementBox(0.5f, 0.5f)
        val near = TransformGeometry.snap(Transform(x = 0.01f, y = -0.02f), half, canvas, snapAll)
        assertEquals(0f, near.transform.x, 1e-6f)
        assertEquals(0f, near.transform.y, 1e-6f)
        assertEquals(setOf(SnapGuide(GuideKind.CENTER_X), SnapGuide(GuideKind.CENTER_Y), SnapGuide(GuideKind.ROTATION, 0f)), near.guides.toSet())

        val far = TransformGeometry.snap(Transform(x = 0.02f, y = 0.04f), half, canvas, snapAll)
        assertEquals(0.02f, far.transform.x, 1e-6f)
        assertEquals(0.04f, far.transform.y, 1e-6f)
        assertEquals(listOf(SnapGuide(GuideKind.ROTATION, 0f)), far.guides)
    }

    @Test
    fun snap_alignsTheElementEdgesToTheCanvasEdges() {
        val half = ElementBox(0.5f, 0.5f)
        // Element bounds are 200 x 100: its left edge is 5 px from the canvas left edge.
        val left = TransformGeometry.snap(Transform(x = -95f / 400f), half, canvas, SnapSpec(6f, rotation = false, x = true, y = false))
        assertEquals(-0.25f, left.transform.x, 1e-5f)
        assertEquals(listOf(SnapGuide(GuideKind.LEFT_EDGE)), left.guides)

        val right = TransformGeometry.snap(Transform(x = 95f / 400f), half, canvas, SnapSpec(6f, rotation = false, x = true, y = false))
        assertEquals(0.25f, right.transform.x, 1e-5f)
        assertEquals(listOf(SnapGuide(GuideKind.RIGHT_EDGE)), right.guides)

        val top = TransformGeometry.snap(Transform(y = -47f / 200f), half, canvas, SnapSpec(6f, rotation = false, x = false, y = true))
        assertEquals(-0.25f, top.transform.y, 1e-5f)
        assertEquals(listOf(SnapGuide(GuideKind.TOP_EDGE)), top.guides)

        val bottom = TransformGeometry.snap(Transform(y = 47f / 200f), half, canvas, SnapSpec(6f, rotation = false, x = false, y = true))
        assertEquals(0.25f, bottom.transform.y, 1e-5f)
        assertEquals(listOf(SnapGuide(GuideKind.BOTTOM_EDGE)), bottom.guides)
    }

    @Test
    fun snap_prefersTheNearestCandidateAndTheCentreOnTies() {
        // A full-width element: centre, left and right edge candidates are all |delta| away, the centre must win.
        val tie = TransformGeometry.snap(Transform(x = 4f / 400f), full, canvas, SnapSpec(6f, rotation = false, x = true, y = false))
        assertEquals(0f, tie.transform.x, 1e-6f)
        assertEquals(listOf(SnapGuide(GuideKind.CENTER_X)), tie.guides)

        // 402 px wide element 4 px right of centre: its left edge is 3 px from the canvas edge, which beats the 4 px centre.
        val wide = ElementBox(1.005f, 1f)
        val edge = TransformGeometry.snap(Transform(x = 4f / 400f), wide, canvas, SnapSpec(6f, rotation = false, x = true, y = false))
        assertEquals(listOf(SnapGuide(GuideKind.LEFT_EDGE)), edge.guides)
        assertEquals(1f / 400f, edge.transform.x, 1e-5f)
    }

    @Test
    fun snap_rotationDetentsEngageWithinThreeDegrees() {
        fun rotation(degrees: Float) = TransformGeometry.snapRotation(Transform(rotationDegrees = degrees), snapAll)
        assertEquals(45f, rotation(44f).transform.rotationDegrees, 0f)
        assertEquals(listOf(SnapGuide(GuideKind.ROTATION, 45f)), rotation(44f).guides)
        assertEquals(0f, rotation(2.9f).transform.rotationDegrees, 0f)
        assertEquals(3.1f, rotation(3.1f).transform.rotationDegrees, 0f)
        assertTrue(rotation(3.1f).guides.isEmpty())
        assertEquals(48.5f, rotation(48.5f).transform.rotationDegrees, 0f)
        assertEquals(-45f, rotation(-44f).transform.rotationDegrees, 0f)
        assertEquals(180f, rotation(181f).transform.rotationDegrees, 0f)
        assertEquals(180f, rotation(-179f).transform.rotationDegrees, 0f)
        assertEquals(0f, rotation(359f).transform.rotationDegrees, 0f)
        assertEquals(90f, rotation(92f).transform.rotationDegrees, 0f)
    }

    @Test
    fun snap_distinctDetentsAreDistinctGuides() {
        val first = TransformGeometry.snapRotation(Transform(rotationDegrees = 1f), snapAll).guides.single()
        val second = TransformGeometry.snapRotation(Transform(rotationDegrees = 44f), snapAll).guides.single()
        assertFalse(first == second)
        assertEquals(first, TransformGeometry.snapRotation(Transform(rotationDegrees = -1f), snapAll).guides.single())
    }

    @Test
    fun snap_skipsPropertiesTheGestureIsNotChanging() {
        val small = ElementBox(0.5f, 0.5f) // far from every canvas edge, so only the centre candidates are in range
        val transform = Transform(x = 0.005f, y = 0.005f, rotationDegrees = 2f)
        val none = TransformGeometry.snap(transform, small, canvas, SnapSpec.None)
        assertEquals(transform, none.transform)
        assertTrue(none.guides.isEmpty())

        val rotationOnly = TransformGeometry.snap(transform, small, canvas, SnapSpec(6f, rotation = true, x = false, y = false))
        assertEquals(0f, rotationOnly.transform.rotationDegrees, 0f)
        assertEquals(0.005f, rotationOnly.transform.x, 0f)

        val xOnly = TransformGeometry.snap(transform, small, canvas, SnapSpec(6f, rotation = false, x = true, y = false))
        assertEquals(0f, xOnly.transform.x, 1e-6f)
        assertEquals(0.005f, xOnly.transform.y, 0f)
        assertEquals(2f, xOnly.transform.rotationDegrees, 0f)
    }

    @Test
    fun snap_measuresEdgesWithTheRotatedBounds() {
        val bar = ElementBox(0.5f, 0.25f) // 200 x 50 px, turned to 50 x 200 px by a quarter turn
        val spec = SnapSpec(6f, rotation = false, x = true, y = true)
        val result = TransformGeometry.snap(Transform(x = -(200f - 25f - 4f) / 400f, rotationDegrees = 90f), bar, canvas, spec)
        assertEquals(-(200f - 25f) / 400f, result.transform.x, 1e-4f)
        assertTrue(SnapGuide(GuideKind.LEFT_EDGE) in result.guides)
    }

    @Test
    fun resolve_clampsSnapsAndQuantisesInOnePass() {
        val raw = Transform(x = 0.0123456f, y = 40f, scale = 0.4999f, rotationDegrees = 44.2f)
        val result = TransformGeometry.resolve(raw, full, canvas, snapAll)
        assertEquals(0f, result.transform.x, 0f)
        assertEquals(45f, result.transform.rotationDegrees, 0f)
        assertEquals(0.5f, result.transform.scale, 1e-6f)
        // Rotated 45 degrees the 200 x 100 element has 212 px square bounds, so y may reach 0.5 + 0.53 - 0.085.
        assertEquals(0.945f, result.transform.y, 0.01f)
        assertTrue(SnapGuide(GuideKind.ROTATION, 45f) in result.guides)
        assertTrue(SnapGuide(GuideKind.CENTER_X) in result.guides)
        assertEquals(result.transform, TransformGeometry.quantize(result.transform))
    }

    @Test
    fun resolve_isStableWhenAppliedToItsOwnOutput() {
        val first = TransformGeometry.resolve(Transform(x = 0.3f, y = -0.2f, scale = 1.3f, rotationDegrees = 12f), full, canvas, SnapSpec.None)
        val second = TransformGeometry.resolve(first.transform, full, canvas, SnapSpec.None)
        assertEquals(first.transform, second.transform)
    }

    // ---- handles -------------------------------------------------------------------------------------------------

    private val handleBox = OrientedBox(Offset(300f, 150f), halfWidth = 100f, halfHeight = 50f, rotationDegrees = 0f)
    private val rotateHandle = Offset(300f, 150f - 50f - 28f)

    private fun hit(point: Offset, box: OrientedBox = handleBox, handle: Offset? = rotateHandle, enabled: Boolean = true) =
        TransformGeometry.hitHandle(box, handle, point, metrics, enabled)

    @Test
    fun hitHandle_resolvesInDeterministicPriorityOrder() {
        assertEquals(HandleHit.ROTATE, hit(rotateHandle))
        assertEquals(HandleHit.ROTATE, hit(Offset(318f, 72f)))
        assertEquals(HandleHit.CORNER, hit(Offset(200f, 100f)))
        assertEquals(HandleHit.CORNER, hit(Offset(210f, 108f)))
        assertEquals(HandleHit.BODY, hit(Offset(300f, 150f)))
        assertEquals(HandleHit.BODY, hit(Offset(260f, 150f)))
        assertEquals(HandleHit.CORNER, hit(Offset(185f, 85f)))
        assertEquals(HandleHit.BODY, hit(Offset(408f, 150f)))
        assertEquals(HandleHit.NONE, hit(Offset(600f, 600f)))
        assertEquals(HandleHit.NONE, hit(Offset(300f, 28f)))
    }

    @Test
    fun hitHandle_withoutHandlesOnlyTheBodyRemains() {
        assertEquals(HandleHit.BODY, hit(Offset(200f, 100f), enabled = false))
        assertEquals(HandleHit.NONE, hit(rotateHandle, enabled = false))
        assertEquals(HandleHit.BODY, hit(Offset(300f, 150f), enabled = false))
        assertEquals(HandleHit.NONE, hit(Offset(185f, 85f), enabled = false))
    }

    @Test
    fun hitHandle_tinyElementsKeepA48DpBodyTarget() {
        val tiny = OrientedBox(Offset(300f, 150f), halfWidth = 5f, halfHeight = 5f, rotationDegrees = 0f)
        assertEquals(HandleHit.BODY, hit(Offset(318f, 150f), box = tiny, handle = null))
        assertEquals(HandleHit.BODY, hit(Offset(300f, 128f), box = tiny, handle = null))
        assertEquals(HandleHit.NONE, hit(Offset(360f, 150f), box = tiny, handle = null))
    }

    @Test
    fun hitHandle_followsTheBoxRotation() {
        val turned = handleBox.copy(rotationDegrees = 90f)
        assertEquals(HandleHit.BODY, hit(Offset(300f, 240f), box = turned, handle = null))
        assertEquals(HandleHit.NONE, hit(Offset(390f, 150f), box = turned, handle = null))
        val corner = turned.corners()[0]
        assertEquals(HandleHit.CORNER, hit(corner, box = turned, handle = null))
    }

    @Test
    fun rotationHandlePosition_prefersAboveThenBelowThenClamps() {
        val box = OrientedBox(Offset(300f, 150f), 100f, 50f, 0f)
        assertOffset(Offset(300f, 72f), TransformGeometry.rotationHandlePosition(box, 28f, Rect(0f, 0f, 600f, 300f)))
        assertOffset(Offset(300f, 228f), TransformGeometry.rotationHandlePosition(box, 28f, Rect(0f, 100f, 600f, 300f)))
        assertOffset(Offset(300f, 100f), TransformGeometry.rotationHandlePosition(box, 28f, Rect(0f, 100f, 600f, 200f)))
    }

    @Test
    fun rotationHandlePosition_followsTheRotatedTopEdge() {
        val box = OrientedBox(Offset(300f, 150f), 100f, 50f, 90f)
        assertOffset(Offset(300f + 78f, 150f), TransformGeometry.rotationHandlePosition(box, 28f, Rect(0f, 0f, 600f, 300f)))
    }

    // ---- nudges --------------------------------------------------------------------------------------------------

    @Test
    fun nudges_moveScaleAndRotateWithinLimits() {
        val start = Transform(x = 0.1f, scale = 1f, rotationDegrees = 10f, opacity = 0.5f)
        assertEquals(0.15f, TransformGeometry.nudged(start, 0.05f, 0f, full, canvas).x, 1e-6f)
        assertEquals(0.05f, TransformGeometry.nudged(start, 0f, 0.05f, full, canvas).y, 1e-6f)
        assertEquals(1.1f, TransformGeometry.scaledBy(start, 1.1f, full, canvas).scale, 1e-6f)
        assertEquals(25f, TransformGeometry.rotatedBy(start, 15f, full, canvas).rotationDegrees, 1e-6f)
        assertEquals(Transform.MAX_SCALE, TransformGeometry.scaledBy(start.copy(scale = 7.9f), 1.1f, full, canvas).scale, 0f)
        assertEquals(Transform.MIN_SCALE, TransformGeometry.scaledBy(start.copy(scale = 0.051f), 0.5f, full, canvas).scale, 0f)
        assertEquals(0.5f, TransformGeometry.nudged(start, 0.05f, 0f, full, canvas).opacity, 0f)
    }

    @Test
    fun nudges_stopAtTheOffCanvasLimit() {
        val atLimit = TransformGeometry.clamp(Transform(x = 3f), full, canvas)
        val again = TransformGeometry.nudged(atLimit, 0.05f, 0f, full, canvas)
        assertEquals(atLimit.x, again.x, 1e-3f)
    }

    @Test
    fun rotatedBy_wrapsAroundTheSeam() {
        assertEquals(-170f, TransformGeometry.rotatedBy(Transform(rotationDegrees = 175f), 15f, full, canvas).rotationDegrees, 1e-4f)
    }

    @Test
    fun reset_restoresPlacementButKeepsOtherProperties() {
        val flipped = Transform(x = 0.4f, y = -0.3f, scale = 2.5f, rotationDegrees = 77f, opacity = 0.3f, flipHorizontal = true, crop = CropRect(0.1f, 0f, 1f, 1f))
        val reset = TransformGeometry.reset(flipped, full, canvas)
        assertEquals(Transform(opacity = 0.3f, flipHorizontal = true, crop = CropRect(0.1f, 0f, 1f, 1f)), reset)
    }
}
