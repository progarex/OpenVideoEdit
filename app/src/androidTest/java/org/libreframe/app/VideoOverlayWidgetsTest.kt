package org.libreframe.app

import android.os.Bundle
import android.os.SystemClock
import android.net.Uri
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.sync.Mutex
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class VideoOverlayWidgetsTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private var scenario: ActivityScenario<MainActivity>? = null
    private var originalJournal: ByteArray? = null
    private var journalCaptured = false

    @Before fun openHost() {
        check(!ExportJobs.get(context).isBusy)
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

    @Test fun independentEntryIsInitializedWithoutAnotherCommandAndApplyNeedsCurrentNativeReceipt() {
        scenario!!.onActivity { activity ->
            val edit = edit()
            val editor = ViewModelProvider(activity)[EditorViewModel::class.java]
            val widget = SelectedSegmentEditorView(activity)
            var entered = 0
            var merged = 0
            val controller = SelectedSegmentEditorController(activity, editor, widget, edit, Mutex(),
                onState = { fail("Navigation must not acknowledge an edit.") }, onReturnEditor = {}, onBack = {}, onExport = {},
                onMergeNext = { merged++ }, onVideoOverlay = { assertEquals(edit, it); entered++ })
            try {
                assertNotNull(widget.onVideoOverlay)
                widget.findViewById<MaterialButton>(R.id.sequence_video_overlay).performClick()
                assertEquals(1, entered)
                assertEquals(0, merged)
            } finally { controller.close() }
            val view = VideoOverlayEditorView(activity)
            assertFalse("An unbound source handle must not advertise readiness.", view.range.rangeSlider.isEnabled)
            view.bind(VideoOverlayEditorUiState("Video picker source metadata is still being checked", null, null,
                1_700_000, busy = true))
            assertFalse("A hidden source handle must remain disabled before its PTS probe.", view.range.rangeSlider.isEnabled)
            val draft = VideoOverlayDraft(edit.project.id, 0, id(), id(), edit.project.sources.single().id,
                sourceEndUs = 2_000_000)
            val state = VideoOverlayEditorUiState("Whole source is not automatically trimmed", draft,
                TrimRangeUiState(EditorWidgetToken(edit.project.id, 0, draft.nodeId), 2_000_000, 0, 2_000_000),
                1_700_000, canReview = true, canApply = true)
            view.bind(state)
            assertTrue(view.range.rangeSlider.isEnabled)
            assertEquals(2f, view.range.rangeSlider.valueTo, 0f)
            assertEquals(listOf(0f, 2f), view.range.rangeSlider.values)
            assertFalse(view.findViewById<MaterialButton>(R.id.video_overlay_apply).isEnabled)
            assertEquals(.2f, view.sourceTimeValue(200_000), 0f)
            view.bind(state.copy(frameReceipt = "Current graph/revision/generation-bound native PiP frame"))
            assertTrue(view.findViewById<MaterialButton>(R.id.video_overlay_apply).isEnabled)
            view.bind(state.copy(frameReceipt = "Receipt", blocked = true))
            assertFalse(view.findViewById<MaterialButton>(R.id.video_overlay_apply).isEnabled)
            view.invalidateReview()
            for (resource in listOf(R.id.video_overlay_add, R.id.video_overlay_review, R.id.video_overlay_apply,
                R.id.video_overlay_remove, R.id.video_overlay_back))
                assertTrue(view.findViewById<MaterialButton>(resource).minHeight >= activity.editorDp(48))
        }
    }

    @Test fun recreationRetainsLayerIdentityAndInvalidRawWithoutRestoringANativeReceipt() {
        scenario!!.onActivity { activity ->
            val edit = edit(withOverlay = true)
            val editor = ViewModelProvider(activity)[EditorViewModel::class.java]
            fun controller(view: VideoOverlayEditorView, restored: Bundle? = null) =
                VideoOverlayEditorController(activity, editor, view, edit, Mutex(),
                    { fail("Recovery-only checks must not accept an edit.") }, {}, {}, restored)
            val first = controller(VideoOverlayEditorView(activity))
            val saved = first.capture()
            first.close()
            val raw = Bundle(saved).apply {
                putString("videoOverlayRawStart", "-")
                putString("videoOverlayRawEnd", "99999999999999999999")
                putBoolean("videoOverlayRawEdited", true)
                putDouble("videoOverlayX", .1)
                putDouble("videoOverlaySize", .75)
            }
            val view = VideoOverlayEditorView(activity)
            val restored = controller(view, raw)
            try {
                val retained = restored.capture()
                assertTrue(retained.getBoolean("videoOverlayEditorOpen"))
                for (key in listOf("videoOverlayProjectId", "videoOverlayOperationId", "videoOverlayNodeId", "videoOverlaySourceId"))
                    assertEquals(raw.getString(key), retained.getString(key))
                assertEquals("-", view.range.startInput.text.toString())
                assertEquals("99999999999999999999", view.range.endInput.text.toString())
                assertEquals(.1, retained.getDouble("videoOverlayX"), 0.0)
                assertEquals(.75, retained.getDouble("videoOverlaySize"), 0.0)
                assertEquals(raw.getString("videoOverlayNodeId"), view.layerCard.tag)
                assertTrue(view.layerCard.isSelected)
                assertNull(view.image.drawable)
                assertFalse(view.findViewById<MaterialButton>(R.id.video_overlay_apply).isEnabled)
                assertTrue(view.findViewById<TextView>(R.id.video_overlay_summary).text.contains("duration unchanged"))
            } finally { restored.close() }
            val malformed = Bundle(raw).apply { remove("videoOverlaySourceId") }
            val brokenView = VideoOverlayEditorView(activity)
            val broken = controller(brokenView, malformed)
            try {
                assertEquals(raw.getString("videoOverlayOperationId"), broken.capture().getString("videoOverlayOperationId"))
                assertTrue(brokenView.findViewById<TextView>(R.id.video_overlay_status).text.contains("Recovery blocked"))
                assertFalse(brokenView.findViewById<MaterialButton>(R.id.video_overlay_review).isEnabled)
            } finally { broken.close() }
        }
    }

    @Test fun virtualSourceProgressUsesProbedPtsAndCommitsBothHandlesBeforeRecovery() {
        val uri = Uri.parse("content://org.libreframe.app.test.media/render-b.mp4")
        val store = ProjectStore(context)
        check(store.sourceUsage(uri.toString()) == SourceUsage.UNUSED) { "Do not replace a fixture referenced by another saved project." }
        val access = MediaAccess(context)
        val hadGrant = access.hasReadGrant(uri)
        val source = SequenceRenderFixtures.source(context, 2)
        val initial = edit()
        var created = false
        fun snapshot(): VideoOverlayDraft {
            var value: VideoOverlayDraft? = null
            scenario!!.onActivity {
                value = requireNotNull(it.findViewById<VideoOverlayEditorView>(R.id.video_overlay_editor)).snapshot()
            }
            return requireNotNull(value)
        }
        fun awaitProbedSource() {
            val deadline = SystemClock.uptimeMillis() + 10_000
            var ready = false
            while (!ready && SystemClock.uptimeMillis() < deadline) {
                scenario!!.onActivity {
                    val view = it.findViewById<VideoOverlayEditorView>(R.id.video_overlay_editor)
                    val slider = view?.range?.rangeSlider
                    if (slider?.isEnabled == true) {
                        assertTrue("An enabled source handle must already have the actual PTS proof.",
                            it.editorUiDiagnostics().contains("sourcePTS=120"))
                        assertEquals(4f, slider.valueTo, 0f)
                    }
                    ready = slider?.isEnabled == true && slider.width > 0 && slider.height > 0
                }
                if (!ready) SystemClock.sleep(20)
            }
            assertTrue("Real source PTS probe must enable the oversized source's handles.", ready)
        }
        try {
            scenario!!.close()
            scenario = null
            store.create(initial.project)
            created = true
            val request = VideoOverlayPickerContext(initial.project.id, initial.revision, id(), id(), id(), source.id,
                initial.project.sequence.clips.single().id, 0, 0, 0)
            EditorJournal(context).save(EditorSession(projectId = initial.project.id,
                pendingVideoOverlaySelection = PendingVideoOverlaySelection(request, source.uri, MediaFixtures.flags, true)))
            scenario = ActivityScenario.launch(MainActivity::class.java)
            awaitProbedSource()
            scenario!!.onActivity { activity ->
                val view = requireNotNull(activity.findViewById<VideoOverlayEditorView>(R.id.video_overlay_editor))
                assertEquals(4f, view.range.rangeSlider.valueTo, 0f)
                assertTrue(view.findViewById<TextView>(R.id.video_overlay_status).text.contains("beyond"))
                fun progress(slider: android.view.View, thumb: Int, value: Float) {
                    slider.requestRectangleOnScreen(android.graphics.Rect(0, 0, slider.width, slider.height))
                    val provider = requireNotNull(slider.accessibilityNodeProvider)
                    assertTrue(provider.performAction(thumb, AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id,
                        Bundle().apply { putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, value) }))
                }
                progress(view.range.rangeSlider, 1, 1.4f)
                assertEquals(0L, view.snapshot()?.sourceStartUs)
                assertEquals(1_400_000L, view.snapshot()?.sourceEndUs)
                progress(view.range.rangeSlider, 0, .2f)
                progress(view.placement, 0, .3f)
                progress(view.opacity, 0, .5f)
                assertEquals(200_000L, view.snapshot()?.sourceStartUs)
                assertEquals(1_400_000L, view.snapshot()?.sourceEndUs)
                assertEquals(listOf(.2f, 1.4f), view.range.rangeSlider.values)
                assertFalse(view.findViewById<MaterialButton>(R.id.video_overlay_apply).isEnabled)
            }
            val before = snapshot()
            assertEquals(200_000L, before.sourceStartUs)
            assertEquals(1_400_000L, before.sourceEndUs)
            assertEquals(300_000L, before.projectStartUs)
            assertEquals(.5, before.opacity, 0.0)
            scenario!!.recreate()
            assertEquals("Actual Activity restoration must retain the complete raw draft before probing.", before, snapshot())
            awaitProbedSource()
            assertEquals("The source-probe completion must not readopt the picker defaults.", before, snapshot())
            assertEquals(4_000_000L, EditorJournal(context).load().pendingVideoOverlaySelection!!.context.sourceEndUs)
            assertNull(store.readEditState(initial.project.id)!!.project.sequence.videoOverlay)
        } finally {
            scenario?.close()
            scenario = null
            EditorJournal(context).save(EditorSession())
            if (created) store.delete(initial.project.id)
            if (!hadGrant) ProjectMedia(store, access).releaseUnused(uri)
        }
    }

    @Test fun undoRedoKeepsExplicitSegmentOriginWhenPiPRemovalRestoresLegacyCompatibility() {
        val store = ProjectStore(context)
        val base = edit()
        val source = ProjectSource(id(), "content://fixture/pip-history-overlay", "overlay.mp4", 2_000_000)
        val latest = AtomicReference<ProjectEditState>()
        var controller: SelectedSegmentEditorController? = null
        var view: SelectedSegmentEditorView? = null
        var owner: EditorViewModel? = null
        var oldSession: EditorSession? = null
        var legacyRoutes = 0
        store.create(base.project)
        try {
            val added = store.commit(base.project.id, base.revision, id(),
                EditAction.SetVideoOverlay(VideoOverlayChange(VideoOverlay(id(), source.id, 200_000, 1_400_000, 300_000), source)))
            scenario!!.onActivity { activity ->
                val editor = ViewModelProvider(activity)[EditorViewModel::class.java]
                owner = editor
                oldSession = editor.session
                val widget = SelectedSegmentEditorView(activity)
                view = widget
                controller = SelectedSegmentEditorController(activity, editor, widget, added, Mutex(),
                    onState = { latest.set(it) }, onReturnEditor = { legacyRoutes++ }, onBack = {}, onExport = {})
                widget.findViewById<MaterialButton>(R.id.segment_undo).performClick()
            }
            fun awaitRevision(revision: Long) {
                val deadline = SystemClock.uptimeMillis() + 5_000
                var ready = false
                while (!ready && SystemClock.uptimeMillis() < deadline) {
                    scenario!!.onActivity { ready = latest.get()?.revision == revision && controller?.isBusy == false }
                    if (!ready) SystemClock.sleep(20)
                }
                assertTrue("The durable history action did not finish.", ready)
            }
            awaitRevision(added.revision + 1)
            assertEquals(base.project, latest.get().project)
            assertTrue(latest.get().project.supportsSingleClipWorkflow)
            scenario!!.onActivity {
                assertEquals("Undo must not navigate from the explicit segment editor.", 0, legacyRoutes)
                assertTrue(controller!!.capture().getBoolean("segmentEditorOpen"))
                assertTrue(view!!.findViewById<MaterialButton>(R.id.segment_redo).isEnabled)
                view!!.findViewById<MaterialButton>(R.id.segment_redo).performClick()
            }
            awaitRevision(added.revision + 2)
            assertEquals(added.project, latest.get().project)
            scenario!!.onActivity {
                assertEquals(0, legacyRoutes)
                assertTrue(controller!!.capture().getBoolean("segmentEditorOpen"))
            }
        } finally {
            scenario!!.onActivity {
                controller?.close()
                oldSession?.let { saved -> owner?.updateSession(saved) }
            }
            store.delete(base.project.id)
        }
    }

    private fun edit(withOverlay: Boolean = false): ProjectEditState {
        val source = ProjectSource(id(), "content://fixture/pip-widget-base", "base.mp4", 2_000_000)
        val overlaySource = ProjectSource(id(), "content://fixture/pip-widget-overlay", "overlay.mp4", 2_000_000)
        val clip = SequenceClip(id(), source.id, 100_000, 1_800_000, 0)
        val overlay = if (withOverlay) VideoOverlay(id(), overlaySource.id, 200_000, 1_400_000, 300_000, opacity = .5) else null
        return ProjectEditState(EditProject(id(), "PiP", EditSequence(id(),
            if (withOverlay) listOf(source, overlaySource) else listOf(source), listOf(clip), CanvasVisual(),
            videoOverlay = overlay)), selectedClipId = clip.id)
    }

    private fun id() = UUID.randomUUID().toString()
}
