package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class StaticTitleRenderPlanTest {
    @Test fun offGridTitleTimesSampleFrameStartsWithoutChangingSourceOrTitleTimes() {
        val title = title().copy(startUs = 33_334, endUs = 100_001)
        val plan = plan(title)
        assertEquals(listOf(2, 3), (0 until plan.schedule.frameCount).filter { title.visibleAt(plan.schedule.frame(it).projectTimeUs) })
        assertEquals(33_334L, plan.project.sequence.staticTitle!!.startUs)
        assertEquals(100_001L, plan.project.sequence.staticTitle!!.endUs)
    }

    @Test fun positiveIntervalWithoutOutputFrameCannotBecomeApproved() {
        val error = assertThrows(IllegalArgumentException::class.java) { plan(title().copy(startUs = 1, endUs = 2)) }
        assertTrue(error.message.orEmpty().contains("TITLE_NO_SAMPLED_FRAME"))
    }

    @Test fun titlePlanBindsEveryStyleFieldAndFontLayoutRasterReceipt() {
        val title = title()
        val a = plan(title)
        for (changed in listOf(
            title.copy(text = "Changed"), title.copy(rgb = 0x336699), title.copy(bold = true),
            title.copy(startUs = 1), title.copy(alignment = TitleAlignment.END), title.copy(fontSize = .07),
            title.copy(box = title.box.copy(top = .6)),
        )) assertNotEquals(a.fingerprint, plan(changed).fingerprint)
        val other = requireNotNull(a.titleProof).copy(rasterSha256 = "d".repeat(64))
        val b = SequenceRenderPlan(a.project, 0, a.profile, a.sources, titleProof = other)
        assertNotEquals(a.fingerprint, b.fingerprint)
        val padded = SequenceRenderPlan(a.project, 0, a.profile, a.sources,
            titleProof = requireNotNull(a.titleProof).copy(layoutPaddingRight = 1))
        assertNotEquals(a.fingerprint, padded.fingerprint)
        assertThrows(IllegalArgumentException::class.java) {
            SequenceRenderPlan(a.project, 0, a.profile, a.sources, titleProof = other, fingerprint = a.fingerprint)
        }
        assertThrows(IllegalArgumentException::class.java) { SequenceRenderPlan(a.project, 0, a.profile, a.sources) }
    }

    @Test fun legacyTitleHashPolicyIsStillReadableAndDistinctFromInkAwareLayout() {
        val value = title()
        val current = plan(value)
        val legacyProof = requireNotNull(current.titleProof).copy(profile = LEGACY_TITLE_RENDER_PROFILE,
            titleFingerprint = titleFingerprint(value, LEGACY_TITLE_RENDER_PROFILE))
        val legacy = SequenceRenderPlan(current.project, current.projectRevision, current.profile, current.sources,
            titleProof = legacyProof)
        assertNotEquals(current.fingerprint, legacy.fingerprint)
        assertEquals(15, legacyProof.fields().size)
        assertEquals(17, requireNotNull(current.titleProof).fields().size)
        assertEquals(legacy.fingerprint, SequenceRenderPlan(current.project, current.projectRevision, current.profile,
            current.sources, titleProof = legacyProof, fingerprint = legacy.fingerprint).fingerprint)
    }

    private fun plan(title: StaticTitle): SequenceRenderPlan {
        val source = ProjectSource(UUID(0, 1).toString(), "content://original", "original.mp4", 1_000_000)
        val project = EditProject(UUID(0, 2).toString(), "Title", EditSequence(UUID(0, 3).toString(),
            listOf(source), listOf(SequenceClip(UUID(0, 4).toString(), source.id, 0, 1_000_000, 0))), 0, 0)
            .withTitle(TitleChange(title, CanvasVisual()))
        val sourceProof = SequenceSourceSnapshot(source.id, source.uri, source.durationUs, 1024,
            "a".repeat(64), "b".repeat(64), 320, 180, 0, (0 until 30).map(::renderFrameTimeUs), 0, 0)
        val proof = TitleRenderProof(TITLE_RENDER_PROFILE, titleFingerprint(title), 1280, 720, 29, "test-build",
            "sans-serif:${if (title.bold) "BOLD" else "NORMAL"}:root:FIRSTSTRONG_LTR", "UNKNOWN",
            "c".repeat(64), "e".repeat(64), 1, 200, 520, 800, 570)
        return SequenceRenderPlan(project, 0, SequenceRenderProfile.P720P30_V1, listOf(sourceProof), titleProof = proof)
    }

    private fun title() = StaticTitle(UUID(0, 5).toString(), "Manual", 0, 500_000)
}
