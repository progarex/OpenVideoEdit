package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class VideoOverlayStateTest {
    @Test fun independentEndExclusiveClockAndExactOverflowBounds() {
        val node = VideoOverlay(id(), id(), 200_000, 1_200_000, 400_000)
        assertEquals(1_000_000L, node.durationUs)
        assertEquals(1_400_000L, node.projectEndUs)
        assertEquals(200_000L, node.sourceTimeUs(400_000))
        assertEquals(1_199_999L, node.sourceTimeUs(1_399_999))
        invalid { node.sourceTimeUs(399_999) }
        invalid { node.sourceTimeUs(1_400_000) }
        assertEquals(33_333L, node.copy(sourceStartUs = 0, sourceEndUs = 33_333).durationUs)
        invalid { node.copy(sourceStartUs = 0, sourceEndUs = 33_332) }
        invalid { node.copy(projectStartUs = Long.MAX_VALUE) }
        invalid { node.copy(sourceStartUs = -1) }
        invalid { node.copy(sourceEndUs = node.sourceStartUs) }
    }

    @Test fun boxBoundsAndFiniteValuesAreRejectedWithoutClamping() {
        val node = overlay()
        for (number in listOf(Double.NaN, Double.POSITIVE_INFINITY, -.1, 1.1)) {
            invalid { node.copy(centerX = number) }
            invalid { node.copy(centerY = number) }
            invalid { node.copy(opacity = number) }
        }
        invalid { node.copy(sizeFraction = .09999) }
        invalid { node.copy(sizeFraction = .75001) }
        invalid { node.copy(centerX = .1) }
        invalid { node.copy(centerY = .9) }
        assertEquals(.75, node.copy(centerX = .5, centerY = .5, sizeFraction = .75).sizeFraction, 0.0)
    }

    @Test fun addRemoveUndoRedoAndAcceptedRetryRetainWholeGraphAndSelection() {
        val original = ProjectEditState(project())
        val source = source("overlay")
        val change = VideoOverlayChange(overlay(source.id), source)
        val added = apply(original, EditAction.SetVideoOverlay(change), "add")
        assertEquals(EditKind.VIDEO_OVERLAY, added.history.single().kind)
        assertEquals(original.selectedClipId, added.selectedClipId)
        assertEquals(original.project.outputDurationUs, added.project.outputDurationUs)
        assertEquals(original.project.hasAudioEdits, added.project.hasAudioEdits)
        assertEquals(original.project.sequence.clips, added.project.sequence.clips)
        assertEquals(3, added.project.sources.size)
        assertTrue(added.project.requiresRenderedExport)
        assertFalse(added.project.supportsSingleClipWorkflow)
        assertTrue(added.project.renderSourceUris.contains(source.uri))
        assertSame(added, EditCommands.apply(added, 0, "add", EditAction.SetVideoOverlay(change)))
        val removed = apply(added, EditAction.SetVideoOverlay(VideoOverlayChange(null)), "remove")
        assertEquals(original.project, removed.project)
        assertTrue(removed.referencedMedia.any { it.uri == source.uri })
        val undone = apply(removed, EditAction.Undo)
        assertEquals(added.project, undone.project)
        val redone = apply(undone, EditAction.Redo)
        assertEquals(removed.project, redone.project)
        assertEquals(original.selectedClipId, redone.selectedClipId)
        invalid { EditCommands.apply(removed, removed.revision - 1, "stale", EditAction.SetVideoOverlay(change)) }
    }

    @Test fun sharedOriginalUsesOneCatalogIdentityAndRemovalKeepsBaseSource() {
        val original = project()
        val base = original.sequence.clips.single().sourceId
        val source = original.sources.single { it.id == base }
        val pip = original.withVideoOverlay(VideoOverlayChange(overlay(base), source))
        assertEquals(original.sources, pip.sources)
        assertFalse(pip.supportsSingleClipWorkflow)
        assertEquals(original, pip.withVideoOverlay(VideoOverlayChange(null)))
        invalid { original.withVideoOverlay(VideoOverlayChange(overlay(), source.copy(id = id()))) }
        val duplicate = source.copy(id = id())
        invalid { original.withVideoOverlay(VideoOverlayChange(overlay(duplicate.id), duplicate)) }
    }

    @Test fun replacementPrunesOnlyNowUnreferencedCurrentSourceAndHistoryKeepsBoth() {
        val original = ProjectEditState(project())
        val first = source("first")
        val node = overlay(first.id)
        val added = apply(original, EditAction.SetVideoOverlay(VideoOverlayChange(node, first)))
        val second = source("second")
        val replaced = apply(added, EditAction.SetVideoOverlay(VideoOverlayChange(node.copy(sourceId = second.id), second)))
        assertFalse(replaced.project.sources.contains(first))
        assertTrue(replaced.project.sources.contains(second))
        assertTrue(replaced.referencedMedia.any { it.uri == first.uri })
        assertTrue(replaced.referencedMedia.any { it.uri == second.uri })
        assertEquals(added.project, apply(replaced, EditAction.Undo).project)
        val base = original.project.sources.first()
        invalid {
            added.project.withVideoOverlay(VideoOverlayChange(node.copy(sourceId = base.id), base.copy(uri = "content://changed/base")))
        }
    }

    @Test fun hiddenZeroAlphaStillOwnsItsSourceAndNeverAddsAnAudioTrackOrChangesDuration() {
        val original = project()
        val source = source("hidden")
        val node = overlay(source.id).copy(visible = false, opacity = 0.0)
        invalid { original.withVideoOverlay(VideoOverlayChange(node)) }
        val pip = original.withVideoOverlay(VideoOverlayChange(node, source))
        assertTrue(pip.renderSourceIds.contains(source.id))
        assertTrue(pip.renderSourceUris.contains(source.uri))
        assertEquals(original.sequence.clips, pip.sequence.clips)
        assertEquals(original.sequence.musicTrack, pip.sequence.musicTrack)
        assertEquals(original.outputDurationUs, pip.outputDurationUs)
        assertEquals(1, pip.sequence.clips.size)
        assertEquals(2, pip.videoSources.size)
        val music = original.sources.single { it.id == original.sequence.musicTrack!!.sourceId }
        invalid { original.withVideoOverlay(VideoOverlayChange(node.copy(sourceId = music.id))) }
        invalid {
            original.withVideoOverlay(VideoOverlayChange(node.copy(projectStartUs = original.outputDurationUs), source))
        }
    }

    @Test fun legacyGraphHelpersPreserveOverlayAndInvalidatingEditsRejectUntilRemoval() {
        val original = project()
        val source = source("overlay")
        val pip = original.withVideoOverlay(VideoOverlayChange(overlay(source.id), source))
        val s = pip.sequence
        val base = s.clips.single()
        listOf(
            visualProject(pip, VisualChange(clips = mapOf(base.id to base.visual.copy(exposureEv = .5)))),
            titleProject(pip, TitleChange(s.staticTitle!!.copy(text = "Updated"))),
            captionProject(pip, CaptionChange(null)),
            graphicProject(pip, GraphicChange(s.graphicAssets, s.graphicOverlays.map { it.copy(visible = false) })),
            audioProject(pip, AudioChange(mapOf(base.id to ClipAudio(muted = true)))),
            audioProject(pip, AudioChange(music = MusicEdit.Remove)),
            trimClipProject(pip, base.id, 100_000, 1_900_000),
        ).forEach { assertEquals(s.videoOverlay, it.sequence.videoOverlay) }
        invalid { duplicateProject(pip, base.id, id()) }
        val split = apply(ProjectEditState(pip), EditAction.SplitClip(base.id, 1_000_000, id())).project
        assertEquals(2, split.sequence.clips.size)
        assertEquals(s.videoOverlay, split.sequence.videoOverlay)
        assertTrue(split.requiresLayeredVideoRender)
        invalid { speedProject(pip, base.id, ClipSpeed.HALF) }
        invalid { trimClipProject(pip, base.id, 100_000, 400_000) }
        invalid { visualProject(pip, VisualChange(canvas = CanvasVisual(CanvasAspect.PORTRAIT))) }
        invalid { pip.withTransition(TransitionChange(CrossDissolveTransition(id(), base.id, id()))) }
        val removed = pip.withVideoOverlay(VideoOverlayChange(null))
        assertEquals(2, duplicateProject(removed, base.id, id()).sequence.clips.size)
    }

    @Test fun forgedNonOverlayHistoryCannotDropOverlayOrChangeUnrelatedNodes() {
        val original = ProjectEditState(project())
        val source = source("overlay")
        val added = apply(original, EditAction.SetVideoOverlay(VideoOverlayChange(overlay(source.id), source)))
        val changed = visualProject(added.project, VisualChange(clips = mapOf(added.selectedClipId!! to ClipVisual(exposureEv = .5))))
            .withVideoOverlay(VideoOverlayChange(null))
        invalid {
            ProjectEditState(changed, 2, added.history + EditHistoryEntry("forged", EditKind.VISUAL,
                added.project, changed, added.selectedClipId, added.selectedClipId))
        }
        val unrelated = titleProject(added.project, TitleChange(added.project.sequence.staticTitle!!.copy(text = "Wrong")))
        invalid {
            ProjectEditState(unrelated, 1, listOf(added.history.single().copy(after = unrelated)))
        }
    }

    private fun project(): EditProject {
        val base = source("base")
        val music = source("music")
        val graphics = (0..2).map { GraphicAsset(id(), "content://pip/png$it", "$it.png", 4, 4, 100, "a".repeat(64)) }
        return EditProject(id(), "Complete PiP graph", EditSequence(id(), listOf(base, music),
            listOf(SequenceClip(id(), base.id, 100_000, 2_000_000, 0, audio = ClipAudio(gainMilliDb = -1000))),
            CanvasVisual(), StaticTitle(id(), "Title", 0, 100_000),
            MusicTrack(id(), music.id, 0, 300_000, 0), graphics,
            graphics.map { GraphicOverlay(id(), it.id, 0, 100_000) },
            CaptionTrack(id(), listOf(CaptionCue(id(), "مرحبا 👋", 100_000, 200_000)))), 7, 11)
    }
    private fun source(name: String) = ProjectSource(id(), "content://pip/$name", "$name.mp4", 2_000_000)
    private fun overlay(sourceId: String = id()) = VideoOverlay(id(), sourceId, 200_000, 1_200_000, 400_000)
    private fun apply(state: ProjectEditState, action: EditAction, operation: String = id()) =
        EditCommands.apply(state, state.revision, operation, action)
    private fun invalid(action: () -> Unit) { assertThrows(IllegalArgumentException::class.java) { action() } }
    private fun id() = UUID.randomUUID().toString()
}
