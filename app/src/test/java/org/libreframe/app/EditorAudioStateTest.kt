package org.libreframe.app

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.pow

class EditorAudioStateTest {
    private val project = EditProject.create("Sound", "content://test/video", "video.mp4", 9_000_456)
    private val token = EditorWidgetToken(project.id, 7, project.sequence.clips.single().id, 3)
    private val source = ProjectSource("00000000-0000-4000-8000-000000000001",
        "content://test/music", "user music.m4a", 9_000_123)
    private val trackId = "00000000-0000-4000-8000-000000000002"

    @Test
    fun untouchedLongTimesAndMilliDbNeverRoundTripThroughReadouts() {
        val accepted = project.withAudio(AudioChange(mapOf(token.selectedClipId!! to ClipAudio(false, -123)),
            MusicEdit.Put(source, MusicTrack(trackId, source.id, 100_001, 4_000_123, 200_001, -456, 50_001, 60_001))))
        val raw = EditorAudioDraft.from(token, accepted)
        assertEquals(accepted.sequence, accepted.withAudio(raw.change()).sequence)
        assertEquals("-0.123", raw.numbers[AudioNumber.SOURCE_GAIN])
        assertEquals("4.0", EditorTimeDisplay.tenths(4_000_123).toPlainString())
        val changed = raw.copy(muted = true).change()
        val music = (changed.music as MusicEdit.Put).track
        assertEquals(100_001L, music.sourceStartUs)
        assertEquals(4_000_123L, music.sourceEndUs)
        assertEquals(200_001L, music.projectStartUs)
        assertEquals(50_001L, music.fadeInUs)
        assertEquals(60_001L, music.fadeOutUs)
        assertEquals(-456, music.gainMilliDb)
        assertEquals(-123, changed.clips.getValue(token.selectedClipId!!).gainMilliDb)
    }

    @Test
    fun invalidRawInputIsNotCoercedOrAccepted() {
        val base = EditorAudioDraft.from(token, project)
        for (text in listOf("", "-", "NaN", "Infinity", "1e999999999", "0.0001", "12.001", "-60.001")) {
            val raw = base.copy(numbers = base.numbers + (AudioNumber.SOURCE_GAIN to text))
            assertEquals(text, raw.numbers[AudioNumber.SOURCE_GAIN])
            assertTrue(text, runCatching { raw.change() }.isFailure)
        }
    }

    @Test
    fun addingMusicUsesKnownMetadataAndDoesNotMutateTheProject() {
        val raw = EditorAudioDraft.from(token, project).withMusic(source, trackId, project.sequence.durationUs)
        val music = (raw.change().music as MusicEdit.Put).track
        assertNull(project.sequence.musicTrack)
        assertEquals(9_000_123L, music.sourceEndUs)
        assertEquals(source.id, music.sourceId)
        assertEquals(trackId, music.id)
    }

    @Test
    fun replacementRetainsAuthoredRangesForExplicitValidationInsteadOfClamping() {
        val raw = EditorAudioDraft.from(token, project).withMusic(source, trackId, project.sequence.durationUs)
            .copy(numbers = EditorAudioDraft.from(token, project).numbers + mapOf(
                AudioNumber.START to "100001", AudioNumber.END to "4000001", AudioNumber.PLACEMENT to "200001"))
        val shorter = source.copy(durationUs = 2_000_000)
        val changed = raw.withMusic(shorter, trackId, project.sequence.durationUs)
        assertEquals("4000001", changed.numbers[AudioNumber.END])
        assertEquals("200001", changed.numbers[AudioNumber.PLACEMENT])
        assertEquals(raw.numbers, changed.numbers)
        assertEquals("Music source End exceeds the selected source duration. Retained times were not clamped.",
            runCatching { changed.change() }.exceptionOrNull()?.message)
        assertTrue(runCatching { project.withAudio(changed.change()) }.isFailure)
    }

    @Test
    fun removalNeedsNoReadableMediaAndSelectionDoesNotChangeContent() {
        val raw = EditorAudioDraft.from(token, project).withMusic(source, trackId, project.sequence.durationUs)
        val removed = raw.copy(removeMusic = true)
        assertEquals(MusicEdit.Remove, removed.change().music)
        assertTrue(raw.sameContent(raw.copy(focusedField = AudioNumber.START.name,
            selections = mapOf(AudioNumber.START to TitleSelectionState(0, 1, 0, 1)))))
        assertFalse(raw.sameContent(raw.copy(token = token.copy(revision = token.revision + 1))))
        assertTrue(raw.copy(selections = mapOf(AudioNumber.START to TitleSelectionState(0, 1, 0, 1))).isComposing)
    }

    @Test
    fun friendlyPeakDisplayRoundsOnlyPresentationAndKeepsExactSecondaryTimes() {
        val linear = 10.0.pow(-17.76 / 20)
        val peak = AudioChannelPeak(0, linear, 246_833, 0, null)
        assertEquals("Channel 1: -17.8 dBFS at 0.2 s; 0 clipping samples",
            EditorAudioPeakDisplay.summary(peak))
        val clipped = AudioChannelPeak(1, 1.25, 246_833, 12, 145_001)
        assertEquals("Channel 2: 1.9 dBFS at 0.2 s; 12 clipping samples, first at 0.1 s",
            EditorAudioPeakDisplay.summary(clipped))
        assertTrue(EditorAudioPeakDisplay.exact(peak).contains("246833 µs"))
        assertTrue(EditorAudioPeakDisplay.exact(clipped).contains("145001 µs"))
        assertEquals(246_833L, peak.peakProjectUs)
        assertEquals(145_001L, clipped.firstOverrangeProjectUs)
        assertEquals(linear, peak.peakLinear, 0.0)
    }
}
