package org.libreframe.app.studio.presentation

import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.data.RecordedVoice
import org.libreframe.app.studio.data.VoiceInterruption
import org.libreframe.app.studio.domain.model.TrackType

/** The voice recording flow: permission, start, elapsed time, stop/cancel, interruptions and what is stored. */
class EditorViewModelVoiceTest : ViewModelTestBase() {

    private val voiceUri = "file:///voice.m4a"
    private val micDeclined = "Microphone access was declined, so voice recording is off. Everything else still works."

    private fun eightSecondProject() = projectOf(listOf(vclip("a", 0, 8 * SEC)))

    private fun voiceSetup(): Rig.() -> Unit = { probe.audio(voiceUri, 4 * SEC) }

    private fun Session.startRecording() {
        send(EditorIntent.RecordPermissionResult(true))
        assertNotNull("recording should have started", state.recording)
    }

    private val Session.voiceClips get() = project.tracksOf(TrackType.AUDIO).flatMap { it.clips }

    // ---- permission and start ---------------------------------------------------------------------------------

    @Test
    fun `the record chip asks for the microphone before anything records`() = draftTest(eightSecondProject(), setup = voiceSetup()) {
        chip(SubAction.AUDIO_RECORD)
        assertEquals(1, effects.count { it == EditorEffect.RequestRecordPermission })
        assertEquals(0, rig.recorder.startCount)
        assertNull(state.recording)
    }

    @Test
    fun `a declined permission explains and records nothing`() = draftTest(eightSecondProject(), setup = voiceSetup()) {
        send(EditorIntent.RecordPermissionResult(false))
        assertEquals(micDeclined, lastMessage())
        assertEquals(0, rig.recorder.startCount)
        assertNull(state.recording)
    }

    @Test
    fun `a granted permission starts recording and counts the elapsed time`() = draftTest(
        eightSecondProject(),
        setup = voiceSetup(),
    ) {
        send(EditorIntent.TogglePlay)
        assertTrue(state.isPlaying)

        startRecording()
        assertEquals(1, rig.recorder.startCount)
        assertEquals(RecordingUiState(0L), state.recording)
        assertFalse("playback pauses when recording starts", state.isPlaying)
        assertEquals(listOf(HapticKind.CONFIRM), haptics())

        advance(250)
        assertEquals(250L, state.recording!!.elapsedMs)
        advance(750)
        assertEquals(1_000L, state.recording!!.elapsedMs)
    }

    @Test
    fun `a recorder that cannot start explains why`() = draftTest(
        eightSecondProject(),
        setup = { recorder.startResult = false },
    ) {
        send(EditorIntent.RecordPermissionResult(true))
        assertEquals("Couldn't start recording. The microphone may be in use by another app.", lastMessage())
        assertNull(state.recording)
    }

    @Test
    fun `a recorder that throws on start is handled the same way`() = draftTest(
        eightSecondProject(),
        setup = { recorder.startThrows = IllegalStateException("mic busy") },
    ) {
        send(EditorIntent.RecordPermissionResult(true))
        assertEquals("Couldn't start recording. The microphone may be in use by another app.", lastMessage())
        assertNull(state.recording)
    }

    @Test
    fun `a second permission result while recording is ignored`() = draftTest(eightSecondProject(), setup = voiceSetup()) {
        startRecording()
        send(EditorIntent.RecordPermissionResult(true))
        assertEquals(1, rig.recorder.startCount)
    }

    @Test
    fun `the record chip is refused while a take is running`() = draftTest(eightSecondProject(), setup = voiceSetup()) {
        startRecording()
        chip(SubAction.AUDIO_RECORD)
        assertEquals(ActionReasons.ALREADY_RECORDING, lastMessage())
        assertEquals(0, effects.count { it == EditorEffect.RequestRecordPermission })
    }

    // ---- stop, cancel -----------------------------------------------------------------------------------------

    @Test
    fun `stopping adds the take as a voice clip where recording began`() = draftTest(
        eightSecondProject(),
        setup = voiceSetup(),
    ) {
        seek(2 * SEC)
        startRecording()
        advance(1_000)
        seek(5 * SEC)
        clearEffects()

        send(EditorIntent.StopRecording)

        assertNull(state.recording)
        assertEquals(1, rig.recorder.stopCount)
        val track = project.tracksOf(TrackType.AUDIO).single()
        val clip = track.clips.single()
        assertEquals(2 * SEC, clip.startInTimelineUs)
        assertEquals(4 * SEC, clip.durationUs)
        assertEquals("Voice", clip.label)
        assertEquals(voiceUri, clip.media!!.uri)
        assertEquals(Selection(track.id, clip.id), state.selection)
        assertEquals(listOf(HapticKind.CONFIRM), haptics())
        assertTrue(messages().isEmpty())

        advance(2_000)
        assertNull("the ticker is gone", state.recording)
    }

    @Test
    fun `stopping is one undo step`() = draftTest(eightSecondProject(), setup = voiceSetup()) {
        startRecording()
        send(EditorIntent.StopRecording)
        assertEquals(1, voiceClips.size)
        send(EditorIntent.Undo)
        assertTrue(project.tracksOf(TrackType.AUDIO).isEmpty())
        assertFalse(state.canUndo)
    }

    @Test
    fun `cancelling throws the take away`() = draftTest(eightSecondProject(), setup = voiceSetup()) {
        startRecording()
        send(EditorIntent.CancelRecording)
        assertNull(state.recording)
        assertEquals(1, rig.recorder.cancelCount)
        assertEquals(0, rig.recorder.stopCount)
        assertTrue(voiceClips.isEmpty())
        assertFalse(state.canUndo)
    }

    @Test
    fun `a take with nothing in it says so`() = draftTest(
        eightSecondProject(),
        setup = {
            probe.audio(voiceUri, 4 * SEC)
            recorder.take = null
        },
    ) {
        startRecording()
        send(EditorIntent.StopRecording)
        assertNull(state.recording)
        assertEquals("Nothing usable was recorded, so no audio was added.", lastMessage())
        assertTrue(voiceClips.isEmpty())
    }

    @Test
    fun `a take near the limit is shortened and says so`() = draftTest(
        projectOf(listOf(vclip("a", 0, 3_598 * SEC))),
        setup = {
            probe.audio(voiceUri, 5 * SEC)
            recorder.take = RecordedVoice(voiceUri, 5 * SEC)
        },
    ) {
        seek(3_598 * SEC)
        startRecording()
        send(EditorIntent.StopRecording)

        assertEquals(2 * SEC, voiceClips.single().durationUs)
        assertEquals("Shortened to fit the 60:00 project limit.", lastMessage())
        assertEquals(listOf(HapticKind.CONFIRM, HapticKind.LIMIT_REACHED), haptics())
    }

    // ---- interruptions ----------------------------------------------------------------------------------------

    @Test
    fun `an interrupted take is kept and can be discarded`() = draftTest(eightSecondProject(), setup = voiceSetup()) {
        startRecording()
        rig.recorder.interrupt(VoiceInterruption.AUDIO_FOCUS_LOST)
        settle()

        assertNull(state.recording)
        assertEquals(1, rig.recorder.stopCount)
        val clip = voiceClips.single()
        assertEquals(Selection(project.tracksOf(TrackType.AUDIO).single().id, clip.id), state.selection)
        val snackbar = snackbars().last()
        assertEquals("Recording stopped because another app took the microphone. Kept what was recorded (0:04).", snackbar.message)
        assertEquals("Discard", snackbar.actionLabel)

        send(snackbar.action!!)
        assertNull(project.clip(clip.id))
    }

    @Test
    fun `each interruption reason is explained in plain language`() = draftTest(eightSecondProject(), setup = voiceSetup()) {
        listOf(
            VoiceInterruption.MAX_DURATION to "Recording reached its maximum length.",
            VoiceInterruption.STORAGE_FULL to "Recording stopped because the device is almost out of storage.",
            VoiceInterruption.AUDIO_FOCUS_LOST to "Recording stopped because another app took the microphone.",
            VoiceInterruption.RECORDER_ERROR to "Recording stopped because of a microphone error.",
            null to "Recording was interrupted.",
        ).forEach { (reason, copy) ->
            startRecording()
            rig.recorder.interrupt(reason)
            settle()
            assertEquals("$copy Kept what was recorded (0:04).", lastMessage())
            assertNull(state.recording)
        }
        assertEquals("every take was kept", 5, voiceClips.size)
    }

    @Test
    fun `an interruption at the limit mentions the shortening`() = draftTest(
        projectOf(listOf(vclip("a", 0, 3_598 * SEC))),
        setup = {
            probe.audio(voiceUri, 5 * SEC)
            recorder.take = RecordedVoice(voiceUri, 5 * SEC)
        },
    ) {
        seek(3_598 * SEC)
        startRecording()
        rig.recorder.interrupt(VoiceInterruption.MAX_DURATION)
        settle()
        assertEquals(
            "Recording reached its maximum length. Kept what was recorded (0:05). It was shortened to fit the 60:00 project limit.",
            lastMessage(),
        )
        assertEquals(2 * SEC, voiceClips.single().durationUs)
    }

    @Test
    fun `leaving the app closes the take safely and keeps it`() = draftTest(eightSecondProject(), setup = voiceSetup()) {
        startRecording()
        vm.onHostStopped()
        settle()

        assertNull(state.recording)
        assertEquals(1, voiceClips.size)
        assertEquals(
            "Recording stopped because Corto went to the background. Kept what was recorded (0:04).",
            lastMessage(),
        )
        assertEquals("the kept take is saved right away", 1, rig.store.saved.size)
        assertEquals(1, rig.store.saved.single().tracksOf(TrackType.AUDIO).size)
    }

    @Test
    fun `leaving the app while the microphone is still starting abandons the start`() = draftTest(
        eightSecondProject(),
        setup = {
            probe.audio(voiceUri, 4 * SEC)
            recorder.startGate = CompletableDeferred()
        },
    ) {
        send(EditorIntent.RecordPermissionResult(true))
        assertNull(state.recording)

        vm.onHostStopped()
        settle()
        assertEquals(1, rig.recorder.cancelCount)

        rig.recorder.startGate!!.complete(Unit)
        settle()
        assertNull("a late start must not turn into a recording", state.recording)
    }

    @Test
    fun `closing the editor cancels a running take`() = draftTest(eightSecondProject(), setup = voiceSetup()) {
        startRecording()
        rig.modelStore.clear()
        assertEquals(1, rig.recorder.cancelCount)
        assertTrue(voiceClips.isEmpty())
    }

    // ---- other actions while recording -----------------------------------------------------------------------

    @Test
    fun `playing is refused while recording`() = draftTest(eightSecondProject(), setup = voiceSetup()) {
        startRecording()
        send(EditorIntent.TogglePlay)
        assertEquals("Stop recording before you play the project.", lastMessage())
        assertFalse(state.isPlaying)
    }

    @Test
    fun `leaving is refused while recording`() = draftTest(eightSecondProject(), setup = voiceSetup()) {
        startRecording()
        send(EditorIntent.NavigateBack)
        assertEquals("Finish or cancel the voice recording before you leave.", lastMessage())
        assertFalse(EditorEffect.NavigateBack in effects)
        assertNotNull(state.recording)
    }

    @Test
    fun `exporting is blocked while recording`() = draftTest(eightSecondProject(), setup = voiceSetup()) {
        startRecording()
        send(EditorIntent.OpenExport)
        val export = state.export as ExportUiState.Configuring
        assertEquals("Finish or cancel the voice recording before exporting.", export.blockedReason)
    }
}

