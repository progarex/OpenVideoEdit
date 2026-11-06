package org.libreframe.app

import android.os.Bundle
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

@RunWith(AndroidJUnit4::class)
class CombinedLayeredWidgetsTest {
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

    @Test fun bothCombinedEntriesAreIndependentTopLevelCallbacksAndKeepTheirBusyGates() {
        scenario!!.onActivity { activity ->
            val edit = edit()
            val widget = SelectedSegmentEditorView(activity)
            var transitions = 0
            var overlays = 0
            var merges = 0
            val controller = SelectedSegmentEditorController(activity,
                ViewModelProvider(activity)[EditorViewModel::class.java], widget, edit, Mutex(),
                onState = { fail("Navigation must not acknowledge an edit.") },
                onReturnEditor = {}, onBack = {}, onExport = {}, onMergeNext = { merges++ },
                onTransition = { assertEquals(edit, it); transitions++ },
                onVideoOverlay = { assertEquals(edit, it); overlays++ })
            try {
                val transition = widget.findViewById<MaterialButton>(R.id.segment_transition)
                val pip = widget.findViewById<MaterialButton>(R.id.sequence_video_overlay)
                assertNotNull(widget.onTransition)
                assertNotNull(widget.onVideoOverlay)
                assertTrue(transition.isEnabled)
                assertTrue(pip.isEnabled)
                transition.performClick()
                pip.performClick()
                assertEquals(1, transitions)
                assertEquals(1, overlays)
                assertEquals(0, merges)
                widget.bind(SelectedSegmentUiState(edit, externallyBusy = true))
                assertFalse(transition.isEnabled)
                assertFalse(pip.isEnabled)
                widget.bind(SelectedSegmentUiState(edit, pendingSpeed =
                    PendingSegmentSpeed(edit.project.id, edit.revision, edit.selectedClipId!!, id(), ClipSpeed.DOUBLE)))
                assertFalse(transition.isEnabled)
                assertFalse(pip.isEnabled)
            } finally { controller.close() }
        }
    }

    @Test fun transitionRecoveryKeepsCombinedIdentityAndThreeRolePolicyButNeverAnApprovalImage() {
        scenario!!.onActivity { activity ->
            val edit = edit()
            val editor = ViewModelProvider(activity)[EditorViewModel::class.java]
            fun controller(widget: TransitionEditorView, restored: Bundle? = null) =
                TransitionEditorController(activity, editor, widget, edit, Mutex(),
                    { fail("Recovery must not acknowledge an edit.") }, {}, restored)
            val firstView = TransitionEditorView(activity)
            val first = controller(firstView)
            val saved = first.capture()
            val policy = firstView.findViewById<TextView>(R.id.transition_summary).text.toString()
            assertTrue(policy.contains("three independent video decoder roles"))
            assertTrue(policy.contains("Removing this transition keeps PiP"))
            assertTrue(policy.contains("0.2 s"))
            first.close()
            val recoveredView = TransitionEditorView(activity)
            val recovered = controller(recoveredView, saved)
            try {
                for (key in listOf("transitionProjectId", "transitionOperationId", "transitionId",
                    "transitionOutgoingClipId", "transitionIncomingClipId"))
                    assertEquals(saved.getString(key), recovered.capture().getString(key))
                assertEquals(edit.revision, recovered.capture().getLong("transitionExpectedRevision"))
                assertTrue(recoveredView.findViewById<MaterialButton>(R.id.transition_review).isEnabled)
                assertFalse(recoveredView.findViewById<MaterialButton>(R.id.transition_apply).isEnabled)
                assertNull(recoveredView.image.drawable)
                assertEquals(edit.project.sequence.clips[1].sourceId, edit.project.sequence.videoOverlay!!.sourceId)
                recoveredView.bind(TransitionEditorUiState("Removal keeps PiP", canReview = true,
                    canApply = true, removal = true))
                assertFalse(recoveredView.findViewById<MaterialButton>(R.id.transition_apply).isEnabled)
                assertEquals("Apply removal", recoveredView.findViewById<MaterialButton>(R.id.transition_apply).text.toString())
            } finally { recovered.close() }
        }
    }

    @Test fun combinedPipRecoveryRetainsInvalidRawGeometrySoundAndSourceHandleReadiness() {
        scenario!!.onActivity { activity ->
            val edit = edit(transition = true)
            val editor = ViewModelProvider(activity)[EditorViewModel::class.java]
            fun controller(widget: VideoOverlayEditorView, restored: Bundle? = null) =
                VideoOverlayEditorController(activity, editor, widget, edit, Mutex(),
                    { fail("Recovery must not acknowledge an edit.") }, {}, {}, restored)
            val first = controller(VideoOverlayEditorView(activity))
            val payload = first.capture()
            first.close()
            val invalid = Bundle(payload).apply {
                putString("videoOverlayRawStart", "-")
                putString("videoOverlayRawEnd", "99999999999999999999")
                putBoolean("videoOverlayRawEdited", true)
                putString("videoOverlayAudioGainRaw", "-")
                putIntArray("videoOverlayAudioGainSelection", intArrayOf(1, 1, -1, -1))
                putBoolean("videoOverlayAudioExact", true)
                putBoolean("videoOverlayAudioMuted", false)
                putInt("videoOverlayAudioGain", -17_000)
                putDouble("videoOverlayX", .1)
                putDouble("videoOverlaySize", .75)
            }
            val widget = VideoOverlayEditorView(activity)
            val recovered = controller(widget, invalid)
            try {
                val actual = recovered.capture()
                for (key in listOf("videoOverlayProjectId", "videoOverlayOperationId", "videoOverlayNodeId",
                    "videoOverlaySourceId", "videoOverlayRawStart", "videoOverlayRawEnd", "videoOverlayAudioGainRaw"))
                    assertEquals(invalid.getString(key), actual.getString(key))
                assertEquals(edit.revision, actual.getLong("videoOverlayExpectedRevision"))
                assertEquals(.1, actual.getDouble("videoOverlayX"), 0.0)
                assertEquals(.75, actual.getDouble("videoOverlaySize"), 0.0)
                assertFalse(actual.getBoolean("videoOverlayAudioMuted"))
                assertEquals(-17_000, actual.getInt("videoOverlayAudioGain"))
                assertTrue(actual.getBoolean("videoOverlayAudioExact"))
                assertArrayEquals(intArrayOf(1, 1, -1, -1), actual.getIntArray("videoOverlayAudioGainSelection"))
                assertEquals("-", widget.range.startInput.text.toString())
                assertFalse("Recovery cannot invent source-PTS readiness.", widget.range.rangeSlider.isEnabled)
                assertFalse(widget.findViewById<MaterialButton>(R.id.video_overlay_apply).isEnabled)
                assertNull(widget.image.drawable)
                val summary = widget.findViewById<TextView>(R.id.video_overlay_summary).text.toString()
                assertTrue(summary.contains("three independent video decoder roles"))
                assertTrue(summary.contains("720p30"))
                assertTrue(widget.findViewById<MaterialButton>(R.id.video_overlay_review).isEnabled)
            } finally { recovered.close() }
        }
    }

    @Test fun layeredLabelsShowAllThreeRoleClocksEvenWhenIncomingAndPipReuseOriginalB() {
        scenario!!.onActivity { activity ->
            val edit = edit(transition = true)
            val plan = metadataPlan(edit)
            val description = plan.mixedFrameDescription(18)!!
            assertTrue(description.startsWith("Layered video frame"))
            assertEquals(description, plan.transitionFrameDescription(18))
            assertTrue(description.contains("@700000"))
            assertTrue(description.contains("@200000"))
            assertTrue(description.contains("@500000"))
            assertTrue(description.contains(layeredBaseRole(edit.project.sequence.clips[1].sourceId)))
            assertTrue(description.contains(layeredOverlayRole(edit.project.sequence.videoOverlay!!)))
            val scheduled = plan.schedule.frame(18)
            val widget = SelectedSegmentEditorView(activity)
            widget.bind(SelectedSegmentUiState(edit, plan, 18, SelectedSegmentPresentation(edit.revision, 18,
                scheduled.projectTimeUs, scheduled.clipId, scheduled.sourceTimeUs)))
            val exact = widget.findViewById<TextView>(R.id.segment_exact_summary).text.toString()
            for (clock in listOf("@700000", "@200000", "@500000")) assertTrue(exact.contains(clock))
            assertNull("This metadata-only widget check must not invent native pixels.", widget.image.drawable)
            val removedProject = transitionProject(edit.project, TransitionChange(null))
            val removed = metadataPlan(ProjectEditState(removedProject, selectedClipId = edit.selectedClipId))
            assertNotNull(removed.layeredVideoProof)
            assertNull(removed.layeredVideoProof!!.mapping.transitionMapping)
            val after = removed.mixedFrameDescription(18)!!
            assertFalse(after.contains("@700000"))
            assertTrue(after.contains("@200000"))
            assertTrue(after.contains("@500000"))
            assertEquals(edit.project.sequence.videoOverlay, removed.project.sequence.videoOverlay)
        }
    }

    private fun metadataPlan(edit: ProjectEditState): SequenceRenderPlan {
        val project = edit.project
        val sources = project.videoSources.map { SequenceSourceSnapshot(it.id, it.uri, it.durationUs,
            128, "a".repeat(64), "b".repeat(64), 1280, 720, 0,
            (0 until 120).map(::renderFrameTimeUs), 0, 0) }
        val baseline = SequenceRenderPlan(layeredVideoBaselineProject(project), edit.revision,
            SequenceRenderProfile.P720P30_V1, sources)
        val pcm = SequenceAudioRenderProof(audioProjectFingerprint(project),
            sources.map { it.sha256 + ":" + it.formatFingerprint },
            AudioMixAnalysis(48_000, 0, 81_600, emptyList(), null), "c".repeat(64), emptyList(),
            sdkInt = 29, buildFingerprint = "metadata-only-widget-fixture", profile = SEQUENCE_FOUR_LANE_PCM_PROFILE)
        val proof = LayeredVideoRenderProof(project, baseline, sources, pcm)
        return SequenceRenderPlan(project, edit.revision, baseline.profile, sources,
            audioMixProof = pcm, layeredVideoProof = proof)
    }

    private fun edit(transition: Boolean = false): ProjectEditState {
        val a = ProjectSource(id(), "content://combined-widget/a", "a.mp4", 4_000_000)
        val b = ProjectSource(id(), "content://combined-widget/b", "b.mp4", 4_000_000)
        val clips = listOf(SequenceClip(id(), a.id, 100_000, 700_000, 0),
            SequenceClip(id(), b.id, 200_000, 900_000, 600_000),
            SequenceClip(id(), a.id, 1_100_000, 1_500_000, 1_300_000))
        val sequence = EditSequence(id(), listOf(a, b), clips, CanvasVisual(),
            crossDissolve = if (transition) CrossDissolveTransition(id(), clips[0].id, clips[1].id) else null,
            videoOverlay = VideoOverlay(id(), b.id, 100_000, 1_300_000, 200_000))
        return ProjectEditState(EditProject(id(), "Combined widget", sequence, 1, 1))
    }

    private fun id() = UUID.randomUUID().toString()
}
