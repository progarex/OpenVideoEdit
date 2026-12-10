package org.libreframe.app.studio.ui.timeline

import org.junit.Assert.assertEquals
import org.junit.Test
import org.libreframe.app.studio.presentation.transitionSeams
import org.libreframe.app.studio.presentation.projectOf
import org.libreframe.app.studio.presentation.vclip

class TransitionMarkersTest {
    @Test
    fun `crowded joins have non-overlapping targets and the panel can still traverse every join`() {
        val project = projectOf((0..10).map { vclip("$it", it * 100_000L, 100_000L) })
        val seams = transitionSeams(project)
        val visible = spacedSeams(seams, 100_000L, 900_000L, 300_000L)
        assertEquals(listOf(100_000L, 400_000L, 700_000L), visible.map { it.timeUs })
        assertEquals(10, seams.size)
    }
}
