package org.libreframe.app

import android.content.res.Configuration
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.ContextThemeWrapper
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.ScrollView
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
class TimelineWidgetsTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private var scenario: ActivityScenario<MainActivity>? = null
    private var journal: ByteArray? = null
    private var journalCaptured = false

    @Before fun openHost() {
        check(!ExportJobs.get(context).isBusy)
        journal = AtomicTextFile(File(context.filesDir, "editor-session.json")).readBytes()
        journalCaptured = true
        EditorJournal(context).save(EditorSession())
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    @After fun restoreHost() {
        try { scenario?.close() } finally {
            if (journalCaptured) {
                val file = File(context.filesDir, "editor-session.json")
                journal?.let { AtomicTextFile(file).writeBytes(it) } ?: file.delete()
            }
        }
    }

    @Test fun realTouchGeometryProposesWithoutSubmittingPerPixelAndCancelDoesNotSeek() {
        scenario!!.onActivity { activity ->
            val widget = SelectedSegmentEditorView(activity)
            widget.bind(state())
            measure(widget)
            val timeline = widget.timeline
            val requests = mutableListOf<Int>()
            widget.onTimelineSeek = { requests += it }
            val bounds = timeline.frameBounds(9)
            assertEquals(timeline.xForFrame(9), bounds.left, 0f)
            assertTrue(bounds.contains(bounds.centerX(), timeline.scrubY))
            touch(timeline, MotionEvent.ACTION_DOWN, timeline.xForFrame(3))
            for (index in 4..9) touch(timeline, MotionEvent.ACTION_MOVE, timeline.xForFrame(index))
            assertTrue(requests.isEmpty())
            assertEquals(9, timeline.requestedFrameIndex)
            assertNull(timeline.shownFrameIndex)
            assertTrue(timeline.summary().contains("not yet shown"))
            touch(timeline, MotionEvent.ACTION_CANCEL, timeline.xForFrame(9))
            assertTrue(requests.isEmpty())
            assertEquals(3, timeline.requestedFrameIndex)
            touch(timeline, MotionEvent.ACTION_DOWN, timeline.xForFrame(3))
            touch(timeline, MotionEvent.ACTION_MOVE, timeline.xForFrame(6))
            touch(timeline, MotionEvent.ACTION_UP, timeline.xForFrame(9))
            assertEquals(listOf(9), requests)
            assertNull(widget.image.getTag(R.id.segment_presentation))
        }
    }

    @Test fun accessibleRulerAndSourceNodesUseTheSameGlobalSeekCallback() {
        scenario!!.onActivity { activity ->
            val widget = SelectedSegmentEditorView(activity)
            widget.bind(state())
            measure(widget)
            val timeline = widget.timeline
            val requests = mutableListOf<Int>()
            widget.onTimelineSeek = { requests += it }
            val provider = requireNotNull(timeline.accessibilityNodeProvider)
            val ruler = requireNotNull(provider.createAccessibilityNodeInfo(0))
            assertEquals("android.widget.SeekBar", ruler.className.toString())
            assertTrue(ruler.contentDescription.contains("not yet shown"))
            assertEquals(3f, ruler.rangeInfo.current, 0f)
            assertTrue(provider.performAction(0, AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, null))
            assertTrue(provider.performAction(3, AccessibilityNodeInfo.ACTION_CLICK, null))
            assertTrue(provider.performAction(0, AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id,
                Bundle().apply { putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, 9f) }))
            assertEquals(listOf(4, 9, 9), requests)
            for (nodeId in 1..3) {
                val node = requireNotNull(provider.createAccessibilityNodeInfo(nodeId))
                assertTrue(node.contentDescription.contains("timeline-source.mp4"))
                assertTrue(node.contentDescription.contains("Segment $nodeId"))
                val bounds = Rect()
                node.getBoundsInParent(bounds)
                assertTrue(bounds.height() >= activity.editorDp(48))
                assertTrue(bounds.width() >= activity.editorDp(48))
            }
            assertTrue(requireNotNull(provider.createAccessibilityNodeInfo(2)).isSelected)
        }
    }

    @Test fun numericGoIsNotASplitDraftAndRejectsInvalidOrEndExclusiveInput() {
        scenario!!.onActivity { activity ->
            val widget = SelectedSegmentEditorView(activity)
            val state = state()
            widget.bind(state)
            val requests = mutableListOf<Int>()
            var splitDrafts = 0
            widget.onTimelineSeek = { requests += it }
            widget.onRawChanged = { splitDrafts++ }
            widget.setNumericExpanded(true)
            val go = widget.findViewById<MaterialButton>(R.id.segment_timeline_go)
            for (raw in listOf("invalid", "-1", "400000", "9".repeat(128))) {
                widget.timelineTimeInput.setText(raw)
                assertFalse(go.isEnabled)
            }
            widget.timelineTimeInput.setText("300000")
            assertTrue(go.isEnabled)
            go.performClick()
            assertEquals(listOf(9), requests)
            assertEquals(0, splitDrafts)
            assertEquals("", widget.timeInput.text.toString())
            val pending = PendingSegmentSpeed(state.edit.project.id, state.edit.revision,
                requireNotNull(state.edit.selectedClipId), id(), ClipSpeed.DOUBLE)
            widget.bind(state.copy(pendingSpeed = pending))
            assertFalse(widget.timeline.isEnabled)
            assertFalse(widget.timelineTimeInput.isEnabled)
            assertFalse(go.isEnabled)
            assertFalse(widget.timeline.requestTime(300_000))
            assertEquals(listOf(9), requests)
            assertEquals("300000", widget.timelineTimeInput.text.toString())
        }
    }

    @Test fun viewportChangesNeverSeekAndCanBeRestoredWithoutChangingSelection() {
        scenario!!.onActivity { activity ->
            val widget = SelectedSegmentEditorView(activity)
            val state = state().copy(frameIndex = 9)
            widget.bind(state)
            measure(widget)
            var seeks = 0
            widget.onTimelineSeek = { seeks++ }
            val x = widget.timeline.xForFrame(9)
            widget.findViewById<View>(R.id.segment_timeline_zoom_in).performClick()
            assertEquals(TimelineViewport(150_000, 200_000), widget.timeline.viewport)
            assertEquals(x, widget.timeline.xForFrame(9), 0.001f)
            val restored = SelectedSegmentEditorView(activity)
            restored.timeline.restoreViewport(widget.timeline.viewport)
            restored.bind(state)
            assertEquals(widget.timeline.viewport, restored.timeline.viewport)
            widget.findViewById<View>(R.id.segment_timeline_zoom_out).performClick()
            assertEquals(TimelineViewport(0, 400_000), widget.timeline.viewport)
            assertEquals(0, seeks)
            assertEquals(9, widget.timeline.requestedFrameIndex)
            val rows = widget.findViewById<android.view.ViewGroup>(R.id.segment_clip_list)
            assertTrue((rows.getChildAt(1) as MaterialButton).isChecked)
            assertEquals(state.edit.selectedClipId, rows.getChildAt(1).tag)
        }
    }

    @Test fun staleBindingOrExternalWorkCancelsTheGestureWithoutRebasingIt() {
        scenario!!.onActivity { activity ->
            val widget = SelectedSegmentEditorView(activity)
            val state = state()
            widget.bind(state)
            measure(widget)
            var requests = 0
            widget.onTimelineSeek = { requests++ }
            touch(widget.timeline, MotionEvent.ACTION_DOWN, widget.timeline.xForFrame(3))
            touch(widget.timeline, MotionEvent.ACTION_MOVE, widget.timeline.xForFrame(9))
            widget.bind(state.copy(externallyBusy = true))
            touch(widget.timeline, MotionEvent.ACTION_UP, widget.timeline.xForFrame(9))
            assertEquals(0, requests)
            assertFalse(widget.timeline.isEnabled)
            assertFalse(requireNotNull(widget.timeline.accessibilityNodeProvider)
                .performAction(3, AccessibilityNodeInfo.ACTION_CLICK, null))
            widget.bind(state)
            val staleX = widget.timeline.xForFrame(9)
            touch(widget.timeline, MotionEvent.ACTION_DOWN, staleX)
            widget.bind(state.copy(edit = ProjectEditState(state.edit.project, revision = 1,
                selectedClipId = state.edit.selectedClipId)))
            touch(widget.timeline, MotionEvent.ACTION_UP, staleX)
            assertEquals(0, requests)
        }
    }

    @Test fun largeDarkTextKeepsRulerClipsAndExplicitControlsAtAccessibleSize() {
        scenario!!.onActivity { activity ->
            val config = Configuration(activity.resources.configuration).apply {
                fontScale = 1.8f
                uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_YES
            }
            val themed = ContextThemeWrapper(activity.createConfigurationContext(config), R.style.Theme_Corto)
            val widget = SelectedSegmentEditorView(themed)
            widget.bind(state())
            val scroll = ScrollView(activity).apply { addView(widget) }
            activity.setContentView(scroll)
            measure(widget)
            assertTrue(widget.timeline.measuredHeight >= themed.editorDp(104))
            for (viewId in listOf(R.id.segment_timeline_zoom_in, R.id.segment_timeline_zoom_out,
                R.id.segment_timeline_pan_earlier, R.id.segment_timeline_pan_later)) {
                val button = widget.findViewById<MaterialButton>(viewId)
                assertTrue(button.measuredHeight >= themed.editorDp(48))
                assertTrue(button.measuredWidth >= themed.editorDp(48))
                assertTrue(button.text.isNotBlank())
            }
        }
    }

    private fun measure(widget: View) {
        widget.measure(View.MeasureSpec.makeMeasureSpec(widget.context.editorDp(360), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        widget.layout(0, 0, widget.measuredWidth, widget.measuredHeight)
    }

    private fun touch(view: ProjectTimelineView, action: Int, x: Float) {
        val time = SystemClock.uptimeMillis()
        MotionEvent.obtain(time, time, action, x, view.scrubY, 0).also {
            try { view.dispatchTouchEvent(it) } finally { it.recycle() }
        }
    }

    private fun state(): SelectedSegmentUiState {
        val source = ProjectSource(id(), "content://fixture/timeline", "timeline-source.mp4", 1_000_000)
        val clips = listOf(
            SequenceClip(id(), source.id, 0, 100_000, 0),
            SequenceClip(id(), source.id, 200_000, 400_000, 100_000),
            SequenceClip(id(), source.id, 500_000, 600_000, 300_000),
        )
        val project = EditProject(id(), "Timeline widgets", EditSequence(id(), listOf(source), clips))
        val edit = ProjectEditState(project, selectedClipId = clips[1].id)
        val proof = SequenceSourceSnapshot(source.id, source.uri, source.durationUs, 1024,
            "a".repeat(64), "b".repeat(64), 1280, 720, 0,
            (0 until 30).map { renderFrameTimeUs(it) }, 0, 0)
        return SelectedSegmentUiState(edit, SequenceRenderPlan(project, 0, SequenceRenderProfile.P720P30_V1, listOf(proof)),
            frameIndex = 3)
    }

    private fun id() = UUID.randomUUID().toString()
}
