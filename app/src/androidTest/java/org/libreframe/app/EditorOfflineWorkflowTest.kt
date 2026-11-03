package org.libreframe.app

import android.app.Activity
import android.app.ActivityManager
import android.app.Instrumentation
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Process
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** One UI-authored offline workflow; picker results are supplied only in response to real launches. */
@RunWith(AndroidJUnit4::class)
class EditorOfflineWorkflowTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val store get() = ProjectStore(context)
    private val journal get() = EditorJournal(context)
    private val jobs get() = ExportJobs.get(context)
    private val ledger = JSONObject().put("scope", "UI-authored bounded M3 offline vertical workflow")
    private val steps = JSONArray().also { ledger.put("uiSteps", it) }
    private val offlineChecks = JSONArray().also { ledger.put("offlineChecks", it) }
    private var scenario: ActivityScenario<MainActivity>? = null
    private var projectId: String? = null
    private var destination: Uri? = null
    private var destinationCreated = false
    private var journalCaptured = false
    private var jobCaptured = false
    private var originalJournal: ByteArray? = null
    private var originalJob: ByteArray? = null
    private var baselineGrants = emptyMap<String, Int>()
    private var baselineProjects = emptyMap<String, ByteArray>()
    private val ownedUris = linkedSetOf<Uri>()
    private val expectedSourceHashes = linkedMapOf<String, String>()

    @Test
    fun importEditReopenReviewAndForegroundRenderStayOfflineAndPreserveOriginals() {
        var failure: Throwable? = null
        try {
            step("capture-baseline-and-prove-offline") {
                val oldJob = ExportJobStore(context).load().record
                check(oldJob?.state?.active != true && oldJob?.workspace == null &&
                    (oldJob?.ownedDestinationFlags ?: 0) == 0) { "Do not disturb a prior job or its owned resources." }
                check(!jobs.isBusy) { "Do not interrupt an existing export." }
                originalJournal = AtomicTextFile(File(context.filesDir, "editor-session.json")).readBytes()
                journalCaptured = true
                originalJob = AtomicTextFile(File(context.filesDir, "export-job.json")).readBytes()
                jobCaptured = true
                baselineGrants = persistedFlags()
                val listing = store.list()
                check(listing.failures.isEmpty()) { "Unreadable drafts prevent safe fixture ownership accounting." }
                baselineProjects = listing.projects.associate { it.id to store.original("${it.id}.json") }
                val session = journal.load()
                check(session.picker == null && session.pendingMusic == null && session.relink == null &&
                    session.exportApproval == null && session.renderApproval == null) {
                    "Finish the pre-existing media selection or review before running this workflow."
                }
                ledger.put("baselineProjectIds", JSONArray(baselineProjects.keys.toList()))
                    .put("baselinePersistedGrants", JSONObject(baselineGrants))
                offline("start")
            }

            val fixtures = step("prepare-provider-fixtures-without-creating-a-project") {
                for (name in listOf("render-a-mono.mp4", "render-f35-music-stereo.m4a")) {
                    val uri = Uri.parse("content://org.libreframe.app.test.media/$name")
                    check(store.sourceUsage(uri.toString()) == SourceUsage.UNUSED) {
                        "A pre-existing draft/recovery/job references $uri; do not republish its source."
                    }
                    ownedUris += uri
                }
                M3OfflineWorkflowOracle.fixtures(context).also {
                    assertEquals(ownedUris.map(Uri::toString).toSet(), setOf(it.video.uri, it.music.uri))
                    expectedSourceHashes.putAll(it.hashesByUri)
                    assertEquals(setOf(it.video.uri, it.music.uri), expectedSourceHashes.keys)
                    verifyOriginals()
                }
            }

            step("open-real-project-list") {
                scenario = ActivityScenario.launch(MainActivity::class.java)
                await("Project list or saved editor did not construct.") {
                    onScreen { screen ->
                        screen.findViewById<View>(R.id.create_project) != null ||
                            findDescription(screen.window.decorView, context.getString(R.string.editor_ui_back_projects)) != null
                    }
                }
                if (!onScreen { it.findViewById<View>(R.id.create_project) != null }) {
                    clickDescription(context.getString(R.string.editor_ui_back_projects))
                }
                await("Project list did not open.") { enabled(R.id.create_project) }
            }

            step("import-video-through-create-project-launch-and-result") {
                freshReadOffer(Uri.parse(fixtures.video.uri), "video-import")
                offline("import")
                pickerResult(Picker.IMPORT, Intent.ACTION_OPEN_DOCUMENT, "video/*",
                    Uri.parse(fixtures.video.uri), MediaFixtures.flags) {
                    click(R.id.create_project)
                }
                await("The launch-bound import did not durably create its project.") {
                    val id = journal.load().projectId
                    if (id == null || id in baselineProjects) false else {
                        val saved = store.readEditState(id)
                        if (saved?.project?.sourceUri == fixtures.video.uri) {
                            projectId = id
                            true
                        } else false
                    }
                }
                await("Imported source did not qualify the actual visual controls.") { enabled(R.id.editor_visual_fit) }
                val imported = saved()
                assertEquals(0L, imported.revision)
                assertEquals(0, imported.cursor)
                assertTrue(imported.history.isEmpty())
                assertEquals(4_000_000L, imported.project.sourceDurationUs)
                assertEquals(fixtures.video.uri, imported.project.sourceUri)
                assertTrue(MediaAccess(context).hasReadGrant(Uri.parse(fixtures.video.uri)))
                ledger.put("projectId", imported.project.id)
                    .put("sequenceId", imported.project.sequence.id)
                    .put("clipId", imported.project.sequence.clips.single().id)
                    .put("videoSourceId", imported.project.sources.single().id)
            }
            val imported = saved()
            val clipId = imported.project.sequence.clips.single().id
            val videoSource = imported.project.sources.single()

            step("trim-nonzero-start-100ms-and-end-1800ms-with-two-durable-commands") {
                click(R.id.trim_exact_times_toggle)
                input(R.id.trim_start, "100")
                awaitRevision(1)
                assertEquals(100_000L, saved().project.trimStartUs)
                assertEquals(4_000_000L, saved().project.trimEndUs)
                input(R.id.trim_end, "1800")
                awaitRevision(2)
                assertEquals(100_000L, saved().project.trimStartUs)
                assertEquals(1_800_000L, saved().project.trimEndUs)
                assertEquals(context.getString(R.string.draft_saved), onScreen {
                    it.findViewById<TextView>(R.id.draft_status).text.toString()
                })
                await("Trim source review did not finish.") { enabled(R.id.editor_visual_fit) }
            }

            step("author-portrait-crop-rotation-mirror-scale-position-and-adjustments") {
                click(R.id.editor_visual_picture)
                click(R.id.editor_visual_fit)
                click(R.id.editor_visual_rotate_right)
                click(R.id.editor_visual_mirror_x)
                click(R.id.editor_visual_exact_picture)
                inputs(linkedMapOf(
                    R.id.editor_visual_crop_left_input to ".02",
                    R.id.editor_visual_crop_top_input to ".02",
                    R.id.editor_visual_crop_right_input to ".98",
                    R.id.editor_visual_crop_bottom_input to ".98",
                    R.id.editor_visual_scale_input to ".8",
                    R.id.editor_visual_position_x_input to ".05",
                    R.id.editor_visual_position_y_input to "-.025",
                ))
                click(R.id.editor_visual_canvas)
                click(R.id.editor_visual_ratio_portrait)
                click(R.id.editor_visual_adjust)
                click(R.id.editor_visual_exact_adjust)
                inputs(linkedMapOf(
                    R.id.editor_visual_exposure_input to ".5",
                    R.id.editor_visual_contrast_input to ".75",
                    R.id.editor_visual_saturation_input to "1",
                ))
                assertEquals(2L, saved().revision)
                click(R.id.editor_visual_apply)
                awaitRevision(3)
                assertEquals(CanvasVisual(CanvasAspect.PORTRAIT, 0), saved().project.sequence.canvas)
                assertEquals(expectedVisual(), saved().project.sequence.clips.single().visual)
                await("Visual source review did not finish.") { enabled(R.id.editor_title_add) }
            }

            step("author-static-HH-title-and-review-an-actual-candidate-frame-before-apply") {
                click(R.id.editor_title_add)
                input(R.id.editor_title_text, "HH")
                click(R.id.editor_title_exact)
                inputs(linkedMapOf(
                    R.id.editor_title_start_input to "100000",
                    R.id.editor_title_end_input to "1600000",
                    R.id.editor_title_size_input to ".06",
                    R.id.editor_title_left_input to ".1",
                    R.id.editor_title_top_input to ".1",
                    R.id.editor_title_width_input to ".35",
                    R.id.editor_title_height_input to ".15",
                ))
                click(R.id.editor_title_align_center)
                click(R.id.editor_title_review)
                await("A current-revision actual title candidate frame was not presented.") {
                    onScreen { screen ->
                        val image = screen.findViewById<View>(R.id.source_preview) as? ImageView
                        val proof = image?.getTag(R.id.editor_title_presentation) as? TitleFramePresentation
                        val bitmap = (image?.drawable as? BitmapDrawable)?.bitmap
                        proof != null && bitmap != null && proof.baseline.projectId == projectId &&
                            proof.baseline.revision == 3L && proof.baseline.selectedClipId == clipId &&
                            proof.projectTimeUs in 100_000L until 1_600_000L &&
                            !bitmap.isRecycled && enabledOn(screen, R.id.editor_title_apply)
                    }
                }
                assertEquals(3L, saved().revision)
                assertNull(saved().project.sequence.staticTitle)
                click(R.id.editor_title_apply)
                awaitRevision(4)
                assertTitle(saved())
                await("Saved title source review did not finish.") { enabled(R.id.editor_audio_add) }
            }
            val title = requireNotNull(saved().project.sequence.staticTitle)

            val musicSelection = step("add-music-through-its-request-bound-actual-document-launch") {
                freshReadOffer(Uri.parse(fixtures.music.uri), "music-import")
                await("Returning from the grant activity did not enable music selection.") { enabled(R.id.editor_audio_add) }
                pickerResult(Picker.MUSIC, Intent.ACTION_OPEN_DOCUMENT, "audio/*",
                    Uri.parse(fixtures.music.uri), MediaFixtures.flags) {
                    click(R.id.editor_audio_add)
                }
                await("The request-bound music result did not reach the pending selection.") {
                    journal.load().pendingMusic?.let {
                        it.context.projectId == projectId && it.context.expectedRevision == 4L &&
                            it.uri == fixtures.music.uri && it.source != null
                    } == true && enabled(R.id.editor_audio_review)
                }
                requireNotNull(journal.load().pendingMusic).also {
                    ledger.put("musicRequestId", it.context.requestId).put("musicSourceId", it.sourceId)
                        .put("musicTrackId", it.trackId)
                    assertEquals(4L, saved().revision)
                    assertNull(saved().project.sequence.musicTrack)
                    assertTrue(MediaAccess(context).hasReadGrant(Uri.parse(fixtures.music.uri)))
                }
            }

            step("author-source-gain-and-one-music-trim-placement-gain-and-fades") {
                click(R.id.editor_audio_exact)
                click(R.id.editor_audio_source_on)
                inputs(linkedMapOf(
                    R.id.editor_audio_source_gain_input to "-6",
                    R.id.editor_audio_start_input to "0",
                    R.id.editor_audio_end_input to "1350000",
                    R.id.editor_audio_placement_input to "350000",
                    R.id.editor_audio_music_gain_input to "-6",
                    R.id.editor_audio_fade_in_input to "600000",
                    R.id.editor_audio_fade_out_input to "300000",
                ))
                click(R.id.editor_audio_review)
                await("The actual audio review did not allow Apply and Listen.") {
                    enabled(R.id.editor_audio_apply) && enabled(R.id.editor_audio_listen)
                }
                assertEquals(4L, saved().revision)
                assertEquals(ClipAudio(), saved().project.sequence.clips.single().audio)
                click(R.id.editor_audio_apply)
                awaitRevision(5)
                await("Accepted music selection was not reconciled.") { journal.load().pendingMusic == null }
                val state = saved()
                assertEquals(ClipAudio(false, -6000), state.project.sequence.clips.single().audio)
                assertEquals(MusicTrack(musicSelection.trackId, musicSelection.sourceId,
                    0, 1_350_000, 350_000, -6000, 600_000, 300_000), state.project.sequence.musicTrack)
                assertEquals(title, state.project.sequence.staticTitle)
                val musicMetadata = requireNotNull(musicSelection.source)
                assertEquals(listOf(videoSource, ProjectSource(musicSelection.sourceId,
                    musicMetadata.uri, musicMetadata.displayName, musicMetadata.durationUs)), state.project.sources)
                assertGraph(state, imported, clipId)
                offline("edit")
            }
            val accepted = saved()
            val acceptedBytes = store.original("${accepted.project.id}.json")

            step("leave-project-close-activity-and-reopen-the-saved-project-through-the-list") {
                await("Saved mix did not enable navigation/export.") { exportEnabled() }
                clickDescription(context.getString(R.string.editor_ui_back_projects))
                await("Leaving the accepted editor did not save list navigation.") {
                    journal.load().projectId == null && enabled(R.id.create_project)
                }
                requireNotNull(scenario).close()
                scenario = ActivityScenario.launch(MainActivity::class.java)
                await("The project list did not return after closing the activity.") { enabled(R.id.create_project) }
                clickLabel(accepted.project.name)
                await("Reopened project did not present a native current-revision frame.") {
                    savedFrameReady(accepted, clipId)
                }
                assertEquals(accepted, saved())
                assertArrayEquals(acceptedBytes, store.original("${accepted.project.id}.json"))
                assertGraph(saved(), imported, clipId)
                assertReopenedControls()
                offline("reopen")
                ledger.put("acceptedGraph", JSONObject(AudioProjectJson.encode(accepted.project)))
                    .put("acceptedRecordSha256", hash(acceptedBytes))
                    .put("revision", accepted.revision).put("historySize", accepted.history.size)
                    .put("historyCursor", accepted.cursor)
                    .put("exactSavedGraphAndIdsReopened", true)
            }

            val reference = step("prepare-independent-scalar-reference-from-the-durable-UI-graph") {
                M3OfflineWorkflowOracle.prepare(context, saved(), fixtures, ledger)
            }
            step("prepare-a-fresh-held-provider-document-and-real-OS-write-offer") {
                val name = "held-${UUID.randomUUID()}.mp4"
                destination = DocumentsContract.buildDocumentUri(ServiceExportProvider.AUTHORITY, name)
                ownedUris += requireNotNull(destination)
                offerOutputGrant(requireNotNull(destination))
                provider("fixture-create")
                destinationCreated = true
                assertFalse(persistedFlags().containsKey(requireNotNull(destination).toString()))
                ledger.put("destination", requireNotNull(destination).toString())
                await("Returning from the output grant activity did not restore export readiness.") { exportEnabled() }
            }

            step("review-rendered-MP4-through-the-real-export-button") {
                // The secondary editor_review_render is intentionally hidden once edits require rendering.
                clickLabel(context.getString(R.string.editor_audio_export))
                await("The real export button did not create an unconfirmed typed render approval.") {
                    journal.load().renderApproval?.let { !it.confirmed && it.project == accepted.project &&
                        it.projectRevision == 5L } == true
                }
                val approval = requireNotNull(journal.load().renderApproval)
                assertNull(journal.load().exportApproval)
                assertEquals(720, approval.plan.profile.width)
                assertEquals(1280, approval.plan.profile.height)
                assertEquals(51, approval.plan.schedule.frameCount)
                assertEquals(accepted, saved())
                ledger.put("renderBounds", approval.boundsText).put("renderFingerprint", approval.plan.fingerprint)
                    .put("approvedFrameCount", approval.plan.schedule.frameCount)
                offline("approval")
            }

            step("confirm-render-and-return-a-destination-only-to-the-actual-create-document-launch") {
                pickerResult(Picker.EXPORT, Intent.ACTION_CREATE_DOCUMENT, "video/mp4",
                    requireNotNull(destination), MediaFixtures.flags or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) {
                    clickDialog("Confirm and choose destination")
                }
                await("The service did not reach its held output with this immutable approval.") {
                    val record = jobs.record.value
                    record?.destination == destination.toString() && record.state == ExportJobState.RUNNING &&
                        provider("fixture-opening").getBoolean("opening")
                }
                val durable = requireNotNull(ExportJobStore(context).load().record)
                assertEquals(ExportMode.RENDER, durable.approval.mode)
                assertTrue(durable.approval.confirmed)
                assertEquals(accepted.project, durable.approval.project)
                assertEquals(5L, durable.approval.projectRevision)
                assertEquals(destination.toString(), durable.destination)
                assertTrue("The actual export service is not foreground.", serviceForeground())
                ledger.put("jobId", durable.id).put("actualForegroundServiceObserved", true)
                    .put("durableServiceApprovalMatchesUiGraph", true)
                requireNotNull(scenario).moveToState(Lifecycle.State.CREATED)
                assertTrue("Backgrounding the editor stopped the held service job.", jobs.isBusy)
                assertNotEquals(ExportJobState.CANCELLING, jobs.record.value?.state)
                ledger.put("editorBackgroundedWhileServiceOwnedJob", true)
                provider("fixture-unblock")
                await("The actual foreground-service render did not finish.", 120_000) { !jobs.isBusy }
                val completed = requireNotNull(jobs.record.value)
                assertEquals(completed.message, ExportJobState.COMPLETE, completed.state)
                assertEquals(completed, ExportJobStore(context).load().record)
                assertNull(completed.workspace)
                assertEquals(0, completed.ownedDestinationFlags)
                assertEquals(accepted, saved())
                assertNull(journal.load().picker)
                assertNull(journal.load().renderApproval)
                assertNull(journal.load().exportApproval)
                ledger.put("serviceTerminalState", completed.state.name)
            }

            step("independently-decode-the-completed-service-output-and-recheck-offline-originals") {
                offline("output")
                M3OfflineWorkflowOracle.verifyCompleted(context, requireNotNull(jobs.record.value), reference, ledger)
                verifyOriginals()
                assertArrayEquals(acceptedBytes, store.original("${accepted.project.id}.json"))
            }
            ledger.put("workflowPassed", true)
        } catch (error: Throwable) {
            failure = error
            ledger.put("workflowPassed", false).put("failure", error.stackTraceToString().take(16_384))
            throw error
        } finally {
            finish(failure)
        }
    }

    private fun assertGraph(state: ProjectEditState, imported: ProjectEditState, clipId: String) {
        assertEquals(5L, state.revision)
        assertEquals(5, state.history.size)
        assertEquals(5, state.cursor)
        assertEquals(listOf(EditKind.TRIM, EditKind.TRIM, EditKind.VISUAL, EditKind.TITLE, EditKind.AUDIO),
            state.history.map { it.kind })
        assertEquals(5, state.history.map { it.operationId }.toSet().size)
        assertEquals(imported.project, state.history.first().before)
        assertEquals(imported.project.id, state.project.id)
        assertEquals(imported.project.sequence.id, state.project.sequence.id)
        assertEquals(clipId, state.selectedClipId)
        val clip = state.project.sequence.clips.single()
        assertEquals(clipId, clip.id)
        assertEquals(imported.project.sources.single().id, clip.sourceId)
        assertEquals(100_000L, clip.sourceStartUs)
        assertEquals(1_800_000L, clip.sourceEndUs)
        assertEquals(0L, clip.projectStartUs)
        assertEquals(1_700_000L, state.project.sequence.durationUs)
        assertEquals(expectedVisual(), clip.visual)
        assertEquals(CanvasVisual(CanvasAspect.PORTRAIT, 0), state.project.sequence.canvas)
        assertTitle(state)
        state.history.forEach {
            assertEquals(clipId, it.beforeSelection)
            assertEquals(clipId, it.afterSelection)
            assertEquals(clipId, it.after.sequence.clips.single().id)
            assertEquals(imported.project.sequence.id, it.after.sequence.id)
        }
    }

    private fun assertTitle(state: ProjectEditState) {
        val title = requireNotNull(state.project.sequence.staticTitle)
        assertEquals("HH", title.text)
        assertEquals(100_000L, title.startUs)
        assertEquals(1_600_000L, title.endUs)
        assertEquals(.06, title.fontSize, 0.0)
        assertEquals(TitleBox(.1, .1, .35, .15), title.box)
        assertEquals(TitleAlignment.CENTER, title.alignment)
        assertFalse(title.bold)
        assertEquals(0xffffff, title.rgb)
    }

    private fun expectedVisual() = ClipVisual(
        crop = NormalizedCrop(.02, .02, .98, .98), rotationDegrees = 90, mirrorX = true,
        scale = .8, positionX = .05, positionY = -.025, fitMode = VisualFitMode.FIT,
        exposureEv = .5, contrast = .75, saturation = 1.0,
    )

    private fun assertReopenedControls() {
        assertEquals("100", onScreen { it.findViewById<EditText>(R.id.trim_start).text.toString() })
        assertEquals("1800", onScreen { it.findViewById<EditText>(R.id.trim_end).text.toString() })
        assertEquals("HH", onScreen { it.findViewById<EditText>(R.id.editor_title_text).text.toString() })
        val expected = mapOf(
            R.id.editor_audio_source_gain_input to "-6", R.id.editor_audio_start_input to "0",
            R.id.editor_audio_end_input to "1350000", R.id.editor_audio_placement_input to "350000",
            R.id.editor_audio_music_gain_input to "-6", R.id.editor_audio_fade_in_input to "600000",
            R.id.editor_audio_fade_out_input to "300000",
        )
        expected.forEach { (id, value) ->
            assertEquals(value, onScreen { it.findViewById<EditText>(id).text.toString() })
        }
    }

    private fun savedFrameReady(state: ProjectEditState, clipId: String): Boolean = onScreen { screen ->
        val image = screen.findViewById<View>(R.id.source_preview) as? ImageView
        val frame = image?.getTag(R.id.editor_preview_presentation) as? EditorPresentedFrame
        val bitmap = (image?.drawable as? BitmapDrawable)?.bitmap
        val ready = image != null && frame != null && bitmap != null &&
            frame.token.projectId == state.project.id && frame.token.revision == state.revision &&
            frame.token.selectedClipId == clipId && !bitmap.isRecycled &&
            bitmap.width == 720 && bitmap.height == 1280 && frame.bitmapWidth == 720 && frame.bitmapHeight == 1280 &&
            frame.sourceTimeUs in 100_000L until 1_800_000L &&
            image.getTag(R.id.editor_title_presentation) == null &&
            screen.findViewById<View>(R.id.editor_preview_message).visibility != View.VISIBLE && exportEnabledOn(screen)
        if (ready) ledger.put("reopenedNativeFrame", JSONObject().put("revision", requireNotNull(frame).token.revision)
            .put("sourceTimeUs", frame.sourceTimeUs).put("width", bitmap!!.width).put("height", bitmap.height))
        ready
    }

    private fun freshReadOffer(uri: Uri, stage: String) {
        val baseline = baselineGrants[uri.toString()] ?: 0
        if (baseline and Intent.FLAG_GRANT_READ_URI_PERMISSION == 0) {
            MediaAccess(context).releaseRead(uri)
            assertFalse("Fixture setup must not stand in for the app's durable import.", MediaAccess(context).hasReadGrant(uri))
        }
        assertEquals(uri, MediaFixtures.grant(requireNotNull(uri.lastPathSegment)))
        assertEquals(PackageManager.PERMISSION_GRANTED,
            context.checkUriPermission(uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION))
        ledger.put("${stage}GrantOffer", JSONObject().put("uri", uri.toString())
            .put("preexistingPersistentRead", baseline and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
            .put("persistentReadBeforePicker", MediaAccess(context).hasReadGrant(uri))
            .put("actualOsReadOfferVerified", true))
    }

    private fun offerOutputGrant(uri: Uri) {
        instrumentation.context.startActivity(Intent()
            .setClassName("org.libreframe.app.test", "org.libreframe.app.FixtureGrantActivity")
            .setData(uri).putExtra("write", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        await("Fixture grant activity did not offer actual read/write output access.") {
            context.checkUriPermission(uri, Process.myPid(), Process.myUid(),
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) ==
                PackageManager.PERMISSION_GRANTED &&
                context.checkUriPermission(Uri.parse("content://${ServiceExportProvider.AUTHORITY}"),
                    Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION) ==
                PackageManager.PERMISSION_GRANTED
        }
    }

    private fun pickerResult(
        kind: Picker,
        action: String,
        mime: String,
        uri: Uri,
        flags: Int,
        launch: () -> Unit,
    ) {
        val hits = AtomicInteger()
        val rejected = AtomicReference<Throwable?>()
        val monitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.action != action) return null
                try {
                    check(hits.incrementAndGet() == 1) { "The UI launched the same picker more than once." }
                    assertEquals(mime, intent.type)
                    assertTrue(intent.hasCategory(Intent.CATEGORY_OPENABLE))
                    assertEquals(flags, intent.flags and flags)
                    val pending = journal.load()
                    assertEquals(kind, pending.picker)
                    if (kind != Picker.IMPORT) assertEquals(projectId, pending.pendingProjectId)
                    if (kind == Picker.MUSIC) {
                        assertEquals(projectId, pending.musicPicker?.projectId)
                        assertEquals(4L, pending.musicPicker?.expectedRevision)
                    }
                    if (kind == Picker.EXPORT) {
                        val approval = requireNotNull(pending.renderApproval)
                        assertTrue(approval.confirmed)
                        assertEquals(saved().project, approval.project)
                        assertEquals(5L, approval.projectRevision)
                        assertNull(pending.exportApproval)
                    }
                    steps.put(JSONObject().put("name", "launch-bound-${kind.name.lowercase()}-result")
                        .put("action", intent.action).put("mime", intent.type).put("resultUri", uri.toString())
                        .put("resultFlags", flags).put("pendingPicker", pending.picker?.name)
                        .put("musicRequestId", pending.musicPicker?.requestId ?: JSONObject.NULL)
                        .put("status", "offered-to-original-launch"))
                    return Instrumentation.ActivityResult(Activity.RESULT_OK,
                        Intent().setData(uri).addFlags(flags).apply { clipData = ClipData.newRawUri("fixture", uri) })
                } catch (error: Throwable) {
                    rejected.set(error)
                    return Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
                }
            }
        }
        instrumentation.addMonitor(monitor)
        try {
            launch()
            await("The real UI did not launch $action for $mime.") { hits.get() > 0 }
            instrumentation.waitForIdleSync()
            rejected.get()?.let { throw it }
            assertEquals(1, hits.get())
        } finally {
            instrumentation.removeMonitor(monitor)
        }
    }

    private fun offline(stage: String) {
        val permissions = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
            .requestedPermissions.orEmpty()
        assertFalse("Production app requests Internet access.", "android.permission.INTERNET" in permissions)
        assertFalse("Production app requests network-state access.", "android.permission.ACCESS_NETWORK_STATE" in permissions)
        val airplane = Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0)
        assertEquals("Enable airplane mode in the qualification environment before running this case.", 1, airplane)
        // Same scoped shell-identity boundary as SupportedMediaQualificationTest; never add an app permission.
        instrumentation.uiAutomation.adoptShellPermissionIdentity("android.permission.ACCESS_NETWORK_STATE")
        try {
            val connectivity = context.getSystemService(ConnectivityManager::class.java)
            val active = connectivity.activeNetwork
            val networks = connectivity.allNetworks
            offlineChecks.put(JSONObject().put("stage", stage).put("airplaneMode", airplane)
                .put("activeNetwork", active?.toString() ?: JSONObject.NULL).put("networkCount", networks.size)
                .put("appInternetPermission", false).put("appNetworkStatePermission", false))
            assertNull("A default network is available at $stage.", active)
            assertTrue("A network remains connected at $stage.", networks.isEmpty())
        } finally {
            instrumentation.uiAutomation.dropShellPermissionIdentity()
        }
    }

    private fun click(id: Int) {
        await("Control ${context.resources.getResourceEntryName(id)} did not become enabled.") { enabled(id) }
        onScreen { screen -> clickView(requireNotNull(screen.findViewById<View>(id))) }
    }

    private fun clickLabel(label: String) {
        await("Button '$label' did not become enabled.") {
            onScreen { findButton(it.window.decorView, label)?.let { button -> button.isShown && button.isEnabled } == true }
        }
        onScreen { clickView(requireNotNull(findButton(it.window.decorView, label))) }
    }

    private fun clickDescription(description: String) = onScreen {
        clickView(requireNotNull(findDescription(it.window.decorView, description)))
    }

    private fun clickDialog(label: String) {
        await("Dialog action '$label' was not shown.") {
            onScreen {
                val button = WindowInspector.getGlobalWindowViews().firstNotNullOfOrNull { root ->
                    root.findViewById<Button>(android.R.id.button1)?.takeIf {
                        it.isShown && it.isEnabled && it.text.toString().equals(label, true)
                    }
                }
                if (button == null) false else { clickView(button); true }
            }
        }
    }

    private fun clickView(view: View) {
        assertTrue("A real visible control is required.", view.isShown && view.isEnabled)
        view.requestRectangleOnScreen(Rect(0, 0, view.width, view.height), true)
        assertTrue("The real control did not handle its click.", view.performClick())
    }

    private fun inputs(values: Map<Int, String>) = values.forEach { (id, value) -> input(id, value) }

    private fun input(id: Int, value: String) = onScreen { screen ->
        val input = requireNotNull(screen.findViewById<EditText>(id))
        assertTrue("Exact input ${context.resources.getResourceEntryName(id)} is not available.", input.isShown && input.isEnabled)
        input.requestRectangleOnScreen(Rect(0, 0, input.width, input.height), true)
        input.setText(value)
    }

    private fun findButton(view: View, label: String): Button? {
        if (view is Button && view.text.toString() == label) return view
        if (view is ViewGroup) for (index in 0 until view.childCount) {
            findButton(view.getChildAt(index), label)?.let { return it }
        }
        return null
    }

    private fun findDescription(view: View, description: String): View? {
        if (view.contentDescription?.toString() == description) return view
        if (view is ViewGroup) for (index in 0 until view.childCount) {
            findDescription(view.getChildAt(index), description)?.let { return it }
        }
        return null
    }

    private fun enabled(id: Int) = onScreen { enabledOn(it, id) }
    private fun enabledOn(screen: MainActivity, id: Int) = screen.findViewById<View>(id)?.let { it.isShown && it.isEnabled } == true
    private fun exportEnabled() = onScreen(::exportEnabledOn)
    private fun exportEnabledOn(screen: MainActivity) =
        findButton(screen.window.decorView, context.getString(R.string.editor_audio_export))?.let { it.isShown && it.isEnabled } == true
    private fun saved() = requireNotNull(store.readEditState(requireNotNull(projectId)))

    private fun awaitRevision(revision: Long) = await("UI edit was not durably acknowledged at revision $revision.") {
        saved().revision == revision && enabled(R.id.editor_undo)
    }

    private fun <T> onScreen(action: (MainActivity) -> T): T {
        val result = AtomicReference<T>()
        requireNotNull(scenario).onActivity { result.set(action(it)) }
        return result.get()
    }

    private fun <T> step(name: String, action: () -> T): T {
        val entry = JSONObject().put("name", name).put("status", "started")
        steps.put(entry)
        return try {
            action().also { entry.put("status", "passed") }
        } catch (error: Throwable) {
            entry.put("status", "failed").put("failure", error.toString())
            throw error
        }
    }

    private fun await(message: String, timeoutMs: Long = 90_000, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (!condition()) {
            check(SystemClock.elapsedRealtime() < deadline) {
                val diagnostics = runCatching {
                    scenario?.let { onScreen(MainActivity::editorUiDiagnostics) }.orEmpty()
                }.getOrDefault("Activity diagnostics unavailable.")
                "$message $diagnostics job=${jobs.record.value}"
            }
            SystemClock.sleep(50)
        }
    }

    @Suppress("DEPRECATION")
    private fun serviceForeground() = context.getSystemService(ActivityManager::class.java)
        .getRunningServices(Int.MAX_VALUE).any { it.service.className == ExportService::class.java.name && it.foreground }

    private fun provider(method: String) = requireNotNull(instrumentation.context.contentResolver.call(
        ServiceExportProvider.AUTHORITY, method, DocumentsContract.getDocumentId(requireNotNull(destination)), null,
    ))

    private fun persistedFlags(): Map<String, Int> = context.contentResolver.persistedUriPermissions.associate {
        it.uri.toString() to ((if (it.isReadPermission) Intent.FLAG_GRANT_READ_URI_PERMISSION else 0) or
            (if (it.isWritePermission) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0))
    }

    private fun verifyOriginals() {
        expectedSourceHashes.forEach { (uri, expected) ->
            assertEquals("The UI workflow changed original source $uri.", expected,
                SequenceRenderFixtures.hash(context, Uri.parse(uri)))
        }
        if (expectedSourceHashes.isNotEmpty()) ledger.put("originalSha256Unchanged", JSONObject(expectedSourceHashes))
    }

    private fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it.toInt() and 255) }

    private fun finish(originalFailure: Throwable?) {
        var cleanupFailure: Throwable? = null
        val cleanup = JSONArray().also { ledger.put("cleanup", it) }
        fun clean(name: String, action: () -> Unit) {
            try {
                action()
                cleanup.put(JSONObject().put("name", name).put("status", "passed"))
            } catch (error: Throwable) {
                cleanup.put(JSONObject().put("name", name).put("status", "failed").put("failure", error.toString()))
                if (cleanupFailure == null) cleanupFailure = error else cleanupFailure?.addSuppressed(error)
            }
        }
        var evidence: File? = null
        clean("retain-workflow-ledger-before-restoring-owned-state") {
            evidence = MusicAcceptanceLedger.write("m3-offline-editor-workflow", ledger)
        }
        if (destinationCreated) clean("unblock-only-owned-destination") { provider("fixture-unblock") }
        if (jobCaptured) clean("stop-only-owned-export-if-it-is-still-running") {
            if (jobs.isBusy) {
                check(jobs.record.value?.destination == destination?.toString()) { "Refusing to cancel somebody else's export." }
                jobs.cancel()
                await("Owned export did not stop for cleanup.") { !jobs.isBusy }
            }
        }
        clean("close-only-owned-activity") { scenario?.close(); scenario = null }
        clean("verify-original-source-hashes") { verifyOriginals() }
        clean("delete-only-UI-created-project-metadata") {
            projectId?.let {
                check(it !in baselineProjects)
                store.delete(it)
            }
        }
        if (destinationCreated) clean("remove-only-owned-output-document") { provider("fixture-cleanup") }
        if (journalCaptured) clean("restore-original-editor-journal") { restore("editor-session.json", originalJournal) }
        if (jobCaptured) clean("restore-original-job-journal-and-coordinator") {
            check(!jobs.isBusy)
            restore("export-job.json", originalJob)
            jobs.restore()
        }
        clean("release-only-added-persisted-grant-bits-for-owned-URIs") {
            val actual = persistedFlags()
            ownedUris.forEach { uri ->
                val added = (actual[uri.toString()] ?: 0) and (baselineGrants[uri.toString()] ?: 0).inv()
                if (added != 0) context.contentResolver.releasePersistableUriPermission(uri, added)
            }
            baselineGrants.forEach { (uri, flags) ->
                assertEquals("A pre-existing persisted grant changed.", flags, persistedFlags()[uri])
            }
        }
        clean("verify-preexisting-project-bytes") {
            baselineProjects.forEach { (id, bytes) -> assertArrayEquals(bytes, store.original("$id.json")) }
        }
        clean("retain-cleanup-results-in-the-same-ledger") {
            evidence?.let {
                ledger.put("cleanupPassed", cleanupFailure == null)
                AtomicTextFile(it).write(ledger.toString(2))
            }
        }
        cleanupFailure?.let { error ->
            if (originalFailure != null) originalFailure.addSuppressed(error) else throw error
        }
    }

    private fun restore(name: String, bytes: ByteArray?) {
        val file = File(context.filesDir, name)
        if (bytes == null) check(!file.exists() || file.delete()) else AtomicTextFile(file).writeBytes(bytes)
    }
}
