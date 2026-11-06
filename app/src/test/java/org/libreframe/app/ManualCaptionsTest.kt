package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class ManualCaptionsTest {
    @Test fun exactUnicodeOrderedImmutableCuesAndEndExclusiveLookup() {
        val first = cue("e\u0301 עברית العربية 中文 \uD83D\uDE03", 0, 100_000)
        val second = cue("Second", 100_000, 200_000)
        val raw = mutableListOf(second, first)
        val track = CaptionTrack(id(), raw)
        raw.clear()
        assertEquals(listOf(first, second), track.cues)
        assertEquals(first, track.activeAt(0))
        assertEquals(second, track.activeAt(100_000))
        assertNull(track.activeAt(-1))
        assertNull(track.activeAt(200_000))
        assertThrows(UnsupportedOperationException::class.java) { (track.cues as MutableList<CaptionCue>).clear() }
        val title = first.asTitle(track.style)
        assertEquals(first.id, title.id)
        assertEquals(first.text, title.text)
        assertEquals(first.startUs, title.startUs)
        assertEquals(first.endUs, title.endUs)
        assertEquals(TitleBox(.10, .70, .80, .20), title.box)
    }

    @Test fun textLedgerIdentityStyleAndOverlapBoundsRejectWithoutTruncation() {
        invalid { cue(" \n\t") }
        invalid { cue("x".repeat(257)) }
        invalid { cue("\uD800") }
        invalid { cue("\uDC00") }
        assertEquals(256, cue("\uD83D\uDE03".repeat(128)).text.length)
        invalid { CaptionTrack(id(), emptyList()) }
        invalid { CaptionTrack(id(), (0..32).map { cue("x", it * 100_000L, (it + 1) * 100_000L) }) }
        invalid { CaptionTrack(id(), (0..16).map { cue("x".repeat(256), it * 100_000L, (it + 1) * 100_000L) }) }
        val repeated = cue()
        invalid { CaptionTrack(id(), listOf(repeated, repeated)) }
        invalid { CaptionTrack(id(), listOf(cue(), cue("Overlap", 50_000, 200_000))) }
        invalid { CaptionStyle(fontSize = .13) }
        invalid { CaptionStyle(fontSize = Double.NaN) }
        invalid { CaptionStyle(rgb = 0x1000000) }
        invalid { CaptionStyle(box = TitleBox(left = -0.0)) }
        assertEquals(32, CaptionTrack(id(), (0..31).map {
            cue("x".repeat(128), it * 100_000L, (it + 1) * 100_000L)
        }).cues.size)
    }

    @Test fun explicitCanvasAtomicHistoryReceiptRemovalAndUndoRetainExactGraph() {
        val initial = ProjectEditState(project())
        val captions = track()
        invalid { initial.project.withCaptions(CaptionChange(captions)) }
        val action = EditAction.SetCaptions(CaptionChange(captions, CanvasVisual()))
        val saved = EditCommands.apply(initial, 0, "captions", action)
        assertEquals(EditKind.CAPTIONS, saved.history.single().kind)
        assertTrue(saved.project.requiresRenderedExport)
        assertTrue(saved.project.hasCaptions)
        assertSame(saved, EditCommands.apply(saved, 0, "captions", action))
        invalid { EditCommands.apply(saved, 0, "captions", EditAction.SetCaptions(CaptionChange(null))) }
        invalid { saved.project.withCaptions(CaptionChange(track())) }
        val undo = EditCommands.apply(saved, 1, "undo", EditAction.Undo)
        assertEquals(initial.project, undo.project)
        val redo = EditCommands.apply(undo, 2, "redo", EditAction.Redo)
        assertEquals(saved.project, redo.project)
        val removed = EditCommands.apply(redo, 3, "remove", EditAction.SetCaptions(CaptionChange(null)))
        assertNull(removed.project.sequence.captionTrack)
        assertEquals(saved.project.sequence.canvas, removed.project.sequence.canvas)
        assertEquals(saved.project, EditCommands.apply(removed, 4, "undo-remove", EditAction.Undo).project)
    }

    @Test fun roundedFrameClockAndShortenedProjectsNeverClampOrRetimeCaptions() {
        val base = project()
        invalid { base.withCaptions(CaptionChange(track(cue("No frame", 1, 2)), CanvasVisual())) }
        invalid { base.withCaptions(CaptionChange(track(cue("End exclusive", 66_666, 66_667)), CanvasVisual())) }
        assertNotNull(base.withCaptions(CaptionChange(track(cue("One frame", 66_667, 66_668)), CanvasVisual())))
        val captioned = base.withCaptions(CaptionChange(track(cue("Late", 800_000, 900_000)), CanvasVisual()))
        invalid { captioned.withTrim(0, 800_000) }
        invalid { captioned.withSource("content://shorter", "short.mp4", 800_000) }
        invalid { speedProject(captioned, captioned.sequence.clips.single().id, ClipSpeed.DOUBLE) }
        val split = EditCommands.apply(ProjectEditState(captioned), 0, "split", EditAction.SplitClip(
            captioned.sequence.clips.single().id, 500_000, id()))
        invalid { deleteProject(split.project, split.selectedClipId!!) }
        invalid { trimClipProject(captioned, captioned.sequence.clips.single().id, 0, 800_000) }
        assertEquals(800_000L, captioned.sequence.captionTrack!!.cues.single().startUs)
    }

    @Test fun everyOldGraphEditNavigationAndHistoryPreservesProjectClockCaptions() {
        val captioned = project().withCaptions(CaptionChange(track(), CanvasVisual()))
        val initial = ProjectEditState(captioned)
        val left = initial.selectedClipId!!
        fun checked(state: ProjectEditState, action: EditAction): ProjectEditState {
            val saved = EditCommands.apply(state, state.revision, "op-${id()}", action)
            assertEquals(captioned.sequence.captionTrack, saved.project.sequence.captionTrack)
            if (saved != state && saved.history.isNotEmpty() && saved.cursor > 0) {
                val undone = EditCommands.apply(saved, saved.revision, "undo-${id()}", EditAction.Undo)
                val redone = EditCommands.apply(undone, undone.revision, "redo-${id()}", EditAction.Redo)
                assertEquals(saved.project, redone.project)
                assertEquals(captioned.sequence.captionTrack, redone.project.sequence.captionTrack)
            }
            return saved
        }
        val split = checked(initial, EditAction.SplitClip(left, 500_000, id()))
        checked(split, EditAction.SelectClip(left))
        checked(initial, EditAction.SetVisuals(VisualChange(clips = mapOf(left to ClipVisual(exposureEv = 1.0)))))
        checked(initial, EditAction.SetTitle(TitleChange(StaticTitle(id(), "Title", 0, 100_000))))
        checked(initial, EditAction.SetAudio(AudioChange(mapOf(left to ClipAudio(muted = true)))))
        val musicSource = ProjectSource(id(), "content://music", "music.m4a", 100_000)
        checked(initial, EditAction.SetAudio(AudioChange(music = MusicEdit.Put(musicSource,
            MusicTrack(id(), musicSource.id, 0, 100_000, 0)))))
        val asset = GraphicAsset(id(), "content://graphic", "graphic.png", 1, 1, 10, "a".repeat(64))
        checked(initial, EditAction.SetGraphics(GraphicChange(listOf(asset), listOf(GraphicOverlay(id(), asset.id, 0, 100_000)))))
        checked(initial, EditAction.SetSpeed(left, ClipSpeed.DOUBLE))
        checked(split, EditAction.DeleteClip(split.selectedClipId!!))
        checked(split, EditAction.MoveClip(split.selectedClipId!!, 0))
        checked(initial, EditAction.DuplicateClip(left, id()))
        checked(initial, EditAction.TrimClip(left, 0, 900_000))
        checked(initial, EditAction.AppendVideo(ProjectSource(id(), "content://second", "second.mp4", 500_000), id()))
        val selectedLeft = EditCommands.apply(split, split.revision, "select-left", EditAction.SelectClip(left))
        checked(selectedLeft, EditAction.MergeNextClip(left, split.selectedClipId!!))
        checked(initial, EditAction.ReplaceProject(captioned.withTrim(0, 900_000), EditKind.TRIM))
        checked(initial, EditAction.ReplaceProject(captioned.withSource("content://relinked", "new.mp4", 1_000_000), EditKind.RELINK))
        checked(split, EditAction.ResetHistory)
    }

    @Test fun oldCommandsAndHistoryCannotSmuggleCaptionChanges() {
        val before = project().withCaptions(CaptionChange(track(), CanvasVisual()))
        val changedTrack = CaptionTrack(before.sequence.captionTrack!!.id, listOf(cue("Changed")))
        val changed = before.withCaptions(CaptionChange(changedTrack))
        invalid { EditCommands.apply(ProjectEditState(before), 0, "smuggle", EditAction.ReplaceProject(changed, EditKind.TRIM)) }
        val split = EditCommands.apply(ProjectEditState(before), 0, "split", EditAction.SplitClip(
            before.sequence.clips.single().id, 500_000, id()))
        val forgedAfter = split.project.withCaptions(CaptionChange(changedTrack))
        invalid {
            ProjectEditState(forgedAfter, split.revision,
                listOf(split.history.single().copy(after = forgedAfter)), selectedClipId = split.selectedClipId)
        }
    }

    private fun cue(text: String = "Manual", startUs: Long = 0, endUs: Long = 200_000) = CaptionCue(id(), text, startUs, endUs)
    private fun track(cue: CaptionCue = cue()) = CaptionTrack(id(), listOf(cue))
    private fun project() = EditProject.create("Captions", "content://original", "original.mp4", 1_000_000)
    private fun id() = UUID.randomUUID().toString()
    private fun invalid(action: () -> Unit) { assertThrows(IllegalArgumentException::class.java) { action() } }
}
