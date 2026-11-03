package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID
import java.nio.ByteBuffer
import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi

class VisualProfileTest {
    @Test fun textureInputAddsDeclaredCompositionOffsetOnceWithoutRoundingNativeTime() {
        assertEquals(0L, visualTextureTimeUs(0, 0))
        assertEquals(600_000L, visualTextureTimeUs(0, 600_000))
        assertEquals(633_333L, visualTextureTimeUs(33_333, 600_000))
        assertEquals(1_266_666L, visualTextureTimeUs(666_666, 600_000))
        assertEquals(1_300_000L, visualTextureTimeUs(0, 1_300_000))
        assertThrows(ArithmeticException::class.java) { visualTextureTimeUs(Long.MAX_VALUE, 1) }
    }
    @OptIn(markerClass = [UnstableApi::class])
    @Test fun normalizedDecoderGeometryRetainsCodedSourceAndExactlyOneMetadataRotation() {
        for ((width, height) in listOf(320 to 180, 720 to 1280)) for (rotation in listOf(0, 90, 180, 270)) {
            val sourceId = id()
            val proof = SequenceSourceSnapshot(sourceId, "content://fixture", 1_000_000, 1024,
                "a".repeat(64), "b".repeat(64), width, height, rotation, (0 until 30).map(::renderFrameTimeUs), 0, 0)
            val sideways = rotation in setOf(90, 270)
            val normalized = Format.Builder().setWidth(if (sideways) height else width)
                .setHeight(if (sideways) width else height).setRotationDegrees(0)
                .setLabel(VISUAL_SOURCE_LABEL + sourceId).build()
            val geometry = visualSourceGeometry(listOf(proof), normalized)
            assertEquals(width, geometry.width); assertEquals(height, geometry.height)
            assertEquals(rotation, geometry.rotationDegrees)
            assertEquals(normalized.width, geometry.orientedWidth)
            assertEquals(normalized.height, geometry.orientedHeight)
            assertEquals(geometry, visualSourceGeometry(listOf(proof),
                normalized.buildUpon().setRotationDegrees(rotation).build()))
        }
    }
    @Test fun explicitNonSquareSpsIsRejectedInsteadOfStretched() {
        fun sps(aspect: Int): ByteBuffer {
            val bits = StringBuilder()
            fun binary(value: Int, count: Int) { bits.append(value.toString(2).padStart(count, '0')) }
            fun ue(value: Int) {
                val word = (value + 1).toString(2)
                bits.append("0".repeat(word.length - 1)).append(word)
            }
            binary(66, 8); binary(0, 8); binary(31, 8)
            ue(0); ue(0); ue(2); ue(1); binary(0, 1); ue(19); ue(11)
            binary(1, 1); binary(1, 1); binary(0, 1); binary(1, 1)
            binary(1, 1); binary(aspect, 8); binary(0, 1); binary(0, 1)
            bits.append('1')
            while (bits.length % 8 != 0) bits.append('0')
            val bytes = ByteArray(bits.length / 8) { bits.substring(it * 8, it * 8 + 8).toInt(2).toByte() }
            return ByteBuffer.wrap(byteArrayOf(0, 0, 0, 1, 0x67) + bytes)
        }
        renderValidateSps(sps(1))
        assertThrows(IllegalArgumentException::class.java) { renderValidateSps(sps(2)) }
    }
    @Test fun exactCanvasProfilesAndEveryVisualFieldBindImmutableApproval() {
        val source = ProjectSource(id(), "content://fixture/source", "source.mp4", 1_000_000)
        val proof = SequenceSourceSnapshot(source.id, source.uri, source.durationUs, 1024,
            "a".repeat(64), "b".repeat(64), 1280, 720, 0, (0 until 30).map(::renderFrameTimeUs), 0, 0)
        val legacy = EditProject(id(), "Visual", EditSequence(id(), listOf(source), listOf(
            SequenceClip(id(), source.id, 0, 1_000_000, 0))))
        val root = legacy.sequence
        fun project(canvas: CanvasVisual, visual: ClipVisual = ClipVisual()) =
            legacy.copy(sequence = EditSequence(root.id, root.sources, listOf(root.clips.single().copy(visual = visual)), canvas))
        val expected = listOf(1280 to 720, 720 to 720, 720 to 1280)
        CanvasAspect.entries.zip(expected).forEach { (aspect, dimensions) ->
            val current = project(CanvasVisual(aspect))
            val profile = visualRenderProfile(current)
            val plan = SequenceRenderPlan(current, 1, profile, listOf(proof))
            assertEquals(dimensions.first, plan.profile.width)
            assertEquals(dimensions.second, plan.profile.height)
            assertTrue(RenderApproval(plan).boundsText.contains("${dimensions.first}×${dimensions.second}"))
            if (aspect != CanvasAspect.LANDSCAPE) assertThrows(IllegalArgumentException::class.java) {
                SequenceRenderPlan(current, 1, SequenceRenderProfile.P720P30_V1, listOf(proof))
            }
        }
        val canvas = CanvasVisual(CanvasAspect.SQUARE)
        val neutral = SequenceRenderPlan(project(canvas), 1, visualRenderProfile(project(canvas)), listOf(proof))
        for (visual in listOf(
            ClipVisual(crop = NormalizedCrop(left = .1)), ClipVisual(rotationDegrees = 90),
            ClipVisual(mirrorX = true), ClipVisual(mirrorY = true), ClipVisual(positionX = .1),
            ClipVisual(positionY = .1), ClipVisual(scale = 1.1), ClipVisual(fitMode = VisualFitMode.FILL),
            ClipVisual(exposureEv = .1), ClipVisual(contrast = .9), ClipVisual(saturation = .9),
        )) {
            val changed = project(canvas, visual)
            val plan = SequenceRenderPlan(changed, 1, visualRenderProfile(changed), listOf(proof))
            assertNotEquals(neutral.fingerprint, plan.fingerprint)
            assertThrows(IllegalArgumentException::class.java) {
                SequenceRenderPlan(changed, 1, plan.profile, listOf(proof), fingerprint = neutral.fingerprint)
            }
        }
        assertNotEquals(neutral.fingerprint,
            SequenceRenderPlan(project(canvas.copy(rgb = 1)), 1, neutral.profile, listOf(proof)).fingerprint)
    }
    private fun id() = UUID.randomUUID().toString()
}
