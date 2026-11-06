package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class SequenceTrimCommandsTest {
    @Test fun startAndEndAcrossPositionsKeepIdentitySpeedPictureSoundSourcesAndFixedClocks() {
        for (index in 0..2) for (speed in ClipSpeed.entries) {
            val initial = selected(index)
            val speedState = if (initial.project.sequence.clips[index].speed == speed) initial
                else apply(initial, EditAction.SetSpeed(initial.selectedClipId!!, speed))
            val before = ProjectEditState(speedState.project, selectedClipId = initial.selectedClipId)
            val old = before.project.sequence
            val target = old.clips[index]
            val saved = trim(before, target.sourceStartUs + 100_000, target.sourceEndUs - 100_000)
            val sequence = saved.project.sequence
            assertEquals(before.selectedClipId, saved.selectedClipId)
            assertEquals(EditKind.TRIM_CLIP, saved.history.single().kind)
            assertEquals(old.sources, sequence.sources)
            assertEquals(old.canvas, sequence.canvas)
            assertEquals(old.staticTitle, sequence.staticTitle)
            assertEquals(old.musicTrack, sequence.musicTrack)
            assertEquals(old.graphicAssets, sequence.graphicAssets)
            assertEquals(old.graphicOverlays, sequence.graphicOverlays)
            assertEquals(before.referencedMedia, saved.referencedMedia)
            assertEquals(before.project.copy(sequence = sequence), saved.project)
            var next = 0L
            old.clips.zip(sequence.clips).forEach { (original, changed) ->
                val expected = if (original.id == target.id) original.copy(sourceStartUs = target.sourceStartUs + 100_000,
                    sourceEndUs = target.sourceEndUs - 100_000, projectStartUs = next) else original.copy(projectStartUs = next)
                assertEquals(expected, changed)
                assertEquals(next, changed.projectStartUs)
                next = changed.projectEndUs
            }
        }
    }

    @Test fun twelveFrameHalfSpeedTrimUsesApprovedHoldLastMappingAndMovesRightToThreeTenths() {
        val before = proofProject()
        val saved = trim(before, 300_000, 400_000)
        val schedule = SequenceFrameSchedule(saved.project, listOf(proof(before.project)))
        assertEquals(2_200_000L, before.project.outputDurationUs)
        assertEquals(400_000L, saved.project.outputDurationUs)
        assertEquals(300_000L, saved.project.sequence.clips.last().projectStartUs)
        assertEquals(12, schedule.frameCount)
        val times = proof(before.project).videoPresentationTimesUs
        assertEquals(listOf(0, 1, 2, 9, 9, 10, 10, 11, 11, 15, 16, 17),
            (0 until schedule.frameCount).map { times.indexOf(schedule.frame(it).sourceTimeUs) })
        assertEquals(before.project.sequence.clips[1].id, schedule.frame(3).clipId)
        assertEquals(300_000L, schedule.frame(3).sourceTimeUs)
        assertEquals(before.project.sequence.staticTitle, saved.project.sequence.staticTitle)
        assertEquals(before.project.sequence.graphicOverlays, saved.project.sequence.graphicOverlays)
    }

    @Test fun gesturesAndStepsSnapOnlyToExistingProvenBoundariesAndAdmittedSpeedCounts() {
        for (speed in ClipSpeed.entries) {
            val before = proofProject(speed, fixed = false)
            val target = before.project.sequence.clips[1]
            val source = proof(before.project)
            val token = EditorWidgetToken(before.project.id, 0, target.id)
            val requested = TrimRangeCandidate(token, 717_291, target.sourceEndUs, TrimEndpoint.START)
            val snapped = snapSelectedTrimCandidate(before.project, listOf(source), target.id,
                target.sourceStartUs, target.sourceEndUs, requested, outputAudioChannels = 1)
            assertTrue(source.videoPresentationTimesUs.contains(snapped.startUs))
            assertNotEquals(requested.startUs, snapped.startUs)
            assertTrue(snapped.startUs > target.sourceStartUs)
            val candidate = trimClipProject(before.project, target.id, snapped.startUs, snapped.endUs)
            SequenceFrameSchedule(candidate, listOf(source))
            if (candidate.requiresPcmPreparation) assertEquals(0L, candidate.outputDurationUs % 125)
            val step = snapSelectedTrimCandidate(before.project, listOf(source), target.id,
                target.sourceStartUs, target.sourceEndUs,
                TrimRangeCandidate(token, target.sourceStartUs + 1_000, target.sourceEndUs, TrimEndpoint.START), 1_000, 1)
            assertTrue(step.startUs > target.sourceStartUs)
            SequenceFrameSchedule(trimClipProject(before.project, target.id, step.startUs, step.endUs), listOf(source))
        }
    }

    @Test fun numericMillisecondsKeepInvalidRawAndExactMicrosecondsWithoutFrameSnapping() {
        val draft = SelectedTrimDraft(id(), 7, "original-operation", id(), 33_333, 133_333)
        assertEquals(33_333L to 133_333L, draft.sourceRange())
        val raw = draft.copy(rawStartText = "-", rawEndText = "400", rawEdited = true)
        invalid { raw.sourceRange() }
        assertEquals("-", raw.rawStartText)
        assertEquals(draft.operationId, raw.operationId)
        assertEquals(7L, raw.expectedRevision)
        val numeric = raw.copy(rawStartText = "250")
        assertEquals(250_000L to 400_000L, numeric.sourceRange())
        val before = proofProject()
        val graph = trim(before, 250_000, 400_000).project
        invalid { SequenceFrameSchedule(graph, listOf(proof(before.project))) }
        assertEquals(250_000L, graph.sequence.clips[1].sourceStartUs)
        assertThrows(ArithmeticException::class.java) {
            raw.copy(rawStartText = Long.MAX_VALUE.toString()).sourceRange()
        }
        assertThrows(IllegalStateException::class.java) { draft.copy(submitted = true).withGesture(
            TrimRangeCandidate(EditorWidgetToken(draft.projectId, 7), 66_667, 133_333, TrimEndpoint.START)) }
    }

    @Test fun noOpMissingWrongSelectionInvalidSourceFractionalDurationAndOverflowReject() {
        val before = selected()
        val clip = before.project.sequence.clips[1]
        for ((start, end) in listOf(clip.sourceStartUs to clip.sourceEndUs, -1L to 300_000L,
            300_000L to 300_000L, 400_000L to 300_000L, 0L to 4_000_001L)) invalid { trim(before, start, end) }
        invalid { apply(before, EditAction.TrimClip(id(), 0, 100_000)) }
        invalid { apply(before, EditAction.TrimClip(before.project.sequence.clips.first().id, 0, 100_000)) }
        val double = apply(before, EditAction.SetSpeed(clip.id, ClipSpeed.DOUBLE))
        invalid { trim(double, 200_000, 300_001) }
        invalid { EditCommands.apply(before, 1, "stale", EditAction.TrimClip(clip.id, 300_000, 400_000)) }
        val source = ProjectSource(id(), "content://trim/huge", "huge.mp4", Long.MAX_VALUE)
        val huge = ProjectEditState(EditProject(id(), "Overflow", EditSequence(id(), listOf(source),
            listOf(SequenceClip(id(), source.id, 0, 2, 0, speed = ClipSpeed.HALF)))))
        invalid { trim(huge, 0, Long.MAX_VALUE) }
    }

    @Test fun fixedTitleMusicAndPngBeyondShortenedProjectRejectWithoutClamping() {
        val before = proofProject()
        val sequence = before.project.sequence
        val musicSource = ProjectSource(id(), "content://trim/music", "music.m4a", 4_000_000)
        val variants = listOf(
            EditSequence(sequence.id, sequence.sources, sequence.clips, sequence.canvas,
                sequence.staticTitle!!.copy(endUs = 500_000), graphicAssets = sequence.graphicAssets,
                graphicOverlays = sequence.graphicOverlays),
            EditSequence(sequence.id, sequence.sources + musicSource, sequence.clips, sequence.canvas,
                musicTrack = MusicTrack(id(), musicSource.id, 0, 500_000, 0)),
            EditSequence(sequence.id, sequence.sources, sequence.clips, sequence.canvas,
                graphicAssets = sequence.graphicAssets, graphicOverlays = listOf(sequence.graphicOverlays.single().copy(endUs = 500_000))),
        )
        variants.forEach { variant ->
            val state = ProjectEditState(before.project.copy(sequence = variant), selectedClipId = before.selectedClipId)
            invalid { trim(state, 300_000, 400_000) }
            assertEquals(2_200_000L, state.project.outputDurationUs)
            assertTrue(state.history.isEmpty())
        }
    }

    @Test fun exactReceiptRetryAndUndoRedoKeepGraphSelectionAndHistoricalReferences() {
        val before = selected()
        val action = EditAction.TrimClip(before.selectedClipId!!, 300_000, 400_000)
        val saved = EditCommands.apply(before, 0, "trim", action)
        assertSame(saved, EditCommands.apply(saved, 0, "trim", action))
        invalid { EditCommands.apply(saved, 0, "trim", action.copy(sourceStartUs = 333_333)) }
        val navigation = apply(saved, EditAction.SelectClip(saved.project.sequence.clips.first().id))
        val undo = apply(navigation, EditAction.Undo)
        assertEquals(before.project, undo.project)
        assertEquals(before.selectedClipId, undo.selectedClipId)
        val redo = apply(apply(undo, EditAction.SelectClip(before.project.sequence.clips.last().id)), EditAction.Redo)
        assertEquals(saved.project, redo.project)
        assertEquals(saved.selectedClipId, redo.selectedClipId)
        assertEquals(before.referencedMedia, redo.referencedMedia)
    }

    @Test fun forgedHistoryReceiptAndLegacyReplacementCannotSmuggleOtherChanges() {
        val before = selected()
        val saved = trim(before, 300_000, 400_000)
        val entry = saved.history.single()
        for (forged in listOf(
            entry.copy(beforeSelection = before.project.sequence.clips.first().id),
            entry.copy(afterSelection = before.project.sequence.clips.first().id),
            entry.copy(after = saved.project.copy(name = "Forged")),
            entry.copy(after = saved.project.withAudio(AudioChange(mapOf(saved.selectedClipId!! to ClipAudio(true))))),
            entry.copy(kind = EditKind.TRIM),
        )) invalid { ProjectEditState(forged.after, 1, listOf(forged), selectedClipId = forged.afterSelection) }
        invalid { ProjectEditState(saved.project, 1, saved.history, selectedClipId = saved.selectedClipId,
            lastOperation = saved.lastOperation!!.copy(action = EditAction.TrimClip(before.selectedClipId!!, 0, 100_000))) }
        invalid { apply(before, EditAction.ReplaceProject(saved.project, EditKind.TRIM_CLIP)) }
    }

    private fun selected(index: Int = 1): ProjectEditState {
        val source = ProjectSource(id(), "content://trim/source", "source.mp4", 4_000_000)
        val music = ProjectSource(id(), "content://trim/music", "music.m4a", 4_000_000)
        val clips = (0..2).map {
            SequenceClip(id(), source.id, 200_000, 1_200_000, it * 1_000_000L,
                ClipVisual(mirrorX = true), ClipAudio(gainMilliDb = -1000))
        }
        val asset = GraphicAsset(id(), "content://trim/png", "g.png", 4, 4, 100, "a".repeat(64))
        val project = EditProject(id(), "Trim exact", EditSequence(id(), listOf(source, music), clips, CanvasVisual(),
            StaticTitle(id(), "Fixed", 0, 100_000), MusicTrack(id(), music.id, 0, 100_000, 0),
            listOf(asset), listOf(GraphicOverlay(id(), asset.id, 0, 100_000))), 7, 11)
        return ProjectEditState(project, selectedClipId = clips[index].id)
    }

    private fun proofProject(speed: ClipSpeed = ClipSpeed.HALF, fixed: Boolean = true): ProjectEditState {
        val source = ProjectSource(id(), "content://trim/source", "source.mp4", 4_000_000)
        val middleDuration = speed.outputDurationUs(1_000_000)
        val clips = listOf(SequenceClip(id(), source.id, 0, 100_000, 0),
            SequenceClip(id(), source.id, 200_000, 1_200_000, 100_000, speed = speed),
            SequenceClip(id(), source.id, 500_000, 600_000, 100_000 + middleDuration))
        val asset = GraphicAsset(id(), "content://trim/png", "g.png", 4, 4, 100, "a".repeat(64))
        val project = EditProject(id(), "Native clock", EditSequence(id(), listOf(source), clips, CanvasVisual(),
            StaticTitle(id(), "Fixed", 0, 100_000).takeIf { fixed },
            graphicAssets = if (fixed) listOf(asset) else emptyList(),
            graphicOverlays = if (fixed) listOf(GraphicOverlay(id(), asset.id, 0, 300_000)) else emptyList()))
        return ProjectEditState(project, selectedClipId = clips[1].id)
    }

    private fun proof(project: EditProject): SequenceSourceSnapshot {
        val source = project.videoSources.single()
        return SequenceSourceSnapshot(source.id, source.uri, source.durationUs, 1024, "a".repeat(64),
            "b".repeat(64), 320, 180, 0, (0 until 120).map(::renderFrameTimeUs), 0, 0)
    }
    private fun trim(state: ProjectEditState, start: Long, end: Long) =
        apply(state, EditAction.TrimClip(state.selectedClipId!!, start, end))
    private fun apply(state: ProjectEditState, action: EditAction) = EditCommands.apply(state, state.revision, id(), action)
    private fun id() = UUID.randomUUID().toString()
    private fun invalid(action: () -> Unit) { assertThrows(IllegalArgumentException::class.java) { action() } }
}
