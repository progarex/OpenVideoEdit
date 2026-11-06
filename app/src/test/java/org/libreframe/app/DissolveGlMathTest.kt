package org.libreframe.app

import java.nio.ByteBuffer
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class DissolveGlMathTest {
    @Test fun dissolveShaderSpecializesOnlyBindingsWithoutOpaqueSamplerParameters() {
        val a = EditingGlSnippets.dissolveSource("A")
        val b = EditingGlSnippets.dissolveSource("B")
        assertTrue(a.contains("vec3 sourcePixelA(vec2 source)"))
        assertTrue(a.contains("vec3 visualA()"))
        assertTrue(a.contains("texture2D(uSourceA, (uMatrixA *"))
        assertTrue(a.contains("uInverseA *"))
        assertTrue(a.contains("uCropA.xy"))
        assertTrue(a.contains("uAdjustA)"))
        assertFalse(a.contains("samplerExternalOES"))
        assertFalse(b.contains("samplerExternalOES"))
        val bindings = Regex("(sourcePixel|visual|uSource|uMatrix|uInverse|uCrop|uAdjust)B\\b")
        assertEquals(a, bindings.replace(b) { it.groupValues[1] + "A" })
        assertEquals(5, Regex("sourcePixelA\\(").findAll(a).count())
        assertThrows(IllegalArgumentException::class.java) { EditingGlSnippets.dissolveSource("C") }
    }

    @Test fun repeatedSourceUsesTheSelectedClipVisualNotTheFirstSourceMatch() {
        val source = UUID.randomUUID().toString()
        val first = SequenceClip(UUID.randomUUID().toString(), source, 0, 1_000_000, 0,
            visual = ClipVisual(scale = .8, exposureEv = .25))
        val later = SequenceClip(UUID.randomUUID().toString(), source, 0, 1_000_000, 2_000_000,
            visual = ClipVisual(scale = 1.2, mirrorX = true, exposureEv = -.25))
        val input = CrossDissolveInput(later.id, source, 200_000, 6, 1.0)
        val actual = DissolveGlMath.clipForInput(listOf(first, later), input)
        assertSame(later, actual)
        assertEquals(1.2, actual.visual.scale, 0.0)
        assertEquals(-.25, actual.visual.exposureEv, 0.0)
        assertTrue(actual.visual.mirrorX)
    }

    @Test fun editingGraphRejectsMissingClipAndMismatchedSourceInsteadOfGuessing() {
        val clip = SequenceClip(UUID.randomUUID().toString(), UUID.randomUUID().toString(), 0, 1_000_000, 0)
        val input = CrossDissolveInput(clip.id, UUID.randomUUID().toString(), 0, 0, 1.0)
        assertThrows(IllegalArgumentException::class.java) { DissolveGlMath.clipForInput(listOf(clip), input) }
        assertThrows(IllegalArgumentException::class.java) {
            DissolveGlMath.clipForInput(listOf(clip), input.copy(clipId = UUID.randomUUID().toString(), sourceId = clip.sourceId))
        }
    }

    @Test fun gpuRgbaReadbackFlipsOnlyRowsAndPreservesAlpha() {
        val rgba = ByteBuffer.wrap(byteArrayOf(
            1, 2, 3, 4, 5, 6, 7, 8,
            9, 10, 11, 12, 13, 14, 15, 16,
        ))
        assertArrayEquals(intArrayOf(0x0C090A0B, 0x100D0E0F, 0x04010203, 0x08050607),
            DissolveGlMath.topLeftArgb(rgba, 2, 2))
        assertEquals(0, rgba.position())
    }

    @Test fun gpuRgbaReadbackUsesUnsignedChannelsWithoutCpuBlending() {
        val rgba = ByteBuffer.wrap(byteArrayOf(-1, -128, -2, -1))
        assertArrayEquals(intArrayOf(0xFFFF80FE.toInt()), DissolveGlMath.topLeftArgb(rgba, 1, 1))
    }

    @Test fun sourcePtsVerificationIncludesExactlyOneMicrosecondButNotMore() {
        val expected = DissolveGlMath.sourceTimeNs(700_000)
        assertEquals(700_000_000L, expected)
        assertTrue(DissolveGlMath.matchesSourceTime(expected, expected))
        assertTrue(DissolveGlMath.matchesSourceTime(expected - 1_000, expected))
        assertTrue(DissolveGlMath.matchesSourceTime(expected + 1_000, expected))
        assertFalse(DissolveGlMath.matchesSourceTime(expected - 1_001, expected))
        assertFalse(DissolveGlMath.matchesSourceTime(expected + 1_001, expected))
        assertFalse(DissolveGlMath.matchesSourceTime(-1, 0))
    }

    @Test fun encoderTimeUsesCanonicalNanosecondsNotRoundedMicroseconds() {
        assertEquals(0L, DissolveGlMath.presentationTimeNs(0, 0))
        assertEquals(33_333_333L, DissolveGlMath.presentationTimeNs(1, 33_333))
        assertEquals(66_666_667L, DissolveGlMath.presentationTimeNs(2, 66_667))
        assertEquals(600_000_000L, DissolveGlMath.presentationTimeNs(18, 600_000))
        assertEquals(1_666_666_667L, DissolveGlMath.presentationTimeNs(50, 1_666_667))
    }

    @Test fun rejectsNoncanonicalProjectClock() {
        assertThrows(IllegalArgumentException::class.java) { DissolveGlMath.presentationTimeNs(18, 599_999) }
        assertThrows(IllegalArgumentException::class.java) { DissolveGlMath.presentationTimeNs(-1, 0) }
        assertThrows(IllegalArgumentException::class.java) { DissolveGlMath.presentationTimeNs(301, 10_033_333) }
    }

    @Test fun rejectsUnboundedOrMalformedReadbackAndSourceTime() {
        assertThrows(IllegalArgumentException::class.java) { DissolveGlMath.topLeftArgb(ByteBuffer.allocate(4), 0, 1) }
        assertThrows(IllegalArgumentException::class.java) { DissolveGlMath.topLeftArgb(ByteBuffer.allocate(3), 1, 1) }
        assertThrows(IllegalArgumentException::class.java) { DissolveGlMath.sourceTimeNs(-1) }
        assertThrows(ArithmeticException::class.java) { DissolveGlMath.sourceTimeNs(Long.MAX_VALUE) }
    }
}
