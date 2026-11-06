package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class LayeredVideoStateTest {
    @Test fun eitherTypedInsertionOrderProducesTheSameFullGraph() {
        val base = project()
        val node = overlay(base)
        val transition = transition(base)
        val pipFirst = base.withVideoOverlay(VideoOverlayChange(node)).withTransition(TransitionChange(transition))
        val seamFirst = base.withTransition(TransitionChange(transition)).withVideoOverlay(VideoOverlayChange(node))
        assertEquals(pipFirst, seamFirst)
        assertTrue(pipFirst.requiresLayeredVideoRender)
        assertTrue(pipFirst.requiresPcmPreparation)
        assertEquals(base.sources, pipFirst.sources)
        assertEquals(base.sequence.clips, pipFirst.sequence.clips)
        assertEquals(base.outputDurationUs, pipFirst.outputDurationUs)
        assertEquals(base.sequence.musicTracks, pipFirst.sequence.musicTracks)
        assertEquals(ClipAudio(muted = true), node.audio)
        val one = EditProject.create("Append under PiP", "content://layered/base", "base.mp4", 2_000_000)
        val independent = source("independent")
        val oldPip = one.withVideoOverlay(VideoOverlayChange(VideoOverlay(id(), independent.id, 0, 1_000_000, 0), independent))
        val appended = appendVideoProject(oldPip, source("new-base"), id())
        assertEquals(2, appended.sequence.clips.size)
        assertEquals(3, appended.videoSources.size)
        assertEquals(oldPip.sequence.videoOverlay, appended.sequence.videoOverlay)
    }

    @Test fun removeTransitionUndoRedoKeepsSequentialPipBothMusicSlotsAndReferences() {
        val original = ProjectEditState(combined())
        val removed = apply(original, EditAction.SetTransition(TransitionChange(null)), "remove")
        assertNull(removed.project.sequence.crossDissolve)
        assertEquals(original.project.sequence.videoOverlay, removed.project.sequence.videoOverlay)
        assertEquals(original.project.sequence.clips, removed.project.sequence.clips)
        assertEquals(original.project.sources, removed.project.sources)
        assertEquals(original.project.sequence.musicTracks, removed.project.sequence.musicTracks)
        assertTrue(removed.project.requiresLayeredVideoRender)
        assertEquals(original.project, apply(removed, EditAction.Undo).project)
        val redone = apply(apply(removed, EditAction.Undo), EditAction.Redo)
        assertEquals(removed.project, redone.project)
        assertEquals(original.referencedMedia, redone.referencedMedia)
    }

    @Test fun pipRemovalKeepsSharedBaseSourceAndDissolveAndHistoricalReferences() {
        val initial = ProjectEditState(combined())
        val removed = apply(initial, EditAction.SetVideoOverlay(VideoOverlayChange(null)), "remove")
        assertNull(removed.project.sequence.videoOverlay)
        assertFalse(removed.project.requiresLayeredVideoRender)
        assertEquals(initial.project.sources, removed.project.sources)
        assertEquals(initial.project.sequence.crossDissolve, removed.project.sequence.crossDissolve)
        assertEquals(initial.project.sequence.musicTracks, removed.project.sequence.musicTracks)
        assertEquals(initial.project, apply(removed, EditAction.Undo).project)
        assertEquals(initial.referencedMedia, removed.referencedMedia)
    }

    @Test fun combinedAudioEditsAndReceiptFirstRetriesRetainEveryUnchangedNode() {
        val initial = ProjectEditState(combined())
        val change = AudioChange(mapOf(initial.selectedClipId!! to ClipAudio(true, -2000)),
            overlayAudio = ClipAudio(false, -9000))
        val action = EditAction.SetAudio(change)
        val saved = apply(initial, action, "audio")
        assertSame(saved, EditCommands.apply(saved, 0, "audio", action))
        assertEquals(initial.project.sequence.crossDissolve, saved.project.sequence.crossDissolve)
        assertEquals(initial.project.sequence.videoOverlay!!.copy(audio = change.overlayAudio!!), saved.project.sequence.videoOverlay)
        assertEquals(initial.project.sequence.musicTracks, saved.project.sequence.musicTracks)
        val removed = apply(saved, EditAction.SetVideoOverlay(VideoOverlayChange(null)), "remove")
        assertSame(removed, EditCommands.apply(removed, saved.revision, "remove", EditAction.SetVideoOverlay(VideoOverlayChange(null))))
        assertEquals(saved.project, apply(removed, EditAction.Undo).project)
    }

    @Test fun hiddenMutedSharedOriginalRemainsPinnedButIndependentClocksNeverRemap() {
        val p = combined()
        val node = p.sequence.videoOverlay!!.copy(visible = false, opacity = 0.0)
        val hidden = p.withVideoOverlay(VideoOverlayChange(node))
        assertTrue(hidden.renderSourceIds.contains(node.sourceId))
        assertTrue(hidden.renderSourceUris.contains(p.sources.single { it.id == node.sourceId }.uri))
        val base = p.sequence.clips[1]
        assertEquals(base.sourceId, node.sourceId)
        assertNotEquals(base.sourceTimeUs(800_000), node.sourceTimeUs(800_000))
        invalid { hidden.requireSingleClipWorkflow() }
        invalid { speedProject(hidden, base.id, ClipSpeed.HALF) }
    }

    @Test fun fifthMediaSourceRejectsAtomicallyRatherThanDroppingEitherMusicSlot() {
        val p = combined()
        val source = source("third-original")
        val before = ProjectEditState(p)
        val error = assertThrows(IllegalArgumentException::class.java) {
            apply(before, EditAction.SetVideoOverlay(VideoOverlayChange(p.sequence.videoOverlay!!.copy(sourceId = source.id), source)))
        }
        assertTrue(error.message!!.contains("VIDEO_OVERLAY_SOURCE_CAP"))
        assertEquals(4, before.project.sources.size)
        assertEquals(2, before.project.sequence.musicTracks.size)
        assertEquals(p, before.project)
        assertTrue(before.history.isEmpty())
    }

    @Test fun nonmonotoneBaseAndMoreThanTwoBaseIdentitiesFailWithoutAutoCorrection() {
        val p = combined()
        val clips = p.sequence.clips
        invalid { moveProject(p.withTransition(TransitionChange(null)), clips.last().id, 0) }
        invalid { duplicateProject(p, clips.last().id, id()) }
        val third = source("third")
        invalid {
            p.withAudio(AudioChange(secondMusic = MusicEdit.Remove)).let {
                val s = it.sequence
                EditSequence(s.id, s.sources + third, s.clips + SequenceClip(id(), third.id, 0, 100_000, s.durationUs),
                    s.canvas, s.staticTitle, s.musicTrack, s.graphicAssets, s.graphicOverlays, s.captionTrack,
                    s.crossDissolve, s.videoOverlay, s.secondMusicTrack)
            }
        }
    }

    @Test fun forgedHistoryCannotDiscardRemainingPipOrSecondMusicSlot() {
        val initial = ProjectEditState(combined())
        val removed = apply(initial, EditAction.SetTransition(TransitionChange(null)))
        val wrong = removed.project.withVideoOverlay(VideoOverlayChange(null))
        invalid { ProjectEditState(wrong, removed.revision, listOf(removed.history.single().copy(after = wrong))) }
        val wrongAudio = removed.project.withAudio(AudioChange(secondMusic = MusicEdit.Remove))
        invalid { ProjectEditState(wrongAudio, removed.revision, listOf(removed.history.single().copy(after = wrongAudio))) }
    }

    private fun combined(): EditProject = project().let { it.withVideoOverlay(VideoOverlayChange(overlay(it))).withTransition(TransitionChange(transition(it))) }
    private fun project(): EditProject {
        val a = source("a")
        val b = source("b")
        val m0 = source("music0")
        val m1 = source("music1")
        return EditProject(id(), "Layered", EditSequence(id(), listOf(a, b, m0, m1), listOf(
            SequenceClip(id(), a.id, 100_000, 700_000, 0),
            SequenceClip(id(), b.id, 200_000, 800_000, 600_000),
            SequenceClip(id(), a.id, 1_000_000, 1_600_000, 1_200_000)),
            CanvasVisual(), musicTrack = MusicTrack(id(), m0.id, 0, 400_000, 0),
            secondMusicTrack = MusicTrack(id(), m1.id, 0, 500_000, 100_000)), 7, 11)
    }
    private fun overlay(p: EditProject) = VideoOverlay(id(), p.sequence.clips[1].sourceId, 500_000, 1_300_000, 400_000)
    private fun transition(p: EditProject) = CrossDissolveTransition(id(), p.sequence.clips[0].id, p.sequence.clips[1].id)
    private fun source(name: String) = ProjectSource(id(), "content://layered/$name", "$name.mp4", 2_000_000)
    private fun apply(s: ProjectEditState, a: EditAction, op: String = id()) = EditCommands.apply(s, s.revision, op, a)
    private fun invalid(block: () -> Unit) { assertThrows(IllegalArgumentException::class.java) { block() } }
    private fun id() = UUID.randomUUID().toString()
}
