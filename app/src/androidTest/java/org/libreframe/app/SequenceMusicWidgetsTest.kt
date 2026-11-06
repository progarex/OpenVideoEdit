package org.libreframe.app

import android.os.Bundle
import android.os.Parcel
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.button.MaterialButton
import com.google.android.material.radiobutton.MaterialRadioButton
import com.google.android.material.slider.RangeSlider
import com.google.android.material.slider.Slider
import com.google.android.material.textfield.TextInputEditText
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class SequenceMusicWidgetsTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun musicWrapperHidesAndDisablesSourceSoundAndUsesExactExistingMusicControlsWithoutSavingOnBind() {
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_Corto)
            val edit = edit()
            val token = EditorWidgetToken(edit.project.id, 0, edit.selectedClipId, 5)
            val widget = SequenceMusicEditorView(context)
            var edits = 0
            var saves = 0
            widget.audioEditor.onDraftChanged = { edits++ }
            widget.audioEditor.onApplyRequested = { saves++ }
            val state = AudioEditorUiState(token, edit.project)
            widget.bind(state, edit, false, false, false, null, null)
            widget.bind(state, edit, false, false, false, null, null)
            assertEquals(0, edits)
            assertEquals(0, saves)
            assertEquals(edit.project.sequence.musicTrack, (widget.audioEditor.captureRawDraft()!!.change(true).music as MusicEdit.Put).track)
            assertFalse(widget.findViewById<MaterialRadioButton>(R.id.editor_audio_source_on).isEnabled)
            assertFalse(widget.findViewById<MaterialRadioButton>(R.id.editor_audio_source_muted).isEnabled)
            assertEquals(View.GONE, (widget.findViewById<View>(R.id.editor_audio_source_asset).parent as View).visibility)
            assertFalse(widget.findViewById<Slider>(R.id.editor_audio_source_gain).isEnabled)
            assertFalse(widget.findViewById<TextInputEditText>(R.id.editor_audio_source_gain_input).isEnabled)
            assertTrue(generateSequence(widget.findViewById<View>(R.id.editor_audio_source_gain_input)) {
                it.parent as? View
            }.any { it.visibility == View.GONE })
            assertTrue(widget.findViewById<RangeSlider>(R.id.editor_audio_range).minimumHeight >= context.editorDp(48))
            for (id in listOf(R.id.editor_audio_placement, R.id.editor_audio_music_gain,
                R.id.editor_audio_fade_in, R.id.editor_audio_fade_out)) {
                assertTrue(widget.findViewById<Slider>(id).minimumHeight >= context.editorDp(48))
            }
            for (id in listOf(R.id.editor_audio_review, R.id.editor_audio_apply, R.id.editor_audio_listen,
                R.id.editor_audio_exact, R.id.sequence_music_back)) {
                assertTrue(widget.findViewById<MaterialButton>(id).minHeight >= context.editorDp(48))
            }
            assertEquals("100001", widget.findViewById<TextInputEditText>(R.id.editor_audio_start_input).text.toString())
            assertEquals("150001", widget.findViewById<TextInputEditText>(R.id.editor_audio_placement_input).text.toString())
            assertFalse(widget.findViewById<MaterialButton>(R.id.editor_audio_apply).isEnabled)
            assertTrue(widget.findViewById<MaterialButton>(R.id.editor_audio_review).isEnabled)
            assertNull(widget.findViewById<View>(R.id.editor_title_text))
        }
    }

    @Test fun parcelRetainsRawIncompleteDbTimesCompositionOriginalRevisionSelectionOperationAndSubmittedRetry() {
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_Corto)
            val edit = edit()
            val token = EditorWidgetToken(edit.project.id, 17, edit.selectedClipId, 5)
            val raw = EditorAudioDraft.from(token, edit.project).let {
                it.copy(numbers = it.numbers + mapOf(AudioNumber.MUSIC_GAIN to "-", AudioNumber.END to ""),
                    exactExpanded = true, focusedField = AudioNumber.MUSIC_GAIN.name,
                    selections = mapOf(AudioNumber.MUSIC_GAIN to TitleSelectionState(0, 1, 0, 1)))
            }
            val draft = SequenceMusicDraft(raw, id(), submitted = true)
            val parcel = Parcel.obtain()
            val restored = try {
                parcel.writeBundle(draft.toBundle())
                assertTrue(parcel.dataSize() < EditorAudioDraft.PARCEL_BYTES)
                parcel.setDataPosition(0)
                SequenceMusicDraft.restore(requireNotNull(parcel.readBundle(javaClass.classLoader)), token.copy(revision = 19))
            } finally { parcel.recycle() }
            assertEquals(draft, restored)
            val widget = SequenceMusicEditorView(context)
            widget.bind(AudioEditorUiState(token, edit.project, restored.raw, canApply = true),
                edit, true, false, false, null, null)
            val actual = requireNotNull(widget.audioEditor.captureRawDraft())
            assertEquals("-", actual.numbers[AudioNumber.MUSIC_GAIN])
            assertEquals("", actual.numbers[AudioNumber.END])
            assertEquals(raw.selections[AudioNumber.MUSIC_GAIN], actual.selections[AudioNumber.MUSIC_GAIN])
            assertTrue(actual.isComposing)
            assertTrue(actual.exactExpanded)
            assertEquals(token, actual.token)
            assertFalse(widget.findViewById<MaterialButton>(R.id.editor_audio_review).isEnabled)
            assertFalse(widget.findViewById<MaterialButton>(R.id.editor_audio_apply).isEnabled)
            val malformed = Bundle(draft.toBundle()).apply { putString("submitted", "true") }
            assertThrows(IllegalArgumentException::class.java) { SequenceMusicDraft.restore(malformed, token) }
        }
    }

    @Test fun clippingAndPendingAccessGateListenWithoutBlockingWarnedSaveAndExactRetryRemainsReadOnly() {
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_Corto)
            val edit = edit()
            val token = EditorWidgetToken(edit.project.id, 0, edit.selectedClipId)
            val raw = EditorAudioDraft.from(token, edit.project)
            val widget = SequenceMusicEditorView(context)
            val state = AudioEditorUiState(token, edit.project, raw, canApply = true, canListen = false,
                analysisSummary = "Clipping: reduce gains before Listen/export.", receipt = "Full graph proof")
            widget.bind(state, edit, true, false, false, null, "native receipt")
            assertTrue(widget.findViewById<MaterialButton>(R.id.editor_audio_apply).isEnabled)
            assertFalse(widget.findViewById<MaterialButton>(R.id.editor_audio_listen).isEnabled)
            assertTrue(widget.findViewById<TextView>(R.id.editor_audio_summary).text.contains("Clipping"))
            assertEquals(View.GONE, widget.findViewById<View>(R.id.editor_audio_receipt).visibility)
            widget.bind(state.copy(pendingMusic = true, pendingMusicMessage = "Retry music access"),
                edit, true, false, false, null, null)
            assertFalse(widget.findViewById<MaterialButton>(R.id.editor_audio_review).isEnabled)
            assertFalse(widget.findViewById<MaterialButton>(R.id.editor_audio_apply).isEnabled)
            assertTrue(widget.findViewById<MaterialButton>(R.id.editor_audio_retry_access).isEnabled)
            assertTrue(widget.findViewById<MaterialButton>(R.id.editor_audio_discard_selection).isEnabled)
            widget.bind(state.copy(token = token.copy(revision = 1), canApply = false,
                saveState = EditorWidgetSaveState.FAILED, reconciliationOnly = true),
                edit, true, false, false, "Retry exact saved operation", null)
            assertFalse(widget.findViewById<Slider>(R.id.editor_audio_music_gain).isEnabled)
            assertFalse(widget.findViewById<TextInputEditText>(R.id.editor_audio_music_gain_input).isEnabled)
            assertTrue(widget.findViewById<MaterialButton>(R.id.editor_audio_retry).isEnabled)
            var retries = 0
            widget.audioEditor.onReviewRequested = { retries++ }
            widget.findViewById<MaterialButton>(R.id.editor_audio_retry).performClick()
            assertEquals(1, retries)
        }
    }

    private fun edit(): ProjectEditState {
        val video = ProjectSource(id(), "content://music/video", "video.mp4", 2_000_000)
        val source = ProjectSource(id(), "content://music/local", "music.m4a", 900_000)
        val clips = listOf(
            SequenceClip(id(), video.id, 0, 200_000, 0, audio = ClipAudio(gainMilliDb = -500)),
            SequenceClip(id(), video.id, 400_000, 600_000, 200_000, audio = ClipAudio(true, -1000), speed = ClipSpeed.HALF),
            SequenceClip(id(), video.id, 700_000, 900_000, 600_000),
        )
        return ProjectEditState(EditProject(id(), "Project music", EditSequence(id(), listOf(video, source), clips,
            CanvasVisual(), musicTrack = MusicTrack(id(), source.id, 100_001, 600_001, 150_001, -12_345, 50_001, 60_001))),
            selectedClipId = clips[1].id)
    }
    private fun id() = UUID.randomUUID().toString()
}
