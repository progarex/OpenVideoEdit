package org.libreframe.app.studio.presentation

import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.data.PublishResult
import org.libreframe.app.studio.domain.edit.SetClipMuted
import org.libreframe.app.studio.domain.model.ExportCodec
import org.libreframe.app.studio.domain.model.ExportResolution
import org.libreframe.app.studio.domain.model.ExportSettings
import org.libreframe.app.studio.domain.model.LiveClipParams
import org.libreframe.app.studio.domain.model.TrackType
import org.libreframe.app.studio.domain.port.ExportError
import org.libreframe.app.studio.domain.port.ExportProgress

/** The export state machine: sheet, blocking reasons, progress, cancel, failures, publishing and what is refused meanwhile. */
class EditorViewModelExportTest : ViewModelTestBase() {

    private val savedUri = "content://media/external/video/42"
    private val refusal = "Wait for the export to finish, or cancel it first."
    private val missingCopy = "Some media can no longer be opened. Delete those clips or add the media again."
    private val settings720 = ExportSettings(ExportResolution.P720, 30, ExportCodec.H265)

    private fun fourSeconds() = projectOf(listOf(vclip("a", 0, 4 * SEC)))

    private fun Session.startExport(settings: ExportSettings = ExportSettings()) {
        send(EditorIntent.OpenExport, EditorIntent.StartExport(settings))
    }

    private val Session.running get() = state.export as ExportUiState.Running

    private fun Session.completeWith(path: String) {
        rig.exporter.send(ExportProgress.Completed(path, 1L))
        settle()
    }

    // ---- the sheet --------------------------------------------------------------------------------------------

    @Test
    fun `opening the sheet offers the default settings`() = draftTest(fourSeconds()) {
        send(EditorIntent.OpenExport)
        assertEquals(ExportUiState.Configuring(ExportSettings(), null), state.export)
    }

    @Test
    fun `an empty project cannot be exported`() = vmTest {
        send(EditorIntent.OpenExport)
        val reason = "Add at least one clip before exporting."
        assertEquals(ExportUiState.Configuring(ExportSettings(), reason), state.export)

        send(EditorIntent.StartExport(ExportSettings()))
        assertEquals(ExportUiState.Configuring(ExportSettings(), reason), state.export)
        assertEquals(0, rig.exporter.starts)
    }

    @Test
    fun `media that can no longer be opened blocks the export`() = draftTest(
        fourSeconds(),
        setup = { probe.unreadable += "file:///a.mp4" },
    ) {
        send(EditorIntent.OpenExport, EditorIntent.StartExport(ExportSettings()))
        assertEquals(ExportUiState.Configuring(ExportSettings(), missingCopy), state.export)
        assertEquals(0, rig.exporter.starts)
    }

    @Test
    fun `a running import blocks the export`() = draftTest(
        fourSeconds(),
        setup = {
            probe.video("file:///v.mp4", 3 * SEC)
            probe.gate = CompletableDeferred()
        },
    ) {
        send(EditorIntent.MediaPicked(PickerKind.VIDEOS_APPEND, listOf("file:///v.mp4")))
        send(EditorIntent.OpenExport)
        assertEquals(
            ExportUiState.Configuring(ExportSettings(), "Wait for the import to finish before exporting."),
            state.export,
        )
    }

    @Test
    fun `starting without opening the sheet does nothing`() = draftTest(fourSeconds()) {
        send(EditorIntent.StartExport(ExportSettings()))
        assertEquals(ExportUiState.Idle, state.export)
        assertEquals(0, rig.exporter.starts)
    }

    @Test
    fun `the sheet can be dismissed and remembers the last settings`() = draftTest(fourSeconds()) {
        startExport(settings720)
        rig.exporter.send(ExportProgress.Failed(ExportError("IO", "Out of space.")))
        settle()
        send(EditorIntent.DismissExport)
        assertEquals(ExportUiState.Idle, state.export)

        send(EditorIntent.OpenExport)
        assertEquals(ExportUiState.Configuring(settings720, null), state.export)
    }

    // ---- a complete run ---------------------------------------------------------------------------------------

    @Test
    fun `an export runs through progress and publishing to Done`() = draftTest(fourSeconds()) {
        val file = rig.exportFile()
        startExport(settings720)

        assertEquals(ExportUiState.Running(settings720, 0f, 0L), state.export)
        assertEquals(1, rig.exporter.starts)
        assertEquals(settings720, rig.exporter.lastSettings)
        assertEquals("the engine renders the project as it was when the export began", project, rig.exporter.lastProject)

        rig.exporter.send(ExportProgress.Started)
        rig.exporter.send(ExportProgress.Running(0.25f))
        settle()
        assertEquals(0.25f, running.fraction, 0f)
        rig.exporter.send(ExportProgress.Running(0.1f))
        settle()
        assertEquals("progress never goes backwards", 0.25f, running.fraction, 0f)
        rig.exporter.send(ExportProgress.Running(7f))
        settle()
        assertEquals("progress is clamped", 1f, running.fraction, 0f)

        advance(1_000)
        assertEquals(1_000L, running.elapsedMs)

        val displayName = ExportNaming.fileName("Untitled", rig.clock())
        completeWith(file.path)

        assertEquals(ExportUiState.Done(savedUri, displayName), state.export)
        assertEquals(listOf(file.path to displayName), rig.publisher.published)
        assertFalse("the rendered file is not left behind", file.exists())
        assertEquals(listOf(HapticKind.CONFIRM), haptics())

        advance(5_000)
        assertTrue("no ticker keeps running", state.export is ExportUiState.Done)

        send(EditorIntent.ShareExport)
        assertEquals(EditorEffect.Share(savedUri), effects.last())
        send(EditorIntent.DismissExport)
        assertEquals(ExportUiState.Idle, state.export)
    }

    @Test
    fun `sharing only works for a finished export`() = draftTest(fourSeconds()) {
        send(EditorIntent.ShareExport)
        send(EditorIntent.OpenExport)
        send(EditorIntent.ShareExport)
        assertTrue(effects.none { it is EditorEffect.Share })
    }

    @Test
    fun `the project name is part of the saved file name`() = draftTest(projectOf(listOf(vclip("a", 0, 4 * SEC)), name = "My Trip")) {
        val file = rig.exportFile()
        startExport()
        completeWith(file.path)
        val name = (state.export as ExportUiState.Done).displayName
        assertTrue(name, name.startsWith("My Trip_") && name.endsWith(".mp4"))
    }

    // ---- what is refused while it runs ------------------------------------------------------------------------

    @Test
    fun `changes are refused while the export runs`() = draftTest(fourSeconds()) {
        val before = project
        startExport()

        send(EditorIntent.Edit(SetClipMuted("a", true)))
        send(EditorIntent.Undo)
        send(EditorIntent.Redo)
        send(EditorIntent.Rename("Trip"))
        send(EditorIntent.AddTrack(TrackType.AUDIO))
        send(EditorIntent.RunSubAction(SubAction.AUDIO_MUTE))
        send(EditorIntent.MediaPicked(PickerKind.AUDIO_FILE, listOf("file:///m.m4a")))

        assertEquals(List(7) { refusal }, messages())
        assertEquals(before, project)
        assertFalse(state.canUndo)
        assertTrue(state.export is ExportUiState.Running)
    }

    @Test
    fun `live previews are dropped quietly while the export runs`() = draftTest(fourSeconds()) {
        startExport()
        val before = preview.calls.size
        send(EditorIntent.LiveUpdate("a", LiveClipParams(volume = 0.5f)))
        assertEquals(before, preview.calls.size)
        assertTrue(messages().isEmpty())
    }

    @Test
    fun `a second start while running is ignored`() = draftTest(fourSeconds()) {
        startExport()
        send(EditorIntent.StartExport(settings720))
        assertEquals(1, rig.exporter.starts)
        assertEquals(ExportSettings(), running.settings)
    }

    @Test
    fun `the sheet cannot be reopened or dismissed while running`() = draftTest(fourSeconds()) {
        startExport()
        send(EditorIntent.OpenExport)
        send(EditorIntent.DismissExport)
        assertTrue(state.export is ExportUiState.Running)
    }

    @Test
    fun `starting an export pauses playback and playback stays off`() = draftTest(fourSeconds()) {
        send(EditorIntent.TogglePlay)
        assertTrue(state.isPlaying)
        startExport()
        assertFalse(state.isPlaying)
        send(EditorIntent.TogglePlay)
        assertEquals("Playback is unavailable while exporting.", lastMessage())
        assertFalse(state.isPlaying)
    }

    @Test
    fun `recording is unavailable while exporting`() = draftTest(fourSeconds()) {
        startExport()
        send(EditorIntent.RecordPermissionResult(true))
        assertEquals("Recording is unavailable while exporting.", lastMessage())
        assertEquals(0, rig.recorder.startCount)
        assertNull(state.recording)
    }

    @Test
    fun `leaving is refused while exporting`() = draftTest(fourSeconds()) {
        startExport()
        send(EditorIntent.NavigateBack)
        assertEquals("An export is running. Cancel it first if you want to leave.", lastMessage())
        assertFalse(EditorEffect.NavigateBack in effects)
    }

    // ---- cancel -----------------------------------------------------------------------------------------------

    @Test
    fun `cancelling returns to the sheet and the export can be started again`() = draftTest(fourSeconds()) {
        startExport(settings720)
        send(EditorIntent.CancelExport)

        assertEquals(1, rig.exporter.cancellations)
        assertEquals(ExportUiState.Configuring(settings720, null), state.export)
        advance(2_000)
        assertTrue("the elapsed ticker stopped", state.export is ExportUiState.Configuring)

        send(EditorIntent.StartExport(settings720))
        assertEquals(2, rig.exporter.starts)
        assertEquals(0L, running.elapsedMs)
    }

    @Test
    fun `cancelling after nothing is running changes nothing`() = draftTest(fourSeconds()) {
        send(EditorIntent.CancelExport)
        assertEquals(ExportUiState.Idle, state.export)
        send(EditorIntent.OpenExport, EditorIntent.CancelExport)
        assertTrue(state.export is ExportUiState.Configuring)
    }

    @Test
    fun `the engine reporting Cancelled returns to the sheet`() = draftTest(fourSeconds()) {
        startExport(settings720)
        rig.exporter.send(ExportProgress.Cancelled)
        settle()
        assertEquals(ExportUiState.Configuring(settings720, null), state.export)
    }

    @Test
    fun `an export that is already being saved cannot be cancelled`() = draftTest(
        fourSeconds(),
        setup = { publisher.gate = CompletableDeferred() },
    ) {
        val file = rig.exportFile()
        startExport()
        completeWith(file.path)
        assertTrue("still saving", state.export is ExportUiState.Running)

        send(EditorIntent.CancelExport)
        assertEquals(0, rig.exporter.cancellations)
        assertTrue(state.export is ExportUiState.Running)

        rig.publisher.gate!!.complete(Unit)
        settle()
        assertTrue(state.export is ExportUiState.Done)
    }

    // ---- failures ---------------------------------------------------------------------------------------------

    @Test
    fun `an engine failure shows its message and technical detail`() = draftTest(fourSeconds()) {
        startExport()
        rig.exporter.send(ExportProgress.Failed(ExportError("ENCODER_FAILED", "The encoder stopped.", "MediaCodec: boom")))
        settle()
        assertEquals(ExportUiState.Failed("The encoder stopped.", "MediaCodec: boom"), state.export)
        advance(2_000)
        assertTrue(state.export is ExportUiState.Failed)
    }

    @Test
    fun `an engine failure without technical detail falls back to its code`() = draftTest(fourSeconds()) {
        startExport()
        rig.exporter.send(ExportProgress.Failed(ExportError("IO", "There isn't enough storage.")))
        settle()
        assertEquals(ExportUiState.Failed("There isn't enough storage.", "IO"), state.export)
    }

    @Test
    fun `an engine that throws is contained`() = draftTest(
        fourSeconds(),
        setup = { exporter.failWith = IllegalStateException("kaput") },
    ) {
        startExport()
        assertEquals(
            ExportUiState.Failed("The export could not be completed. Please try again.", "java.lang.IllegalStateException: kaput"),
            state.export,
        )
    }

    @Test
    fun `a result stream that ends without a result is reported`() = draftTest(fourSeconds()) {
        startExport()
        rig.exporter.send(ExportProgress.Started)
        rig.exporter.finish()
        settle()
        assertEquals(ExportUiState.Failed("The export stopped unexpectedly. Please try again."), state.export)
    }

    @Test
    fun `a gallery failure keeps the reason and removes the rendered file`() = draftTest(
        fourSeconds(),
        setup = { publisher.result = { _, _ -> PublishResult.Failed("There isn't enough free storage.") } },
    ) {
        val file = rig.exportFile()
        startExport()
        completeWith(file.path)
        assertEquals(
            ExportUiState.Failed(
                message = "The video was created but couldn't be saved to your gallery. There isn't enough free storage.",
                technical = "Saving to the gallery failed: There isn't enough free storage.",
            ),
            state.export,
        )
        assertFalse(file.exists())
        assertTrue(haptics().isEmpty())
    }

    @Test
    fun `a gallery failure without a reason still gives a next step`() = draftTest(
        fourSeconds(),
        setup = { publisher.result = { _, _ -> PublishResult.Failed("") } },
    ) {
        val file = rig.exportFile()
        startExport()
        completeWith(file.path)
        val failed = state.export as ExportUiState.Failed
        assertEquals("The video was created but couldn't be saved to your gallery. Check your free storage and try again.", failed.message)
        assertEquals("Saving to the gallery failed: no reason given", failed.technical)
    }

    @Test
    fun `a source that disappeared stops the export before rendering`() = draftTest(fourSeconds()) {
        send(EditorIntent.OpenExport)
        rig.probe.unreadable += "file:///a.mp4"
        send(EditorIntent.StartExport(ExportSettings()))

        assertEquals(0, rig.exporter.starts)
        assertEquals(ExportUiState.Configuring(ExportSettings(), missingCopy), state.export)
        assertEquals(setOf("file:///a.mp4"), state.missingSources)
        advance(2_000)
        assertTrue(state.export is ExportUiState.Configuring)
    }
}
