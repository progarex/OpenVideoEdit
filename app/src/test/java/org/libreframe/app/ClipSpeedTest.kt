package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class ClipSpeedTest {
    @Test fun exactDurationsAndFloorMappingsUseSeparateNonzeroClocks() {
        for ((speed, duration) in listOf(ClipSpeed.HALF to 400L, ClipSpeed.NORMAL to 200L, ClipSpeed.DOUBLE to 100L)) {
            val clip = SequenceClip(id(), id(), 123, 323, 700, speed = speed)
            assertEquals(200L, clip.sourceDurationUs)
            assertEquals(duration, clip.durationUs)
            assertEquals(700 + duration, clip.projectEndUs)
            assertEquals(123L, clip.sourceTimeUs(700))
            assertEquals(700L, clip.projectTimeUs(123))
            assertEquals(123 + (duration - 1) * speed.numerator / speed.denominator,
                clip.sourceTimeUs(clip.projectEndUs - 1))
            invalid { clip.sourceTimeUs(699) }
            invalid { clip.sourceTimeUs(clip.projectEndUs) }
            invalid { clip.projectTimeUs(323) }
        }
        val slow = SequenceClip(id(), id(), 123, 323, 700, speed = ClipSpeed.HALF)
        assertEquals(123L, slow.sourceTimeUs(701))
        invalid { slow.exactSourceTimeUs(701) }
        assertEquals(124L, slow.exactSourceTimeUs(702))
        val fast = slow.copy(speed = ClipSpeed.DOUBLE)
        assertEquals(700L, fast.projectTimeUs(124))
        assertEquals(125L, fast.exactSourceTimeUs(701))
    }

    @Test fun fractionalDurationsOverflowAndInvalidRangesAreRejectedWithoutRounding() {
        invalid { ClipSpeed.DOUBLE.outputDurationUs(3) }
        invalid { ClipSpeed.HALF.outputDurationUs(Long.MAX_VALUE) }
        invalid { ClipSpeed.NORMAL.outputDurationUs(0) }
        invalid { ClipSpeed.NORMAL.outputDurationUs(-1) }
        invalid { SequenceClip(id(), id(), 0, 3, 0, speed = ClipSpeed.DOUBLE) }
        invalid { SequenceClip(id(), id(), 0, 2, Long.MAX_VALUE - 3, speed = ClipSpeed.HALF) }
        val boundary = SequenceClip(id(), id(), 0, Long.MAX_VALUE, 0)
        assertEquals(Long.MAX_VALUE - 1, boundary.sourceTimeUs(Long.MAX_VALUE - 1))
        val largeSlow = SequenceClip(id(), id(), 0, Long.MAX_VALUE / 2, 0, speed = ClipSpeed.HALF)
        assertEquals(Long.MAX_VALUE / 2 - 1, largeSlow.sourceTimeUs(largeSlow.projectEndUs - 1))
    }

    @Test fun selectedSpeedReflowsOnlyDownstreamPlacementAndRetainsAllOtherMetadata() {
        val initial = state()
        val target = initial.project.sequence.clips[1]
        val selected = apply(initial, EditAction.SelectClip(target.id))
        val changed = apply(selected, EditAction.SetSpeed(target.id, ClipSpeed.HALF))
        val clips = changed.project.sequence.clips
        assertEquals(initial.project.sequence.clips.first(), clips.first())
        assertEquals(target.copy(speed = ClipSpeed.HALF), clips[1])
        assertEquals(initial.project.sequence.clips[2].copy(projectStartUs = 600_000), clips[2])
        assertEquals(800_000L, changed.project.outputDurationUs)
        assertEquals(initial.project.copy(sequence = changed.project.sequence), changed.project)
        assertEquals(target.id, changed.selectedClipId)
        assertEquals(1, changed.history.size)
        assertEquals(EditKind.SPEED, changed.history.single().kind)
        assertTrue(changed.project.hasRetime)
        assertTrue(changed.project.requiresPcmPreparation)
        assertTrue(changed.project.requiresRenderedExport)
        assertFalse(changed.project.hasAudioEdits)
    }

    @Test fun speedSplitPreservesBothClocksSpeedAndTheExactDownstreamGraph() {
        for (speed in listOf(ClipSpeed.HALF, ClipSpeed.DOUBLE)) {
            val initial = state()
            val target = initial.project.sequence.clips[1]
            val selected = apply(initial, EditAction.SelectClip(target.id))
            val retimed = apply(selected, EditAction.SetSpeed(target.id, speed))
            val clip = retimed.project.sequence.clips[1]
            val cut = clip.projectStartUs + clip.durationUs / 2
            val result = apply(retimed, EditAction.SplitClip(clip.id, cut, id()))
            val left = result.project.sequence.clips[1]
            val right = result.project.sequence.clips[2]
            assertEquals(300_000L, left.sourceEndUs)
            assertEquals(left.sourceEndUs, right.sourceStartUs)
            assertEquals(speed, left.speed)
            assertEquals(speed, right.speed)
            assertEquals(clip.durationUs, left.durationUs + right.durationUs)
            assertEquals(cut, right.projectStartUs)
            assertEquals(retimed.project.outputDurationUs, result.project.outputDurationUs)
            assertEquals(retimed.project.sequence.clips.last(), result.project.sequence.clips.last())
            assertEquals(right.id, result.selectedClipId)
            assertEquals(retimed.project, apply(result, EditAction.Undo).project)
        }
        val initial = state()
        val slow = apply(initial, EditAction.SetSpeed(initial.selectedClipId!!, ClipSpeed.HALF))
        invalid { apply(slow, EditAction.SplitClip(slow.selectedClipId!!, 1, id())) }
    }

    @Test fun oneHundredSpeedEditsUndoAndRedoExactSnapshotsWithoutPruning() {
        val snapshots = mutableListOf(state())
        repeat(100) { index ->
            val prior = snapshots.last()
            snapshots += apply(prior, EditAction.SetSpeed(prior.selectedClipId!!,
                if (index % 2 == 0) ClipSpeed.HALF else ClipSpeed.DOUBLE))
        }
        var current = snapshots.last()
        invalid { apply(current, EditAction.SetSpeed(current.selectedClipId!!, ClipSpeed.NORMAL)) }
        repeat(100) { index ->
            current = apply(current, EditAction.Undo)
            assertEquals(snapshots[99 - index].project, current.project)
            assertEquals(snapshots[99 - index].selectedClipId, current.selectedClipId)
        }
        repeat(100) { index ->
            current = apply(current, EditAction.Redo)
            assertEquals(snapshots[index + 1].project, current.project)
            assertEquals(snapshots[index + 1].selectedClipId, current.selectedClipId)
        }
        assertEquals(300L, current.revision)
        assertEquals(100, current.history.size)
        val reset = apply(current, EditAction.ResetHistory)
        assertEquals(current.project, reset.project)
        assertTrue(reset.history.isEmpty())
        assertEquals(1, apply(reset, EditAction.SetSpeed(reset.selectedClipId!!, ClipSpeed.NORMAL)).history.size)
    }

    @Test fun noopRetryStaleRevisionSelectionAndRedoBranchKeepExactState() {
        val initial = state()
        val action = EditAction.SetSpeed(initial.selectedClipId!!, ClipSpeed.HALF)
        assertSame(initial, apply(initial, action.copy(speed = ClipSpeed.NORMAL)))
        invalid { apply(initial, action.copy(clipId = initial.project.sequence.clips[1].id)) }
        val changed = EditCommands.apply(initial, 0, "accepted", action)
        assertSame(changed, EditCommands.apply(changed, 0, "accepted", action))
        invalid { EditCommands.apply(changed, 0, "accepted", action.copy(speed = ClipSpeed.DOUBLE)) }
        invalid { EditCommands.apply(changed, 0, "stale", action) }
        val undone = apply(changed, EditAction.Undo)
        val navigated = apply(undone, EditAction.SelectClip(initial.selectedClipId!!))
        assertEquals(undone.history, navigated.history)
        assertEquals(undone.cursor, navigated.cursor)
        val branch = apply(navigated, action.copy(speed = ClipSpeed.DOUBLE))
        assertEquals(1, branch.history.size)
        assertEquals(ClipSpeed.DOUBLE, branch.project.sequence.clips.first().speed)
        assertEquals(initial.project, apply(branch, EditAction.Undo).project)
    }

    @Test fun oneHundredMixedSpeedAndSplitEditsWithNavigationUndoAndRedoStayWithinTenClips() {
        var current = state()
        val original = current.project
        repeat(100) { index ->
            val split = index % 16 == 0 && index <= 80
            val target = if (split) current.project.sequence.clips.last() else current.project.sequence.clips.first()
            val selected = apply(current, EditAction.SelectClip(target.id))
            assertEquals(current.history, selected.history)
            assertEquals(current.cursor, selected.cursor)
            current = if (split) {
                apply(selected, EditAction.SplitClip(target.id, target.projectStartUs + target.durationUs / 2, id()))
            } else {
                apply(selected, EditAction.SetSpeed(target.id,
                    if (target.speed == ClipSpeed.NORMAL) ClipSpeed.HALF else ClipSpeed.NORMAL))
            }
            assertTrue(current.project.sequence.clips.size <= 10)
        }
        val complete = current
        assertEquals(100, complete.history.size)
        assertEquals(6, complete.history.count { it.kind == EditKind.SPLIT })
        assertEquals(94, complete.history.count { it.kind == EditKind.SPEED })
        assertEquals(9, complete.project.sequence.clips.size)
        repeat(100) { index ->
            val entry = complete.history[99 - index]
            current = apply(current, EditAction.Undo)
            assertEquals(entry.before, current.project)
            assertEquals(entry.beforeSelection, current.selectedClipId)
        }
        assertEquals(original, current.project)
        repeat(100) { index ->
            val entry = complete.history[index]
            current = apply(current, EditAction.Redo)
            assertEquals(entry.after, current.project)
            assertEquals(entry.afterSelection, current.selectedClipId)
        }
        assertEquals(complete.project, current.project)
        assertEquals(complete.history, current.history)
        assertEquals(complete.revision + 200, current.revision)
    }

    @Test fun shorteningRejectsOutOfBoundsTitleAndMusicInsteadOfChangingTheirTiming() {
        val single = EditProject.singleSource(id(), "Fixed overlays", "content://video", "v.mp4", 2_000_000,
            createdAtEpochMillis = 7, updatedAtEpochMillis = 11)
        val title = StaticTitle(id(), "Keep timing", 100_000, 1_800_000)
        val titled = single.withTitle(TitleChange(title, CanvasVisual()))
        invalid { speedProject(titled, single.sequence.clips.single().id, ClipSpeed.DOUBLE) }
        assertEquals(title, titled.sequence.staticTitle)
        val source = ProjectSource(id(), "content://music", "m.m4a", 2_000_000)
        val track = MusicTrack(id(), source.id, 0, 1_500_000, 200_000, fadeOutUs = 100_000)
        val music = single.withAudio(AudioChange(music = MusicEdit.Put(source, track)))
        invalid { speedProject(music, single.sequence.clips.single().id, ClipSpeed.DOUBLE) }
        assertEquals(track, music.sequence.musicTrack)
        val slow = speedProject(titled, single.sequence.clips.single().id, ClipSpeed.HALF)
        assertEquals(title, slow.sequence.staticTitle)
        assertEquals(single.sources, slow.sources)
    }

    @Test fun retimedSingleClipCannotEnterLegacySourceTrimOrRelinkWorkflow() {
        val single = EditProject.singleSource(id(), "One", "content://video", "v.mp4", 2_000_000,
            createdAtEpochMillis = 7, updatedAtEpochMillis = 11)
        val retimed = speedProject(single, single.sequence.clips.single().id, ClipSpeed.DOUBLE)
        assertFalse(retimed.supportsSingleClipWorkflow)
        invalid { retimed.sourceUri }
        invalid { retimed.trimStartUs }
        invalid { retimed.withTrim(0, 1_000_000) }
        invalid { retimed.withSource("content://other", "other.mp4", 2_000_000) }
    }

    @Test fun forgedSpeedHistoryAndReceiptCannotChangeSourcesTimingOrTargetSelection() {
        val initial = state()
        val speed = apply(initial, EditAction.SetSpeed(initial.selectedClipId!!, ClipSpeed.HALF))
        val entry = speed.history.single()
        invalid {
            ProjectEditState(speed.project, speed.revision,
                listOf(entry.copy(beforeSelection = initial.project.sequence.clips[1].id)),
                lastOperation = speed.lastOperation)
        }
        invalid {
            ProjectEditState(speed.project, speed.revision, speed.history,
                lastOperation = speed.lastOperation!!.copy(action = EditAction.SetSpeed(initial.selectedClipId!!, ClipSpeed.DOUBLE)))
        }
        val changedName = speed.project.copy(name = "Forged")
        invalid {
            ProjectEditState(changedName, speed.revision,
                listOf(entry.copy(after = changedName)), lastOperation = speed.lastOperation)
        }
    }

    private fun state(): ProjectEditState {
        val source = ProjectSource(id(), "content://original", "original.mp4", 2_000_000)
        return ProjectEditState(EditProject(id(), "Speed", EditSequence(id(), listOf(source),
            (0 until 3).map { index ->
                SequenceClip(id(), source.id, 100_000L + index * 100_000L,
                    300_000L + index * 100_000L, index * 200_000L)
            }), 7, 11))
    }

    private fun apply(state: ProjectEditState, action: EditAction): ProjectEditState =
        EditCommands.apply(state, state.revision, "operation-${state.revision}", action)

    private fun invalid(block: () -> Unit) { assertThrows(IllegalArgumentException::class.java, block) }
    private fun id(): String = UUID.randomUUID().toString()
}
