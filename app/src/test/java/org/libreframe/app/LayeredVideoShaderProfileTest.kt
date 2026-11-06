package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test

class LayeredVideoShaderProfileTest {
    @Test fun thirdRoleSpecializesExactlyTheExistingLinearSamplingMathWithoutChangingLegacyAdmission() {
        val legacy = EditingGlSnippets.dissolveSource("A")
        val layered = EditingGlSnippets.layeredVideoOverlaySource()
        val bindings = Regex("(sourcePixel|visual|uSource|uMatrix|uInverse|uCrop|uAdjust)C\\b")
        assertEquals(legacy, bindings.replace(layered) { it.groupValues[1] + "A" })
        assertFalse(layered.contains("samplerExternalOES"))
        assertEquals(5, Regex("sourcePixelC\\(").findAll(layered).count())
        assertThrows(IllegalArgumentException::class.java) { EditingGlSnippets.dissolveSource("C") }
        assertThrows(IllegalArgumentException::class.java) { EditingGlSnippets.dissolveSource("D") }
    }
}
