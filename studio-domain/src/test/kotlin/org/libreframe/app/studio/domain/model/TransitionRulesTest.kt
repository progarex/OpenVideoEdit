package org.libreframe.app.studio.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.libreframe.app.studio.domain.SEC
import org.libreframe.app.studio.domain.media
import org.libreframe.app.studio.domain.overlay
import org.libreframe.app.studio.domain.project
import org.libreframe.app.studio.domain.tclip
import org.libreframe.app.studio.domain.vclip

class TransitionRulesTest {
    private val transition = Transition("t", "a", "b", TransitionType.CROSS_DISSOLVE, 400_000L)

    private fun seam(
        tailUs: Long = SEC,
        headUs: Long = SEC,
        leftDurationUs: Long = 2 * SEC,
        rightDurationUs: Long = 2 * SEC,
    ): Project = project(
        listOf(
            vclip("a", 0L, leftDurationUs, srcInUs = SEC, media = media(durationUs = SEC + leftDurationUs + tailUs)),
            vclip("b", leftDurationUs, rightDurationUs, srcInUs = headUs),
        ),
    )

    private fun Project.changeClip(id: String, change: (Clip) -> Clip): Project = copy(
        tracks = tracks.map { track -> track.copy(clips = track.clips.map { if (it.id == id) change(it) else it }) },
    )

    @Test
    fun originalPersistedNamesAndNewTypesRoundTripWithoutChangingTheTransitionNode() {
        for (type in TransitionType.entries) {
            val node = transition.copy(type = type, durationUs = 100_001L)
            val encoded = Json.encodeToString(node)
            assertTrue(encoded.contains("\"type\":\"${type.name}\""))
            assertEquals(node, Json.decodeFromString<Transition>(encoded))
        }
        for (name in listOf("CROSS_DISSOLVE", "WIPE_LEFT", "SLIDE_LEFT")) {
            val original = """{"id":"t","leftClipId":"a","rightClipId":"b","type":"$name","durationUs":400000}"""
            assertEquals(transition.copy(type = TransitionType.valueOf(name)), Json.decodeFromString<Transition>(original))
        }
    }

    @Test
    fun exactMaximumRetainsTheOddMicrosecondAllowedByTheRightHead() {
        val p = seam(tailUs = 50_001L, headUs = 50_000L)
        assertEquals(100_001L, TransitionRules.maxDurationUs(p, "a", "b"))
        assertNull(TransitionRules.validate(p.copy(transitions = listOf(transition.copy(durationUs = 100_001L)))))
        assertNotNull(TransitionRules.validate(p.copy(transitions = listOf(transition.copy(durationUs = 100_002L)))))
        assertEquals(100_000L, TransitionRules.maxDurationUs(seam(tailUs = 50_000L, headUs = 50_001L), "a", "b"))
    }

    @Test
    fun insufficientHandlesReturnNoSupportedDurationInsteadOfRoundingOrClamping() {
        for (p in listOf(seam(tailUs = 0L), seam(headUs = 0L), seam(tailUs = 50_000L, headUs = 49_999L))) {
            assertEquals(0L, TransitionRules.maxDurationUs(p, "a", "b"))
            assertNotNull(TransitionRules.validate(p.copy(transitions = listOf(transition.copy(durationUs = 100_000L)))))
        }
        assertEquals(2 * SEC, TransitionRules.maxDurationUs(seam(tailUs = 10 * SEC, headUs = 10 * SEC), "a", "b"))
    }

    @Test
    fun eachHalfIsBoundedByItsParticipatingTimelineClip() {
        val shortLeft = seam(leftDurationUs = 100_001L)
        assertEquals(100_001L, TransitionRules.maxDurationUs(shortLeft, "a", "b"))
        val shortRight = seam(rightDurationUs = 100_001L)
        assertEquals(100_000L, TransitionRules.maxDurationUs(shortRight, "a", "b"))

        val p = project(
            listOf(
                vclip("a", 0L, 2 * SEC, srcInUs = SEC),
                vclip("b", 2 * SEC, 200_001L, srcInUs = SEC),
                vclip("c", 2 * SEC + 200_001L, 2 * SEC, srcInUs = SEC),
            ),
        ).copy(
            transitions = listOf(
                transition.copy(durationUs = 200_000L),
                Transition("u", "b", "c", TransitionType.WIPE_LEFT, 200_001L),
            ),
        )
        assertNull(TransitionRules.validate(p))
        val incomingEnd = TransitionRules.seamUs(p, p.transitions[0]) + 100_000L
        val outgoingStart = TransitionRules.seamUs(p, p.transitions[1]) - 100_000L
        assertTrue(incomingEnd <= outgoingStart)
        assertNotNull(TransitionRules.validate(p.copy(transitions = listOf(transition.copy(durationUs = 200_001L)))))
    }

    @Test
    fun gapsOverlapsReversedAndNonAdjacentSeamsAreRejected() {
        val base = seam()
        val cases = listOf(
            base.changeClip("b") { it.copy(startInTimelineUs = it.startInTimelineUs + 1L) },
            base.changeClip("b") { it.copy(startInTimelineUs = it.startInTimelineUs - 1L) },
            base.copy(transitions = listOf(transition.copy(leftClipId = "b", rightClipId = "a"))),
            base.copy(
                tracks = listOf(base.mainTrack.copy(clips = base.mainTrack.clips + vclip("middle", SEC, SEC))),
            ),
        )
        for ((index, p) in cases.withIndex()) {
            val transitions = p.transitions.ifEmpty { listOf(transition) }
            assertNotNull("case $index", TransitionRules.validate(p.copy(transitions = transitions)))
            assertEquals(0L, TransitionRules.maxDurationUs(p, transitions.single().leftClipId, transitions.single().rightClipId))
        }
    }

    @Test
    fun overlayAudioAndVirtualClipsCannotParticipate() {
        val base = seam()
        val overlayOnly = project(emptyList(), overlay("o", 1, *base.mainTrack.clips.toTypedArray()))
        val noVideo = base.changeClip("a") { it.copy(media = it.media!!.copy(hasVideo = false)) }
        val virtual = base.changeClip("a") { tclip("a", 0L, 2 * SEC) }
        for (p in listOf(overlayOnly, noVideo, virtual)) {
            assertNotNull(TransitionRules.validate(p.copy(transitions = listOf(transition))))
            assertEquals(0L, TransitionRules.maxDurationUs(p, "a", "b"))
        }
    }

    @Test
    fun speedHasAPlainExplicitRejection() {
        for (speed in listOf(0.5f, 2f, Float.NaN)) {
            val p = seam().changeClip("a") { it.copy(speed = speed) }.copy(transitions = listOf(transition))
            assertTrue(TransitionRules.validate(p)!!.contains("normal speed (1x)"))
            assertEquals(0L, TransitionRules.maxDurationUs(p, "a", "b"))
        }
    }

    @Test
    fun durationBoundsAreStrictAndEveryTransitionTypeUsesTheSameGeometry() {
        for (type in TransitionType.entries) {
            for (duration in listOf(100_000L, 400_001L, 2_000_000L)) {
                val p = seam().copy(transitions = listOf(transition.copy(type = type, durationUs = duration)))
                assertNull(TransitionRules.validate(p))
                assertEquals(2 * SEC, TransitionRules.seamUs(p, p.transitions.single()))
                assertEquals(4 * SEC, p.totalDurationUs)
            }
        }
        for (duration in listOf(Long.MIN_VALUE, -1L, 0L, 99_999L, 2_000_001L, Long.MAX_VALUE)) {
            assertTrue(
                TransitionRules.validate(seam().copy(transitions = listOf(transition.copy(durationUs = duration))))!!
                    .contains("duration must be between"),
            )
        }
    }

    @Test
    fun invalidShapeAndSourceRangesAreRejectedButUnreachableUrisAreMetadataOnly() {
        val base = seam()
        val badTransitions = listOf(
            listOf(transition.copy(id = " ")),
            listOf(transition.copy(leftClipId = "")),
            listOf(transition.copy(rightClipId = "a")),
            listOf(transition.copy(rightClipId = "missing")),
            listOf(transition, transition),
            listOf(transition, transition.copy(id = "other")),
        )
        for (transitions in badTransitions) assertNotNull(TransitionRules.validate(base.copy(transitions = transitions)))
        for (badLeft in listOf(
            base.clip("a")!!.copy(sourceInUs = -1L),
            base.clip("a")!!.copy(sourceOutUs = 0L),
            base.clip("a")!!.copy(sourceOutUs = Long.MAX_VALUE),
            base.clip("a")!!.copy(startInTimelineUs = Long.MAX_VALUE),
        )) {
            assertNotNull(TransitionRules.validate(base.changeClip("a") { badLeft }.copy(transitions = listOf(transition))))
        }
        val unavailable = base.changeClip("a") { it.copy(media = it.media!!.copy(uri = "content://revoked/missing")) }
            .copy(transitions = listOf(transition))
        assertNull(TransitionRules.validate(unavailable))
    }
}
