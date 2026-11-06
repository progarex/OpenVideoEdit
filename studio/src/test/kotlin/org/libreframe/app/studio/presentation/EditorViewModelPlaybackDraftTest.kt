package org.libreframe.app.studio.presentation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.edit.DeleteClip
import org.libreframe.app.studio.domain.edit.SetClipMuted
import org.libreframe.app.studio.domain.edit.SetClipVolume
import org.libreframe.app.studio.media.PreviewStatus

/** Play/pause/seek with the per-frame playhead loop, and the draft autosave and leave-the-editor behaviour. */
class EditorViewModelPlaybackDraftTest : ViewModelTestBase() {

    private fun fourSecondProject() = projectOf(listOf(vclip("a", 0, 4 * SEC)))

    // ---- playback --------------------------------------------------------------------------------------------

    @Test
    fun `play and pause drive the preview and the button state`() = draftTest(fourSecondProject()) {
        send(EditorIntent.TogglePlay)
        assertTrue(state.isPlaying)
        assertEquals("play", preview.calls.last())
        send(EditorIntent.TogglePlay)
        assertFalse(state.isPlaying)
        assertEquals("pause", preview.calls.last())
    }

    @Test
    fun `an empty project cannot be played`() = vmTest {
        send(EditorIntent.TogglePlay)
        assertFalse(state.isPlaying)
        assertEquals("There is nothing to play yet. Add a clip first.", lastMessage())
        assertFalse("play" in preview.calls)
    }

    @Test
    fun `the playhead follows the preview once per frame`() = draftTest(fourSecondProject()) {
        send(EditorIntent.TogglePlay)
        preview.position = 1 * SEC
        frame()
        assertEquals(1 * SEC, playheadUs)
        preview.position = 2_500_000L
        frame()
        assertEquals(2_500_000L, playheadUs)
    }

    @Test
    fun `after a pause the playhead keeps following until the engine stops and then takes its final position`() = draftTest(fourSecondProject()) {
        send(EditorIntent.TogglePlay)
        preview.emit(PreviewStatus(isPlaying = true, isReady = true))
        preview.position = 1 * SEC
        frame()
        assertEquals(1 * SEC, playheadUs)

        // The pause was requested but the engine still draws frames until it takes effect.
        send(EditorIntent.TogglePlay)
        assertFalse(state.isPlaying)
        preview.position = 1_100_000L
        frame()
        assertEquals(1_100_000L, playheadUs)

        preview.position = 1_160_000L
        preview.emit(PreviewStatus(isPlaying = false, isReady = true))
        assertEquals(1_160_000L, playheadUs)
    }

    @Test
    fun `playback stops by itself at the end of the project`() = draftTest(fourSecondProject()) {
        send(EditorIntent.TogglePlay)
        preview.position = 3 * SEC
        frame()
        preview.position = 4 * SEC
        frame()
        assertFalse(state.isPlaying)
        assertEquals(4 * SEC, playheadUs)
        assertEquals("pause", preview.calls.last())
    }

    @Test
    fun `playing from the end starts again from the beginning`() = draftTest(fourSecondProject()) {
        seek(4 * SEC)
        send(EditorIntent.TogglePlay)
        assertEquals(0L, playheadUs)
        assertEquals(listOf("seek:0", "play"), preview.calls.takeLast(2))
        assertTrue(state.isPlaying)
    }

    @Test
    fun `scrubbing pauses playback while a plain seek keeps it going`() = draftTest(fourSecondProject()) {
        send(EditorIntent.TogglePlay)
        send(EditorIntent.Seek(2 * SEC))
        assertTrue(state.isPlaying)
        assertEquals(2 * SEC, playheadUs)
        assertTrue("seek:${2 * SEC}" in preview.calls)

        send(EditorIntent.Seek(3 * SEC, scrubbing = true))
        assertFalse(state.isPlaying)
        assertEquals(3 * SEC, playheadUs)
    }

    @Test
    fun `seeking is clamped to the project`() = draftTest(fourSecondProject()) {
        seek(99 * SEC)
        assertEquals(4 * SEC, playheadUs)
        seek(-5L)
        assertEquals(0L, playheadUs)
    }

    @Test
    fun `deleting the last clip stops playback`() = draftTest(fourSecondProject()) {
        send(EditorIntent.TogglePlay)
        send(EditorIntent.Edit(DeleteClip("a")))
        assertFalse(state.isPlaying)
        assertTrue(project.isEmpty)
    }

    @Test
    fun `the engine reporting the end stops playback at the end`() = draftTest(fourSecondProject()) {
        send(EditorIntent.TogglePlay)
        preview.emit(PreviewStatus(isPlaying = true, isReady = true))
        assertTrue(state.isPlaying)
        preview.emit(PreviewStatus(isReady = true, ended = true))
        assertFalse(state.isPlaying)
        assertEquals(4 * SEC, playheadUs)
    }

    @Test
    fun `an engine error stops playback and the next edit swaps in a fresh engine at the playhead`() = draftTest(fourSecondProject()) {
        seek(1 * SEC)
        send(EditorIntent.TogglePlay)
        assertTrue(state.isPlaying)
        preview.emit(PreviewStatus(error = "The preview stopped because of a playback error."))
        assertFalse(state.isPlaying)
        assertEquals("The preview stopped because of a playback error.", state.previewError)
        assertTrue("an error that leaves the engine usable is not swapped on its own", rig.replacementPreviews.isEmpty())

        send(EditorIntent.Edit(SetClipMuted("a", true)))
        val fresh = rig.replacementPreviews.single()
        assertTrue(preview.released)
        assertEquals(listOf("seek:${1 * SEC}", "setProject"), fresh.calls)
        assertSame(fresh.player, vm.previewPlayer.value)
        assertNull(state.previewError)

        // Only the new engine is followed from now on.
        preview.emit(PreviewStatus(error = "late news from the old engine"))
        assertNull(state.previewError)
        send(EditorIntent.TogglePlay)
        assertEquals("play", fresh.calls.last())
        assertTrue(state.isPlaying)
    }

    @Test
    fun `a fatal engine error swaps in a fresh engine at once, at the playhead and with the project`() = draftTest(fourSecondProject()) {
        seek(1 * SEC)
        send(EditorIntent.TogglePlay)
        assertTrue(state.isPlaying)
        preview.emit(PreviewStatus(error = "The preview timed out while loading.", fatal = true))

        val fresh = rig.replacementPreviews.single()
        assertTrue(preview.released)
        assertEquals(listOf("seek:${1 * SEC}", "setProject"), fresh.calls)
        assertSame(project, fresh.projects.single())
        assertSame(fresh.player, vm.previewPlayer.value)
        assertNull(state.previewError)
        assertFalse(state.isPlaying)

        // Only the new engine is followed from now on, and it plays when asked to.
        preview.emit(PreviewStatus(error = "late news from the old engine", fatal = true))
        assertEquals(1, rig.replacementPreviews.size)
        assertNull(state.previewError)
        send(EditorIntent.TogglePlay)
        assertEquals("play", fresh.calls.last())
        assertTrue(state.isPlaying)
    }

    @Test
    fun `automatic recovery is limited to a few swaps in a row, after which the next edit still swaps`() = draftTest(fourSecondProject()) {
        preview.emit(PreviewStatus(error = "boom", fatal = true))
        repeat(2) { rig.replacementPreviews.last().emit(PreviewStatus(error = "boom", fatal = true)) }
        assertEquals(3, rig.replacementPreviews.size)

        rig.replacementPreviews.last().emit(PreviewStatus(error = "boom", fatal = true))
        assertEquals("the fourth failure in the window is left alone", 3, rig.replacementPreviews.size)
        assertEquals("boom", state.previewError)

        send(EditorIntent.Edit(SetClipMuted("a", true)))
        assertEquals(4, rig.replacementPreviews.size)
        assertEquals("setProject", rig.replacementPreviews.last().calls.last())
        assertNull(state.previewError)
    }

    @Test
    fun `automatic recovery is available again once the window has passed`() = draftTest(fourSecondProject()) {
        preview.emit(PreviewStatus(error = "boom", fatal = true))
        repeat(2) { rig.replacementPreviews.last().emit(PreviewStatus(error = "boom", fatal = true)) }
        advance(31_000)
        rig.replacementPreviews.last().emit(PreviewStatus(error = "boom", fatal = true))
        assertEquals(4, rig.replacementPreviews.size)
        assertNull(state.previewError)
    }

    @Test
    fun `when the automatic swap cannot create an engine the banner says so and the next edit tries again`() = draftTest(fourSecondProject()) {
        rig.failNextPreviewCreation = true
        preview.emit(PreviewStatus(error = "boom", fatal = true))
        assertEquals("The preview couldn't restart. Your project is safe; try another edit or reopen the editor.", state.previewError)
        assertTrue(rig.replacementPreviews.isEmpty())

        send(EditorIntent.Edit(SetClipMuted("a", true)))
        val fresh = rig.replacementPreviews.single()
        assertEquals("setProject", fresh.calls.last())
        assertNull(state.previewError)
    }

    @Test
    fun `an engine that recovered by itself is kept`() = draftTest(fourSecondProject()) {
        preview.emit(PreviewStatus(error = "The preview is still loading."))
        preview.emit(PreviewStatus(isReady = true))
        send(EditorIntent.Edit(SetClipMuted("a", true)))
        send(EditorIntent.Edit(SetClipMuted("a", false)))
        assertTrue(rig.replacementPreviews.isEmpty())
        assertFalse(preview.released)
    }

    @Test
    fun `when a fresh engine cannot be created the edit still applies and the next edit tries again`() = draftTest(fourSecondProject()) {
        preview.emit(PreviewStatus(error = "boom"))
        rig.failNextPreviewCreation = true
        send(EditorIntent.Edit(SetClipMuted("a", true)))
        assertTrue(project.clip("a")!!.muted)
        assertEquals("The preview couldn't restart. Your project is safe; try another edit or reopen the editor.", state.previewError)

        send(EditorIntent.Edit(SetClipMuted("a", false)))
        val fresh = rig.replacementPreviews.single()
        assertEquals("setProject", fresh.calls.last())
        assertNull(state.previewError)
    }

    @Test
    fun `the playhead is pulled back when the project gets shorter`() = draftTest(
        projectOf(listOf(vclip("a", 0, 4 * SEC), vclip("b", 4 * SEC, 4 * SEC))),
    ) {
        seek(7 * SEC)
        send(EditorIntent.Edit(DeleteClip("b")))
        assertEquals(4 * SEC, playheadUs)
        assertEquals("seek:${4 * SEC}", preview.calls.last())
    }

    // ---- draft autosave ---------------------------------------------------------------------------------------

    @Test
    fun `an edit is saved after the debounce and not before`() = draftTest(fourSecondProject()) {
        send(EditorIntent.Edit(SetClipMuted("a", true)))
        advance(2_999)
        assertTrue(rig.store.saved.isEmpty())
        advance(1)
        val saved = rig.store.saved.single()
        assertTrue(saved.clip("a")!!.muted)
        assertEquals(CLOCK_BASE + 3_000, saved.updatedAtMs)
    }

    @Test
    fun `a burst of edits is saved once with the final result`() = draftTest(fourSecondProject()) {
        send(EditorIntent.Edit(SetClipMuted("a", true)))
        advance(1_000)
        send(EditorIntent.Edit(SetClipMuted("a", false)))
        advance(1_000)
        send(EditorIntent.Edit(SetClipVolume("a", 0.5f)))
        advance(2_999)
        assertTrue(rig.store.saved.isEmpty())
        advance(1)
        assertEquals(0.5f, rig.store.saved.single().clip("a")!!.volume, 0f)
    }

    @Test
    fun `an edit undone before the debounce writes nothing`() = draftTest(fourSecondProject()) {
        send(EditorIntent.Edit(SetClipMuted("a", true)))
        send(EditorIntent.Undo)
        advance(10_000)
        assertTrue(rig.store.saved.isEmpty())
    }

    @Test
    fun `the debounce comes from the dependencies`() = draftTest(fourSecondProject(), setup = { debounceMs = 500 }) {
        send(EditorIntent.Edit(SetClipMuted("a", true)))
        advance(499)
        assertTrue(rig.store.saved.isEmpty())
        advance(1)
        assertEquals(1, rig.store.saved.size)
    }

    @Test
    fun `a failed save is reported once per streak and retried after the next change`() = draftTest(
        fourSecondProject(),
        setup = { store.failSaves = true },
    ) {
        val failure = "Couldn't save your draft. Your work is still open and Corto will try again after your next change."
        send(EditorIntent.Edit(SetClipMuted("a", true)))
        advance(3_000)
        assertEquals(listOf(failure), messages())

        send(EditorIntent.Edit(SetClipMuted("a", false)))
        advance(3_000)
        assertEquals("still failing, so no second snackbar", listOf(failure), messages())

        rig.store.failSaves = false
        send(EditorIntent.Edit(SetClipMuted("a", true)))
        advance(3_000)
        assertEquals(1, rig.store.saved.size)
        assertTrue(rig.store.saved.single().clip("a")!!.muted)
    }

    @Test
    fun `leaving saves first and then navigates back`() = draftTest(fourSecondProject()) {
        send(EditorIntent.Edit(SetClipMuted("a", true)))
        send(EditorIntent.NavigateBack)
        assertEquals("saved without waiting for the debounce", 1, rig.store.saved.size)
        assertTrue(EditorEffect.NavigateBack in effects)
    }

    @Test
    fun `leaving with nothing to save navigates straight away`() = vmTest {
        send(EditorIntent.NavigateBack)
        assertTrue(EditorEffect.NavigateBack in effects)
        assertTrue(rig.store.saved.isEmpty())
    }

    @Test
    fun `leaving after a failed save warns first and leaves on the second press`() = draftTest(
        fourSecondProject(),
        setup = { store.failSaves = true },
    ) {
        val warning = "Couldn't save your draft. Tap back again to leave without saving."
        send(EditorIntent.Edit(SetClipMuted("a", true)))
        send(EditorIntent.NavigateBack)
        assertEquals(warning, lastMessage())
        assertFalse(EditorEffect.NavigateBack in effects)

        send(EditorIntent.NavigateBack)
        assertTrue(EditorEffect.NavigateBack in effects)
    }

    @Test
    fun `a change after the warning asks again before leaving`() = draftTest(
        fourSecondProject(),
        setup = { store.failSaves = true },
    ) {
        val warning = "Couldn't save your draft. Tap back again to leave without saving."
        send(EditorIntent.Edit(SetClipMuted("a", true)))
        send(EditorIntent.NavigateBack)
        send(EditorIntent.Edit(SetClipVolume("a", 0.5f)))
        send(EditorIntent.NavigateBack)
        assertEquals(2, messages().count { it == warning })
        assertFalse(EditorEffect.NavigateBack in effects)
    }

    @Test
    fun `stopping the host pauses playback and saves the draft immediately`() = draftTest(fourSecondProject()) {
        send(EditorIntent.TogglePlay)
        send(EditorIntent.Edit(SetClipMuted("a", true)))
        vm.onHostStopped()
        settle()
        assertFalse(state.isPlaying)
        assertEquals(1, rig.store.saved.size)
    }

    @Test
    fun `flushing the draft completes after the write`() = draftTest(fourSecondProject()) {
        send(EditorIntent.Edit(SetClipMuted("a", true)))
        vm.flushDraft().join()
        assertEquals(1, rig.store.saved.size)
    }
}
