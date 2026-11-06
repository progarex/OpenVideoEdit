package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class GraphicOverlayTest {
    @Test fun boundedAuthorizedAssetsAndNormalizedLayersRejectInvalidValues() {
        val asset = asset()
        val node = node(asset)
        assertEquals(1024, asset.copy(width = 1024, height = 1024, encodedBytes = 4L * 1024 * 1024).width)
        invalid { asset.copy(id = "not-a-uuid") }
        invalid { asset.copy(uri = "") }
        invalid { asset.copy(displayName = "") }
        invalid { asset.copy(width = 1025) }
        invalid { asset.copy(height = 0) }
        invalid { asset.copy(encodedBytes = 0) }
        invalid { asset.copy(encodedBytes = GraphicAsset.MAX_ENCODED_BYTES + 1) }
        invalid { asset.copy(sha256 = "A".repeat(64)) }
        invalid { asset.copy(rightsConfirmed = false) }
        invalid { node.copy(startUs = -1) }
        invalid { node.copy(endUs = node.startUs) }
        invalid { node.copy(centerX = Double.NaN) }
        invalid { node.copy(centerY = 1.01) }
        invalid { node.copy(sizeFraction = .049) }
        invalid { node.copy(rotationDegrees = 45) }
        invalid { node.copy(opacity = Double.POSITIVE_INFINITY) }
        invalid { node.copy(opacity = -0.01) }
        assertTrue(node.visibleAt(node.startUs))
        assertFalse(node.visibleAt(node.endUs))
        assertFalse(node.copy(visible = false).visibleAt(node.startUs))
        assertFalse(node.copy(opacity = 0.0).visibleAt(node.startUs))
    }

    @Test fun completeCatalogIsBoundedExactReferencedAndDefensivelyCopied() {
        val assets = MutableList(3) { asset() }
        val nodes = assets.map { node(it) }.toMutableList()
        val change = GraphicChange(assets, nodes)
        val project = project().withGraphics(change)
        assets.clear(); nodes.clear()
        assertEquals(3, change.assets.size)
        assertEquals(3, project.sequence.graphicOverlays.size)
        assertThrows(UnsupportedOperationException::class.java) {
            (change.overlays as MutableList<GraphicOverlay>).clear()
        }
        assertThrows(UnsupportedOperationException::class.java) {
            (project.sequence.graphicAssets as MutableList<GraphicAsset>).clear()
        }
        val a = change.assets.first()
        val n = change.overlays.first()
        invalid { GraphicChange(change.assets + asset(), change.overlays + node(a)) }
        invalid { GraphicChange(listOf(a, a), listOf(n)) }
        invalid { GraphicChange(listOf(a), listOf(n, n)) }
        invalid { GraphicChange(emptyList(), listOf(n)) }
        invalid { GraphicChange(listOf(a), emptyList()) }
        invalid { GraphicChange(listOf(a), listOf(n.copy(assetId = id()))) }
        invalid { GraphicChange(listOf(a), listOf(n.copy(centerX = -0.0))) }
        assertEquals(GraphicChange(change.assets, change.overlays), change)
    }

    @Test fun hiddenAndTransparentGraphicsStillRequireValidProjectRangesAndDisjointSourceIds() {
        val before = project()
        val asset = asset()
        val node = node(asset, endUs = before.outputDurationUs)
        assertTrue(before.withGraphics(GraphicChange(listOf(asset), listOf(node.copy(visible = false)))).hasGraphics)
        invalid { before.withGraphics(GraphicChange(listOf(asset), listOf(node.copy(endUs = before.outputDurationUs + 1, visible = false)))) }
        invalid { before.withGraphics(GraphicChange(listOf(asset), listOf(node.copy(endUs = Long.MAX_VALUE, opacity = 0.0)))) }
        val collision = asset.copy(id = before.sources.single().id)
        invalid { before.withGraphics(GraphicChange(listOf(collision), listOf(node.copy(assetId = collision.id)))) }
        val graphicProject = before.withGraphics(GraphicChange(listOf(asset), listOf(node)))
        assertTrue(graphicProject.requiresRenderedExport)
        assertTrue(graphicProject.supportsSingleClipWorkflow)
        assertFalse(graphicProject.requiresPcmPreparation)
        assertFalse(graphicProject.hasVisualEdits)
    }

    @Test fun putReorderVisibilityAndDeleteAreAtomicExactUndoRedoCommands() {
        val initial = ProjectEditState(project())
        val assets = List(3) { asset() }
        val nodes = assets.map { node(it) }
        val put = EditAction.SetGraphics(GraphicChange(assets, nodes))
        val saved = EditCommands.apply(initial, 0, "put", put)
        assertEquals(EditKind.GRAPHIC, saved.history.single().kind)
        assertEquals(initial.selectedClipId, saved.selectedClipId)
        assertSame(saved, EditCommands.apply(saved, 0, "put", put))
        invalid { EditCommands.apply(saved, 0, "put", EditAction.SetGraphics(GraphicChange(emptyList(), emptyList()))) }
        invalid { EditCommands.apply(saved, 0, "stale", put) }
        val changedNodes = nodes.reversed().mapIndexed { index, node -> if (index == 0) node.copy(visible = false, opacity = .25) else node }
        val reordered = apply(saved, EditAction.SetGraphics(GraphicChange(assets, changedNodes)))
        assertEquals(changedNodes, reordered.project.sequence.graphicOverlays)
        assertSame(reordered, apply(reordered, EditAction.SetGraphics(GraphicChange(assets, changedNodes))))
        val deleted = apply(reordered, EditAction.SetGraphics(GraphicChange(emptyList(), emptyList())))
        assertFalse(deleted.project.hasGraphics)
        assertEquals(3, deleted.history.size)
        var current = deleted
        for (expected in listOf(reordered.project, saved.project, initial.project)) {
            current = apply(current, EditAction.Undo)
            assertEquals(expected, current.project)
        }
        for (expected in listOf(saved.project, reordered.project, deleted.project)) {
            current = apply(current, EditAction.Redo)
            assertEquals(expected, current.project)
        }
        assertEquals(deleted.history, current.history)
    }

    @Test fun hiddenRemovedAssetsRemainReferencedThroughUndoRedoUntilExplicitHistoryReset() {
        val initial = ProjectEditState(project())
        val asset = asset()
        val saved = apply(initial, EditAction.SetGraphics(GraphicChange(listOf(asset), listOf(node(asset).copy(visible = false)))))
        val removed = apply(saved, EditAction.SetGraphics(GraphicChange(emptyList(), emptyList())))
        assertEquals(setOf(initial.project.sources.single().uri, asset.uri), saved.project.renderSourceUris)
        assertEquals(setOf(initial.project.sources.single().id, asset.id), saved.project.renderSourceIds)
        assertTrue(removed.referencedMedia.any { it.id == asset.id && it.uri == asset.uri })
        val undone = apply(removed, EditAction.Undo)
        assertTrue(undone.referencedMedia.any { it.uri == asset.uri })
        val reset = apply(removed, EditAction.ResetHistory)
        assertFalse(reset.referencedMedia.any { it.uri == asset.uri })
        assertEquals(initial.project.renderSourceUris, reset.project.renderSourceUris)
    }

    @Test fun splitAndSpeedKeepProjectClockGraphicsAndRejectShorteningWithoutClamping() {
        val initial = ProjectEditState(project())
        val asset = asset()
        val graphic = node(asset, startUs = 100_000, endUs = 1_900_000)
        val saved = apply(initial, EditAction.SetGraphics(GraphicChange(listOf(asset), listOf(graphic))))
        val clip = saved.project.sequence.clips.single()
        invalid { apply(saved, EditAction.SetSpeed(clip.id, ClipSpeed.DOUBLE)) }
        assertEquals(listOf(graphic), saved.project.sequence.graphicOverlays)
        val slow = apply(saved, EditAction.SetSpeed(clip.id, ClipSpeed.HALF))
        assertEquals(4_000_000L, slow.project.outputDurationUs)
        assertEquals(saved.project.sequence.graphicAssets, slow.project.sequence.graphicAssets)
        assertEquals(listOf(graphic), slow.project.sequence.graphicOverlays)
        val split = apply(slow, EditAction.SplitClip(clip.id, 1_000_000, id()))
        assertEquals(listOf(graphic), split.project.sequence.graphicOverlays)
        assertEquals(slow.project, apply(split, EditAction.Undo).project)
        assertEquals(saved.project, apply(apply(split, EditAction.Undo), EditAction.Undo).project)
    }

    @Test fun allOneClipInspectorBuildersPreserveGraphicsAndTheirUnchangedClocks() {
        val initial = project()
        assertTrue(initial.supportsSingleClipWorkflow)
        assertFalse(initial.hasGraphics)
        assertFalse(initial.requiresRenderedExport)
        val asset = asset()
        val graphic = node(asset, endUs = 1_000_000)
        val before = initial.withGraphics(GraphicChange(listOf(asset), listOf(graphic)))
        val clipId = before.sequence.clips.single().id
        val titled = before.withTitle(TitleChange(StaticTitle(id(), "Top", 0, 900_000), CanvasVisual()))
        val audio = before.withAudio(AudioChange(mapOf(clipId to ClipAudio(muted = true))))
        val musicSource = ProjectSource(id(), "content://music", "m.m4a", 2_000_000)
        val music = before.withAudio(AudioChange(music = MusicEdit.Put(musicSource,
            MusicTrack(id(), musicSource.id, 0, 500_000, 0))))
        val changed = listOf(
            before.withTrim(100_000, 1_200_000),
            before.withSource("content://relinked", "other.mp4", 1_500_000),
            before.withVisuals(VisualChange(CanvasVisual())),
            titled, titled.withTitle(TitleChange(null)), audio, music,
            music.withAudio(AudioChange(music = MusicEdit.Remove)),
        )
        changed.forEach {
            assertTrue(it.supportsSingleClipWorkflow)
            assertEquals(listOf(asset), it.sequence.graphicAssets)
            assertEquals(listOf(graphic), it.sequence.graphicOverlays)
        }
        invalid { before.withTrim(100_000, 1_000_000) }
        invalid { before.withSource("content://shorter", "short.mp4", 900_000) }
        val state = ProjectEditState(before)
        assertEquals(before.sequence.graphicOverlays,
            apply(state, EditAction.SetVisuals(VisualChange(CanvasVisual()))).project.sequence.graphicOverlays)
        assertEquals(before.sequence.graphicOverlays,
            apply(state, EditAction.SetTitle(TitleChange(StaticTitle(id(), "Top", 0, 900_000), CanvasVisual()))).project.sequence.graphicOverlays)
        assertEquals(before.sequence.graphicOverlays,
            apply(state, EditAction.SetAudio(AudioChange(mapOf(clipId to ClipAudio(true))))).project.sequence.graphicOverlays)
    }

    @Test fun graphicHistoryCannotSmuggleUnrelatedChangesOrBeAcceptedAsAnotherEditKind() {
        val before = project()
        val asset = asset()
        val action = EditAction.SetGraphics(GraphicChange(listOf(asset), listOf(node(asset))))
        val saved = EditCommands.apply(ProjectEditState(before), 0, "graphic", action)
        val entry = saved.history.single()
        invalid { ProjectEditState(saved.project.copy(name = "Smuggled"), 1,
            listOf(entry.copy(after = saved.project.copy(name = "Smuggled"))), lastOperation = saved.lastOperation) }
        for (kind in listOf(EditKind.TRIM, EditKind.VISUAL, EditKind.TITLE, EditKind.AUDIO, EditKind.SPEED)) {
            invalid { ProjectEditState(saved.project, 1, listOf(entry.copy(kind = kind)), lastOperation = saved.lastOperation) }
        }
        invalid { EditCommands.apply(ProjectEditState(before), 0, "wrong", EditAction.ReplaceProject(saved.project, EditKind.TRIM)) }
    }

    private fun project() = EditProject.singleSource(id(), "Graphics", "content://video", "v.mp4", 2_000_000,
        createdAtEpochMillis = 7, updatedAtEpochMillis = 11)
    private fun asset() = GraphicAsset(id(), "content://png/${id()}", "overlay.png", 64, 32, 123, "a".repeat(64))
    private fun node(asset: GraphicAsset, startUs: Long = 0, endUs: Long = 1_000_000) =
        GraphicOverlay(id(), asset.id, startUs, endUs)
    private fun apply(state: ProjectEditState, action: EditAction) = EditCommands.apply(state, state.revision, id(), action)
    private fun invalid(block: () -> Unit) { assertThrows(IllegalArgumentException::class.java, block) }
    private fun id() = UUID.randomUUID().toString()
}
