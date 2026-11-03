package org.libreframe.app

import android.content.res.Configuration
import android.os.Parcel
import android.view.ContextThemeWrapper
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.widget.ScrollView
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.button.MaterialButton
import com.google.android.material.radiobutton.MaterialRadioButton
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class AudioEditorWidgetsTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private var scenario: ActivityScenario<MainActivity>? = null
    private var journal: ByteArray? = null
    private var captured = false
    private val base = EditProject.create("Sound", "content://test/video", "video.mp4", 9_000_456)
    private val token = EditorWidgetToken(base.id, 7, base.sequence.clips.single().id, 3)
    private val musicSource = ProjectSource("00000000-0000-4000-8000-000000000001",
        "content://test/music", "שלום user music.m4a", 9_000_123)
    private val track = MusicTrack("00000000-0000-4000-8000-000000000002", musicSource.id,
        100_001, 4_000_123, 200_001, -456, 50_001, 60_001)
    private val project get() = base.withAudio(AudioChange(mapOf(token.selectedClipId!! to ClipAudio(false, -123)),
        MusicEdit.Put(musicSource, track)))
    private val state get() = AudioEditorUiState(token, project)

    @Before
    fun openHostWithoutChangingProjects() {
        assertFalse(ExportJobs.get(context).isBusy)
        journal = AtomicTextFile(File(context.filesDir, "editor-session.json")).readBytes()
        captured = true
        EditorJournal(context).save(EditorSession())
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    @After
    fun restoreOwnedJournal() {
        try { scenario?.close() } finally {
            if (captured) {
                val file = File(context.filesDir, "editor-session.json")
                journal?.let { AtomicTextFile(file).writeBytes(it) } ?: file.delete()
            }
        }
    }

    @Test
    fun bindingAndMuteRadioKeepUntouchedExactTimesAndGainWithoutApplying() {
        requireNotNull(scenario).onActivity { activity ->
            val widget = AudioEditorView(activity)
            var changes = 0
            var applies = 0
            widget.onDraftChanged = { changes++ }
            widget.onApplyRequested = { applies++ }
            widget.bind(state)
            widget.bind(state)
            assertEquals(0, changes)
            assertEquals(0, applies)
            assertTrue(widget.findViewById<MaterialRadioButton>(R.id.editor_audio_source_on).isChecked)
            widget.findViewById<MaterialRadioButton>(R.id.editor_audio_source_muted).performClick()
            assertTrue(widget.findViewById<MaterialRadioButton>(R.id.editor_audio_source_muted).isChecked)
            assertFalse(widget.findViewById<MaterialRadioButton>(R.id.editor_audio_source_on).isChecked)
            val change = requireNotNull(widget.captureRawDraft()).change()
            assertEquals(ClipAudio(true, -123), change.clips.getValue(token.selectedClipId!!))
            assertEquals(track, (change.music as MusicEdit.Put).track)
            assertEquals(0, applies)
        }
    }

    @Test
    fun numericCompositionAndInvalidInputRecoverBelowParcelBudgetWithoutApply() {
        requireNotNull(scenario).onActivity { activity ->
            val widget = AudioEditorView(activity)
            activity.setContentView(ScrollView(activity).apply { addView(widget) })
            widget.bind(state)
            widget.findViewById<MaterialButton>(R.id.editor_audio_exact).performClick()
            val start = widget.findViewById<TitleTextInput>(R.id.editor_audio_start_input)
            start.requestFocus()
            val connection = requireNotNull(start.onCreateInputConnection(EditorInfo()))
            connection.setSelection(0, start.text!!.length)
            connection.setComposingText("100", 1)
            connection.setSelection(1, 2)
            widget.findViewById<TitleTextInput>(R.id.editor_audio_end_input).setText("")
            val raw = requireNotNull(widget.captureRawDraft())
            val parcel = Parcel.obtain()
            val restored = try {
                parcel.writeBundle(raw.toBundle())
                assertTrue(parcel.dataSize() < EditorAudioDraft.PARCEL_BYTES)
                parcel.setDataPosition(0)
                EditorAudioDraft.restore(requireNotNull(parcel.readBundle(activity.classLoader)), token)
            } finally { parcel.recycle() }
            val recovered = AudioEditorView(activity)
            recovered.bind(state.copy(draft = restored, canApply = true))
            val recoveredStart = recovered.findViewById<TitleTextInput>(R.id.editor_audio_start_input)
            assertEquals("100", recoveredStart.text.toString())
            assertEquals(1, recoveredStart.selectionStart)
            assertEquals(2, recoveredStart.selectionEnd)
            assertEquals(0, BaseInputConnection.getComposingSpanStart(checkNotNull(recoveredStart.text)))
            assertEquals(3, BaseInputConnection.getComposingSpanEnd(checkNotNull(recoveredStart.text)))
            assertEquals("", recovered.findViewById<TitleTextInput>(R.id.editor_audio_end_input).text.toString())
            assertFalse(recovered.findViewById<MaterialButton>(R.id.editor_audio_apply).isEnabled)
            assertFalse(recovered.findViewById<MaterialButton>(R.id.editor_audio_review).isEnabled)
        }
    }

    @Test
    fun clippingWarningCanApplyButNotListenAndDetailsStaySecondary() {
        requireNotNull(scenario).onActivity { activity ->
            val widget = AudioEditorView(activity)
            val raw = EditorAudioDraft.from(token, project)
            val warning = "Channel 1: +1.25 dBFS at 500001 µs; 12 clipping samples, first at 400001 µs"
            widget.bind(state.copy(draft = raw, canApply = true, canListen = false,
                analysisSummary = warning, receipt = "48 kHz · stereo\n$warning"))
            assertTrue(widget.findViewById<MaterialButton>(R.id.editor_audio_apply).isEnabled)
            assertFalse(widget.findViewById<MaterialButton>(R.id.editor_audio_listen).isEnabled)
            assertEquals(warning, widget.findViewById<TextView>(R.id.editor_audio_summary).text.toString())
            assertEquals(View.GONE, widget.findViewById<View>(R.id.editor_audio_receipt).visibility)
            widget.findViewById<MaterialButton>(R.id.editor_audio_details).performClick()
            assertEquals(View.VISIBLE, widget.findViewById<View>(R.id.editor_audio_receipt).visibility)
        }
    }

    @Test
    fun unchangedMixCanListenWithoutApplyAndUnprobedSelectionCannotBeReviewed() {
        requireNotNull(scenario).onActivity { activity ->
            val widget = AudioEditorView(activity)
            widget.bind(state.copy(canApply = false, canListen = true))
            assertFalse(widget.findViewById<MaterialButton>(R.id.editor_audio_apply).isEnabled)
            assertTrue(widget.findViewById<MaterialButton>(R.id.editor_audio_listen).isEnabled)
            widget.bind(state.copy(pendingMusic = true, pendingMusicMessage = activity.getString(R.string.editor_audio_checking)))
            assertEquals(activity.getString(R.string.editor_audio_checking),
                widget.findViewById<TextView>(R.id.editor_audio_music_asset).text.toString())
            assertFalse(widget.findViewById<MaterialButton>(R.id.editor_audio_review).isEnabled)
            assertFalse(widget.findViewById<MaterialButton>(R.id.editor_audio_apply).isEnabled)
            assertTrue(widget.findViewById<MaterialButton>(R.id.editor_audio_discard_selection).isEnabled)
        }
    }

    @Test
    fun lightDarkLargeTextRtlKeepRealRadiosAndAdaptiveTargets() {
        requireNotNull(scenario).onActivity { activity ->
            for (night in listOf(Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES)) {
                val config = Configuration(activity.resources.configuration).apply {
                    fontScale = 2f
                    uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
                    setLayoutDirection(java.util.Locale("ar"))
                }
                val themed = ContextThemeWrapper(activity.createConfigurationContext(config), R.style.Theme_Corto)
                val widget = AudioEditorView(themed)
                widget.bind(state)
                widget.findViewById<MaterialButton>(R.id.editor_audio_exact).performClick()
                widget.measure(View.MeasureSpec.makeMeasureSpec(themed.editorDp(360), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
                widget.layout(0, 0, widget.measuredWidth, widget.measuredHeight)
                val review = widget.findViewById<MaterialButton>(R.id.editor_audio_review)
                assertEquals(1, (review.parent as EditorActionGrid).columnCount)
                for (id in listOf(R.id.editor_audio_review, R.id.editor_audio_apply, R.id.editor_audio_cancel,
                    R.id.editor_audio_source_on, R.id.editor_audio_source_muted, R.id.editor_audio_range,
                    R.id.editor_audio_source_gain_input, R.id.editor_audio_start_input, R.id.editor_audio_end_input,
                    R.id.editor_audio_placement_input, R.id.editor_audio_music_gain_input,
                    R.id.editor_audio_fade_in_input, R.id.editor_audio_fade_out_input)) {
                    val target = widget.findViewById<View>(id)
                    assertTrue(target.width >= themed.editorDp(48))
                    assertTrue(target.height >= themed.editorDp(48))
                }
            }
        }
    }
}
