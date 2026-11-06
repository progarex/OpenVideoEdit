package org.libreframe.app.studio.domain.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.audio
import org.libreframe.app.studio.domain.overlay
import org.libreframe.app.studio.domain.project

class ProjectExtensionsTest {
    @Test
    fun withoutSoloEveryUnmutedTrackIsAudible() {
        val p = project(emptyList(), audio("a", 0), overlay("o", 1))
        for (track in p.tracks) assertTrue(track.id, p.isAudible(track))
    }

    @Test
    fun aMutedTrackIsSilent() {
        val p = project(emptyList(), audio("a", 0, muted = true), audio("b", 1))
        assertFalse(p.isAudible(p.track("a")!!))
        assertTrue(p.isAudible(p.track("b")!!))
    }

    @Test
    fun soloSilencesEveryOtherTrackIncludingTheMainTrack() {
        val p = project(emptyList(), audio("a", 0, solo = true), audio("b", 1), overlay("o", 1))
        assertTrue(p.isAudible(p.track("a")!!))
        assertFalse(p.isAudible(p.track("b")!!))
        assertFalse(p.isAudible(p.track("o")!!))
        assertFalse(p.isAudible(p.mainTrack))
    }

    @Test
    fun aMutedSoloTrackStaysSilentAndSilencesTheRest() {
        val p = project(emptyList(), audio("a", 0, solo = true, muted = true), audio("b", 1))
        assertFalse(p.isAudible(p.track("a")!!))
        assertFalse(p.isAudible(p.track("b")!!))
    }

    @Test
    fun severalSoloTracksAreAllAudible() {
        val p = project(emptyList(), audio("a", 0, solo = true), audio("b", 1, solo = true), audio("c", 2))
        assertTrue(p.isAudible(p.track("a")!!))
        assertTrue(p.isAudible(p.track("b")!!))
        assertFalse(p.isAudible(p.track("c")!!))
    }

    @Test
    fun hiddenAndLockedDoNotChangeAudibility() {
        val p = project(emptyList(), overlay("o", 1, locked = true))
        val hidden = p.track("o")!!.copy(hidden = true)
        assertTrue(p.isAudible(p.track("o")!!))
        assertTrue(p.isAudible(hidden))
    }
}
