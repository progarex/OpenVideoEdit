package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class EditCommandsTest {
    @Test
    fun initialStateSelectsFirstClipWithoutHistoryOrReceipt() {
        val project = project(10)
        val state = ProjectEditState(project)
        assertSame(project, state.project)
        assertEquals(0L, state.revision)
        assertTrue(state.history.isEmpty())
        assertEquals(0, state.cursor)
        assertEquals(project.sequence.clips.first().id, state.selectedClipId)
        assertNull(state.lastOperation)
    }

    @Test
    fun interiorSplitMapsNonzeroSourceAndProjectTimesWithoutMillisecondRounding() {
        val before = ProjectEditState(project(3))
        val clip = before.project.sequence.clips[1]
        assertEquals(100_003L, clip.projectStartUs)
        assertEquals(200_126L, clip.sourceStartUs)
        val after = split(before, clip.id, 100_020, id(1000))
        val left = after.project.sequence.clips[1]
        val right = after.project.sequence.clips[2]
        assertEquals(clip.id, left.id)
        assertEquals(200_143L, left.sourceEndUs)
        assertEquals(left.sourceEndUs, right.sourceStartUs)
        assertEquals(clip.sourceEndUs, right.sourceEndUs)
        assertEquals(100_020L, right.projectStartUs)
        assertEquals(17L, left.durationUs)
        assertEquals(99_986L, right.durationUs)
        assertEquals(id(1000), after.selectedClipId)
        assertEquals(1L, after.revision)
        assertEquals(1, after.cursor)
        assertEquals(EditKind.SPLIT, after.history.single().kind)
    }

    @Test
    fun splitPreservesDurationDownstreamPlacementSourcesAndAllProjectMetadata() {
        val before = ProjectEditState(project(10))
        val clip = before.project.sequence.clips[4]
        val after = split(before, clip.id, clip.projectStartUs + 1, id(1000))
        assertEquals(before.project.outputDurationUs, after.project.outputDurationUs)
        assertEquals(before.project.sequence.clips.take(4), after.project.sequence.clips.take(4))
        assertEquals(before.project.sequence.clips.drop(5), after.project.sequence.clips.drop(6))
        assertEquals(before.project.sources, after.project.sources)
        assertEquals(before.project.id, after.project.id)
        assertEquals(before.project.name, after.project.name)
        assertEquals(before.project.createdAtEpochMillis, after.project.createdAtEpochMillis)
        assertEquals(before.project.updatedAtEpochMillis, after.project.updatedAtEpochMillis)
        assertEquals(before.project.sequence.id, after.project.sequence.id)
    }

    @Test
    fun splitRejectsBothEndpointsAndOutOfRangeTimes() {
        val state = ProjectEditState(project(3))
        val clip = state.project.sequence.clips[1]
        listOf(-1L, clip.projectStartUs - 1, clip.projectStartUs, clip.projectEndUs, Long.MAX_VALUE).forEach {
            invalid { split(state, clip.id, it, id(1000)) }
        }
        assertTrue(state.history.isEmpty())
        assertEquals(3, state.project.sequence.clips.size)
    }

    @Test
    fun oneMicrosecondClipCannotBeSplit() {
        val state = ProjectEditState(single().withTrim(123, 124))
        val clip = state.project.sequence.clips.single()
        invalid { split(state, clip.id, 0, id(1000)) }
        invalid { split(state, clip.id, 1, id(1000)) }
    }

    @Test
    fun splitRejectsMissingMalformedAndCollidingClipIdentities() {
        val state = ProjectEditState(project(3))
        val clip = state.project.sequence.clips.first()
        invalid { split(state, id(999), 1, id(1000)) }
        invalid { split(state, "bad", 1, id(1000)) }
        invalid { split(state, clip.id, 1, "bad") }
        invalid { split(state, clip.id, 1, clip.id) }
        invalid { split(state, clip.id, 1, state.project.sequence.clips.last().id) }
    }

    @Test
    fun splitAtLongClockBoundaryIsExactAndDoesNotOverflow() {
        val source = ProjectSource(id(2), "content://huge", "huge.mp4", Long.MAX_VALUE)
        val clip = SequenceClip(id(100), source.id, 0, Long.MAX_VALUE, 0)
        val project = EditProject(id(1), "Huge", EditSequence(id(4), listOf(source), listOf(clip)), 7, 11)
        val after = split(ProjectEditState(project), clip.id, Long.MAX_VALUE - 1, id(1000))
        assertEquals(Long.MAX_VALUE, after.project.outputDurationUs)
        assertEquals(Long.MAX_VALUE - 1, after.project.sequence.clips.last().sourceStartUs)
        assertEquals(1L, after.project.sequence.clips.last().durationUs)
        invalid { split(ProjectEditState(project), clip.id, Long.MAX_VALUE, id(1000)) }
    }

    @Test
    fun exactlyOneHundredSplitsOnTenClipsThenOneHundredUndoAndRedoRestoreEverySnapshot() {
        val snapshots = hundredSplits()
        assertEquals(10, snapshots.first().project.sequence.clips.size)
        assertEquals(110, snapshots.last().project.sequence.clips.size)
        assertEquals(100, snapshots.last().history.size)
        var state = snapshots.last()
        repeat(100) { index ->
            state = apply(state, EditAction.Undo, "undo-$index")
            val expected = snapshots[99 - index]
            assertEquals(expected.project, state.project)
            assertEquals(expected.selectedClipId, state.selectedClipId)
            assertEquals(99 - index, state.cursor)
            assertEquals(101L + index, state.revision)
            assertEquals(snapshots.last().history, state.history)
        }
        repeat(100) { index ->
            state = apply(state, EditAction.Redo, "redo-$index")
            val expected = snapshots[index + 1]
            assertEquals(expected.project, state.project)
            assertEquals(expected.selectedClipId, state.selectedClipId)
            assertEquals(index + 1, state.cursor)
            assertEquals(201L + index, state.revision)
            assertEquals(snapshots.last().history, state.history)
        }
        assertEquals(snapshots.last().project.sequence.clips.map { it.id }, state.project.sequence.clips.map { it.id })
    }

    @Test
    fun oneHundredAndFirstEditRejectsWithoutPruningAndExplicitResetAllowsNextEdit() {
        val full = hundredSplits().last()
        val clip = full.project.sequence.clips.last()
        val error = assertThrows(IllegalArgumentException::class.java) {
            split(full, clip.id, clip.projectStartUs + 1, id(2000))
        }
        assertTrue(error.message!!.contains("reset history", ignoreCase = true))
        assertEquals(100, full.history.size)
        assertEquals(100L, full.revision)
        val reset = apply(full, EditAction.ResetHistory)
        assertEquals(full.project, reset.project)
        assertEquals(full.selectedClipId, reset.selectedClipId)
        assertTrue(reset.history.isEmpty())
        assertEquals(0, reset.cursor)
        assertEquals(101L, reset.revision)
        val next = split(reset, clip.id, clip.projectStartUs + 1, id(2000))
        assertEquals(1, next.history.size)
        assertEquals(102L, next.revision)
        assertEquals(full.project, next.history.single().before)
        invalid { apply(reset, EditAction.Undo) }
    }

    @Test
    fun branchAfterUndoDropsRedoOnlyInAcceptedReturnedProposal() {
        val initial = ProjectEditState(project(3))
        val first = split(initial, initial.selectedClipId!!, 20, id(1000))
        val second = split(first, id(1000), 40, id(1001))
        val undone = apply(second, EditAction.Undo)
        invalid { split(undone, id(1000), 20, id(1002)) }
        assertEquals(2, undone.history.size)
        assertEquals(second.project, apply(undone, EditAction.Redo).project)
        val branch = split(undone, id(1000), 60, id(1002))
        assertEquals(2, branch.history.size)
        assertEquals(first.history.single(), branch.history.first())
        assertFalse(branch.project.sequence.clips.any { it.id == id(1001) })
        assertEquals(id(1002), branch.selectedClipId)
        assertEquals(4L, branch.revision)
        assertEquals(2, second.history.size)
        assertEquals(2, undone.history.size)
        invalid { apply(branch, EditAction.Redo) }
    }

    @Test
    fun branchingFromFullHistoryReplacesOnlyTheUndoneTailAtExactLimit() {
        val full = hundredSplits().last()
        val undone = apply(full, EditAction.Undo)
        val right = undone.project.sequence.clips[99]
        val branch = split(undone, right.id, right.projectStartUs + 2, id(2000))
        assertEquals(100, branch.history.size)
        assertEquals(full.history.take(99), branch.history.take(99))
        assertEquals(100, full.cursor)
        assertEquals(99, undone.cursor)
        assertFalse(branch.project.sequence.clips.any { it.id == id(1099) })
    }

    @Test
    fun splitCannotReuseClipIdentityFromUndoneHistory() {
        val initial = ProjectEditState(project(3))
        val after = split(initial, initial.selectedClipId!!, 20, id(1000))
        val undone = apply(after, EditAction.Undo)
        invalid { split(undone, undone.selectedClipId!!, 30, id(1000)) }
        assertEquals(after.project, apply(undone, EditAction.Redo).project)
    }

    @Test
    fun reducerDoesNotMutateInputGraphsHistoryOrCallerOwnedHistoryList() {
        val initial = ProjectEditState(project(3))
        val after = split(initial, initial.selectedClipId!!, 20, id(1000))
        val callerHistory = after.history.toMutableList()
        val reconstructed = state(after, history = callerHistory)
        callerHistory.clear()
        assertEquals(after, reconstructed)
        assertEquals(after.hashCode(), reconstructed.hashCode())
        assertThrows(UnsupportedOperationException::class.java) { (reconstructed.history as MutableList).clear() }
        assertThrows(UnsupportedOperationException::class.java) {
            (after.project.sequence.clips as MutableList).clear()
        }
        val undone = apply(after, EditAction.Undo)
        assertTrue(initial.history.isEmpty())
        assertEquals(3, initial.project.sequence.clips.size)
        assertEquals(1, after.cursor)
        assertEquals(0, undone.cursor)
        assertEquals(1, after.history.size)
    }

    @Test
    fun stateStructuralEqualityIncludesRevisionCursorSelectionHistoryAndReceipt() {
        val initial = ProjectEditState(project(3))
        val after = split(initial, initial.selectedClipId!!, 20, id(1000))
        assertEquals(after, state(after))
        assertEquals(after.hashCode(), state(after).hashCode())
        assertNotEquals(initial, ProjectEditState(initial.project, revision = 1))
        assertNotEquals(initial, ProjectEditState(initial.project, selectedClipId = null))
        assertNotEquals(after, state(after, lastOperation = null))
        assertNotEquals(after, apply(after, EditAction.Undo))
        assertNotEquals(after, after.project)
    }

    @Test
    fun staleRevisionRejectsEvenAnOtherwiseNoOpReplacement() {
        val initial = ProjectEditState(single())
        val after = replace(initial, trimmed(initial.project, 123, 456), EditKind.TRIM)
        val error = assertThrows(IllegalArgumentException::class.java) {
            EditCommands.apply(after, 0, "stale", EditAction.ReplaceProject(after.project, EditKind.TRIM))
        }
        assertTrue(error.message!!.contains("Stale"))
        invalid { EditCommands.apply(initial, -1, "negative", EditAction.ResetHistory) }
        invalid { EditCommands.apply(initial, 1, "future", EditAction.ResetHistory) }
    }

    @Test
    fun undoDoesNotCreateRevisionAbaAndOlderSplitRetryIsStale() {
        val initial = ProjectEditState(project(3))
        val action = EditAction.SplitClip(initial.selectedClipId!!, 20, id(1000))
        val after = apply(initial, action, "original")
        val undone = apply(after, EditAction.Undo)
        assertEquals(initial.project, undone.project)
        assertEquals(2L, undone.revision)
        invalid { EditCommands.apply(undone, 0, "original", action) }
        invalid { EditCommands.apply(undone, 0, "another", action) }
    }

    @Test
    fun immediateTypedRetriesAreIdempotentForEditsUndoRedoAndReset() {
        val initial = ProjectEditState(single())
        val trimmed = replace(initial, trimmed(initial.project, 123, 456), EditKind.TRIM)
        val relinked = replace(trimmed, relinked(trimmed.project, 1_000), EditKind.RELINK)
        val undone = apply(relinked, EditAction.Undo)
        val redone = apply(undone, EditAction.Redo)
        val reset = apply(redone, EditAction.ResetHistory)
        val split = split(reset, reset.selectedClipId!!, 1, id(1000))
        listOf(trimmed, relinked, undone, redone, reset, split).forEach { accepted ->
            val receipt = accepted.lastOperation!!
            assertSame(accepted, EditCommands.apply(
                accepted, receipt.expectedRevision, receipt.operationId, receipt.action,
            ))
        }
    }

    @Test
    fun retryWithChangedPayloadActionKindOrBaseRevisionFails() {
        val initial = ProjectEditState(project(3))
        val action = EditAction.SplitClip(initial.selectedClipId!!, 20, id(1000))
        val after = apply(initial, action, "same")
        invalid { EditCommands.apply(after, 0, "same", action.copy(projectTimeUs = 21)) }
        invalid { EditCommands.apply(after, 0, "same", action.copy(rightClipId = id(1001))) }
        invalid { EditCommands.apply(after, 0, "same", EditAction.Undo) }
        invalid { EditCommands.apply(after, 1, "same", action) }
        val one = ProjectEditState(single())
        val replacement = EditAction.ReplaceProject(trimmed(one.project, 123, 456), EditKind.TRIM)
        val trimmed = apply(one, replacement, "trim")
        invalid { EditCommands.apply(trimmed, 0, "trim", replacement.copy(kind = EditKind.RELINK)) }
        invalid { EditCommands.apply(trimmed, 0, "trim", replacement.copy(
            project = replacement.project.copy(updatedAtEpochMillis = 99),
        )) }
    }

    @Test
    fun blankOrRetainedOperationIdentitiesAreRejected() {
        val initial = ProjectEditState(project(3))
        listOf("", " ", "\n").forEach { invalid { apply(initial, EditAction.ResetHistory, it) } }
        val first = split(initial, initial.selectedClipId!!, 20, id(1000), "retained")
        val second = split(first, id(1000), 40, id(1001))
        invalid { apply(second, EditAction.Undo, "retained") }
    }

    @Test
    fun revisionOverflowRejectsEveryTransitionWithoutChangingTheInput() {
        val initial = ProjectEditState(single(), revision = Long.MAX_VALUE)
        val clip = initial.selectedClipId!!
        listOf<EditAction>(
            EditAction.SplitClip(clip, 1, id(1000)),
            EditAction.ReplaceProject(trimmed(initial.project, 123, 456), EditKind.TRIM),
            EditAction.ReplaceProject(relinked(initial.project, 1_000), EditKind.RELINK),
            EditAction.ResetHistory,
        ).forEach { action -> assertThrows(ArithmeticException::class.java) { apply(initial, action) } }
        val normal = split(ProjectEditState(project(3)), id(100), 20, id(1000))
        val undoOverflow = state(normal, revision = Long.MAX_VALUE, lastOperation = null)
        assertThrows(ArithmeticException::class.java) { apply(undoOverflow, EditAction.Undo) }
        val undone = apply(normal, EditAction.Undo)
        val redoOverflow = state(undone, revision = Long.MAX_VALUE, lastOperation = null)
        assertThrows(ArithmeticException::class.java) { apply(redoOverflow, EditAction.Redo) }
        assertEquals(Long.MAX_VALUE, initial.revision)
        assertTrue(initial.history.isEmpty())
    }

    @Test
    fun emptyUndoAndRedoFailWhileExplicitEmptyResetIsAnIntentionalTransition() {
        val initial = ProjectEditState(single())
        invalid { apply(initial, EditAction.Undo) }
        invalid { apply(initial, EditAction.Redo) }
        val reset = apply(initial, EditAction.ResetHistory)
        assertEquals(initial.project, reset.project)
        assertEquals(initial.selectedClipId, reset.selectedClipId)
        assertEquals(1L, reset.revision)
        assertEquals(EditAction.ResetHistory, reset.lastOperation!!.action)
    }

    @Test
    fun trimAndRelinkUndoRedoRestoreExactMetadataIdentitiesAndSelection() {
        val initial = ProjectEditState(single())
        val trimmed = replace(initial, trimmed(initial.project, 2_000_123, 8_000_456), EditKind.TRIM)
        val relinked = replace(trimmed, relinked(trimmed.project, 5_000_001), EditKind.RELINK)
        assertEquals(2_000_123L, relinked.project.trimStartUs)
        assertEquals(5_000_001L, relinked.project.trimEndUs)
        assertEquals(initial.selectedClipId, relinked.selectedClipId)
        val undoRelink = apply(relinked, EditAction.Undo)
        assertEquals(trimmed.project, undoRelink.project)
        assertEquals(trimmed.selectedClipId, undoRelink.selectedClipId)
        val undoTrim = apply(undoRelink, EditAction.Undo)
        assertEquals(initial.project, undoTrim.project)
        assertEquals(initial.selectedClipId, undoTrim.selectedClipId)
        val redoTrim = apply(undoTrim, EditAction.Redo)
        assertEquals(trimmed.project, redoTrim.project)
        val redoRelink = apply(redoTrim, EditAction.Redo)
        assertEquals(relinked.project, redoRelink.project)
        assertEquals(6L, redoRelink.revision)
    }

    @Test
    fun relinkMatchesLongerShorterAndAtOrBelowStartWithSourcePolicies() {
        val project = trimmed(single(), 2_000_123, 8_000_456)
        listOf(
            Triple(20_000_000L, 2_000_123L, 8_000_456L),
            Triple(5_000_001L, 2_000_123L, 5_000_001L),
            Triple(2_000_123L, 0L, 2_000_123L),
            Triple(1L, 0L, 1L),
        ).forEach { (duration, start, end) ->
            val after = replace(ProjectEditState(project), relinked(project, duration), EditKind.RELINK)
            assertEquals(start, after.project.trimStartUs)
            assertEquals(end, after.project.trimEndUs)
            assertEquals(project.id, after.project.id)
            assertEquals(project.sequence.id, after.project.sequence.id)
            assertEquals(project.sources.single().id, after.project.sources.single().id)
            assertEquals(project.sequence.clips.single().id, after.project.sequence.clips.single().id)
        }
    }

    @Test
    fun relinkCanUpdateConfirmedMetadataWithoutChangingUriOrStableIdentity() {
        val initial = ProjectEditState(single())
        val proposed = initial.project.withSource(
            initial.project.sourceUri, "renamed-source.mp4", initial.project.sourceDurationUs + 1,
        ).copy(updatedAtEpochMillis = 12)
        val after = replace(initial, proposed, EditKind.RELINK)
        assertEquals(initial.project.sourceUri, after.project.sourceUri)
        assertEquals("renamed-source.mp4", after.project.sourceDisplayName)
        assertEquals(initial.project.sourceDurationUs + 1, after.project.sourceDurationUs)
        assertEquals(initial.project.sequence.clips, after.project.sequence.clips)
        assertEquals(initial.project.sources.single().id, after.project.sources.single().id)
        assertEquals(initial.project, apply(after, EditAction.Undo).project)
    }

    @Test
    fun sourceAccountingCanReachOldAndNewUrisThroughUndoRedoAndDiscardedBranch() {
        val initial = ProjectEditState(single())
        val relinked = replace(initial, relinked(initial.project, 20_000_000), EditKind.RELINK)
        val undone = apply(relinked, EditAction.Undo)
        val oldUri = initial.project.sourceUri
        val newUri = relinked.project.sourceUri
        assertEquals(setOf(oldUri, newUri), reachableUris(relinked))
        assertEquals(setOf(oldUri, newUri), reachableUris(undone))
        assertEquals(setOf(oldUri, newUri), reachableUris(apply(undone, EditAction.Redo)))
        val branch = replace(undone, trimmed(initial.project, 123, 456), EditKind.TRIM)
        assertEquals(setOf(oldUri), reachableUris(branch))
        assertEquals(setOf(newUri), reachableUris(apply(relinked, EditAction.ResetHistory)))
        assertEquals(setOf(oldUri, newUri), reachableUris(undone))
    }

    @Test
    fun nullSelectionSurvivesReplacementAndExactUndoRedo() {
        val initial = ProjectEditState(single(), selectedClipId = null)
        val after = replace(initial, trimmed(initial.project, 123, 456), EditKind.TRIM)
        assertNull(after.selectedClipId)
        val undone = apply(after, EditAction.Undo)
        assertNull(undone.selectedClipId)
        assertNull(apply(undone, EditAction.Redo).selectedClipId)
    }

    @Test
    fun exactAndTimestampOnlyTrimRelinkProposalsKeepStateReceiptTimestampAndRedoBranch() {
        val initial = ProjectEditState(single())
        val after = replace(initial, trimmed(initial.project, 123, 456), EditKind.TRIM)
        val undone = apply(after, EditAction.Undo)
        listOf(initial, after, undone).forEach { state ->
            listOf(EditKind.TRIM, EditKind.RELINK).forEach { kind ->
                assertSame(state, replace(state, state.project, kind))
                assertSame(state, replace(state, state.project.copy(updatedAtEpochMillis = 123_456), kind))
            }
        }
        assertEquals(after.project, apply(undone, EditAction.Redo).project)
    }

    @Test
    fun replacementKindsCannotHideSourceTrimOrSplitChanges() {
        val initial = ProjectEditState(single())
        invalid { replace(initial, relinked(initial.project, 1_000), EditKind.TRIM) }
        invalid { replace(initial, trimmed(initial.project, 123, 456), EditKind.RELINK) }
        invalid { replace(initial, initial.project, EditKind.SPLIT) }
        val multi = ProjectEditState(project(3))
        invalid { replace(multi, multi.project, EditKind.TRIM) }
        invalid { replace(multi, multi.project, EditKind.RELINK) }
    }

    @Test
    fun replacementCannotRenameChangeCreationTimeOrAnyStableGraphIdentity() {
        val initial = ProjectEditState(single())
        val project = trimmed(initial.project, 123, 456)
        val source = project.sources.single()
        val clip = project.sequence.clips.single()
        val proposals = listOf(
            project.copy(id = id(999)),
            project.copy(name = "Renamed"),
            project.copy(createdAtEpochMillis = 999),
            project.copy(sequence = EditSequence(id(999), project.sources, listOf(clip))),
            project.copy(sequence = EditSequence(project.sequence.id, project.sources, listOf(clip.copy(id = id(999))))),
            project.copy(sequence = EditSequence(
                project.sequence.id, listOf(source.copy(id = id(999))), listOf(clip.copy(sourceId = id(999))),
            )),
        )
        proposals.forEach { proposal ->
            invalid { replace(initial, proposal, EditKind.TRIM) }
            invalid { replace(initial, proposal, EditKind.RELINK) }
        }
    }

    @Test
    fun relinkRejectsWrongClampResetOrBlankMetadataAndCannotSimultaneouslyTrim() {
        val initial = ProjectEditState(trimmed(single(), 2_000_123, 8_000_456))
        val clamped = relinked(initial.project, 5_000_001)
        invalid { replace(initial, trimmed(clamped, 1, 5_000_001), EditKind.RELINK) }
        invalid { replace(initial, trimmed(clamped, 2_000_123, 4_000_000), EditKind.RELINK) }
        val reset = relinked(initial.project, 2_000_123)
        invalid { replace(initial, trimmed(reset, 1, 2_000_123), EditKind.RELINK) }
        val source = clamped.sources.single().copy(displayName = "")
        val blank = clamped.copy(sequence = EditSequence(clamped.sequence.id, listOf(source), clamped.sequence.clips))
        invalid { replace(initial, blank, EditKind.RELINK) }
    }

    @Test
    fun historyCursorCurrentGraphSelectionRevisionAndExactLimitAreValidated() {
        val initial = ProjectEditState(project(3))
        val after = split(initial, initial.selectedClipId!!, 20, id(1000))
        invalid { state(after, cursor = -1) }
        invalid { state(after, cursor = 2) }
        invalid { state(after, project = initial.project) }
        invalid { state(after, selectedClipId = initial.selectedClipId) }
        invalid { state(after, selectedClipId = id(999)) }
        invalid { state(after, revision = -1, lastOperation = null) }
        invalid { state(after, revision = 0, lastOperation = null) }
        invalid { state(after, history = List(101) { after.history.single() }) }
        val undone = apply(after, EditAction.Undo)
        invalid { state(undone, revision = 1, lastOperation = null) }
    }

    @Test
    fun historyRequiresExactGraphChainsAndUniqueOperationsButNavigationSelectionsAreLegal() {
        val initial = ProjectEditState(project(3))
        val first = split(initial, initial.selectedClipId!!, 20, id(1000))
        val after = split(first, id(1000), 40, id(1001))
        invalid { state(after, history = after.history.reversed()) }
        val navigated = state(after, history = listOf(
            after.history.first(), after.history.last().copy(beforeSelection = initial.selectedClipId),
        ))
        assertEquals(after.project, navigated.project)
        invalid { requireLegacySelectionCoherence(navigated) }
        invalid { state(after, history = listOf(
            after.history.first(), after.history.last().copy(operationId = after.history.first().operationId),
        )) }
        invalid { state(first, history = listOf(first.history.single().copy(operationId = " "))) }
    }

    @Test
    fun historyRejectsUnsupportedSplitMetadataSourceMutationAndWrongKind() {
        val initial = ProjectEditState(project(3))
        val after = split(initial, initial.selectedClipId!!, 20, id(1000))
        val entry = after.history.single()
        val clips = entry.after.sequence.clips
        fun withClip(index: Int, clip: SequenceClip): EditProject = entry.after.copy(
            sequence = EditSequence(entry.after.sequence.id, entry.after.sources,
                clips.mapIndexed { clipIndex, current -> if (clipIndex == index) clip else current }),
        )
        val badProjects = listOf(
            entry.after.copy(name = "Forged"),
            entry.after.copy(updatedAtEpochMillis = 999),
            entry.after.copy(sequence = EditSequence(
                entry.after.sequence.id,
                entry.after.sources.map { it.copy(uri = "content://forged") },
                entry.after.sequence.clips,
            )),
            withClip(0, clips[0].copy(id = id(999))),
            withClip(0, clips[0].copy(
                sourceStartUs = clips[0].sourceStartUs + 1, sourceEndUs = clips[0].sourceEndUs + 1,
            )),
            withClip(1, clips[1].copy(
                sourceStartUs = clips[1].sourceStartUs + 1, sourceEndUs = clips[1].sourceEndUs + 1,
            )),
            withClip(1, clips[1].copy(sourceId = entry.after.sources[1].id)),
            withClip(2, clips[2].copy(
                sourceStartUs = clips[2].sourceStartUs + 1, sourceEndUs = clips[2].sourceEndUs + 1,
            )),
        )
        badProjects.forEach { forged ->
            invalid { state(after, project = forged, history = listOf(entry.copy(after = forged))) }
        }
        invalid { state(after, history = listOf(entry.copy(kind = EditKind.TRIM))) }
        invalid { state(after, history = listOf(entry.copy(kind = EditKind.RELINK))) }
    }

    @Test
    fun historyValidatesEverySelectionAndRequiresSplitToSelectTheRightSegment() {
        val initial = ProjectEditState(project(3))
        val after = split(initial, initial.selectedClipId!!, 20, id(1000))
        val entry = after.history.single()
        invalid { state(after, history = listOf(entry.copy(beforeSelection = id(999)))) }
        invalid { state(after, history = listOf(entry.copy(afterSelection = id(999)))) }
        invalid { state(after, selectedClipId = initial.selectedClipId,
            history = listOf(entry.copy(afterSelection = initial.selectedClipId))) }
    }

    @Test
    fun historyRejectsNoOpReplacementAndReplacementSelectionMutation() {
        val initial = ProjectEditState(single())
        val noOp = EditHistoryEntry("noop", EditKind.TRIM, initial.project, initial.project,
            initial.selectedClipId, initial.selectedClipId)
        invalid { ProjectEditState(initial.project, 1, listOf(noOp)) }
        invalid { ProjectEditState(initial.project, 1, listOf(noOp.copy(kind = EditKind.RELINK))) }
        val after = replace(initial, trimmed(initial.project, 123, 456), EditKind.TRIM)
        invalid { state(after, history = listOf(after.history.single().copy(beforeSelection = null))) }
        val relink = replace(initial, relinked(initial.project, 1_000), EditKind.RELINK)
        invalid { state(relink, history = listOf(relink.history.single().copy(kind = EditKind.TRIM))) }
    }

    @Test
    fun decodedReceiptRequiresExactBaseRevisionOperationAndTypedHistoryPayload() {
        val initial = ProjectEditState(project(3))
        val after = split(initial, initial.selectedClipId!!, 20, id(1000))
        val receipt = after.lastOperation!!
        invalid { state(after, lastOperation = receipt.copy(operationId = "different")) }
        invalid { state(after, lastOperation = receipt.copy(operationId = " ")) }
        invalid { state(after, lastOperation = receipt.copy(expectedRevision = -1)) }
        invalid { state(after, lastOperation = receipt.copy(expectedRevision = 1)) }
        invalid { state(after, lastOperation = receipt.copy(expectedRevision = Long.MAX_VALUE)) }
        val split = receipt.action as EditAction.SplitClip
        invalid { state(after, lastOperation = receipt.copy(action = split.copy(projectTimeUs = 21))) }
        invalid { state(after, lastOperation = receipt.copy(action =
            EditAction.ReplaceProject(after.project, EditKind.TRIM))) }
        invalid { state(after, lastOperation = receipt.copy(action =
            EditAction.ReplaceProject(after.project, EditKind.SPLIT))) }
        val one = ProjectEditState(single())
        val trimmed = replace(one, trimmed(one.project, 123, 456), EditKind.TRIM)
        invalid { state(trimmed, lastOperation = trimmed.lastOperation!!.copy(action =
            EditAction.ReplaceProject(trimmed.project.copy(updatedAtEpochMillis = 999), EditKind.TRIM))) }
    }

    @Test
    fun decodedNavigationReceiptsMustBePossibleAtTheirRevisionAndCursor() {
        val initial = ProjectEditState(project(3))
        val after = split(initial, initial.selectedClipId!!, 20, id(1000))
        invalid { state(after, revision = 2, lastOperation = EditReceipt("undo", 1, EditAction.Undo)) }
        invalid { state(after, revision = 2, lastOperation = EditReceipt("reset", 1, EditAction.ResetHistory)) }
        invalid { state(after, lastOperation = EditReceipt("redo", 0, EditAction.Redo)) }
        val undone = apply(after, EditAction.Undo)
        invalid { state(undone, revision = 3, lastOperation = EditReceipt("redo", 2, EditAction.Redo)) }
        invalid { state(undone, lastOperation = EditReceipt(after.history.single().operationId, 1, EditAction.Undo)) }
        invalid { state(undone, lastOperation = after.lastOperation!!.copy(expectedRevision = 1)) }
    }

    private fun hundredSplits(): List<ProjectEditState> {
        val snapshots = mutableListOf(ProjectEditState(project(10)))
        repeat(100) { index ->
            val state = snapshots.last()
            val clip = state.project.sequence.clips[index]
            snapshots += split(state, clip.id, index + 1L, id(1000 + index), "split-$index")
        }
        return snapshots
    }

    private fun project(clipCount: Int): EditProject {
        val sources = listOf(
            ProjectSource(id(2), "content://original-a", "a.mp4", 10_000_123),
            ProjectSource(id(3), "content://original-b", "b.mp4", 10_000_123),
        )
        val clips = (0 until clipCount).map { index ->
            val start = 123L + index * 200_003
            SequenceClip(id(100 + index), sources[index % 2].id, start, start + 100_003, index * 100_003L)
        }
        return EditProject(id(1), "Draft", EditSequence(id(4), sources, clips), 7, 11)
    }

    private fun single(): EditProject = EditProject.singleSource(
        id(1), "Draft", "content://original", "original.mp4", 10_000_123,
        createdAtEpochMillis = 7, updatedAtEpochMillis = 11,
    )

    private fun trimmed(project: EditProject, start: Long, end: Long): EditProject =
        project.withTrim(start, end).copy(updatedAtEpochMillis = project.updatedAtEpochMillis + 1)

    private fun relinked(project: EditProject, duration: Long): EditProject =
        project.withSource("content://replacement", "replacement.mp4", duration)
            .copy(updatedAtEpochMillis = project.updatedAtEpochMillis + 1)

    private fun split(
        state: ProjectEditState,
        clipId: String,
        timeUs: Long,
        rightClipId: String,
        operationId: String = "operation-${state.revision}",
    ): ProjectEditState = apply(state, EditAction.SplitClip(clipId, timeUs, rightClipId), operationId)

    private fun replace(state: ProjectEditState, project: EditProject, kind: EditKind): ProjectEditState =
        apply(state, EditAction.ReplaceProject(project, kind))

    private fun apply(
        state: ProjectEditState,
        action: EditAction,
        operationId: String = "operation-${state.revision}",
    ): ProjectEditState = EditCommands.apply(state, state.revision, operationId, action)

    private fun state(
        state: ProjectEditState,
        project: EditProject = state.project,
        revision: Long = state.revision,
        history: List<EditHistoryEntry> = state.history,
        cursor: Int = state.cursor,
        selectedClipId: String? = state.selectedClipId,
        lastOperation: EditReceipt? = state.lastOperation,
    ): ProjectEditState = ProjectEditState(project, revision, history, cursor, selectedClipId, lastOperation)

    private fun reachableUris(state: ProjectEditState): Set<String> =
        (listOf(state.project) + state.history.flatMap { listOf(it.before, it.after) })
            .flatMap { it.sources }.map { it.uri }.toSet()

    private fun invalid(block: () -> Unit) {
        assertThrows(IllegalArgumentException::class.java, block)
    }

    private fun id(value: Int): String = UUID(0, value.toLong()).toString()
}
