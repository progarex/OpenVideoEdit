package org.libreframe.app.studio.presentation

import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.model.AspectRatio
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.TrackType

/** What the picker results turn into: clips, selection, playhead, the busy state and the one summary snackbar. */
class EditorViewModelImportTest : ViewModelTestBase() {

    private val v1 = "file:///v1.mp4"
    private val v2 = "file:///v2.mp4"
    private val capReason = "Not added: a project can't be longer than 60:00."

    private fun uris(vararg uris: String) = uris.toList()

    @Test
    fun `picked videos are appended as one undo step with the first one selected`() = vmTest(setup = {
        probe.video(v1, 5 * SEC)
        probe.video(v2, 3 * SEC)
    }) {
        send(EditorIntent.MediaPicked(PickerKind.VIDEOS_APPEND, uris(v1, v2)))

        val clips = project.mainClips
        assertEquals(listOf(v1, v2), clips.map { it.media!!.uri })
        assertEquals(listOf(0L, 5 * SEC), clips.map { it.startInTimelineUs })
        assertEquals(Selection(Project.MAIN_TRACK_ID, clips[0].id), state.selection)
        assertEquals(listOf(v1, v2), rig.grants)
        assertNull(state.busyMessage)
        assertTrue("nothing to report when everything was added", messages().isEmpty())

        send(EditorIntent.Undo)
        assertTrue(project.isEmpty)
        assertFalse("the whole import was a single step", state.canUndo)
    }

    @Test
    fun `the first video in an empty project sets the canvas to its shape`() = vmTest(setup = {
        probe.video("file:///portrait.mp4", 5 * SEC, width = 1080, height = 1920)
    }) {
        send(EditorIntent.MediaPicked(PickerKind.VIDEOS_APPEND, uris("file:///portrait.mp4")))
        assertEquals(AspectRatio.R9_16, project.aspectRatio)
    }

    @Test
    fun `a later import keeps the canvas as it is`() = draftTest(
        projectOf(listOf(vclip("a", 0, 4 * SEC))),
        setup = { probe.video("file:///portrait.mp4", 5 * SEC, width = 1080, height = 1920) },
    ) {
        send(EditorIntent.MediaPicked(PickerKind.VIDEOS_APPEND, uris("file:///portrait.mp4")))
        assertEquals(AspectRatio.R16_9, project.aspectRatio)
    }

    @Test
    fun `appending moves the playhead to the start of the new clip`() = draftTest(
        projectOf(listOf(vclip("a", 0, 4 * SEC))),
        setup = { probe.video(v1, 3 * SEC) },
    ) {
        send(EditorIntent.MediaPicked(PickerKind.VIDEOS_APPEND, uris(v1)))
        assertEquals(4 * SEC, project.mainClips[1].startInTimelineUs)
        assertEquals(4 * SEC, playheadUs)
        assertEquals("seek:${4 * SEC}", preview.calls.last())
        assertEquals(project.mainClips[1].id, state.selection.clipId)
    }

    @Test
    fun `videos can be inserted at the clip boundary under the playhead`() = draftTest(
        projectOf(listOf(vclip("a", 0, 4 * SEC), vclip("b", 4 * SEC, 4 * SEC))),
        setup = { probe.video(v1, 3 * SEC) },
    ) {
        seek(4 * SEC)
        send(EditorIntent.MediaPicked(PickerKind.VIDEOS_AT_PLAYHEAD, uris(v1)))

        val clips = project.mainClips
        assertEquals(listOf("file:///a.mp4", v1, "file:///b.mp4"), clips.map { it.media!!.uri })
        assertEquals(listOf(0L, 4 * SEC, 7 * SEC), clips.map { it.startInTimelineUs })
        assertEquals(clips[1].id, state.selection.clipId)
        assertEquals(4 * SEC, playheadUs)
    }

    @Test
    fun `inserting in the middle of a clip goes after that clip`() = draftTest(
        projectOf(listOf(vclip("a", 0, 4 * SEC), vclip("b", 4 * SEC, 4 * SEC))),
        setup = { probe.video(v1, 3 * SEC) },
    ) {
        seek(2 * SEC)
        send(EditorIntent.MediaPicked(PickerKind.VIDEOS_AT_PLAYHEAD, uris(v1)))
        assertEquals(listOf("file:///a.mp4", v1, "file:///b.mp4"), project.mainClips.map { it.media!!.uri })
        assertEquals(4 * SEC, playheadUs)
    }

    @Test
    fun `while an import runs other changes are refused with a clear message`() = vmTest(setup = {
        probe.video(v1, 5 * SEC)
        probe.video(v2, 2 * SEC)
        probe.gate = CompletableDeferred()
    }) {
        send(EditorIntent.MediaPicked(PickerKind.VIDEOS_APPEND, uris(v1, v2)))
        assertEquals("Importing 2 videos\u2026", state.busyMessage)
        assertTrue(project.isEmpty)

        send(EditorIntent.Rename("Trip"))
        send(EditorIntent.MediaPicked(PickerKind.AUDIO_FILE, uris("file:///music.m4a")))
        assertEquals(List(2) { "Please wait for the import to finish." }, messages())
        assertEquals("Untitled", project.name)

        rig.probe.gate!!.complete(Unit)
        settle()
        assertNull(state.busyMessage)
        assertEquals(2, project.mainClips.size)
    }

    @Test
    fun `the busy message names what is being added`() = vmTest {
        listOf(
            PickerKind.VIDEOS_APPEND to "Importing video\u2026",
            PickerKind.OVERLAY_VIDEO to "Adding overlay\u2026",
            PickerKind.AUDIO_FILE to "Adding audio\u2026",
        ).forEach { (kind, message) ->
            val gate = CompletableDeferred<Unit>()
            rig.probe.gate = gate
            send(EditorIntent.MediaPicked(kind, uris("file:///unknown.bin")))
            assertEquals(message, state.busyMessage)
            gate.complete(Unit)
            settle()
            assertNull(state.busyMessage)
        }
    }

    @Test
    fun `an empty pick does nothing`() = vmTest {
        send(EditorIntent.MediaPicked(PickerKind.VIDEOS_APPEND, emptyList()))
        assertNull(state.busyMessage)
        assertTrue(messages().isEmpty())
        assertTrue(rig.probe.probed.isEmpty())
    }

    @Test
    fun `a file that cannot be read is skipped and explained`() = vmTest(setup = { probe.video(v1, 5 * SEC) }) {
        send(EditorIntent.MediaPicked(PickerKind.VIDEOS_APPEND, uris(v1, "file:///bad.mp4")))
        assertEquals(1, project.mainClips.size)
        assertEquals("Added 1 of 2 videos. Couldn't read this file.", lastMessage())
    }

    @Test
    fun `several unreadable files are explained in one sentence`() = vmTest(setup = { probe.video(v1, 5 * SEC) }) {
        send(EditorIntent.MediaPicked(PickerKind.VIDEOS_APPEND, uris(v1, "file:///x.mp4", "file:///y.mp4")))
        assertEquals("Added 1 of 3 videos. Couldn't read this file (2 files).", lastMessage())
    }

    @Test
    fun `a single unreadable file adds nothing`() = vmTest {
        send(EditorIntent.MediaPicked(PickerKind.VIDEOS_APPEND, uris("file:///bad.mp4")))
        assertTrue(project.isEmpty)
        assertFalse(state.canUndo)
        assertEquals("Couldn't read this file.", lastMessage())
    }

    @Test
    fun `an audio only file is not accepted as a video`() = vmTest(setup = { probe.audio("file:///song.m4a", 5 * SEC) }) {
        send(EditorIntent.MediaPicked(PickerKind.VIDEOS_APPEND, uris("file:///song.m4a")))
        assertTrue(project.isEmpty)
        assertEquals("It isn't a video, so it can't be added here.", lastMessage())
    }

    @Test
    fun `an import that reaches the 60 minute limit adds what fits and explains the rest`() = draftTest(
        projectOf(listOf(vclip("big", 0, 3_500 * SEC))),
        setup = {
            probe.video(v1, 60 * SEC)
            probe.video(v2, 60 * SEC)
        },
    ) {
        send(EditorIntent.MediaPicked(PickerKind.VIDEOS_APPEND, uris(v1, v2)))

        assertEquals(listOf("file:///big.mp4", v1), project.mainClips.map { it.media!!.uri })
        assertEquals("Added 1 of 2 videos. $capReason", lastMessage())
        assertEquals(listOf(HapticKind.LIMIT_REACHED), haptics())

        send(EditorIntent.Undo)
        assertEquals(1, project.mainClips.size)
    }

    @Test
    fun `every video after the limit is reported together`() = draftTest(
        projectOf(listOf(vclip("big", 0, 3_500 * SEC))),
        setup = {
            probe.video(v1, 60 * SEC)
            probe.video(v2, 60 * SEC)
            probe.video("file:///v3.mp4", 60 * SEC)
        },
    ) {
        send(EditorIntent.MediaPicked(PickerKind.VIDEOS_APPEND, uris(v1, v2, "file:///v3.mp4")))
        assertEquals(2, project.mainClips.size)
        assertEquals("Added 1 of 3 videos. ${capReason.trimEnd('.')} (2 files).", lastMessage())
    }

    @Test
    fun `an import that does not fit at all is explained and changes nothing`() = draftTest(
        projectOf(listOf(vclip("big", 0, 3_590 * SEC))),
        setup = { probe.video(v1, 20 * SEC) },
    ) {
        send(EditorIntent.MediaPicked(PickerKind.VIDEOS_APPEND, uris(v1)))
        assertEquals(1, project.mainClips.size)
        assertEquals(capReason, lastMessage())
        assertEquals(listOf(HapticKind.LIMIT_REACHED), haptics())
        assertFalse(state.canUndo)
    }

    @Test
    fun `a locked main track refuses an import with its name`() = draftTest(
        projectOf(listOf(vclip("a", 0, 4 * SEC))).let { p -> p.copy(tracks = p.tracks.map { it.copy(locked = true) }) },
        setup = { probe.video(v1, 3 * SEC) },
    ) {
        send(EditorIntent.MediaPicked(PickerKind.VIDEOS_APPEND, uris(v1)))
        assertEquals(1, project.mainClips.size)
        assertTrue(lastMessage()!!.endsWith("is locked. Unlock it to edit."))
    }

    @Test
    fun `an overlay is placed on a new layer at the playhead`() = draftTest(
        projectOf(listOf(vclip("a", 0, 8 * SEC))),
        setup = { probe.video(v1, 3 * SEC) },
    ) {
        seek(2 * SEC)
        send(EditorIntent.MediaPicked(PickerKind.OVERLAY_VIDEO, uris(v1)))

        val track = project.tracksOf(TrackType.OVERLAY_VIDEO).single()
        val clip = track.clips.single()
        assertEquals(2 * SEC, clip.startInTimelineUs)
        assertEquals(3 * SEC, clip.durationUs)
        assertEquals(Selection(track.id, clip.id), state.selection)
        assertEquals("the playhead stays where the user left it", 2 * SEC, playheadUs)

        send(EditorIntent.Undo)
        assertTrue(project.tracksOf(TrackType.OVERLAY_VIDEO).isEmpty())
    }

    @Test
    fun `an audio file becomes a clip on a new audio track`() = draftTest(
        projectOf(listOf(vclip("a", 0, 8 * SEC))),
        setup = { probe.audio("file:///music.m4a", 6 * SEC) },
    ) {
        seek(1 * SEC)
        send(EditorIntent.MediaPicked(PickerKind.AUDIO_FILE, uris("file:///music.m4a")))

        val track = project.tracksOf(TrackType.AUDIO).single()
        val clip = track.clips.single()
        assertEquals(1 * SEC, clip.startInTimelineUs)
        assertEquals(6 * SEC, clip.durationUs)
        assertEquals(Selection(track.id, clip.id), state.selection)
        assertTrue(messages().isEmpty())
    }

    @Test
    fun `a silent video cannot be added as audio`() = draftTest(
        projectOf(listOf(vclip("a", 0, 8 * SEC))),
        setup = { probe.video(v1, 3 * SEC, hasAudio = false) },
    ) {
        send(EditorIntent.MediaPicked(PickerKind.AUDIO_FILE, uris(v1)))
        assertTrue(project.tracksOf(TrackType.AUDIO).isEmpty())
        assertEquals("It has no sound to add.", lastMessage())
    }

    @Test
    fun `an audio file near the limit is shortened and says so`() = draftTest(
        projectOf(listOf(vclip("a", 0, 3_598 * SEC))),
        setup = { probe.audio("file:///music.m4a", 6 * SEC) },
    ) {
        seek(3_598 * SEC)
        send(EditorIntent.MediaPicked(PickerKind.AUDIO_FILE, uris("file:///music.m4a")))

        assertEquals(2 * SEC, project.tracksOf(TrackType.AUDIO).single().clips.single().durationUs)
        assertEquals("Shortened to fit the 60:00 project limit.", lastMessage())
        assertEquals(listOf(HapticKind.LIMIT_REACHED), haptics())
    }

    @Test
    fun `picking a missing file again clears its missing mark`() = draftTest(
        projectOf(listOf(vclip("a", 0, 4 * SEC))),
        setup = { probe.unreadable += "file:///a.mp4" },
    ) {
        assertEquals(setOf("file:///a.mp4"), state.missingSources)

        rig.probe.unreadable.clear()
        rig.probe.video("file:///a.mp4", 4 * SEC)
        send(EditorIntent.MediaPicked(PickerKind.VIDEOS_APPEND, uris("file:///a.mp4")))

        assertTrue(state.missingSources.isEmpty())
    }
}
