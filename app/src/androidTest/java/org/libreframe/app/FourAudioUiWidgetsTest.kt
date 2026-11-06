package org.libreframe.app

import android.os.Bundle
import android.os.Parcel
import android.view.ContextThemeWrapper
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.radiobutton.MaterialRadioButton
import com.google.android.material.slider.Slider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class FourAudioUiWidgetsTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun secondRadioSelectsOnlyByOwnerCallbackAndPendingPickerCannotRetarget() {
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_Corto)
            val project = project()
            val token = EditorWidgetToken(project.id, 4, project.sequence.clips.single().id)
            val widget = AudioEditorView(context, musicOnly = true)
            val requested = mutableListOf<Int>()
            var rawEdits = 0
            widget.onLaneRequested = { requested += it }
            widget.onDraftChanged = { rawEdits++ }
            widget.bind(AudioEditorUiState(token, project))
            val second = widget.findViewById<MaterialRadioButton>(R.id.editor_audio_lane_secondary)
            assertTrue(second.minimumHeight >= context.editorDp(48))
            second.performClick()
            assertEquals(listOf(1), requested)
            assertEquals(0, rawEdits)
            assertEquals(0, widget.captureRawDraft()!!.musicSlot)
            widget.bind(AudioEditorUiState(token, project, musicSlot = 1))
            assertEquals(1, widget.captureRawDraft()!!.musicSlot)
            assertTrue(second.isChecked)
            assertEquals(MusicEdit.Keep, widget.captureRawDraft()!!.change(true).music)
            widget.bind(AudioEditorUiState(token, project, pendingMusic = true, musicSlot = 1))
            assertFalse(second.isEnabled)
            assertFalse(widget.findViewById<MaterialRadioButton>(R.id.editor_audio_lane_primary).isEnabled)
        }
    }

    @Test fun parcelRetainsSecondLaneRawRevisionTrackOperationAndLegacyMeansPrimary() {
        instrumentation.runOnMainSync {
            val project = project()
            val token = EditorWidgetToken(project.id, 7, project.sequence.clips.single().id, 5)
            val source = ProjectSource(id(), "content://four-ui/music", "second.m4a", 1_500_000)
            val raw = EditorAudioDraft.from(token, project, 1).withMusic(source, id(), project.outputDurationUs).let {
                it.copy(numbers = it.numbers + (AudioNumber.MUSIC_GAIN to "-"), exactExpanded = true,
                    focusedField = AudioNumber.MUSIC_GAIN.name,
                    selections = mapOf(AudioNumber.MUSIC_GAIN to TitleSelectionState(0, 1, 0, 1)))
            }
            val proposal = SequenceMusicDraft(raw, id(), true)
            val parcel = Parcel.obtain()
            val restored = try {
                parcel.writeBundle(proposal.toBundle())
                assertTrue(parcel.dataSize() < EditorAudioDraft.PARCEL_BYTES)
                parcel.setDataPosition(0)
                SequenceMusicDraft.restore(requireNotNull(parcel.readBundle(javaClass.classLoader)), token.copy(revision = 10))
            } finally { parcel.recycle() }
            assertEquals(proposal, restored)
            assertEquals(1, restored.raw.musicSlot)
            assertEquals(raw.trackId, restored.raw.trackId)
            assertTrue(restored.raw.isComposing)
            assertEquals(0, EditorAudioDraft.restore(Bundle(raw.toBundle()).apply { remove("musicSlot") }, token).musicSlot)
            assertThrows(IllegalArgumentException::class.java) {
                EditorAudioDraft.restore(Bundle(raw.toBundle()).apply { putInt("musicSlot", 2) }, token)
            }
            assertThrows(IllegalArgumentException::class.java) {
                EditorAudioDraft.restore(Bundle(raw.toBundle()).apply { putString("musicSlot", "1") }, token)
            }
        }
    }

    @Test fun pipUsesExplicitSourceAudioChoiceGainDbAndUnsupportedTrackDiagnostic() {
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_Corto)
            val project = project()
            val draft = VideoOverlayDraft(project.id, 0, id(), id(), project.sources.single().id,
                sourceEndUs = 1_400_000)
            val widget = VideoOverlayEditorView(context)
            val muted = widget.findViewById<MaterialRadioButton>(R.id.video_overlay_audio_muted)
            val unmuted = widget.findViewById<MaterialRadioButton>(R.id.video_overlay_audio_unmuted)
            val gain = widget.findViewById<Slider>(R.id.video_overlay_audio_gain)
            val state = VideoOverlayEditorUiState("PiP audio", draft, null, project.outputDurationUs,
                sourceAudioSupported = true)
            widget.bind(state)
            assertTrue(muted.isChecked)
            assertTrue(unmuted.isEnabled)
            assertEquals(-60f, gain.valueFrom, 0f)
            assertEquals(12f, gain.valueTo, 0f)
            assertTrue(gain.minimumHeight >= context.editorDp(48))
            var selected: Boolean? = null
            widget.onAudioMuted = { selected = it }
            unmuted.performClick()
            assertEquals(false, selected)
            widget.bind(state.copy(draft = draft.copy(audio = ClipAudio(false, -12_000), rawAudioGainText = "-12")))
            assertEquals(-12f, gain.value, 0f)
            assertTrue(unmuted.isChecked)
            widget.bind(state.copy(sourceAudioSupported = false))
            assertFalse(unmuted.isEnabled)
            assertFalse(gain.isEnabled)
            assertTrue(widget.findViewById<TextView>(R.id.video_overlay_audio_status).text.contains("No supported PiP source audio"))
            assertNull(widget.image.drawable)
        }
    }

    private fun project() = EditProject.create("Four audio widgets", "content://four-ui/base", "base.mp4", 1_700_000)
    private fun id() = UUID.randomUUID().toString()
}
