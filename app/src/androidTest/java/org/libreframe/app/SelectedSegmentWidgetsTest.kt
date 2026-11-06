package org.libreframe.app

import android.content.res.Configuration
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.button.MaterialButton
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class SelectedSegmentWidgetsTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private var scenario: ActivityScenario<MainActivity>? = null
    private var originalJournal: ByteArray? = null
    private var journalCaptured = false

    @Before fun openHost() {
        check(!ExportJobs.get(context).isBusy) { "Do not disturb an active export." }
        originalJournal = AtomicTextFile(File(context.filesDir, "editor-session.json")).readBytes()
        journalCaptured = true
        EditorJournal(context).save(EditorSession())
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    @After fun restoreHost() {
        try { scenario?.close() } finally {
            if (journalCaptured) {
                val file = File(context.filesDir, "editor-session.json")
                originalJournal?.let { AtomicTextFile(file).writeBytes(it) } ?: file.delete()
            }
        }
    }

    @Test fun bindingNeverSelectsOrStagesAndRowsAreLabelledAccessibleTargets() {
        scenario!!.onActivity { activity ->
            val widget = SelectedSegmentEditorView(activity)
            val edit = edit()
            val selections = mutableListOf<String>()
            var rawChanges = 0
            widget.onSelect = { selections += it }
            widget.onRawChanged = { rawChanges++ }
            widget.bind(SelectedSegmentUiState(edit))
            widget.bind(SelectedSegmentUiState(edit))
            assertTrue(selections.isEmpty())
            assertEquals(0, rawChanges)
            assertFalse(widget.numericExpanded)
            val rows = widget.findViewById<ViewGroup>(R.id.segment_clip_list)
            for (index in 0 until rows.childCount) {
                val row = rows.getChildAt(index) as MaterialButton
                assertTrue(row.minHeight >= activity.editorDp(48))
                assertTrue(row.contentDescription.contains("Segment ${index + 1}"))
            }
            (rows.getChildAt(1) as MaterialButton).performClick()
            assertEquals(listOf(edit.project.sequence.clips[1].id), selections)
            assertTrue((rows.getChildAt(0) as MaterialButton).isChecked)
            assertFalse((rows.getChildAt(1) as MaterialButton).isChecked)
            assertTrue(widget.findViewById<TextView>(R.id.segment_selected).text.contains("Selected segment 1 of 2"))
        }
    }

    @Test fun speedIsGroupedLabelledAndRetainedProposalBlocksNewEditsAndExport() {
        scenario!!.onActivity { activity ->
            val widget = SelectedSegmentEditorView(activity)
            val edit = edit()
            val speed = widget.findViewById<MaterialButton>(R.id.segment_speed)
            var requests = 0
            widget.onSpeed = { requests++ }
            widget.bind(SelectedSegmentUiState(edit))
            assertEquals(0, requests)
            assertTrue(speed.isEnabled)
            assertTrue(speed.minHeight >= activity.editorDp(48))
            speed.performClick()
            assertEquals(1, requests)
            val pending = PendingSegmentSpeed(edit.project.id, edit.revision, requireNotNull(edit.selectedClipId),
                id(), ClipSpeed.DOUBLE)
            widget.bind(SelectedSegmentUiState(edit, pendingSpeed = pending))
            assertFalse(speed.isEnabled)
            assertFalse(widget.findViewById<MaterialButton>(R.id.segment_export).isEnabled)
            assertFalse(widget.findViewById<MaterialButton>(R.id.segment_split_shown).isEnabled)
            assertFalse(widget.timeInput.isEnabled)
            assertEquals(View.VISIBLE, widget.findViewById<MaterialButton>(R.id.segment_retry).visibility)
            assertEquals(activity.getString(R.string.segment_speed_discard),
                widget.findViewById<MaterialButton>(R.id.segment_discard).text)
        }
    }

    @Test fun rawLimitAndInvalidTextRemainVisibleWithoutEnablingApplyOrShownSplit() {
        scenario!!.onActivity { activity ->
            val widget = SelectedSegmentEditorView(activity)
            val edit = edit()
            val pending = PendingSegmentSplit(edit.project.id, 0, requireNotNull(edit.selectedClipId), id(), id(), "bad")
            var raw = ""
            widget.onRawChanged = { raw = it }
            widget.bind(SelectedSegmentUiState(edit, pending = pending))
            widget.setNumericExpanded(true)
            assertEquals("bad", widget.timeInput.text.toString())
            widget.timeInput.setText("9".repeat(200))
            assertEquals(128, raw.length)
            assertFalse(widget.findViewById<MaterialButton>(R.id.segment_apply).isEnabled)
            assertFalse(widget.findViewById<MaterialButton>(R.id.segment_split_shown).isEnabled)
            assertFalse(widget.findViewById<MaterialButton>(R.id.segment_export).isEnabled)
            assertTrue(widget.findViewById<MaterialButton>(R.id.segment_discard).isEnabled)
        }
    }

    @Test fun unavailableMediaStillAllowsSelectionAndDoesNotConstructLegacyInspectors() {
        scenario!!.onActivity { activity ->
            val widget = SelectedSegmentEditorView(activity)
            widget.bind(SelectedSegmentUiState(edit(), mediaError = "Source unavailable"))
            assertTrue(widget.findViewById<ViewGroup>(R.id.segment_clip_list).getChildAt(1).isEnabled)
            assertFalse(widget.findViewById<MaterialButton>(R.id.segment_split_shown).isEnabled)
            assertFalse(widget.findViewById<MaterialButton>(R.id.segment_export).isEnabled)
            for (id in listOf(R.id.editor_trim_controls, R.id.editor_title_text, R.id.editor_audio_source_gain_input)) {
                assertNull(widget.findViewById<View>(id))
            }
        }
    }

    @Test fun primarySecondsKeepOneFrameDistinctAndExactMicrosecondsSecondary() {
        scenario!!.onActivity { activity ->
            val source = ProjectSource(id(), "content://fixture/short", "source.mp4", 4_000_000)
            val project = EditProject(id(), "Short segment", EditSequence(id(), listOf(source), listOf(
                SequenceClip(id(), source.id, 0, 33_333, 0),
                SequenceClip(id(), source.id, 33_333, 4_000_000, 33_333),
            )))
            val edit = ProjectEditState(project)
            val proof = SequenceSourceSnapshot(source.id, source.uri, source.durationUs, 1024,
                "a".repeat(64), "b".repeat(64), 1280, 720, 0,
                (0 until 120).map { renderFrameTimeUs(it) }, 0, 0)
            val plan = SequenceRenderPlan(project, 0, SequenceRenderProfile.P720P30_V1, listOf(proof))
            val pending = PendingSegmentSplit(project.id, 0, requireNotNull(edit.selectedClipId), id(), id(), "33333")
            val widget = SelectedSegmentEditorView(activity)
            activity.setContentView(ScrollView(activity).apply { addView(widget) })
            widget.bind(SelectedSegmentUiState(edit, plan,
                presented = SelectedSegmentPresentation(0, 0, 0, requireNotNull(edit.selectedClipId), 0),
                pending = pending, message = "Not acknowledged: denied write.", mediaError = "Source unavailable."))
            val summary = widget.findViewById<TextView>(R.id.segment_selected).text.toString()
            val row = widget.findViewById<ViewGroup>(R.id.segment_clip_list).getChildAt(0) as MaterialButton
            val position = widget.findViewById<TextView>(R.id.editor_preview_position).text.toString()
            assertTrue(summary.contains("1 frame"))
            assertTrue(summary.contains("Duration 0.0 s"))
            assertTrue(row.text.contains("1 frame"))
            assertTrue(row.text.contains("0.0–0.0 s"))
            assertEquals("Shown frame 1 · Project 0.0 s · Source 0.0 s", position)
            assertFalse((summary + row.text + position).contains("33333"))
            assertFalse((summary + row.text + position).contains("µs"))
            assertFalse(widget.numericExpanded)
            val exact = widget.findViewById<TextView>(R.id.segment_exact_summary)
            assertFalse(exact.isShown)
            widget.setNumericExpanded(true)
            assertTrue(exact.isShown)
            assertTrue(exact.text.contains("33333"))
            assertTrue(exact.text.contains("µs"))
            assertEquals("33333", widget.timeInput.text.toString())
            val status = widget.findViewById<TextView>(R.id.segment_status).text.toString()
            assertTrue(status.contains("Not acknowledged: denied write."))
            assertTrue(status.contains("Source unavailable."))
        }
    }

    @Test fun doubleTextLightAndDarkKeepRowsAndSecondaryNumericInputReachable() {
        scenario!!.onActivity { activity ->
            for (night in listOf(Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES)) {
                val config = Configuration(activity.resources.configuration).apply {
                    fontScale = 2f
                    uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
                }
                val themed = ContextThemeWrapper(activity.createConfigurationContext(config), R.style.Theme_Corto)
                val widget = SelectedSegmentEditorView(themed)
                widget.bind(SelectedSegmentUiState(edit()))
                widget.setNumericExpanded(true)
                val scroll = ScrollView(activity).apply { addView(widget) }
                activity.setContentView(scroll)
                scroll.measure(View.MeasureSpec.makeMeasureSpec(activity.editorDp(320), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(activity.editorDp(640), View.MeasureSpec.EXACTLY))
                scroll.layout(0, 0, scroll.measuredWidth, scroll.measuredHeight)
                assertTrue(widget.timeInput.measuredHeight >= themed.editorDp(48))
                assertTrue(widget.findViewById<MaterialButton>(R.id.segment_back).measuredHeight >= themed.editorDp(48))
                assertTrue(widget.findViewById<TextView>(R.id.segment_selected).lineCount > 1)
            }
        }
    }

    private fun edit(): ProjectEditState {
        val source = ProjectSource(id(), "content://fixture/missing", "source.mp4", 4_000_000)
        return ProjectEditState(EditProject(id(), "Segments", EditSequence(id(), listOf(source), listOf(
            SequenceClip(id(), source.id, 0, 2_000_000, 0),
            SequenceClip(id(), source.id, 2_000_000, 4_000_000, 2_000_000),
        ))))
    }
    private fun id() = UUID.randomUUID().toString()
}
