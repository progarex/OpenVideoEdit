package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class VisualStateTest {
    @Test fun publicDefaultsBoundsAndOwnedMapsAreStrict() {
        assertEquals(ClipVisual(), ClipVisual().resetAdjustments())
        for (bad in listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY)) {
            invalid { ClipVisual(scale = bad) }; invalid { ClipVisual(positionX = bad) }
            invalid { ClipVisual(exposureEv = bad) }; invalid { NormalizedCrop(right = bad) }
        }
        invalid { ClipVisual(scale = 0.099) }; invalid { ClipVisual(scale = 4.001) }
        invalid { ClipVisual(rotationDegrees = 45) }; invalid { ClipVisual(positionY = -1.001) }
        invalid { ClipVisual(exposureEv = 2.001) }; invalid { ClipVisual(contrast = -0.01) }
        invalid { ClipVisual(saturation = 2.001) }; invalid { CanvasVisual(rgb = 0xff000000.toInt()) }
        invalid { NormalizedCrop(left = 1.0) }; invalid { NormalizedCrop(top = -0.001) }
        val id = UUID.randomUUID().toString()
        val mutable = mutableMapOf(id to ClipVisual(mirrorX = true))
        val change = VisualChange(clips = mutable)
        mutable.clear()
        assertEquals(1, change.clips.size)
        assertThrows(UnsupportedOperationException::class.java) { (change.clips as MutableMap).clear() }
        val project = EditProject.create("Root invariant", "content://source", "source.mp4", 1_000_000)
        val sequence = project.sequence
        val changedClip = sequence.clips.single().copy(visual = ClipVisual(mirrorX = true))
        invalid { EditSequence(sequence.id, sequence.sources, listOf(changedClip), canvas = null) }
        val explicitNeutral = project.copy(sequence = EditSequence(
            sequence.id, sequence.sources, sequence.clips, CanvasVisual(),
        ))
        assertTrue(explicitNeutral.hasVisualEdits)
        assertTrue(explicitNeutral.supportsSingleClipWorkflow)
        explicitNeutral.requireSingleClipWorkflow()
    }

    @Test fun visualCommandsAreAtomicRetryableAndUndoRestoresLegacyExactly() {
        val project = EditProject.create("Visual", "content://owned/source", "source.mp4", 1_000_000)
        val initial = ProjectEditState(project)
        val clip = initial.selectedClipId!!
        assertSame(initial, EditCommands.apply(initial, 0, "unchanged-inspector",
            EditAction.SetVisuals(VisualChange(clips = mapOf(clip to ClipVisual())))))
        val explicitDefault = EditCommands.apply(initial, 0, "explicit-default",
            EditAction.SetVisuals(VisualChange(CanvasVisual())))
        assertTrue(explicitDefault.project.hasVisualEdits)
        assertEquals(CanvasVisual(), explicitDefault.project.sequence.canvas)
        val action = EditAction.SetVisuals(VisualChange(CanvasVisual(CanvasAspect.SQUARE, 0x336699),
            mapOf(clip to ClipVisual(crop = NormalizedCrop(.1, .2, .8, .9), rotationDegrees = 90, exposureEv = 1.0))))
        val changed = EditCommands.apply(initial, 0, "visual", action)
        assertTrue(changed.project.hasVisualEdits)
        assertEquals(project.sources, changed.project.sources)
        assertEquals(project.sequence.clips.single(), changed.project.sequence.clips.single().copy(visual = ClipVisual()))
        assertSame(changed, EditCommands.apply(changed, 0, "visual", action))
        invalid { EditCommands.apply(changed, 1, "visual", action) }
        invalid { EditCommands.apply(changed, 0, "stale", action) }
        val undo = EditCommands.apply(changed, 1, "undo", EditAction.Undo)
        assertEquals(initial.project, undo.project)
        assertFalse(undo.project.hasVisualEdits)
        assertEquals(changed.project, EditCommands.apply(undo, 2, "redo", EditAction.Redo).project)
        invalid { EditCommands.apply(changed, 1, "missing", EditAction.SetVisuals(
            VisualChange(clips = mapOf(UUID.randomUUID().toString() to ClipVisual())))) }
    }

    @Test fun splitInheritsVisualsAndTrimRelinkCannotDropCanvasOrTransforms() {
        val project = EditProject.create("Visual", "content://owned/source", "source.mp4", 1_000_000)
        val initial = ProjectEditState(project)
        val state = EditCommands.apply(initial, 0, "visual", EditAction.SetVisuals(
            VisualChange(clips = mapOf(initial.selectedClipId!! to ClipVisual(mirrorY = true, scale = 2.0)))))
        val split = EditCommands.apply(state, 1, "split", EditAction.SplitClip(
            state.selectedClipId!!, 100_000, UUID.randomUUID().toString()))
        assertTrue(split.project.sequence.clips.all { it.visual == state.project.sequence.clips.single().visual })
        assertEquals(state.project.sequence.canvas, split.project.sequence.canvas)
        val trim = state.project.withTrim(123, 900_001)
        assertEquals(state.project.sequence.canvas, trim.sequence.canvas)
        assertEquals(state.project.sequence.clips.single().visual, trim.sequence.clips.single().visual)
        val relink = trim.withSource("content://owned/replacement", "other.mp4", 800_000)
        assertEquals(trim.sequence.canvas, relink.sequence.canvas)
        assertEquals(trim.sequence.clips.single().visual, relink.sequence.clips.single().visual)
    }

    @Test fun hundredVisualTransactionsUndoRedoAndExplicitLimitAreExact() {
        var state = ProjectEditState(EditProject.create("Visual", "content://source", "source.mp4", 1_000_000))
        val first = state.project
        repeat(100) { index ->
            state = EditCommands.apply(state, state.revision, "visual-$index",
                EditAction.SetVisuals(VisualChange(CanvasVisual(rgb = index + 1))))
        }
        val last = state.project
        invalid { EditCommands.apply(state, state.revision, "overflow", EditAction.SetVisuals(VisualChange(CanvasVisual(rgb = 101)))) }
        repeat(100) { state = EditCommands.apply(state, state.revision, "undo-$it", EditAction.Undo) }
        assertEquals(first, state.project)
        repeat(100) { state = EditCommands.apply(state, state.revision, "redo-$it", EditAction.Redo) }
        assertEquals(last, state.project)
        assertEquals(300L, state.revision)
    }

    private fun invalid(action: () -> Unit) { assertThrows(IllegalArgumentException::class.java) { action() } }
}
