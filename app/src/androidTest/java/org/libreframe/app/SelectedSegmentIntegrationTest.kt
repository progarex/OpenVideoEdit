package org.libreframe.app

import android.app.Activity
import android.app.ActivityManager
import android.app.Instrumentation
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.BitmapDrawable
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.view.View
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.widget.Button
import android.widget.TextView
import android.widget.EditText
import android.widget.ListView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.google.android.material.button.MaterialButton
import com.google.android.material.slider.RangeSlider
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.Rule
import org.junit.runner.RunWith
import org.junit.runner.Description
import org.junit.rules.TestWatcher
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONObject
import org.json.JSONArray

@RunWith(AndroidJUnit4::class)
class SelectedSegmentIntegrationTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val store get() = ProjectStore(context)
    private val journal get() = EditorJournal(context)
    private val jobs get() = ExportJobs.get(context)
    private val journalNames = listOf("editor-session.json", "export-job.json", "output-delivery.json", "gallery-delivery.json") +
        (1..12).map { "editor-session.json.v$it" } + (1..5).map { "export-job.json.v$it" }
    private var originals = emptyMap<String, ByteArray?>()
    private var scenario: ActivityScenario<MainActivity>? = null
    private var activityRoot: View? = null
    private var boundedDeliveryObservation = false
    private lateinit var project: EditProject
    private var sourceHash: String? = null
    private var oldGrants = emptySet<Uri>()
    private val ownedProjects = mutableListOf<String>()
    private val ownedFiles = mutableListOf<File>()
    private val ownedGalleryJobs = mutableSetOf<String>()
    private var destination: Uri? = null
    private var documentId: String? = null
    private lateinit var fixtureVideo: ProjectSource
    private val ledger = JSONObject().put("scope", "Selected-segment UI acceptance; case-specific scope is recorded separately")
    @get:Rule val outcome = object : TestWatcher() {
        override fun succeeded(description: Description) { ledger.put("testPassed", true) }
        override fun failed(error: Throwable, description: Description) {
            ledger.put("testPassed", false).put("failure", error.stackTraceToString().take(16_384))
        }
        override fun finished(description: Description) {
            ledger.put("testCase", description.methodName)
            MusicAcceptanceLedger.write("selected-segment-ui", ledger)
        }
    }

    @Before fun prepareOwnedFixture() {
        check(!jobs.isBusy) { "Do not interrupt an existing export." }
        val gallery = GalleryDeliveryJobs.get(context)
        check(!gallery.isBusy && (gallery.record.value?.rowUri == null ||
            gallery.record.value?.state == GalleryDeliveryState.SAVED)) { "Do not discard an owned pending gallery row." }
        val job = ExportJobStore(context).load().record
        check(job?.workspace == null && (job?.ownedDestinationFlags ?: 0) == 0) { "A prior job still owns resources." }
        val previous = journal.load()
        check(previous.picker == null && previous.relink == null && previous.pendingMusic == null &&
            previous.pendingSegmentSplit == null && previous.pendingSegmentSpeed == null &&
            !previous.hasVideoAppendWork && !previous.hasVideoOverlayWork &&
            !previous.hasSubtitleWork && previous.subtitleApproval == null) {
            "Do not discard a pre-existing pending edit."
        }
        originals = journalNames.associateWith { AtomicTextFile(File(context.filesDir, it)).readBytes() }
        oldGrants = context.contentResolver.persistedUriPermissions.map { it.uri }.toSet()
        val fixtureUri = Uri.parse("content://org.libreframe.app.test.media/render-a-mono.mp4")
        val source = if (store.sourceUsage(fixtureUri.toString()) == SourceUsage.UNUSED) {
            SequenceRenderFixtures.source(context, 1, channels = 1)
        } else {
            // A prior project can retain this fixture. Validate and reuse it read-only, never republish it.
            assertEquals(fixtureUri, MediaFixtures.grant("render-a-mono.mp4"))
            val access = MediaAccess(context)
            access.acquireRead(fixtureUri, MediaFixtures.flags)
            val metadata = access.probe(fixtureUri)
            assertEquals("render-a-mono.mp4", metadata.displayName)
            assertEquals(SequenceRenderFixtures.DURATION_US, metadata.durationUs)
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(context, fixtureUri, null)
                assertEquals(2, extractor.trackCount)
                val audio = (0 until extractor.trackCount).map(extractor::getTrackFormat).single {
                    it.getString(MediaFormat.KEY_MIME) == "audio/mp4a-latm"
                }
                assertEquals(1, audio.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
                assertEquals(48_000, audio.getInteger(MediaFormat.KEY_SAMPLE_RATE))
            } finally { extractor.release() }
            SequenceRenderOracle.verifySource(context, fixtureUri, 1, 0)
            ProjectSource(id(), fixtureUri.toString(), metadata.displayName, metadata.durationUs)
        }
        fixtureVideo = source
        sourceHash = SequenceRenderFixtures.hash(context, Uri.parse(source.uri))
        project = EditProject.create("Metadata-only recovery fixture", source.uri, source.displayName, source.durationUs)
        ExportJobStore(context).save(ExportJobSnapshot())
        jobs.restore()
        journal.save(EditorSession())
    }

    @After fun restoreOwnedState() {
        try {
            if (scenario != null) ledger.put("lastUiDiagnostics", onScreen { it.editorUiDiagnostics() })
            if (jobs.isBusy) {
                jobs.cancel()
                await("Export cancellation did not release resources.") { !jobs.isBusy }
            }
            if (boundedDeliveryObservation && scenario != null) {
                val activity = onScreen { it }
                awaitDeliveryLifecycle({ current, stage -> current === activity && stage == Stage.DESTROYED }) {
                    activity.finish()
                }
            }
            scenario?.close()
            sourceHash?.let { assertEquals(it, SequenceRenderFixtures.hash(context, Uri.parse(project.sources.first().uri))) }
        } finally {
            try {
                val gallery = GalleryDeliveryJobs.get(context)
                val galleryRecord = gallery.record.value
                if (galleryRecord?.jobId in ownedGalleryJobs) {
                    if (gallery.isBusy) {
                        gallery.cancel()
                        await("Test-owned gallery cancellation did not release its writer.") { !gallery.isBusy }
                    }
                    val owned = requireNotNull(gallery.record.value)
                    check(owned.receipt.uri == destination.toString())
                    owned.rowUri?.let { value ->
                        requireGalleryRowUri(value)
                        val uri = Uri.parse(value)
                        @Suppress("DEPRECATION")
                        val query = MediaStore.setIncludePending(uri)
                        context.contentResolver.query(query, arrayOf(MediaStore.Video.Media._ID,
                            MediaStore.Video.Media.OWNER_PACKAGE_NAME, MediaStore.Video.Media.DISPLAY_NAME,
                            MediaStore.Video.Media.RELATIVE_PATH, MediaStore.Video.Media.MIME_TYPE),
                            null, null, null).use { cursor ->
                            requireNotNull(cursor)
                            if (cursor.moveToFirst()) {
                                assertEquals(ContentUris.parseId(uri), cursor.getLong(0))
                                assertEquals(context.packageName, cursor.getString(1))
                                val name = cursor.getString(2)
                                assertTrue("Refuse to delete a row without this test's exact owned filename.",
                                    name == owned.pendingDisplayName || name == owned.displayName ||
                                        name == owned.savedIdentity?.displayName)
                                assertEquals(AndroidGalleryMediaStore.RELATIVE_PATH, cursor.getString(3))
                                assertEquals(CompletedOutputReceipt.MP4_MIME, cursor.getString(4))
                                assertFalse(cursor.moveToNext())
                                assertEquals(1, context.contentResolver.delete(uri,
                                    "${MediaStore.Video.Media.OWNER_PACKAGE_NAME}=? AND " +
                                        "${MediaStore.Video.Media.RELATIVE_PATH}=? AND ${MediaStore.Video.Media.DISPLAY_NAME}=?",
                                    arrayOf(context.packageName, AndroidGalleryMediaStore.RELATIVE_PATH, name)))
                            }
                        }
                    }
                }
                ownedProjects.forEach { if (store.get(it) != null) store.delete(it) }
                if (documentId != null) admin("fixture-cleanup")
                ownedFiles.forEach { if (it.exists()) check(it.delete()) }
            } finally {
                originals.forEach { (name, bytes) ->
                    val file = File(context.filesDir, name)
                    if (bytes == null) { if (file.exists()) check(file.delete()) }
                    else AtomicTextFile(file).writeBytes(bytes)
                }
                if (originals.isNotEmpty()) jobs.restore()
                if (originals.isNotEmpty()) GalleryDeliveryJobs.get(context).restore()
                context.contentResolver.persistedUriPermissions.filter {
                    it.uri !in oldGrants && (it.uri.authority == "org.libreframe.app.test.media" || it.uri == destination)
                }.forEach {
                    val flags = (if (it.isReadPermission) Intent.FLAG_GRANT_READ_URI_PERMISSION else 0) or
                        (if (it.isWritePermission) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
                    context.contentResolver.releasePersistableUriPermission(it.uri, flags)
                }
            }
        }
    }

    @Test fun shownFrameSplitDurableNavigationUndoRedoReopenAndWholeGraphServiceExport() {
        ledger.put("qualificationScope", "Actual UI import, M3 authoring, selected split, undo/navigation/reopen and rendered service output; no accepted graph seeded.")
        scenario = ActivityScenario.launch(MainActivity::class.java)
        val fixtures = authorM3ThroughControls()
        project = saved().project
        val reference = M3OfflineWorkflowOracle.prepare(context, saved(), fixtures, ledger)
        click(R.id.segment_entry)
        awaitFrame()
        click(R.id.segment_next)
        await("The next actual project frame was not presented.") {
            presentation()?.projectTimeUs == 33_333L
        }
        SelectedSegmentAcceptanceOracle.capturePanel("before-split", onScreen { it }, ledger)
        assertTrue(onScreen { it.findViewById<Button>(R.id.segment_split_shown).isEnabled })
        click(R.id.segment_split_shown)
        awaitEnabled(R.id.segment_apply)
        val pending = requireNotNull(journal.load().pendingSegmentSplit)
        assertEquals("33333", pending.rawProjectTimeUs)
        onScreen {
            it.findViewById<SelectedSegmentEditorView>(R.id.segment_editor).timeInput.setText(pending.rawProjectTimeUs)
            assertTrue("An unchanged IME echo must not invalidate the reviewed frame.",
                it.findViewById<Button>(R.id.segment_apply).isEnabled)
        }
        assertEquals(pending, journal.load().pendingSegmentSplit)
        click(R.id.segment_apply)
        await("The split was not durably acknowledged.") {
            saved().project.sequence.clips.size == 2 && journal.load().pendingSegmentSplit == null
        }
        val split = saved()
        assertEquals(project.outputDurationUs, split.project.outputDurationUs)
        assertEquals(pending.rightClipId, split.selectedClipId)
        assertEquals(project.sequence.staticTitle, split.project.sequence.staticTitle)
        assertEquals(project.sequence.canvas, split.project.sequence.canvas)
        assertEquals(project.sequence.musicTrack, split.project.sequence.musicTrack)
        split.project.sequence.clips.forEach {
            assertEquals(project.sequence.clips.single().visual, it.visual)
            assertEquals(project.sequence.clips.single().audio, it.audio)
        }
        assertUnsupportedInspectorsAbsent()
        awaitEnabled(R.id.segment_undo)
        click(R.id.segment_undo)
        awaitEnabled(R.id.editor_redo)
        assertEquals(project, saved().project)
        click(R.id.editor_redo)
        await("Redo did not return to the multi-segment route.") {
            onScreen { it.findViewById<View>(R.id.segment_editor) != null } && saved().project == split.project
        }
        awaitFrame()
        val historySize = saved().history.size
        val leftId = split.project.sequence.clips.first().id
        selectRow(0)
        await("Navigation did not durably select the left segment.") { saved().selectedClipId == leftId }
        assertEquals(historySize, saved().history.size)
        scenario!!.recreate()
        awaitFrame()
        assertEquals(leftId, saved().selectedClipId)
        assertUnsupportedInspectorsAbsent()
        selectRow(1)
        await("The right segment selection did not persist.") { saved().selectedClipId == pending.rightClipId }
        awaitFrame()
        repeat(3) {
            val previous = requireNotNull(presentation()).frameIndex
            click(R.id.segment_next)
            await("The inherited-title project frame was not presented.") { presentation()?.frameIndex == previous + 1 }
        }
        SelectedSegmentAcceptanceOracle.capturePanel("inherited-title", onScreen { it }, ledger)
        prepareDestination()
        awaitEnabled(R.id.segment_export)
        click(R.id.segment_export)
        await("Whole-graph render approval was not presented.") {
            journal.load().renderApproval != null && dialogButton("Confirm and choose destination") != null
        }
        val approval = requireNotNull(journal.load().renderApproval)
        assertEquals(saved().project, approval.project)
        assertNull(journal.load().exportApproval)
        val pickerHits = AtomicInteger()
        val pickerError = AtomicReference<Throwable?>()
        val monitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.action != Intent.ACTION_CREATE_DOCUMENT) return null
                return try {
                    assertEquals(1, pickerHits.incrementAndGet())
                    assertEquals("video/mp4", intent.type)
                    assertTrue(requireNotNull(journal.load().renderApproval).confirmed)
                    val uri = requireNotNull(destination)
                    Instrumentation.ActivityResult(Activity.RESULT_OK,
                        Intent().setData(uri).addFlags(outputFlags).apply { clipData = ClipData.newRawUri("output", uri) })
                } catch (error: Throwable) {
                    pickerError.set(error)
                    Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
                }
            }
        }
        instrumentation.addMonitor(monitor)
        try {
            instrumentation.runOnMainSync { requireNotNull(dialogButton("Confirm and choose destination")).performClick() }
            await("The confirmed render did not launch its destination picker.") { pickerHits.get() == 1 }
            pickerError.get()?.let { throw it }
            await("No durable rendered service job was queued.") { jobs.record.value?.destination == destination.toString() }
            scenario!!.moveToState(Lifecycle.State.CREATED)
            await("Whole-sequence foreground-service export did not finish.") { !jobs.isBusy }
            val record = requireNotNull(jobs.record.value)
            assertEquals(record.message, ExportJobState.COMPLETE, record.state)
            assertEquals(ExportMode.RENDER, record.approval.mode)
            assertEquals(split.project, record.approval.project)
            SelectedSegmentAcceptanceOracle.verifyCompleted(context, project, split, saved(), pending,
                record, reference, ledger)
            ledger.put("workflowPassed", true)
            assertNull(record.workspace)
        } finally { instrumentation.removeMonitor(monitor) }
    }

    @Test fun selectedSpeedChoicesSaveUndoReopenAndExportThroughActualControls() {
        ledger.put("qualificationScope", "Actual video import, 2x radio choice, native review, durable Apply, undo/redo/reopen and foreground-service export.")
        scenario = ActivityScenario.launch(MainActivity::class.java)
        val sourceUri = Uri.parse(fixtureVideo.uri)
        freshReadOffer(sourceUri)
        pickerResult(Picker.IMPORT, "video/*", sourceUri, MediaFixtures.flags) { click(R.id.create_project) }
        await("The actual import did not create its acknowledged project.") {
            val imported = journal.load().projectId?.let(store::readEditState)
            if (imported?.project?.videoSources?.singleOrNull()?.uri == fixtureVideo.uri) {
                project = imported.project
                if (project.id !in ownedProjects) ownedProjects += project.id
                true
            } else false
        }
        val initial = saved()
        assertEquals(4_000_000L, initial.project.outputDurationUs)
        awaitEnabled(R.id.segment_entry)
        click(R.id.segment_entry)
        awaitFrame()
        awaitEnabled(R.id.segment_speed)
        click(R.id.segment_speed)
        await("Speed radio choices were not shown.") { dialogButton(context.getString(R.string.segment_speed_review)) != null }
        instrumentation.runOnMainSync {
            val list = requireNotNull(dialogList())
            assertEquals(3, list.adapter.count)
            list.performItemClick(list.getChildAt(2), 2, list.adapter.getItemId(2))
            requireNotNull(dialogButton(context.getString(R.string.segment_speed_review))).performClick()
        }
        awaitEnabled(R.id.segment_apply)
        val pending = requireNotNull(journal.load().pendingSegmentSpeed)
        assertEquals(ClipSpeed.DOUBLE, pending.speed)
        assertEquals(initial.selectedClipId, pending.selectedClipId)
        assertEquals(initial.revision, pending.expectedRevision)
        assertTrue(onScreen { it.findViewById<TextView>(R.id.segment_status).text.contains("4.0") })
        assertTrue(onScreen { it.findViewById<TextView>(R.id.segment_status).text.contains("2.0") })
        click(R.id.segment_apply)
        await("The speed was not durably acknowledged.") {
            saved().project.sequence.clips.single().speed == ClipSpeed.DOUBLE && journal.load().pendingSegmentSpeed == null
        }
        val changed = saved()
        assertEquals(1L, changed.revision)
        assertEquals(1, changed.history.size)
        assertEquals(initial.selectedClipId, changed.selectedClipId)
        assertEquals(initial.project.sources, changed.project.sources)
        assertEquals(2_000_000L, changed.project.outputDurationUs)
        assertFalse(changed.project.supportsSingleClipWorkflow)
        assertTrue(changed.project.requiresRenderedExport)
        awaitFrame()
        SelectedSegmentAcceptanceOracle.capturePanel("speed-double", onScreen { it }, ledger)
        awaitEnabled(R.id.segment_undo)
        click(R.id.segment_undo)
        awaitEnabled(R.id.editor_redo)
        assertEquals(initial.project, saved().project)
        click(R.id.editor_redo)
        await("Redo did not route to the retained speed project.") { saved().project == changed.project }
        awaitFrame()
        val bytes = File(File(context.filesDir, "projects"), "${project.id}.json").readBytes()
        scenario!!.recreate()
        awaitFrame()
        assertArrayEquals(bytes, File(File(context.filesDir, "projects"), "${project.id}.json").readBytes())
        assertEquals(changed.project, saved().project)
        prepareDestination()
        awaitEnabled(R.id.segment_export)
        click(R.id.segment_export)
        await("Retimed render approval was not presented.") {
            journal.load().renderApproval != null && dialogButton("Confirm and choose destination") != null
        }
        val approval = requireNotNull(journal.load().renderApproval)
        assertEquals(changed.project, approval.project)
        assertNull(journal.load().exportApproval)
        pickerResult(Picker.EXPORT, "video/mp4", requireNotNull(destination), outputFlags) {
            instrumentation.runOnMainSync { requireNotNull(dialogButton("Confirm and choose destination")).performClick() }
        }
        await("No durable retimed service job was queued.") { jobs.record.value?.destination == destination.toString() }
        scenario!!.moveToState(Lifecycle.State.CREATED)
        await("Retimed foreground-service export did not finish.") { !jobs.isBusy }
        val record = requireNotNull(jobs.record.value)
        assertEquals(record.message, ExportJobState.COMPLETE, record.state)
        assertEquals(changed.project, record.approval.project)
        assertNull(record.workspace)
        val decoded = SequenceRenderOracle.decode(context, requireNotNull(destination), 1,
            assertFrames = { frames ->
                assertEquals(60, frames.size)
                frames.forEachIndexed { index, frame ->
                    assertEquals(1, frame.source)
                    assertEquals(index * 2, frame.sourceFrame)
                    assertTrue(kotlin.math.abs(frame.timeUs - renderFrameTimeUs(index)) <= 1)
                }
            },
            expectedDurationUs = 2_000_000, expectedFrameCount = 60,
            verifyPrimaryAudioMarkers = false)
        assertEquals(96_000L, requireNotNull(decoded.audioCoveredFrames).toLong())
        ledger.put("speed", ClipSpeed.DOUBLE.name).put("durationUs", changed.project.outputDurationUs)
            .put("pendingOperationId", pending.operationId).put("jobState", record.state.name)
            .put("output", destination.toString()).put("decodedVideoFrames", decoded.frames.size)
            .put("decodedAudioFrames", decoded.audioCoveredFrames)
            .put("decodedEvenSourceOrdinalsVerified", true).put("outputPtsToleranceUs", 1)
            .put("workflowPassed", true)
    }

    @Test fun localGraphicPickerConsentLayersUndoReopenAndServiceExportUseActualControls() {
        ledger.put("qualificationScope", "Seeded readable video; actual PNG picker, rights consent, layer ordering/visibility, Apply, undo/reopen and foreground-service output.")
        project = EditProject.singleSource(id(), "PNG editor flow", fixtureVideo.uri, fixtureVideo.displayName,
            fixtureVideo.durationUs, 100_000, 1_100_000, 1, 1)
        seedMetadataProject()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        awaitEnabled(R.id.graphics_entry)
        click(R.id.graphics_entry)
        val pngUris = listOf(
            GraphicRenderFixtures.publish(context, 1, 0x80ff0000.toInt()),
            GraphicRenderFixtures.publish(context, 2, 0xff00ff00.toInt()),
        )
        pngUris.forEach { uri ->
            freshReadOffer(uri)
            awaitEnabled(R.id.graphics_add)
            pickerResult(Picker.GRAPHIC, "image/png", uri, MediaFixtures.flags) { click(R.id.graphics_add) }
            await("PNG metadata was not retained before consent.") {
                val pending = journal.load().pendingGraphicSelection
                val status = onScreen { it.findViewById<TextView>(R.id.graphics_status).text.toString() }
                check(!status.startsWith("Not acknowledged:")) { status }
                pending?.source != null
            }
            assertFalse(requireNotNull(journal.load().pendingGraphicSelection).rightsConfirmed)
            assertEquals(pngUris.indexOf(uri), saved().project.sequence.graphicOverlays.size)
            click(R.id.graphics_rights)
            await("Graphic permission confirmation was not journaled.") { journal.load().pendingGraphicSelection?.rightsConfirmed == true }
            awaitEnabled(R.id.graphics_review)
            click(R.id.graphics_review)
            awaitEnabled(R.id.graphics_apply)
            val retained = requireNotNull(journal.load().pendingGraphicEdit)
            click(R.id.graphics_apply)
            await("Graphic Apply was not acknowledged.") {
                saved().project.sequence.graphicOverlays.size == pngUris.indexOf(uri) + 1 &&
                    journal.load().pendingGraphicEdit == null && journal.load().pendingGraphicSelection == null
            }
            assertEquals(retained.change.overlays, saved().project.sequence.graphicOverlays)
            assertTrue(MediaAccess(context).hasReadGrant(uri))
        }
        val withTwo = saved()
        val top = withTwo.project.sequence.graphicOverlays.last().id
        awaitEnabled(R.id.graphics_down)
        click(R.id.graphics_down)
        click(R.id.graphics_visibility)
        click(R.id.graphics_review)
        awaitEnabled(R.id.graphics_apply)
        click(R.id.graphics_apply)
        await("Layer order/visibility did not save.") {
            saved().project.sequence.graphicOverlays.firstOrNull()?.let { it.id == top && !it.visible } == true &&
                journal.load().pendingGraphicEdit == null
        }
        val changed = saved()
        click(R.id.graphics_undo)
        await("Graphic Undo did not restore the exact graph.") { saved().project == withTwo.project }
        awaitEnabled(R.id.graphics_redo)
        click(R.id.graphics_redo)
        await("Graphic Redo did not restore the exact graph.") { saved().project == changed.project }
        val accepted = saved()
        val bytes = File(File(context.filesDir, "projects"), "${project.id}.json").readBytes()
        scenario!!.recreate()
        awaitEnabled(R.id.graphics_export)
        assertArrayEquals(bytes, File(File(context.filesDir, "projects"), "${project.id}.json").readBytes())
        assertEquals(accepted, saved())
        val screen = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
        try {
            val capture = File(context.filesDir, "graphics-ui-capture.png")
            capture.outputStream().use { assertTrue(screen.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
            ledger.put("graphicNativeCapture", capture.absolutePath)
        } finally { screen.recycle() }
        prepareDestination()
        awaitEnabled(R.id.graphics_export)
        click(R.id.graphics_export)
        await("Graphic-layer render approval was not presented.") {
            journal.load().renderApproval?.project == accepted.project &&
                dialogButton("Confirm and choose destination") != null
        }
        assertNull(journal.load().exportApproval)
        pickerResult(Picker.EXPORT, "video/mp4", requireNotNull(destination), outputFlags) {
            instrumentation.runOnMainSync { requireNotNull(dialogButton("Confirm and choose destination")).performClick() }
        }
        await("No durable graphic export job was queued.") { jobs.record.value?.destination == destination.toString() }
        scenario!!.moveToState(Lifecycle.State.CREATED)
        await("Graphic service export did not finish.") { !jobs.isBusy }
        val record = requireNotNull(jobs.record.value)
        assertEquals(record.message, ExportJobState.COMPLETE, record.state)
        assertEquals(accepted.project, record.approval.project)
        assertNull(record.workspace)
        val decodedFrames = decodeGraphicVideoFrames(requireNotNull(destination))
        assertEquals(30, decodedFrames)
        ledger.put("graphicLayers", 2).put("hiddenLayerId", top).put("decodedVideoFrames", decodedFrames)
            .put("savedGraphics", GraphicJson.encodeChange(GraphicChange(
                accepted.project.sequence.graphicAssets, accepted.project.sequence.graphicOverlays)))
            .put("actualGraphicPickerAndConsent", true).put("workflowPassed", true)
    }

    private fun decodeGraphicVideoFrames(uri: Uri): Int {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            val track = (0 until extractor.trackCount).first { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == "video/avc" }
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val decoder = MediaCodec.createDecoderByType("video/avc")
            codec = decoder
            decoder.configure(format, null, null, 0)
            decoder.start()
            val info = MediaCodec.BufferInfo()
            var inputEnded = false
            var count = 0
            val deadline = SystemClock.elapsedRealtime() + 30_000
            while (SystemClock.elapsedRealtime() < deadline) {
                if (!inputEnded) {
                    val slot = decoder.dequeueInputBuffer(10_000)
                    if (slot >= 0) {
                        val buffer = requireNotNull(decoder.getInputBuffer(slot))
                        val size = extractor.readSampleData(buffer, 0)
                        if (size < 0) {
                            decoder.queueInputBuffer(slot, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputEnded = true
                        } else {
                            decoder.queueInputBuffer(slot, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val slot = decoder.dequeueOutputBuffer(info, 10_000)
                if (slot >= 0) {
                    if (info.size > 0) {
                        assertTrue(kotlin.math.abs(info.presentationTimeUs - renderFrameTimeUs(count)) <= 1)
                        count++
                    }
                    decoder.releaseOutputBuffer(slot, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return count
                }
            }
            error("Independent graphic output decoding did not reach EOS.")
        } finally {
            codec?.let { it.stop(); it.release() }
            extractor.release()
        }
    }

    @Test fun fixedDissolveActualReviewHistoryAndForegroundServicePreserveTheCompleteEditingGraph() {
        ledger.put("qualificationScope", "Seeded complete1.7s editing graph; actual fixed0.2s source-handle dissolve " +
            "review/Apply/recreation/mixed timeline/Undo/Redo and foreground-service native pixel/PCM output.")
        val a = fixtureVideo
        val expectedNames = listOf("render-b-mono.mp4", "render-f35-music-stereo.m4a",
            "render-graphic-1.png", "render-graphic-2.png", "render-graphic-3.png")
        expectedNames.forEach {
            check(store.sourceUsage("content://org.libreframe.app.test.media/$it") == SourceUsage.UNUSED)
        }
        val b = SequenceRenderFixtures.source(context, 2, channels = 1)
        val musicSource = MusicAudioFixtures.acceptanceSource(context)
        val assets = (1..3).map { index ->
            val uri = GraphicRenderFixtures.publish(context, index, when (index) {
                1 -> Color.RED; 2 -> 0xff804020.toInt(); else -> Color.BLUE
            })
            freshReadOffer(uri)
            MediaAccess(context).acquireRead(uri, MediaFixtures.flags)
            val probe = GraphicAssetProbe(context).probe(uri)
            GraphicAsset(id(), probe.uri, probe.displayName, probe.width, probe.height,
                probe.encodedBytes, probe.sha256, rightsConfirmed = true)
        }
        project = DissolveEditingFixtures.project(a, b, musicSource, assets)
        val originalHashes = (project.sources.map { it.uri } + assets.map { it.uri }).associateWith {
            SequenceRenderFixtures.hash(context, Uri.parse(it))
        }
        val pcm = DissolveEditingFixtures.referencePcm(MusicAudioFixtures.decode(context, a),
            MusicAudioFixtures.decode(context, b), MusicAudioFixtures.decode(context, musicSource))
        val pcmBytes = java.nio.ByteBuffer.allocate(pcm.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        pcm.forEach(pcmBytes::putShort)
        val pcmHash = renderHash(pcmBytes.array())
        val points = DissolveEditingFixtures.glyphPoints(project)
        val oracle = PlatformEditingGraphOracle(context, Uri.parse(a.uri), Uri.parse(b.uri), points.first, points.second)
        seedMetadataProject()
        val before = saved()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        awaitFrame()
        awaitEnabled(R.id.segment_transition)
        click(R.id.segment_transition)
        awaitEnabled(R.id.transition_review)
        click(R.id.transition_review)
        awaitEnabled(R.id.transition_apply)
        val preview = onScreen {
            val bitmap = (it.findViewById<android.widget.ImageView>(R.id.transition_image).drawable as BitmapDrawable).bitmap
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            oracle.previewPixels(18, bitmap.width, bitmap.height, pixels)
        }
        assertEquals(before, saved())
        click(R.id.transition_apply)
        await("The reviewed fixed cross-dissolve was not durably saved.") {
            saved().project.sequence.crossDissolve != null
        }
        val accepted = saved()
        val transition = requireNotNull(accepted.project.sequence.crossDissolve)
        assertEquals(before.project.sequence.clips[0].id, transition.outgoingClipId)
        assertEquals(before.project.sequence.clips[1].id, transition.incomingClipId)
        assertEquals(6, transition.durationFrames)
        assertEquals(before.selectedClipId, accepted.selectedClipId)
        assertEquals(before.project.outputDurationUs, accepted.project.outputDurationUs)
        assertEquals(before.project, accepted.project.copy(sequence = EditSequence(
            accepted.project.sequence.id, accepted.project.sequence.sources, accepted.project.sequence.clips,
            accepted.project.sequence.canvas, accepted.project.sequence.staticTitle, accepted.project.sequence.musicTrack,
            accepted.project.sequence.graphicAssets, accepted.project.sequence.graphicOverlays,
            accepted.project.sequence.captionTrack)))
        scenario!!.recreate()
        awaitEnabled(R.id.transition_back)
        assertEquals(accepted, saved())
        click(R.id.transition_back)
        awaitFrame()
        onScreen {
            val timeline = it.findViewById<ProjectTimelineView>(R.id.segment_timeline)
            val x = timeline.xForFrame(18)
            val down = SystemClock.uptimeMillis()
            for ((action, elapsed) in listOf(MotionEvent.ACTION_DOWN to 0L, MotionEvent.ACTION_UP to 50L)) {
                val event = MotionEvent.obtain(down, down + elapsed, action, x, timeline.scrubY, 0)
                try { timeline.dispatchTouchEvent(event) } finally { event.recycle() }
            }
        }
        await("The accepted transition was not rendered through the shared timeline preview.") {
            presentation()?.let { it.frameIndex == 18 && it.projectTimeUs == 600_000L } == true
        }
        val timelinePreview = onScreen {
            val label = it.findViewById<TextView>(R.id.segment_timeline_summary).text.toString()
            assertTrue("A mixed transition must not be presented as one original source frame.",
                label.contains("Mixed transition frame") && label.contains("@700000") && label.contains("@200000"))
            val bitmap = (it.findViewById<SelectedSegmentEditorView>(R.id.segment_editor).image.drawable as BitmapDrawable).bitmap
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            oracle.previewPixels(18, bitmap.width, bitmap.height, pixels)
        }
        click(R.id.segment_undo)
        await("Transition Undo did not restore the complete original editing graph and selection.") {
            saved().project == before.project && saved().selectedClipId == before.selectedClipId
        }
        awaitFrame()
        click(R.id.segment_redo)
        await("Transition Redo changed its stable identity, handles or unrelated editing nodes.") {
            saved().project == accepted.project && saved().selectedClipId == accepted.selectedClipId
        }
        awaitFrame()
        awaitEnabled(R.id.segment_transition)
        click(R.id.segment_transition)
        awaitEnabled(R.id.transition_remove)
        click(R.id.transition_remove)
        awaitEnabled(R.id.transition_apply)
        assertEquals(accepted.project, saved().project)
        click(R.id.transition_apply)
        await("Explicit transition removal changed unrelated editing nodes.") { saved().project == before.project }
        awaitEnabled(R.id.transition_back)
        click(R.id.transition_back)
        awaitFrame()
        click(R.id.segment_undo)
        await("Undo of transition removal did not restore the exact original stable node.") {
            saved().project == accepted.project && saved().selectedClipId == accepted.selectedClipId
        }
        awaitFrame()
        prepareDestination()
        awaitFrame()
        awaitEnabled(R.id.segment_export)
        click(R.id.segment_export)
        await("Immutable native transition export review was not shown.") {
            dialogButton("Confirm and choose destination") != null
        }
        val approval = requireNotNull(journal.load().renderApproval)
        assertEquals(accepted.project, approval.project)
        assertNotNull(approval.plan.transitionProof)
        assertEquals(pcmHash, approval.plan.audioMixProof!!.analysis.pcmSha256)
        pickerResult(Picker.EXPORT, "video/mp4", requireNotNull(destination), outputFlags) {
            instrumentation.runOnMainSync { requireNotNull(dialogButton("Confirm and choose destination")).performClick() }
        }
        await("No durable transition render job was queued.") { jobs.record.value?.destination == destination.toString() }
        scenario!!.moveToState(Lifecycle.State.CREATED)
        await("The native transition foreground-service job did not finish.") { !jobs.isBusy }
        val record = requireNotNull(jobs.record.value)
        assertEquals(record.message, ExportJobState.COMPLETE, record.state)
        assertEquals(accepted.project, record.approval.project)
        assertNull(record.workspace)
        val output = File(context.cacheDir, "transition-service-${id()}.mp4").also(ownedFiles::add)
        context.contentResolver.openInputStream(requireNotNull(destination)).use { input ->
            requireNotNull(input).use { stream -> output.outputStream().use(stream::copyTo) }
        }
        val video = oracle.export(output)
        val decodedAudio = ShortArray(81_600 * 2)
        val covered = SequenceRenderOracle.exactAudioCoverage(context, Uri.fromFile(output), 2,
            SequenceAacPresentationClock.inspect(output), 1_700_000) { frame, channel, value ->
            decodedAudio[frame * 2 + channel] = value
        }
        assertEquals(81_600L, covered)
        DissolveEditingFixtures.assertAudio(pcm, decodedAudio, ledger)
        val resources = PlatformDissolveResources.snapshot()
        assertTrue(resources.allResourcesReleased)
        assertEquals(0, resources.activeDecoders)
        assertEquals(0, resources.activeEncoders)
        assertTrue(resources.peakTotalDecoders <= 2)
        assertTrue(resources.peakTotalEncoders <= 1)
        assertEquals(accepted.project, saved().project)
        originalHashes.forEach { (uri, hash) ->
            assertEquals(hash, SequenceRenderFixtures.hash(context, Uri.parse(uri)))
        }
        ledger.put("actualFixedTransitionReviewAndMixedPreview", true).put("transitionId", transition.id)
            .put("decodedVideoFrames", video.frames).put("decodedAudioFrames", covered)
            .put("previewSceneError", preview.sceneError).put("previewInkError", preview.inkError)
            .put("timelineSceneError", timelinePreview.sceneError).put("timelineInkError", timelinePreview.inkError)
            .put("exportSceneError", video.sceneError).put("exportInkError", video.inkError)
            .put("fullEditingGraphAndOriginalHashesRetained", true).put("serviceOwnedNativeRender", true)
            .put("explicitRemovalAndExactUndo", true).put("independentPcmSha256", pcmHash)
            .put("workflowPassed", true)
    }

    @Test fun liveVideoOverlayActualPickerHandlesHistoryAndNativeServicePreserveBaseSoundAndExistingLayers() {
        ledger.put("qualificationScope", "Seeded one-base complete M3 graph; actual local-video overlay picker, " +
            "accessible source handles/placement/opacity, native review/Apply/recreation/history and service output.")
        val a = fixtureVideo
        val names = listOf("render-b-mono.mp4", "render-f35-music-stereo.m4a",
            "render-graphic-1.png", "render-graphic-2.png", "render-graphic-3.png")
        names.forEach { check(store.sourceUsage("content://org.libreframe.app.test.media/$it") == SourceUsage.UNUSED) }
        val b = SequenceRenderFixtures.source(context, 2, channels = 1)
        val music = MusicAudioFixtures.acceptanceSource(context)
        val assets = (1..3).map { index ->
            val uri = GraphicRenderFixtures.publish(context, index, when (index) {
                1 -> Color.RED; 2 -> 0xff804020.toInt(); else -> Color.BLUE
            })
            freshReadOffer(uri)
            MediaAccess(context).acquireRead(uri, MediaFixtures.flags)
            val probe = GraphicAssetProbe(context).probe(uri)
            GraphicAsset(id(), probe.uri, probe.displayName, probe.width, probe.height,
                probe.encodedBytes, probe.sha256, rightsConfirmed = true)
        }
        project = PipEditingFixtures.project(a, b, music, assets)
        val originals = (project.sources.map { it.uri } + assets.map { it.uri } + b.uri).associateWith {
            SequenceRenderFixtures.hash(context, Uri.parse(it))
        }
        val pcm = PipEditingFixtures.referencePcm(MusicAudioFixtures.decode(context, a),
            MusicAudioFixtures.decode(context, music))
        val pcmHash = SelectedSoundAcceptanceOracle.hash(pcm)
        val points = DissolveEditingFixtures.glyphPoints(project)
        val oracle = PlatformEditingGraphOracle(context, Uri.parse(a.uri), Uri.parse(b.uri),
            points.first, points.second, pip = true)
        seedMetadataProject()
        val before = saved()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        awaitEnabled(R.id.sequence_video_overlay)
        click(R.id.sequence_video_overlay)
        awaitEnabled(R.id.video_overlay_add)
        freshReadOffer(Uri.parse(b.uri))
        awaitEnabled(R.id.video_overlay_add)
        pickerResult(Picker.VIDEO_OVERLAY, "video/*", Uri.parse(b.uri), MediaFixtures.flags) {
            click(R.id.video_overlay_add)
        }
        awaitEnabled(R.id.video_overlay_interval)
        accessibleSlider(R.id.video_overlay_interval, 1.4f, thumb = 1)
        accessibleSlider(R.id.video_overlay_interval, .2f)
        accessibleSlider(R.id.video_overlay_placement, .3f)
        accessibleSlider(R.id.video_overlay_opacity, .5f)
        val editedDraft = onScreen {
            requireNotNull(it.findViewById<VideoOverlayEditorView>(R.id.video_overlay_editor).snapshot())
        }
        assertEquals(200_000L, editedDraft.sourceStartUs)
        assertEquals(1_400_000L, editedDraft.sourceEndUs)
        assertEquals("Unreviewed source handles must not acknowledge an overlay.", before, saved())
        scenario!!.recreate()
        awaitEnabled(R.id.video_overlay_interval)
        val restoredDraft = onScreen {
            requireNotNull(it.findViewById<VideoOverlayEditorView>(R.id.video_overlay_editor).snapshot())
        }
        assertEquals(editedDraft.operationId, restoredDraft.operationId)
        assertEquals(editedDraft.requestId, restoredDraft.requestId)
        assertEquals(200_000L, restoredDraft.sourceStartUs)
        assertEquals(1_400_000L, restoredDraft.sourceEndUs)
        awaitEnabled(R.id.video_overlay_review)
        click(R.id.video_overlay_review)
        awaitEnabled(R.id.video_overlay_apply)
        val preview = onScreen {
            val bitmap = (it.findViewById<android.widget.ImageView>(R.id.video_overlay_image).drawable as BitmapDrawable).bitmap
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            oracle.previewPixels(27, bitmap.width, bitmap.height, pixels)
        }
        click(R.id.video_overlay_apply)
        await("The reviewed video overlay was not saved atomically.") { saved().project.sequence.videoOverlay != null }
        val accepted = saved()
        val overlay = requireNotNull(accepted.project.sequence.videoOverlay)
        assertEquals(200_000L, overlay.sourceStartUs); assertEquals(1_400_000L, overlay.sourceEndUs)
        assertEquals(300_000L, overlay.projectStartUs)
        assertEquals(.75, overlay.centerX, 0.0); assertEquals(.25, overlay.centerY, 0.0)
        assertEquals(.35, overlay.sizeFraction, 0.0); assertEquals(.5, overlay.opacity, 0.0)
        assertEquals(before.selectedClipId, accepted.selectedClipId)
        assertEquals(before.project.outputDurationUs, accepted.project.outputDurationUs)
        assertEquals(before.project.sequence.clips, accepted.project.sequence.clips)
        assertEquals(before.project.sequence.musicTrack, accepted.project.sequence.musicTrack)
        assertEquals(before.project.sequence.graphicAssets, accepted.project.sequence.graphicAssets)
        assertEquals(before.project.sequence.graphicOverlays, accepted.project.sequence.graphicOverlays)
        assertEquals(before.project.sequence.captionTrack, accepted.project.sequence.captionTrack)
        assertEquals(before.project.sequence.staticTitle, accepted.project.sequence.staticTitle)
        assertEquals(b.uri, accepted.project.sources.single { it.id == overlay.sourceId }.uri)
        scenario!!.recreate()
        awaitEnabled(R.id.video_overlay_back)
        assertEquals(accepted, saved())
        click(R.id.video_overlay_back)
        awaitFrame()
        onScreen {
            val timeline = it.findViewById<ProjectTimelineView>(R.id.segment_timeline)
            val down = SystemClock.uptimeMillis()
            for ((action, elapsed) in listOf(MotionEvent.ACTION_DOWN to 0L, MotionEvent.ACTION_UP to 50L)) {
                val event = MotionEvent.obtain(down, down + elapsed, action, timeline.xForFrame(27), timeline.scrubY, 0)
                try { timeline.dispatchTouchEvent(event) } finally { event.recycle() }
            }
        }
        await("Global native PiP preview was not presented.") { presentation()?.frameIndex == 27 }
        val timelinePreview = onScreen {
            val label = it.findViewById<TextView>(R.id.segment_timeline_summary).text.toString()
            assertTrue("A composed PiP frame must describe its two source clocks.",
                label.contains("@1000000") && label.contains("@800000"))
            val bitmap = (it.findViewById<SelectedSegmentEditorView>(R.id.segment_editor).image.drawable as BitmapDrawable).bitmap
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            oracle.previewPixels(27, bitmap.width, bitmap.height, pixels)
        }
        click(R.id.segment_undo)
        await("PiP Undo did not restore the complete original project.") { saved().project == before.project }
        assertTrue("Redo history must keep the overlay source readable.", MediaAccess(context).hasReadGrant(Uri.parse(b.uri)))
        awaitFrame()
        click(R.id.segment_redo)
        await("PiP Redo did not restore the stable overlay and complete graph.") { saved().project == accepted.project }
        awaitFrame()
        awaitEnabled(R.id.sequence_video_overlay)
        click(R.id.sequence_video_overlay)
        awaitEnabled(R.id.video_overlay_remove)
        click(R.id.video_overlay_remove)
        awaitEnabled(R.id.video_overlay_apply)
        click(R.id.video_overlay_apply)
        await("Removing PiP changed unrelated base content or retained an orphan source.") {
            saved().project == before.project
        }
        awaitEnabled(R.id.video_overlay_back)
        click(R.id.video_overlay_back)
        awaitFrame()
        click(R.id.segment_undo)
        await("Undo of PiP removal changed its stable identity or source.") { saved().project == accepted.project }
        awaitFrame()
        prepareDestination()
        awaitFrame()
        awaitEnabled(R.id.segment_export)
        click(R.id.segment_export)
        await("Complete native PiP export review was not shown.") { dialogButton("Confirm and choose destination") != null }
        val approval = requireNotNull(journal.load().renderApproval)
        assertEquals(accepted.project, approval.project)
        assertNotNull(approval.plan.videoOverlayProof)
        assertEquals(pcmHash, approval.plan.audioMixProof!!.analysis.pcmSha256)
        pickerResult(Picker.EXPORT, "video/mp4", requireNotNull(destination), outputFlags) {
            instrumentation.runOnMainSync { requireNotNull(dialogButton("Confirm and choose destination")).performClick() }
        }
        await("No durable native PiP job was queued.") { jobs.record.value?.destination == destination.toString() }
        scenario!!.moveToState(Lifecycle.State.CREATED)
        await("The PiP foreground-service job did not finish.") { !jobs.isBusy }
        val record = requireNotNull(jobs.record.value)
        assertEquals(record.message, ExportJobState.COMPLETE, record.state)
        assertEquals(accepted.project, record.approval.project)
        assertNull(record.workspace)
        val output = File(context.cacheDir, "pip-service-${id()}.mp4").also(ownedFiles::add)
        context.contentResolver.openInputStream(requireNotNull(destination)).use { input ->
            requireNotNull(input).use { stream -> output.outputStream().use(stream::copyTo) }
        }
        val video = oracle.export(output)
        val decoded = ShortArray(81_600 * 2)
        val covered = SequenceRenderOracle.exactAudioCoverage(context, Uri.fromFile(output), 2,
            SequenceAacPresentationClock.inspect(output), 1_700_000) { frame, channel, value ->
            decoded[frame * 2 + channel] = value
        }
        assertEquals(81_600L, covered)
        DissolveEditingFixtures.assertAudio(pcm, decoded, ledger, lastSourceProbeUs = 1_270_000)
        assertTrue(PlatformDissolveResources.snapshot().allResourcesReleased)
        originals.forEach { (uri, hash) -> assertEquals(hash, SequenceRenderFixtures.hash(context, Uri.parse(uri))) }
        ledger.put("actualRequestBoundVideoOverlayPicker", true).put("stableOverlayId", overlay.id)
            .put("decodedVideoFrames", video.frames).put("decodedAudioFrames", covered)
            .put("previewSceneError", preview.sceneError).put("previewInkError", preview.inkError)
            .put("timelineSceneError", timelinePreview.sceneError).put("timelineInkError", timelinePreview.inkError)
            .put("exportSceneError", video.sceneError).put("exportInkError", video.inkError)
            .put("independentPcmSha256", pcmHash).put("overlayAudioSilent", true)
            .put("explicitRemovalAndExactUndo", true)
            .put("fullBaseGraphAndOriginalHashesRetained", true).put("serviceOwnedNativeRender", true)
            .put("workflowPassed", true)
    }

    @Test fun fourAudioLanesActualControlsSecondPickerListenHistoryAndForegroundServiceRetainAllPixels() {
        ledger.put("qualificationScope", "Seeded silent PiP/M3 graph; actual PiP sound enable/gain, " +
            "second-slot audio picker/raw recovery/full-mix Listen/review/Apply/history and independent service output.")
        val a = fixtureVideo
        val names = listOf("render-b-mono.mp4", "render-f35-music-stereo.m4a", "render-f35-second-stereo.m4a",
            "render-graphic-1.png", "render-graphic-2.png", "render-graphic-3.png")
        names.forEach { check(store.sourceUsage("content://org.libreframe.app.test.media/$it") == SourceUsage.UNUSED) }
        val b = SequenceRenderFixtures.source(context, 2, channels = 1)
        val first = MusicAudioFixtures.acceptanceSource(context)
        val second = MusicAudioFixtures.secondAcceptanceSource(context)
        val assets = (1..3).map { index ->
            val uri = GraphicRenderFixtures.publish(context, index, when (index) {
                1 -> Color.RED; 2 -> 0xff804020.toInt(); else -> Color.BLUE
            })
            freshReadOffer(uri)
            MediaAccess(context).acquireRead(uri, MediaFixtures.flags)
            val probe = GraphicAssetProbe(context).probe(uri)
            GraphicAsset(id(), probe.uri, probe.displayName, probe.width, probe.height,
                probe.encodedBytes, probe.sha256, rightsConfirmed = true)
        }
        val base = PipEditingFixtures.project(a, b, first, assets)
        val overlay = VideoOverlay(id(), b.id, 200_000, 1_400_000, 300_000,
            centerX = .75, centerY = .25, sizeFraction = .35, opacity = .5)
        val sequence = base.sequence
        project = base.copy(name = "Four audio acceptance", sequence = EditSequence(sequence.id,
            sequence.sources + b, sequence.clips, sequence.canvas, sequence.staticTitle, sequence.musicTrack,
            sequence.graphicAssets, sequence.graphicOverlays, sequence.captionTrack, videoOverlay = overlay))
        val originals = (project.sources.map { it.uri } + assets.map { it.uri } + second.uri).associateWith {
            SequenceRenderFixtures.hash(context, Uri.parse(it))
        }
        val pcm = FourAudioAcceptanceOracle.reference(MusicAudioFixtures.decode(context, a),
            MusicAudioFixtures.decode(context, b), MusicAudioFixtures.decode(context, first),
            MusicAudioFixtures.decode(context, second))
        val pcmHash = SelectedSoundAcceptanceOracle.hash(pcm)
        val points = DissolveEditingFixtures.glyphPoints(project)
        val oracle = PlatformEditingGraphOracle(context, Uri.parse(a.uri), Uri.parse(b.uri),
            points.first, points.second, pip = true)
        seedMetadataProject()
        val before = saved()
        assertEquals(ClipAudio(muted = true), overlay.audio)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        awaitFrame()
        awaitEnabled(R.id.sequence_video_overlay)
        click(R.id.sequence_video_overlay)
        awaitEnabled(R.id.video_overlay_audio_unmuted)
        click(R.id.video_overlay_audio_unmuted)
        accessibleSlider(R.id.video_overlay_audio_gain, -12f)
        awaitEnabled(R.id.video_overlay_review)
        click(R.id.video_overlay_review)
        awaitEnabled(R.id.video_overlay_apply)
        click(R.id.video_overlay_apply)
        await("PiP source sound was not explicitly enabled and saved.") {
            saved().project.sequence.videoOverlay?.audio == ClipAudio(false, -12_000)
        }
        val withPipSound = saved()
        assertEquals(before.project.sequence.clips, withPipSound.project.sequence.clips)
        assertEquals(before.project.sequence.musicTrack, withPipSound.project.sequence.musicTrack)
        assertEquals(overlay, withPipSound.project.sequence.videoOverlay!!.copy(audio = overlay.audio))
        awaitEnabled(R.id.video_overlay_back)
        click(R.id.video_overlay_back)
        awaitFrame()
        awaitEnabled(R.id.sequence_music_entry)
        click(R.id.sequence_music_entry)
        awaitEnabled(R.id.editor_audio_lane_secondary)
        click(R.id.editor_audio_lane_secondary)
        awaitEnabled(R.id.editor_audio_add)
        freshReadOffer(Uri.parse(second.uri))
        awaitEnabled(R.id.editor_audio_add)
        pickerResult(Picker.MUSIC, "audio/*", Uri.parse(second.uri), MediaFixtures.flags) {
            click(R.id.editor_audio_add)
        }
        await("The second-slot pending audio request was not bound to its metadata.") {
            journal.load().pendingMusic?.let { it.context.slot == 1 && it.source != null } == true
        }
        awaitEnabled(R.id.editor_audio_exact)
        click(R.id.editor_audio_exact)
        inputs(linkedMapOf(
            R.id.editor_audio_start_input to "100000", R.id.editor_audio_end_input to "1300000",
            R.id.editor_audio_placement_input to "200000", R.id.editor_audio_music_gain_input to "-18",
            R.id.editor_audio_fade_in_input to "100000", R.id.editor_audio_fade_out_input to "100000",
        ))
        scenario!!.recreate()
        await("The second-slot audio request or raw range was lost on recreation.") {
            journal.load().pendingMusic?.context?.slot == 1 &&
                onScreen { it.findViewById<EditText>(R.id.editor_audio_start_input)?.text.toString() == "100000" }
        }
        assertEquals(withPipSound, saved())
        awaitEnabled(R.id.editor_audio_review)
        click(R.id.editor_audio_review)
        awaitEnabled(R.id.editor_audio_listen)
        click(R.id.editor_audio_listen)
        await("The actual complete four-lane audio-over-still audition did not start.") {
            val phase = onScreen {
                androidx.lifecycle.ViewModelProvider(it)[EditorViewModel::class.java].audioAuditionState.value.phase
            }
            phase in setOf(AudioAuditionPhase.PLAYING, AudioAuditionPhase.ENDED)
        }
        click(R.id.editor_audio_stop)
        awaitEnabled(R.id.editor_audio_review)
        click(R.id.editor_audio_review)
        awaitEnabled(R.id.editor_audio_apply)
        click(R.id.editor_audio_apply)
        await("The reviewed second audio slot was not durably saved.") {
            saved().project.sequence.secondMusicTrack != null && journal.load().pendingMusic == null
        }
        val accepted = saved()
        val extra = requireNotNull(accepted.project.sequence.secondMusicTrack)
        assertEquals(first.uri, accepted.project.sources.single { it.id == accepted.project.sequence.musicTrack!!.sourceId }.uri)
        assertEquals(before.project.sequence.musicTrack, accepted.project.sequence.musicTrack)
        assertEquals(withPipSound.project.sequence.videoOverlay, accepted.project.sequence.videoOverlay)
        assertEquals(before.project.sequence.clips, accepted.project.sequence.clips)
        assertEquals(before.project.sequence.graphicOverlays, accepted.project.sequence.graphicOverlays)
        assertEquals(before.project.sequence.captionTrack, accepted.project.sequence.captionTrack)
        assertEquals(before.project.sequence.staticTitle, accepted.project.sequence.staticTitle)
        assertEquals(100_000L, extra.sourceStartUs); assertEquals(1_300_000L, extra.sourceEndUs)
        assertEquals(200_000L, extra.projectStartUs); assertEquals(-18_000, extra.gainMilliDb)
        assertEquals(100_000L, extra.fadeInUs); assertEquals(100_000L, extra.fadeOutUs)
        assertEquals(second.uri, accepted.project.sources.single { it.id == extra.sourceId }.uri)
        assertEquals(1_700_000L, accepted.project.outputDurationUs)
        scenario!!.recreate()
        awaitEnabled(R.id.sequence_music_back)
        assertEquals(accepted, saved())
        click(R.id.sequence_music_back)
        awaitFrame()
        click(R.id.segment_undo)
        await("Second-slot Undo changed the first slot or PiP audio.") { saved().project == withPipSound.project }
        assertTrue(MediaAccess(context).hasReadGrant(Uri.parse(second.uri)))
        awaitFrame()
        click(R.id.segment_redo)
        await("Second-slot Redo changed stable IDs or complete graph.") { saved().project == accepted.project }
        awaitFrame()
        prepareDestination()
        awaitFrame()
        awaitEnabled(R.id.segment_export)
        click(R.id.segment_export)
        await("Immutable four-lane native export review was not shown.") { dialogButton("Confirm and choose destination") != null }
        val approval = requireNotNull(journal.load().renderApproval)
        assertEquals(accepted.project, approval.project)
        assertEquals(pcmHash, approval.plan.audioMixProof!!.analysis.pcmSha256)
        pickerResult(Picker.EXPORT, "video/mp4", requireNotNull(destination), outputFlags) {
            instrumentation.runOnMainSync { requireNotNull(dialogButton("Confirm and choose destination")).performClick() }
        }
        await("No four-lane native service job was queued.") { jobs.record.value?.destination == destination.toString() }
        scenario!!.moveToState(Lifecycle.State.CREATED)
        await("Four-lane foreground export did not finish.") { !jobs.isBusy }
        val record = requireNotNull(jobs.record.value)
        assertEquals(record.message, ExportJobState.COMPLETE, record.state)
        assertEquals(accepted.project, record.approval.project)
        assertNull(record.workspace)
        val output = File(context.cacheDir, "four-audio-${id()}.mp4").also(ownedFiles::add)
        context.contentResolver.openInputStream(requireNotNull(destination)).use { input ->
            requireNotNull(input).use { stream -> output.outputStream().use(stream::copyTo) }
        }
        val video = oracle.export(output)
        val decoded = ShortArray(81_600 * 2)
        val coverage = SequenceRenderOracle.exactAudioCoverage(context, Uri.fromFile(output), 2,
            SequenceAacPresentationClock.inspect(output), 1_700_000) { frame, channel, value ->
            decoded[frame * 2 + channel] = value
        }
        assertEquals(81_600L, coverage)
        FourAudioAcceptanceOracle.assertOutput(pcm, decoded, ledger)
        assertTrue(PlatformDissolveResources.snapshot().allResourcesReleased)
        originals.forEach { (uri, hash) -> assertEquals(hash, SequenceRenderFixtures.hash(context, Uri.parse(uri))) }
        ledger.put("actualPiPAudioAndSecondSlotControls", true).put("wholeMixListenStarted", true)
            .put("secondSlotSourceRequestBound", true).put("independentPcmSha256", pcmHash)
            .put("decodedVideoFrames", video.frames).put("decodedAudioFrames", coverage)
            .put("exportSceneError", video.sceneError).put("exportInkError", video.inkError)
            .put("fullBaseGraphAndOriginalHashesRetained", true).put("serviceOwnedNativeRender", true)
            .put("workflowPassed", true)
    }

    @Test fun combinedDissolveAndIndependentPiPReviewThreeClocksHistoryAndServiceWithFourAudioLanes() {
        ledger.put("qualificationScope", "Seeded layered A/B/A PiP/four-audio graph; actual fixed-dissolve " +
            "review/Apply/recreation/history/removal and three-role native/service pixel/audio proof.")
        val a = fixtureVideo
        val names = listOf("render-b-mono.mp4", "render-f35-music-stereo.m4a", "render-f35-second-stereo.m4a",
            "render-graphic-1.png", "render-graphic-2.png", "render-graphic-3.png")
        names.forEach { check(store.sourceUsage("content://org.libreframe.app.test.media/$it") == SourceUsage.UNUSED) }
        val b = SequenceRenderFixtures.source(context, 2, channels = 1)
        val first = MusicAudioFixtures.acceptanceSource(context)
        val second = MusicAudioFixtures.secondAcceptanceSource(context)
        val assets = (1..3).map { index ->
            val uri = GraphicRenderFixtures.publish(context, index, when (index) {
                1 -> Color.RED; 2 -> 0xff804020.toInt(); else -> Color.BLUE
            })
            freshReadOffer(uri)
            MediaAccess(context).acquireRead(uri, MediaFixtures.flags)
            val probe = GraphicAssetProbe(context).probe(uri)
            GraphicAsset(id(), probe.uri, probe.displayName, probe.width, probe.height,
                probe.encodedBytes, probe.sha256, rightsConfirmed = true)
        }
        val full = DissolveEditingFixtures.project(a, b, first, assets)
        val sequence = full.sequence
        val pip = VideoOverlay(id(), b.id, 200_000, 1_400_000, 300_000,
            centerX = .75, centerY = .25, sizeFraction = .35, opacity = .5,
            audio = ClipAudio(false, -12_000))
        val extra = MusicTrack(id(), second.id, 100_000, 1_300_000, 200_000, -18_000, 100_000, 100_000)
        project = full.copy(name = "Combined composition acceptance", sequence = EditSequence(sequence.id,
            sequence.sources + second, sequence.clips, sequence.canvas, sequence.staticTitle, sequence.musicTrack,
            sequence.graphicAssets, sequence.graphicOverlays, sequence.captionTrack,
            videoOverlay = pip, secondMusicTrack = extra))
        val originalHashes = (project.sources.map { it.uri } + assets.map { it.uri }).associateWith {
            SequenceRenderFixtures.hash(context, Uri.parse(it))
        }
        val pcm = FourAudioAcceptanceOracle.reference(MusicAudioFixtures.decode(context, a),
            MusicAudioFixtures.decode(context, b), MusicAudioFixtures.decode(context, first),
            MusicAudioFixtures.decode(context, second), dissolveBase = true)
        val pcmHash = SelectedSoundAcceptanceOracle.hash(pcm)
        val points = DissolveEditingFixtures.glyphPoints(project)
        val oracle = PlatformEditingGraphOracle(context, Uri.parse(a.uri), Uri.parse(b.uri),
            points.first, points.second, pip = true, dissolveBase = true)
        seedMetadataProject()
        val before = saved()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        awaitFrame()
        awaitEnabled(R.id.segment_transition)
        click(R.id.segment_transition)
        awaitEnabled(R.id.transition_review)
        click(R.id.transition_review)
        awaitEnabled(R.id.transition_apply)
        val preview = onScreen {
            val bitmap = (it.findViewById<android.widget.ImageView>(R.id.transition_image).drawable as BitmapDrawable).bitmap
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            oracle.previewPixels(18, bitmap.width, bitmap.height, pixels)
        }
        assertEquals(before, saved())
        click(R.id.transition_apply)
        await("The three-role reviewed transition was not saved atomically.") { saved().project.sequence.crossDissolve != null }
        val accepted = saved()
        val transition = requireNotNull(accepted.project.sequence.crossDissolve)
        val changed = accepted.project.sequence
        assertEquals(before.project, accepted.project.copy(sequence = EditSequence(changed.id, changed.sources,
            changed.clips, changed.canvas, changed.staticTitle, changed.musicTrack, changed.graphicAssets,
            changed.graphicOverlays, changed.captionTrack, videoOverlay = changed.videoOverlay,
            secondMusicTrack = changed.secondMusicTrack)))
        assertEquals(before.selectedClipId, accepted.selectedClipId)
        scenario!!.recreate()
        awaitEnabled(R.id.transition_back)
        assertEquals(accepted, saved())
        click(R.id.transition_back)
        awaitFrame()
        onScreen {
            val timeline = it.findViewById<ProjectTimelineView>(R.id.segment_timeline)
            val down = SystemClock.uptimeMillis()
            for ((action, elapsed) in listOf(MotionEvent.ACTION_DOWN to 0L, MotionEvent.ACTION_UP to 50L)) {
                val event = MotionEvent.obtain(down, down + elapsed, action, timeline.xForFrame(18), timeline.scrubY, 0)
                try { timeline.dispatchTouchEvent(event) } finally { event.recycle() }
            }
        }
        await("The true three-role timeline frame was not presented.") { presentation()?.frameIndex == 18 }
        val timelinePreview = onScreen {
            val label = it.findViewById<TextView>(R.id.segment_timeline_summary).text.toString()
            assertTrue("Three independently sampled source clocks must remain visible.",
                label.contains("@700000") && label.contains("@200000") && label.contains("@500000"))
            val bitmap = (it.findViewById<SelectedSegmentEditorView>(R.id.segment_editor).image.drawable as BitmapDrawable).bitmap
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            oracle.previewPixels(18, bitmap.width, bitmap.height, pixels)
        }
        click(R.id.segment_undo)
        await("Transition Undo erased or changed the independent PiP/audio graph.") { saved().project == before.project }
        awaitFrame()
        click(R.id.segment_redo)
        await("Transition Redo changed stable identities or layered clocks.") { saved().project == accepted.project }
        awaitFrame()
        awaitEnabled(R.id.segment_transition)
        click(R.id.segment_transition)
        awaitEnabled(R.id.transition_remove)
        click(R.id.transition_remove)
        awaitEnabled(R.id.transition_apply)
        click(R.id.transition_apply)
        await("Explicit transition removal must leave valid multiclip PiP/four-audio content.") {
            saved().project == before.project
        }
        awaitEnabled(R.id.transition_back)
        click(R.id.transition_back)
        awaitFrame()
        click(R.id.segment_undo)
        await("Undo of removal failed to restore the complete three-role composition.") { saved().project == accepted.project }
        awaitFrame()
        prepareDestination()
        awaitFrame()
        awaitEnabled(R.id.segment_export)
        click(R.id.segment_export)
        await("Immutable combined-composition export review was not shown.") { dialogButton("Confirm and choose destination") != null }
        val approval = requireNotNull(journal.load().renderApproval)
        assertEquals(accepted.project, approval.project)
        assertNotNull(approval.plan.layeredVideoProof)
        assertEquals(pcmHash, approval.plan.audioMixProof!!.analysis.pcmSha256)
        pickerResult(Picker.EXPORT, "video/mp4", requireNotNull(destination), outputFlags) {
            instrumentation.runOnMainSync { requireNotNull(dialogButton("Confirm and choose destination")).performClick() }
        }
        await("No immutable layered service job was queued.") { jobs.record.value?.destination == destination.toString() }
        scenario!!.moveToState(Lifecycle.State.CREATED)
        await("The combined native foreground-service job did not finish.") { !jobs.isBusy }
        val record = requireNotNull(jobs.record.value)
        assertEquals(record.message, ExportJobState.COMPLETE, record.state)
        assertEquals(accepted.project, record.approval.project)
        assertNull(record.workspace)
        val output = File(context.cacheDir, "combined-${id()}.mp4").also(ownedFiles::add)
        context.contentResolver.openInputStream(requireNotNull(destination)).use { input ->
            requireNotNull(input).use { stream -> output.outputStream().use(stream::copyTo) }
        }
        val video = oracle.export(output)
        val decoded = ShortArray(81_600 * 2)
        val coverage = SequenceRenderOracle.exactAudioCoverage(context, Uri.fromFile(output), 2,
            SequenceAacPresentationClock.inspect(output), 1_700_000) { frame, channel, value ->
            decoded[frame * 2 + channel] = value
        }
        assertEquals(81_600L, coverage)
        FourAudioAcceptanceOracle.assertOutput(pcm, decoded, ledger)
        val resources = PlatformDissolveResources.snapshot()
        assertTrue(resources.allResourcesReleased)
        assertEquals(3, resources.peakTotalDecoders)
        assertTrue(resources.peakTotalEncoders <= 1)
        originalHashes.forEach { (uri, hash) -> assertEquals(hash, SequenceRenderFixtures.hash(context, Uri.parse(uri))) }
        ledger.put("actualCombinedReviewAndThreeClockTimeline", true).put("transitionId", transition.id)
            .put("decodedVideoFrames", video.frames).put("decodedAudioFrames", coverage)
            .put("previewSceneError", preview.sceneError).put("previewInkError", preview.inkError)
            .put("timelineSceneError", timelinePreview.sceneError).put("timelineInkError", timelinePreview.inkError)
            .put("exportSceneError", video.sceneError).put("exportInkError", video.inkError)
            .put("independentPcmSha256", pcmHash).put("peakTotalDecoders", resources.peakTotalDecoders)
            .put("fullLayeredGraphAndOriginalHashesRetained", true).put("serviceOwnedNativeRender", true)
            .put("explicitTransitionRemovalKeepsPiPAndAudio", true).put("workflowPassed", true)
    }

    @Test fun completedRenderedMp4SharesOnlyVerifiedOutputWithTemporaryReadIntentAndNoRestoreRelaunch() {
        ledger.put("qualificationScope", "Actual six-frame rendered foreground output then intercepted Android chooser; " +
            "exact completed URI/MIME/hash/read-only intent, cancel semantics and no recreation relaunch. " +
            "This is not actual receiver OS-grant or remote-delivery qualification.")
        val complete = completedSixFrameRenderForDelivery()
        val before = saved()
        val receipt = requireNotNull(complete.completedOutput)
        assertEquals(complete.id, receipt.jobId)
        assertEquals(destination.toString(), receipt.uri)
        assertEquals("video/mp4", receipt.mimeType)
        val output = File(context.cacheDir, "share-output-${id()}.mp4").also(ownedFiles::add)
        context.contentResolver.openInputStream(requireNotNull(destination)).use { input ->
            requireNotNull(input).use { stream -> output.outputStream().use(stream::copyTo) }
        }
        assertEquals(output.length(), receipt.byteCount)
        assertEquals(MusicAcceptanceLedger.hash(output), receipt.sha256)
        val decoded = SequenceRenderOracle.decode(context, requireNotNull(destination), 1,
            assertFrames = { frames ->
                assertEquals(6, frames.size)
                frames.forEachIndexed { index, frame ->
                    assertEquals(1, frame.source); assertEquals(3 + index, frame.sourceFrame)
                    assertTrue(kotlin.math.abs(frame.timeUs - renderFrameTimeUs(index)) <= 1)
                }
            }, expectedDurationUs = 200_000, expectedFrameCount = 6, verifyPrimaryAudioMarkers = false)
        assertEquals(9600, requireNotNull(decoded.audioCoveredFrames))
        scenario!!.moveToState(Lifecycle.State.RESUMED)
        awaitEnabled(R.id.delivery_share)
        val chooserCount = AtomicInteger()
        val failure = AtomicReference<Throwable?>()
        val monitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.action != Intent.ACTION_CHOOSER) return null
                try {
                    assertEquals(1, chooserCount.incrementAndGet())
                    @Suppress("DEPRECATION")
                    val send = requireNotNull(intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))
                    assertEquals(Intent.ACTION_SEND, send.action)
                    assertEquals("video/mp4", send.type)
                    @Suppress("DEPRECATION")
                    assertEquals(destination, send.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
                    assertNull(send.data)
                    assertEquals(1, requireNotNull(send.clipData).itemCount)
                    assertEquals(destination, send.clipData!!.getItemAt(0).uri)
                    val grantMask = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
                    assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, send.flags and grantMask)
                    assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, intent.flags and grantMask)
                    assertFalse(intent.hasExtra(Intent.EXTRA_INITIAL_INTENTS))
                    assertFalse(send.hasExtra(Intent.EXTRA_INITIAL_INTENTS))
                } catch (error: Throwable) { failure.set(error) }
                return Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
            }
        }
        instrumentation.addMonitor(monitor)
        try {
            click(R.id.delivery_share)
            await("The explicit verified share action did not request Android chooser.") { chooserCount.get() == 1 }
            failure.get()?.let { throw it }
            await("Chooser invocation was not acknowledged separately from export success.") {
                onScreen { it.findViewById<TextView>(R.id.delivery_status)?.text.toString().contains("chooser", ignoreCase = true) }
            }
            assertEquals(ExportJobState.COMPLETE, jobs.record.value?.state)
            assertEquals(complete.approval, jobs.record.value?.approval)
            scenario!!.recreate()
            awaitEnabled(R.id.delivery_share)
            instrumentation.waitForIdleSync()
            assertEquals("Recreation must not send the completed output again.", 1, chooserCount.get())
        } finally { instrumentation.removeMonitor(monitor) }
        assertEquals(before.project, saved().project)
        assertEquals(receipt.sha256, SequenceRenderFixtures.hash(context, requireNotNull(destination)))
        assertEquals(sourceHash, SequenceRenderFixtures.hash(context, Uri.parse(fixtureVideo.uri)))
        ledger.put("verifiedCompletedOutputReceipt", true).put("chooserIntentCount", chooserCount.get())
            .put("exactMp4UriAndReadOnlyFlags", true).put("cancelDidNotFailExport", true)
            .put("recreationDidNotRelaunchChooser", true).put("decodedVideoFrames", 6)
            .put("decodedAudioFrames", decoded.audioCoveredFrames).put("outputSha256", receipt.sha256)
            .put("sourceAndOutputUnchanged", true).put("actualReceiverOsGrantUnverified", true)
            .put("workflowPassed", true)
    }

    @Test fun completedRenderedMp4CopiesToVerifiedOwnedGalleryRowOnceAndPreservesOriginal() {
        ledger.put("qualificationScope", "Actual short service export then explicit background gallery copy, " +
            "published owner/bytes/hash/streams and repeated Save idempotency. No actual process-kill/physical/API29 claim.")
        val complete = completedSixFrameRenderForDelivery()
        boundedDeliveryObservation = true
        val before = saved()
        val receipt = requireNotNull(complete.completedOutput)
        val exportJournal = requireNotNull(AtomicTextFile(File(context.filesDir, "export-job.json")).readBytes())
        assertEquals(complete.id, receipt.jobId)
        assertEquals(destination.toString(), receipt.uri)
        assertEquals(CompletedOutputReceipt.MP4_MIME, receipt.mimeType)
        requireNotNull(context.contentResolver.openFileDescriptor(requireNotNull(destination), "r")).use {
            assertEquals(receipt.byteCount, it.statSize)
        }
        assertEquals(receipt.sha256, SequenceRenderFixtures.hash(context, requireNotNull(destination)))
        val gallery = GalleryDeliveryJobs.get(context)
        ownedGalleryJobs += complete.id
        fun controller() = onScreen { ViewModelProvider(it)[EditorViewModel::class.java].galleryDelivery }
        fun awaitReady() = await("The actual gallery controller/button did not become ready.") {
            onScreen {
                val state = ViewModelProvider(it)[EditorViewModel::class.java].galleryDelivery
                !state.isBusy && !state.state.value.working && state.state.value.canSave &&
                    it.findViewById<View>(R.id.delivery_gallery_save)?.isEnabled == true
            }
        }
        fun saveThroughButton() = onScreen {
            val button = requireNotNull(it.findViewById<Button>(R.id.delivery_gallery_save))
            assertTrue(button.isShown)
            assertTrue(button.isEnabled)
            assertTrue(button.performClick())
            assertTrue("The real Save button must enter its controller request.",
                ViewModelProvider(it)[EditorViewModel::class.java].galleryDelivery.state.value.working)
        }
        scenario!!.moveToState(Lifecycle.State.RESUMED)
        awaitReady()
        saveThroughButton()
        await("No source-bound gallery operation was queued.") { gallery.record.value?.jobId == complete.id }
        scenario!!.moveToState(Lifecycle.State.CREATED)
        await("The service-owned gallery copy did not finish.") { !gallery.isBusy && !gallery.busy.value }
        val record = requireNotNull(gallery.record.value)
        assertEquals(record.message, GalleryDeliveryState.SAVED, record.state)
        assertEquals(GalleryDeliveryPhase.VERIFIED, record.phase)
        assertEquals(receipt, record.receipt)
        val savedCopy = requireNotNull(record.savedIdentity)
        assertEquals(record.rowUri, savedCopy.uri)
        assertNotEquals(receipt.uri, savedCopy.uri)
        assertNotEquals(fixtureVideo.uri, savedCopy.uri)
        assertEquals(documentId, record.displayName)
        assertEquals(record.displayName, savedCopy.displayName)
        assertEquals(receipt.byteCount, savedCopy.byteCount)
        assertEquals(receipt.sha256, savedCopy.sha256)
        val uri = Uri.parse(savedCopy.uri)
        fun assertPublishedRow() {
            requireNotNull(context.contentResolver.query(uri, arrayOf(MediaStore.Video.Media._ID,
                MediaStore.Video.Media.OWNER_PACKAGE_NAME, MediaStore.Video.Media.IS_PENDING,
                MediaStore.Video.Media.SIZE, MediaStore.Video.Media.DISPLAY_NAME,
                MediaStore.Video.Media.MIME_TYPE, MediaStore.Video.Media.RELATIVE_PATH),
                null, null, null)).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(ContentUris.parseId(uri), cursor.getLong(0))
                assertEquals(context.packageName, cursor.getString(1))
                assertEquals(0, cursor.getInt(2))
                assertEquals(receipt.byteCount, cursor.getLong(3))
                assertEquals(savedCopy.displayName, cursor.getString(4))
                assertEquals(CompletedOutputReceipt.MP4_MIME, cursor.getString(5))
                assertEquals(AndroidGalleryMediaStore.RELATIVE_PATH, cursor.getString(6))
                assertFalse(cursor.moveToNext())
            }
            requireNotNull(context.contentResolver.openFileDescriptor(uri, "r")).use {
                assertEquals(receipt.byteCount, it.statSize)
            }
        }
        fun assertOnlyNamedRow() {
            val collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            @Suppress("DEPRECATION")
            val query = MediaStore.setIncludePending(collection)
            requireNotNull(context.contentResolver.query(query, arrayOf(MediaStore.Video.Media._ID),
                "${MediaStore.Video.Media.OWNER_PACKAGE_NAME}=? AND ${MediaStore.Video.Media.RELATIVE_PATH}=? AND " +
                    "(${MediaStore.Video.Media.DISPLAY_NAME}=? OR ${MediaStore.Video.Media.DISPLAY_NAME}=?)",
                arrayOf(context.packageName, AndroidGalleryMediaStore.RELATIVE_PATH, savedCopy.displayName,
                    record.pendingDisplayName), null)).use { cursor ->
                assertEquals("Repeated Save must not create another exact named or pending row.", 1, cursor.count)
                assertTrue(cursor.moveToFirst())
                assertEquals(ContentUris.parseId(uri), cursor.getLong(0))
            }
        }
        assertPublishedRow()
        assertOnlyNamedRow()
        assertEquals(receipt.sha256, SequenceRenderFixtures.hash(context, uri))
        val decoded = SequenceRenderOracle.decode(context, uri, 1, assertFrames = { frames ->
            assertEquals(6, frames.size)
            frames.forEachIndexed { index, frame ->
                assertEquals(1, frame.source); assertEquals(3 + index, frame.sourceFrame)
                assertTrue(kotlin.math.abs(frame.timeUs - renderFrameTimeUs(index)) <= 1)
            }
        }, expectedDurationUs = 200_000, expectedFrameCount = 6, verifyPrimaryAudioMarkers = false)
        assertEquals(1, decoded.audioChannels)
        assertEquals(9_600L, requireNotNull(decoded.audioCoveredFrames))
        val galleryJournal = requireNotNull(AtomicTextFile(File(context.filesDir, "gallery-delivery.json")).readBytes())
        scenario!!.moveToState(Lifecycle.State.RESUMED)
        awaitReady()
        val previousActivity = onScreen { it }
        awaitDeliveryLifecycle({ current, stage -> current !== previousActivity && stage == Stage.RESUMED }) {
            previousActivity.recreate()
        }
        awaitReady()
        assertEquals(GalleryDeliveryUiPhase.SAVED, controller().state.value.phase)
        assertEquals(record, gallery.record.value)
        assertOnlyNamedRow()
        saveThroughButton()
        awaitReady()
        val rechecked = requireNotNull(gallery.record.value)
        assertEquals(GalleryDeliveryState.SAVED, rechecked.state)
        assertEquals(savedCopy.uri, rechecked.savedIdentity?.uri)
        assertEquals(record.operationId, rechecked.operationId)
        assertEquals(record, rechecked)
        assertEquals(record, GalleryDeliveryStore(context).load())
        assertPublishedRow()
        assertOnlyNamedRow()
        assertArrayEquals(galleryJournal, AtomicTextFile(File(context.filesDir, "gallery-delivery.json")).readBytes())
        assertArrayEquals(exportJournal, AtomicTextFile(File(context.filesDir, "export-job.json")).readBytes())
        assertEquals(before.project, saved().project)
        assertEquals(before.revision, saved().revision)
        assertEquals(complete, jobs.record.value)
        assertEquals(ExportJobState.COMPLETE, jobs.record.value?.state)
        assertNull(jobs.record.value?.workspace)
        assertEquals(0, jobs.record.value?.ownedDestinationFlags)
        assertFalse(jobs.isBusy)
        assertFalse(jobs.busy.value)
        assertFalse(gallery.isBusy)
        assertFalse(gallery.busy.value)
        assertFalse(controller().isBusy)
        assertFalse(controller().state.value.working)
        assertEquals(receipt.sha256, SequenceRenderFixtures.hash(context, uri))
        assertEquals(receipt.sha256, SequenceRenderFixtures.hash(context, requireNotNull(destination)))
        assertEquals(sourceHash, SequenceRenderFixtures.hash(context, Uri.parse(fixtureVideo.uri)))
        await("Completed export/gallery services did not release ownership.") {
            @Suppress("DEPRECATION")
            val services = context.getSystemService(ActivityManager::class.java).getRunningServices(Int.MAX_VALUE)
            services.none { it.service.packageName == context.packageName &&
                it.service.className in setOf(ExportService::class.java.name, GalleryDeliveryService::class.java.name) }
        }
        ledger.put("galleryPublishedOnlyVerifiedCopy", true).put("galleryUri", uri.toString())
            .put("galleryOperationId", record.operationId).put("galleryMimeType", receipt.mimeType)
            .put("sameJobSaveReusedExistingUri", true).put("ownedPublishedRowCount", 1)
            .put("recreationRetainedSavedCopy", true).put("allWorkerOwnershipReleased", true)
            .put("outputSha256", receipt.sha256).put("decodedVideoFrames", 6)
            .put("decodedAudioFrames", decoded.audioCoveredFrames).put("originalSourceAndExportUnchanged", true)
            .put("actualProcessKillRecoveryUnverified", true).put("workflowPassed", true)
    }

    @Test fun manualCueSplitAtGraphemeAndExplicitTimeThenTouchingMergeRetainExactHistory() {
        ledger.put("qualificationScope", "Seeded short retimed project and one manual combining-text cue; actual " +
            "caret/time Split, native reviewed Apply, touching newline Merge, recreation and exact full-graph history.")
        val source = fixtureVideo
        val clips = listOf(
            SequenceClip(id(), source.id, 0, 100_000, 0),
            SequenceClip(id(), source.id, 200_000, 300_000, 100_000, speed = ClipSpeed.HALF),
            SequenceClip(id(), source.id, 500_000, 600_000, 300_000),
        )
        val cue = CaptionCue(id(), "e\u0301B", 100_000, 300_000)
        val track = CaptionTrack(id(), listOf(cue))
        project = EditProject(id(), "Manual cue operations acceptance", EditSequence(id(), listOf(source), clips,
            CanvasVisual(), captionTrack = track))
        seedMetadataProject()
        val before = store.selectClip(project.id, saved().revision, id(), clips[1].id)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        awaitFrame()
        click(R.id.segment_manual_captions)
        awaitEnabled(R.id.caption_text)
        input(R.id.caption_time_input, "200000")
        onScreen { it.findViewById<EditText>(R.id.caption_text).setSelection(2) }
        awaitEnabled(R.id.caption_split_at_time)
        click(R.id.caption_split_at_time)
        assertEquals("Staged manual cue operations must not silently save.", before, saved())
        awaitEnabled(R.id.caption_review)
        click(R.id.caption_review)
        awaitEnabled(R.id.caption_apply)
        click(R.id.caption_apply)
        await("Manual caret/time Split did not durably save two cues.") {
            saved().project.sequence.captionTrack?.cues?.size == 2
        }
        val split = saved()
        val splitTrack = requireNotNull(split.project.sequence.captionTrack)
        val rightId = splitTrack.cues[1].id
        assertEquals(track.id, splitTrack.id)
        assertEquals(cue.id, splitTrack.cues[0].id)
        assertNotEquals(cue.id, rightId)
        assertEquals(listOf("e\u0301", "B"), splitTrack.cues.map { it.text })
        assertEquals(listOf(100_000L, 200_000L), splitTrack.cues.map { it.startUs })
        assertEquals(listOf(200_000L, 300_000L), splitTrack.cues.map { it.endUs })
        assertEquals(track.style, splitTrack.style)
        assertEquals(before.project.sequence.clips, split.project.sequence.clips)
        assertEquals(before.selectedClipId, split.selectedClipId)
        scenario!!.recreate()
        awaitEnabled(R.id.caption_undo)
        assertEquals(split, saved())
        click(R.id.caption_undo)
        await("Split Undo did not restore the exact original cue Unicode and graph.") { saved().project == before.project }
        awaitEnabled(R.id.caption_redo)
        click(R.id.caption_redo)
        await("Split Redo changed the allocated right cue identity.") { saved().project == split.project }
        awaitEnabled(R.id.caption_text)
        onScreen {
            (it.findViewById<ViewGroup>(R.id.caption_cue_list).getChildAt(0) as Button).performClick()
        }
        awaitEnabled(R.id.caption_merge_next)
        click(R.id.caption_merge_next)
        assertEquals(split.project, saved().project)
        awaitEnabled(R.id.caption_review)
        click(R.id.caption_review)
        awaitEnabled(R.id.caption_apply)
        click(R.id.caption_apply)
        await("Touching-cue newline Merge did not durably save.") {
            saved().project.sequence.captionTrack?.cues?.singleOrNull()?.text == "e\u0301\nB"
        }
        val merged = saved()
        val mergedTrack = requireNotNull(merged.project.sequence.captionTrack)
        assertEquals(track.id, mergedTrack.id)
        assertEquals(cue.copy(text = "e\u0301\nB"), mergedTrack.cues.single())
        assertEquals(track.style, mergedTrack.style)
        assertEquals(before.project.sequence.clips, merged.project.sequence.clips)
        assertEquals(before.selectedClipId, merged.selectedClipId)
        awaitEnabled(R.id.caption_undo)
        click(R.id.caption_undo)
        await("Merge Undo did not restore exact split cues and their IDs.") { saved().project == split.project }
        awaitEnabled(R.id.caption_redo)
        click(R.id.caption_redo)
        await("Merge Redo changed manual text, explicit interval or other graph content.") { saved().project == merged.project }
        scenario!!.recreate()
        awaitEnabled(R.id.caption_text)
        assertEquals(merged.project, saved().project)
        assertEquals(sourceHash, SequenceRenderFixtures.hash(context, Uri.parse(source.uri)))
        ledger.put("actualExplicitTimeAndGraphemeCaret", true).put("splitProjectUs", 200_000)
            .put("stableLeftCueId", cue.id).put("stableSplitRightCueId", rightId)
            .put("mergedTextIsExplicitNewline", true).put("exactUnicodeGraphHistoryAndRecreation", true)
            .put("sourceHashUnchanged", true).put("workflowPassed", true)
    }

    @Test fun srtImportRequiresReplacementReviewAndSidecarServiceRoundsWithoutMutatingProject() {
        ledger.put("qualificationScope", "Seeded retimed project with saved styled caption; actual request-bound SRT " +
            "import/replacement/recovery, native Apply/Undo/Redo and separate durable SRT sidecar bytes with rounding.")
        val source = fixtureVideo
        val clips = listOf(
            SequenceClip(id(), source.id, 0, 100_000, 0),
            SequenceClip(id(), source.id, 200_000, 300_000, 100_000, speed = ClipSpeed.HALF),
            SequenceClip(id(), source.id, 500_000, 600_000, 300_000),
        )
        val originalTrack = CaptionTrack(id(), listOf(CaptionCue(id(), "Original", 0, 100_000)),
            CaptionStyle(bold = true, rgb = 0xffc93c))
        project = EditProject(id(), "Subtitle exchange acceptance", EditSequence(id(), listOf(source), clips,
            CanvasVisual(), captionTrack = originalTrack))
        seedMetadataProject()
        val before = store.selectClip(project.id, saved().revision, id(), clips[1].id)
        val subtitleText = "1\n00:00:00,100 --> 00:00:00,200\nH\u0301H\n\n" +
            "2\n00:00:00,300 --> 00:00:00,400\nMM\n\n"
        val sourceFile = File(context.cacheDir, "caption-import-${id()}.srt").also(ownedFiles::add)
        sourceFile.writeText("\uFEFF$subtitleText", Charsets.UTF_8)
        val originalSubtitleHash = MusicAcceptanceLedger.hash(sourceFile)
        val subtitleUri = Uri.parse("content://org.libreframe.app.test.media/caption-input.srt")
        check(store.sourceUsage(subtitleUri.toString()) == SourceUsage.UNUSED)
        ParcelFileDescriptor.open(sourceFile, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
            val result = context.contentResolver.call(Uri.parse("content://org.libreframe.app.test.media"),
                "publishCorpus", subtitleUri.lastPathSegment, Bundle().apply { putParcelable("source", descriptor) })
            check(result?.getBoolean("published") == true)
        }
        freshReadOffer(subtitleUri)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        awaitFrame()
        click(R.id.segment_manual_captions)
        awaitEnabled(R.id.caption_import_srt)
        pickerResult(Picker.SUBTITLE_IMPORT, "application/x-subrip", subtitleUri, MediaFixtures.flags) {
            click(R.id.caption_import_srt)
        }
        awaitEnabled(R.id.caption_import_review)
        val pending = requireNotNull(journal.load().pendingSubtitleImport)
        assertTrue(pending.result!!.canImport)
        assertEquals(2, pending.result.cues.size)
        assertFalse(pending.reviewConfirmed)
        assertEquals(SourceUsage.USED, store.sourceUsage(subtitleUri.toString()))
        assertEquals(before, saved())
        scenario!!.recreate()
        awaitEnabled(R.id.caption_import_review)
        assertEquals(pending, journal.load().pendingSubtitleImport)
        click(R.id.caption_import_review)
        await("The explicit replacement caption review was not shown.") {
            dialogButton("Review replacement captions") != null
        }
        assertEquals(before, saved())
        instrumentation.runOnMainSync { requireNotNull(dialogButton("Review replacement captions")).performClick() }
        awaitEnabled(R.id.caption_apply)
        click(R.id.caption_apply)
        await("SRT replacement did not atomically save two cues and acknowledge its pending URI.") {
            saved().project.sequence.captionTrack?.cues?.size == 2 && journal.load().pendingSubtitleImport == null
        }
        val imported = saved()
        val importedTrack = requireNotNull(imported.project.sequence.captionTrack)
        assertEquals(originalTrack.id, importedTrack.id)
        assertEquals(originalTrack.style, importedTrack.style)
        assertEquals(listOf("H\u0301H", "MM"), importedTrack.cues.map { it.text })
        assertEquals(listOf(100_000L, 300_000L), importedTrack.cues.map { it.startUs })
        assertEquals(before.project.sequence.clips, imported.project.sequence.clips)
        assertEquals(before.selectedClipId, imported.selectedClipId)
        click(R.id.caption_back)
        awaitFrame()
        click(R.id.segment_undo)
        await("Subtitle import Undo lost the original caption style, IDs or complete graph.") {
            saved().project == before.project && saved().selectedClipId == before.selectedClipId
        }
        awaitFrame()
        click(R.id.segment_redo)
        await("Subtitle import Redo changed request-bound cue identities or Unicode.") {
            saved().project == imported.project && saved().selectedClipId == imported.selectedClipId
        }
        awaitFrame()
        click(R.id.segment_manual_captions)
        awaitEnabled(R.id.caption_text)
        onScreen {
            val rows = it.findViewById<ViewGroup>(R.id.caption_cue_list)
            (rows.getChildAt(0) as Button).performClick()
        }
        expandCaptionTimes()
        inputs(linkedMapOf(R.id.caption_start_input to "100500", R.id.caption_end_input to "200500"))
        awaitEnabled(R.id.caption_review)
        click(R.id.caption_review)
        awaitEnabled(R.id.caption_apply)
        click(R.id.caption_apply)
        await("Exact microsecond project times were not saved before sidecar rounding.") {
            saved().project.sequence.captionTrack?.cues?.first()?.startUs == 100_500L
        }
        val exact = saved()
        prepareDestination("srt")
        awaitEnabled(R.id.caption_export_srt)
        click(R.id.caption_export_srt)
        await("Separate subtitle-file review was not shown.") { dialogButton("Choose separate subtitle file") != null }
        val approval = requireNotNull(journal.load().subtitleApproval)
        assertEquals(exact.project, approval.project)
        assertEquals(SubtitleFormat.SRT, approval.format)
        assertEquals(1, approval.serialization.roundedCueCount)
        assertEquals(500L, approval.serialization.maxRoundingUs)
        assertTrue(approval.serialization.styleLossText.contains("text and times only"))
        assertNull(journal.load().renderApproval); assertNull(journal.load().exportApproval)
        assertEquals(exact, saved())
        pickerResult(Picker.SUBTITLE_EXPORT, "application/x-subrip", requireNotNull(destination), outputFlags) {
            instrumentation.runOnMainSync { requireNotNull(dialogButton("Choose separate subtitle file")).performClick() }
        }
        await("No durable separate-subtitle job was queued.") { jobs.record.value?.destination == destination.toString() }
        scenario!!.moveToState(Lifecycle.State.CREATED)
        await("The service-owned subtitle sidecar did not finish.") { !jobs.isBusy }
        val record = requireNotNull(jobs.record.value)
        assertEquals(record.message, ExportJobState.COMPLETE, record.state)
        assertEquals(ExportMode.SIDECAR, record.approval.mode)
        assertEquals(approval.project, record.approval.project)
        assertNull(record.workspace)
        val bytes = requireNotNull(context.contentResolver.openInputStream(requireNotNull(destination))).use { it.readBytes() }
        assertArrayEquals(approval.text.toByteArray(Charsets.UTF_8), bytes)
        assertEquals(approval.sha256, subtitleSha256(bytes))
        val text = bytes.toString(Charsets.UTF_8)
        assertFalse(text.startsWith("WEBVTT"))
        assertTrue(text.contains("00:00:00,101 --> 00:00:00,201\nH\u0301H"))
        assertTrue(text.contains("00:00:00,300 --> 00:00:00,400\nMM"))
        assertEquals(exact, saved())
        assertEquals(100_500L, saved().project.sequence.captionTrack!!.cues.first().startUs)
        assertEquals(200_500L, saved().project.sequence.captionTrack!!.cues.first().endUs)
        assertEquals(sourceHash, SequenceRenderFixtures.hash(context, Uri.parse(source.uri)))
        freshReadOffer(subtitleUri)
        assertEquals(originalSubtitleHash, SequenceRenderFixtures.hash(context, subtitleUri))
        ledger.put("actualSrtPickerAndReplacementReview", true).put("serviceOwnedSidecar", true)
            .put("sidecarSha256", approval.sha256).put("maxRoundingUs", 500)
            .put("projectTimesAndStyleUnchangedByExport", true).put("sourceAndSubtitleHashesUnchanged", true)
            .put("workflowPassed", true)
    }

    @Test fun manualCaptionCuesRetainUnicodeAndRawTimingThenBurnInOnlyTheirProjectIntervals() {
        ledger.put("qualificationScope", "Seeded short retimed picture/PNG/title project; actual manual two-cue " +
            "authoring, invalid raw/Unicode recreation, atomic Undo/Redo and independently decoded service cue intervals.")
        val sourceFile = File(context.cacheDir, "caption-source-${id()}.mp4").also(ownedFiles::add)
        VisualRenderFixtures.write(sourceFile)
        val sourceUri = Uri.parse("content://org.libreframe.app.test.media/render-picture.mp4")
        val graphicUri = Uri.parse("content://org.libreframe.app.test.media/render-graphic-1.png")
        listOf(sourceUri, graphicUri).forEach { check(store.sourceUsage(it.toString()) == SourceUsage.UNUSED) }
        ParcelFileDescriptor.open(sourceFile, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
            val result = context.contentResolver.call(Uri.parse("content://org.libreframe.app.test.media"),
                "publishCorpus", sourceUri.lastPathSegment, Bundle().apply { putParcelable("source", descriptor) })
            check(result?.getBoolean("published") == true)
        }
        freshReadOffer(sourceUri)
        MediaAccess(context).acquireRead(sourceUri, MediaFixtures.flags)
        GraphicRenderFixtures.publish(context, 1)
        freshReadOffer(graphicUri)
        MediaAccess(context).acquireRead(graphicUri, MediaFixtures.flags)
        val probe = GraphicAssetProbe(context).probe(graphicUri)
        val asset = GraphicAsset(id(), probe.uri, probe.displayName, probe.width, probe.height,
            probe.encodedBytes, probe.sha256, rightsConfirmed = true)
        val source = ProjectSource(id(), sourceUri.toString(), "render-picture.mp4", 1_000_000)
        val clips = listOf(
            SequenceClip(id(), source.id, 0, 100_000, 0),
            SequenceClip(id(), source.id, 200_000, 300_000, 100_000, speed = ClipSpeed.HALF),
            SequenceClip(id(), source.id, 500_000, 600_000, 300_000),
        )
        val title = StaticTitle(id(), "Title", 0, 400_000, box = TitleBox(.75, .02, .2, .12))
        val graphic = GraphicOverlay(id(), asset.id, 0, 400_000, centerX = .9, centerY = .85, sizeFraction = .06)
        project = EditProject(id(), "Manual captions acceptance", EditSequence(id(), listOf(source), clips,
            CanvasVisual(), title, graphicAssets = listOf(asset), graphicOverlays = listOf(graphic)))
        sourceHash = SequenceRenderFixtures.hash(context, sourceUri)
        seedMetadataProject()
        val before = store.selectClip(project.id, saved().revision, id(), clips[1].id)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        awaitFrame()
        click(R.id.segment_manual_captions)
        awaitEnabled(R.id.caption_add)
        click(R.id.caption_add)
        awaitEnabled(R.id.caption_text)
        input(R.id.caption_text, "H\u0301H")
        expandCaptionTimes()
        inputs(linkedMapOf(R.id.caption_start_input to "100000", R.id.caption_end_input to "200000"))
        awaitEnabled(R.id.caption_review)
        click(R.id.caption_review)
        awaitEnabled(R.id.caption_apply)
        click(R.id.caption_apply)
        await("The first manual cue was not durably accepted.") {
            saved().project.sequence.captionTrack?.cues?.size == 1
        }
        val oneCue = saved()
        awaitEnabled(R.id.caption_add)
        click(R.id.caption_add)
        awaitEnabled(R.id.caption_text)
        input(R.id.caption_text, "MM")
        expandCaptionTimes()
        inputs(linkedMapOf(R.id.caption_start_input to "300000", R.id.caption_end_input to "-"))
        scenario!!.recreate()
        await("Manual caption raw timing and exact cue text did not survive recreation.") {
            onScreen {
                it.findViewById<EditText>(R.id.caption_end_input)?.text.toString() == "-" &&
                    it.findViewById<EditText>(R.id.caption_text)?.text.toString() == "MM"
            }
        }
        assertEquals(oneCue, saved())
        awaitEnabled(R.id.caption_end_input)
        input(R.id.caption_end_input, "400000")
        awaitEnabled(R.id.caption_review)
        click(R.id.caption_review)
        awaitEnabled(R.id.caption_apply)
        click(R.id.caption_apply)
        await("The second manually timed cue was not durably accepted.") {
            saved().project.sequence.captionTrack?.cues?.size == 2
        }
        val accepted = saved()
        val track = requireNotNull(accepted.project.sequence.captionTrack)
        assertEquals(listOf("H\u0301H", "MM"), track.cues.map { it.text })
        assertEquals(listOf(100_000L, 300_000L), track.cues.map { it.startUs })
        assertEquals(listOf(200_000L, 400_000L), track.cues.map { it.endUs })
        assertEquals(before.selectedClipId, accepted.selectedClipId)
        assertEquals(before.project, accepted.project.copy(sequence = EditSequence(
            accepted.project.sequence.id, accepted.project.sequence.sources, accepted.project.sequence.clips,
            accepted.project.sequence.canvas, accepted.project.sequence.staticTitle, accepted.project.sequence.musicTrack,
            accepted.project.sequence.graphicAssets, accepted.project.sequence.graphicOverlays)))
        click(R.id.caption_back)
        awaitFrame()
        click(R.id.segment_undo)
        await("Caption Undo did not restore the exact previous ledger and graph.") {
            saved().project == oneCue.project && saved().selectedClipId == oneCue.selectedClipId
        }
        awaitFrame()
        click(R.id.segment_redo)
        await("Caption Redo changed stable cue IDs, Unicode text or the reviewed graph.") {
            saved().project == accepted.project && saved().selectedClipId == accepted.selectedClipId
        }
        awaitFrame()
        val glyphPoints = track.cues.map { cue ->
            StaticTitleLayout.rasterize(cue.asTitle(track.style), CanvasVisual()).use { raster ->
                var found: Pair<Int, Int>? = null
                loop@ for (y in 506 until 646) for (x in 400 until 880) {
                    if ((-1..1).all { dy -> (-1..1).all { dx ->
                            raster.bitmap.getPixel(x + dx, y + dy) ushr 24 == 255
                        } }) { found = x to y; break@loop }
                }
                requireNotNull(found) { "A caption fixture needs an interior opaque glyph." }
            }
        }
        prepareDestination()
        awaitFrame()
        click(R.id.segment_export)
        await("Caption-aware complete render review did not appear.") { dialogButton("Confirm and choose destination") != null }
        assertEquals(accepted.project, requireNotNull(journal.load().renderApproval).project)
        pickerResult(Picker.EXPORT, "video/mp4", requireNotNull(destination), outputFlags) {
            instrumentation.runOnMainSync { requireNotNull(dialogButton("Confirm and choose destination")).performClick() }
        }
        await("No manual-caption service job was queued.") { jobs.record.value?.destination == destination.toString() }
        scenario!!.moveToState(Lifecycle.State.CREATED)
        await("Manual-caption background service export did not finish.") { !jobs.isBusy }
        val record = requireNotNull(jobs.record.value)
        assertEquals(record.message, ExportJobState.COMPLETE, record.state)
        assertEquals(accepted.project, record.approval.project)
        val output = File(context.cacheDir, "caption-output-${id()}.mp4").also(ownedFiles::add)
        context.contentResolver.openInputStream(requireNotNull(destination)).use { input ->
            requireNotNull(input).use { stream -> output.outputStream().use(stream::copyTo) }
        }
        val reference = VisualRenderFixtures.decode(sourceFile, 320, 180, 30)
        val decoded = VisualRenderFixtures.decode(output, 1280, 720, 12)
        try {
            decoded.forEachIndexed { index, bitmap ->
                val active = when (index) { in 3..5 -> 0; in 9..11 -> 1; else -> null }
                if (active != null) {
                    val point = glyphPoints[active]
                    VisualRenderFixtures.assertRgb(0xffffffff.toInt(), bitmap.getPixel(point.first, point.second),
                        "manual caption $active visible at frame $index")
                } else for (point in glyphPoints) {
                    VisualRenderFixtures.assertRgb(reference[0].getPixel(point.first / 4, point.second / 4),
                        bitmap.getPixel(point.first, point.second), "no caption outside cue intervals at frame $index")
                }
            }
        } finally { reference.forEach(Bitmap::recycle); decoded.forEach(Bitmap::recycle) }
        assertEquals(sourceHash, SequenceRenderFixtures.hash(context, sourceUri))
        assertEquals(probe.sha256, GraphicAssetProbe(context).probe(graphicUri).sha256)
        ledger.put("decodedVideoFrames", 12).put("firstCueFrames", JSONArray(listOf(3, 4, 5)))
            .put("secondCueFrames", JSONArray(listOf(9, 10, 11))).put("exactCombiningTextRetained", true)
            .put("manualTimingOnly", true).put("sourceAndPngHashesUnchanged", true).put("workflowPassed", true)
    }

    private fun expandCaptionTimes() {
        if (!onScreen { it.findViewById<View>(R.id.caption_end_input).isShown }) click(R.id.editor_title_exact)
    }

    @Test fun graphicalTimelineTouchAndAnchoredZoomKeepRedoAndShowTheExactRequestedNativeFrame() {
        ledger.put("qualificationScope", "Seeded short retimed three-clip project with retained redo; real graphical " +
            "timeline touch/zoom/recreation, durable navigation-only selection and independent native barcode.")
        val source = fixtureVideo
        val clips = listOf(
            SequenceClip(id(), source.id, 0, 100_000, 0),
            SequenceClip(id(), source.id, 200_000, 300_000, 100_000, speed = ClipSpeed.HALF),
            SequenceClip(id(), source.id, 500_000, 600_000, 300_000),
        )
        project = EditProject(id(), "Timeline navigation acceptance",
            EditSequence(id(), listOf(source), clips, CanvasVisual()))
        seedMetadataProject()
        val edited = store.commit(project.id, saved().revision, id(),
            EditAction.SetAudio(AudioChange(mapOf(clips[0].id to ClipAudio(false, -6000)))))
        val undone = store.commit(project.id, edited.revision, id(), EditAction.Undo)
        val before = store.selectClip(project.id, undone.revision, id(), clips[1].id)
        assertEquals(0, before.cursor); assertEquals(1, before.history.size)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        awaitFrame()
        awaitEnabled(R.id.segment_timeline)
        onScreen {
            val timeline = it.findViewById<View>(R.id.segment_timeline)
            timeline.requestRectangleOnScreen(android.graphics.Rect(0, 0, timeline.width, timeline.height))
        }
        instrumentation.waitForIdleSync()
        onScreen {
            val timeline = it.findViewById<ProjectTimelineView>(R.id.segment_timeline)
            val x = timeline.xForFrame(9)
            val y = timeline.scrubY
            val down = SystemClock.uptimeMillis()
            for ((action, elapsed) in listOf(MotionEvent.ACTION_DOWN to 0L,
                MotionEvent.ACTION_MOVE to 50L, MotionEvent.ACTION_UP to 100L)) {
                val event = MotionEvent.obtain(down, down + elapsed, action, x, y, 0)
                try { timeline.dispatchTouchEvent(event) } finally { event.recycle() }
            }
        }
        await("Timeline touch did not present the requested native project frame and durable clip selection.") {
            presentation()?.let {
                it.frameIndex == 9 && it.projectTimeUs == 300_000L && it.sourceTimeUs == 500_000L &&
                    it.clipId == clips[2].id && it.projectRevision == saved().revision
            } == true && saved().selectedClipId == clips[2].id
        }
        val navigated = saved()
        assertEquals(before.project, navigated.project)
        assertEquals(before.history, navigated.history)
        assertEquals(before.cursor, navigated.cursor)
        assertEquals(before.project.updatedAtEpochMillis, navigated.project.updatedAtEpochMillis)
        assertTrue(navigated.revision > before.revision)
        onScreen {
            val bitmap = (it.findViewById<SelectedSegmentEditorView>(R.id.segment_editor).image.drawable as BitmapDrawable).bitmap
            var bits = 0
            for (bit in 0 until 10) if ((bitmap.getPixel(178 + bit * 100, 312) shr 16 and 255) > 120) {
                bits = bits or (1 shl bit)
            }
            assertEquals("Native bitmap source identity must match the request, not just its receipt.", 1, bits ushr 8)
            assertEquals("Native bitmap must independently identify original source frame15.", 15, bits and 255)
        }
        click(R.id.segment_timeline_zoom_in)
        assertEquals("Zoom must not persist another model/navigation edit.", navigated, saved())
        assertEquals(9, presentation()!!.frameIndex)
        click(R.id.segment_timeline_zoom_out)
        assertEquals(navigated, saved())
        assertEquals(9, presentation()!!.frameIndex)
        scenario!!.recreate()
        await("Timeline recreation did not retain the exact presented project frame.") {
            presentation()?.let { it.frameIndex == 9 && it.sourceTimeUs == 500_000L } == true
        }
        assertEquals(navigated, saved())
        assertEquals(sourceHash, SequenceRenderFixtures.hash(context, Uri.parse(source.uri)))
        ledger.put("actualTimelineGesture", true).put("presentedProjectFrame", 9).put("presentedProjectUs", 300_000)
            .put("independentlyReadSourceFrame", 15).put("presentedSourceUs", 500_000)
            .put("redoAndHistoryAndContentUnchanged", true).put("zoomAndRecreationPreserveFrame", true)
            .put("sourceHashUnchanged", true).put("workflowPassed", true)
    }

    @Test fun selectedMergeNextPreservesExactSourceClockAndExportsCompatibleOriginalRanges() {
        ledger.put("qualificationScope", "Seeded same-source contiguous NORMAL clips; actual reviewed Merge next, " +
            "recreation/Undo/Redo and independently decoded full-graph service output. No compressed joining or retimed merge.")
        val source = fixtureVideo
        val graphicUri = Uri.parse("content://org.libreframe.app.test.media/render-graphic-1.png")
        check(store.sourceUsage(graphicUri.toString()) == SourceUsage.UNUSED)
        GraphicRenderFixtures.publish(context, 1)
        freshReadOffer(graphicUri)
        MediaAccess(context).acquireRead(graphicUri, MediaFixtures.flags)
        val probe = GraphicAssetProbe(context).probe(graphicUri)
        val asset = GraphicAsset(id(), probe.uri, probe.displayName, probe.width, probe.height,
            probe.encodedBytes, probe.sha256, rightsConfirmed = true)
        val clips = listOf(
            SequenceClip(id(), source.id, 0, 100_000, 0),
            SequenceClip(id(), source.id, 100_000, 200_000, 100_000),
            SequenceClip(id(), source.id, 500_000, 600_000, 200_000),
        )
        val title = StaticTitle(id(), "Fixed", 0, 100_000, box = TitleBox(.05, .75, .3, .15))
        val graphic = GraphicOverlay(id(), asset.id, 0, 300_000, centerX = .9, centerY = .85, sizeFraction = .06)
        project = EditProject(id(), "Reviewed merge acceptance", EditSequence(id(), listOf(source), clips,
            CanvasVisual(), title, graphicAssets = listOf(asset), graphicOverlays = listOf(graphic)))
        seedMetadataProject()
        val before = saved()
        assertEquals(clips[0].id, before.selectedClipId)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        awaitFrame()
        click(R.id.segment_merge_next)
        awaitEnabled(R.id.selected_merge_review)
        scenario!!.recreate()
        awaitEnabled(R.id.selected_merge_review)
        click(R.id.selected_merge_review)
        awaitEnabled(R.id.selected_merge_apply)
        assertEquals(before, saved())
        click(R.id.selected_merge_apply)
        await("Compatible merge was not durably acknowledged.") { saved().project.sequence.clips.size == 2 }
        val accepted = saved()
        val expected = before.project.copy(sequence = EditSequence(before.project.sequence.id,
            before.project.sources, listOf(clips[0].copy(sourceEndUs = 200_000), clips[2]),
            CanvasVisual(), title, graphicAssets = listOf(asset), graphicOverlays = listOf(graphic)))
        assertEquals(expected, accepted.project)
        assertEquals(clips[0].id, accepted.selectedClipId)
        assertEquals(before.project.outputDurationUs, accepted.project.outputDurationUs)
        scenario!!.recreate()
        awaitEnabled(R.id.selected_merge_back)
        assertEquals(accepted, saved())
        click(R.id.selected_merge_back)
        awaitFrame()
        click(R.id.segment_undo)
        await("Merge Undo did not restore exact source intervals/settings/selection.") {
            saved().project == before.project && saved().selectedClipId == before.selectedClipId
        }
        awaitFrame()
        click(R.id.segment_redo)
        await("Merge Redo changed the reviewed candidate.") { saved().project == expected }
        awaitFrame()
        prepareDestination()
        awaitFrame()
        click(R.id.segment_export)
        await("Merged project export review did not appear.") { dialogButton("Confirm and choose destination") != null }
        assertEquals(expected, requireNotNull(journal.load().renderApproval).project)
        pickerResult(Picker.EXPORT, "video/mp4", requireNotNull(destination), outputFlags) {
            instrumentation.runOnMainSync { requireNotNull(dialogButton("Confirm and choose destination")).performClick() }
        }
        await("No merged-sequence service job was queued.") { jobs.record.value?.destination == destination.toString() }
        scenario!!.moveToState(Lifecycle.State.CREATED)
        await("Merged-sequence background export did not finish.") { !jobs.isBusy }
        val record = requireNotNull(jobs.record.value)
        assertEquals(record.message, ExportJobState.COMPLETE, record.state)
        assertEquals(expected, record.approval.project)
        val expectedOrdinals = intArrayOf(0, 1, 2, 3, 4, 5, 15, 16, 17)
        val decoded = SequenceRenderOracle.decode(context, requireNotNull(destination), 1,
            assertFrames = { frames ->
                assertEquals(9, frames.size)
                frames.forEachIndexed { index, frame ->
                    assertEquals(1, frame.source); assertEquals(expectedOrdinals[index], frame.sourceFrame)
                    assertTrue(kotlin.math.abs(frame.timeUs - renderFrameTimeUs(index)) <= 1)
                }
            }, expectedDurationUs = 300_000, expectedFrameCount = 9, verifyPrimaryAudioMarkers = false)
        assertEquals(14_400L, requireNotNull(decoded.audioCoveredFrames).toLong())
        assertEquals(sourceHash, SequenceRenderFixtures.hash(context, Uri.parse(source.uri)))
        assertEquals(probe.sha256, GraphicAssetProbe(context).probe(graphicUri).sha256)
        ledger.put("decodedVideoFrames", 9).put("decodedAudioFrames", decoded.audioCoveredFrames)
            .put("reviewedSourceFrameOrdinals", JSONArray(expectedOrdinals.toList()))
            .put("acceptedProject", GraphicProjectJson.encodeObject(expected))
            .put("sourceAndPngHashesUnchanged", true).put("workflowPassed", true)
    }

    @Test fun appendSecondVideoUsesRequestBoundPickerAndExportsBothSourcesWithoutChangingExistingClips() {
        ledger.put("qualificationScope", "Seeded two-clip source A project; actual request-bound source-B append picker, " +
            "review/Apply/recreation/Undo/Redo and independently decoded two-source oriented service output.")
        val sourceAFile = File(context.cacheDir, "append-a-${id()}.mp4").also(ownedFiles::add)
        val sourceBFile = File(context.cacheDir, "append-b-${id()}.mp4").also(ownedFiles::add)
        VisualRenderFixtures.write(sourceAFile)
        VisualRenderFixtures.write(sourceBFile, rotation = 90)
        val uriA = Uri.parse("content://org.libreframe.app.test.media/render-picture.mp4")
        val uriB = Uri.parse("content://org.libreframe.app.test.media/render-b-r90.mp4")
        listOf(uriA, uriB).forEach { check(store.sourceUsage(it.toString()) == SourceUsage.UNUSED) }
        for ((file, uri) in listOf(sourceAFile to uriA, sourceBFile to uriB)) {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                val result = context.contentResolver.call(Uri.parse("content://org.libreframe.app.test.media"),
                    "publishCorpus", uri.lastPathSegment, Bundle().apply { putParcelable("source", descriptor) })
                check(result?.getBoolean("published") == true)
            }
        }
        freshReadOffer(uriA)
        MediaAccess(context).acquireRead(uriA, MediaFixtures.flags)
        val sourceA = ProjectSource(id(), uriA.toString(), "render-picture.mp4", 1_000_000)
        val clips = listOf(SequenceClip(id(), sourceA.id, 0, 100_000, 0),
            SequenceClip(id(), sourceA.id, 200_000, 300_000, 100_000))
        val title = StaticTitle(id(), "Keep", 0, 100_000, box = TitleBox(.75, .02, .2, .12))
        project = EditProject(id(), "Append video acceptance", EditSequence(id(), listOf(sourceA), clips, CanvasVisual(), title))
        sourceHash = SequenceRenderFixtures.hash(context, uriA)
        val sourceBHash = MusicAcceptanceLedger.hash(sourceBFile)
        seedMetadataProject()
        val before = store.selectClip(project.id, saved().revision, id(), clips[1].id)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        awaitFrame()
        freshReadOffer(uriB)
        awaitFrame()
        click(R.id.segment_append_video)
        awaitEnabled(R.id.selected_append_choose)
        pickerResult(Picker.APPEND_VIDEO, "video/*", uriB, MediaFixtures.flags) { click(R.id.selected_append_choose) }
        awaitEnabled(R.id.selected_append_review)
        scenario!!.recreate()
        awaitEnabled(R.id.selected_append_review)
        assertEquals(before, saved())
        click(R.id.selected_append_review)
        awaitEnabled(R.id.selected_append_apply)
        click(R.id.selected_append_apply)
        await("The second qualified video was not appended atomically.") { saved().project.sequence.clips.size == 3 }
        val accepted = saved()
        val appended = accepted.project.sequence.clips.last()
        assertEquals(before.project.sequence.clips, accepted.project.sequence.clips.take(2))
        assertEquals(before.project.sequence.staticTitle, accepted.project.sequence.staticTitle)
        assertEquals(before.project.sequence.canvas, accepted.project.sequence.canvas)
        assertEquals(appended.id, accepted.selectedClipId)
        assertTrue(clips.none { it.id == appended.id })
        assertEquals(200_000L, appended.projectStartUs)
        assertEquals(0L, appended.sourceStartUs); assertEquals(1_000_000L, appended.sourceEndUs)
        assertEquals(ClipSpeed.NORMAL, appended.speed)
        assertEquals(ClipVisual(), appended.visual); assertEquals(ClipAudio(), appended.audio)
        assertEquals(uriB.toString(), accepted.project.sources.single { it.id == appended.sourceId }.uri)
        assertEquals(2, accepted.project.videoSources.size)
        assertEquals(1_200_000L, accepted.project.outputDurationUs)
        scenario!!.recreate()
        awaitEnabled(R.id.selected_append_back)
        assertEquals(accepted, saved())
        click(R.id.selected_append_back)
        awaitFrame()
        click(R.id.segment_undo)
        await("Append Undo did not restore original graph/selection.") {
            saved().project == before.project && saved().selectedClipId == before.selectedClipId
        }
        awaitFrame()
        assertTrue("Undo history must retain the appended source grant.",
            MediaAccess(context).hasReadGrant(uriB))
        click(R.id.segment_redo)
        await("Append Redo changed source/clip identities or complete candidate.") { saved().project == accepted.project }
        awaitFrame()
        prepareDestination()
        awaitFrame()
        click(R.id.segment_export)
        await("Two-source append export review did not appear.") { dialogButton("Confirm and choose destination") != null }
        assertEquals(accepted.project, requireNotNull(journal.load().renderApproval).project)
        pickerResult(Picker.EXPORT, "video/mp4", requireNotNull(destination), outputFlags) {
            instrumentation.runOnMainSync { requireNotNull(dialogButton("Confirm and choose destination")).performClick() }
        }
        await("No two-source append service job was queued.") { jobs.record.value?.destination == destination.toString() }
        scenario!!.moveToState(Lifecycle.State.CREATED)
        await("Two-source append background export did not finish.") { !jobs.isBusy }
        val record = requireNotNull(jobs.record.value)
        assertEquals(record.message, ExportJobState.COMPLETE, record.state)
        assertEquals(accepted.project, record.approval.project)
        val output = File(context.cacheDir, "append-output-${id()}.mp4").also(ownedFiles::add)
        context.contentResolver.openInputStream(requireNotNull(destination)).use { input ->
            requireNotNull(input).use { stream -> output.outputStream().use(stream::copyTo) }
        }
        val reference = VisualRenderFixtures.decode(sourceAFile, 320, 180, 30)
        try {
            verifyAppendedVideoPixels(output, reference[0].getPixel(120, 135))
        } finally { reference.forEach(Bitmap::recycle) }
        assertEquals(sourceHash, SequenceRenderFixtures.hash(context, uriA))
        assertEquals(sourceBHash, SequenceRenderFixtures.hash(context, uriB))
        ledger.put("actualRequestBoundVideoPicker", true).put("decodedVideoFrames", 36)
            .put("appendSeamFrameIndex", 6).put("sourceBOrientationDegrees", 90)
            .put("acceptedProject", GraphicProjectJson.encodeObject(accepted.project))
            .put("sourceHashesUnchanged", true).put("workflowPassed", true)
    }

    private fun verifyAppendedVideoPixels(output: File, sourcePatch: Int) {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(output.path)
            val track = (0 until extractor.trackCount).single {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == "video/avc"
            }
            val format = extractor.getTrackFormat(track)
            assertEquals(1280, format.getInteger(MediaFormat.KEY_WIDTH))
            assertEquals(720, format.getInteger(MediaFormat.KEY_HEIGHT))
            assertEquals(1, format.getInteger(MediaFormat.KEY_COLOR_STANDARD))
            assertEquals(3, format.getInteger(MediaFormat.KEY_COLOR_TRANSFER))
            assertEquals(2, format.getInteger(MediaFormat.KEY_COLOR_RANGE))
            extractor.selectTrack(track)
            var ordinal = 0
            val count = decodeSamples(extractor, format) { codec, slot, info ->
                assertTrue(kotlin.math.abs(info.presentationTimeUs - renderFrameTimeUs(ordinal)) <= 1)
                requireNotNull(codec.getOutputImage(slot)).use { image ->
                    val crop = image.cropRect
                    assertEquals(1280, crop.width()); assertEquals(720, crop.height())
                    fun rgb(x: Int, y: Int): Int {
                        val sx = crop.left + x; val sy = crop.top + y
                        fun sample(plane: Int, px: Int, py: Int): Int {
                            val p = image.planes[plane]
                            return p.buffer.get(p.buffer.position() + py * p.rowStride + px * p.pixelStride).toInt() and 255
                        }
                        val yy = (sample(0, sx, sy) - 16) / 219.0
                        val cb = (sample(1, sx / 2, sy / 2) - 128) / 224.0
                        val cr = (sample(2, sx / 2, sy / 2) - 128) / 224.0
                        fun channel(value: Double) = StrictMath.round(value.coerceIn(0.0, 1.0) * 255).toInt()
                        return (0xff shl 24) or (channel(yy + 1.5748 * cr) shl 16) or
                            (channel(yy - .187324 * cb - .468124 * cr) shl 8) or channel(yy + 1.8556 * cb)
                    }
                    if (ordinal < 6) {
                        VisualRenderFixtures.assertRgb(sourcePatch, rgb(480, 540), "untouched source A frame $ordinal")
                    } else {
                        VisualRenderFixtures.assertRgb(sourcePatch, rgb(539, 270), "appended oriented source B frame $ordinal")
                        VisualRenderFixtures.assertRgb(0xff000000.toInt(), rgb(80, 360), "source B Fit bar frame $ordinal")
                    }
                }
                ordinal++
            }
            assertEquals(36, count); assertEquals(36, ordinal)
        } finally { extractor.release() }
    }

    @Test fun selectedSourceTrimUsesDragAndRawRecoveryThenExportsExactRippleWithFixedOverlays() {
        ledger.put("qualificationScope", "Seeded short retimed three-clip project; actual source-rail gesture, invalid " +
            "millisecond input recovery, reviewed selected trim/Undo/Redo and independently decoded service order.")
        val source = fixtureVideo
        val graphicUri = Uri.parse("content://org.libreframe.app.test.media/render-graphic-1.png")
        check(store.sourceUsage(graphicUri.toString()) == SourceUsage.UNUSED)
        GraphicRenderFixtures.publish(context, 1)
        freshReadOffer(graphicUri)
        MediaAccess(context).acquireRead(graphicUri, MediaFixtures.flags)
        val probe = GraphicAssetProbe(context).probe(graphicUri)
        val asset = GraphicAsset(id(), probe.uri, probe.displayName, probe.width, probe.height,
            probe.encodedBytes, probe.sha256, rightsConfirmed = true)
        val clips = listOf(
            SequenceClip(id(), source.id, 0, 100_000, 0),
            SequenceClip(id(), source.id, 200_000, 1_200_000, 100_000, speed = ClipSpeed.HALF),
            SequenceClip(id(), source.id, 500_000, 600_000, 2_100_000),
        )
        val title = StaticTitle(id(), "Fixed", 0, 100_000, box = TitleBox(.05, .75, .3, .15))
        val graphic = GraphicOverlay(id(), asset.id, 0, 300_000, centerX = .9, centerY = .85, sizeFraction = .06)
        project = EditProject(id(), "Reviewed source trim acceptance", EditSequence(id(), listOf(source), clips,
            CanvasVisual(), title, graphicAssets = listOf(asset), graphicOverlays = listOf(graphic)))
        seedMetadataProject()
        val before = store.selectClip(project.id, saved().revision, id(), clips[1].id)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        awaitFrame()
        click(R.id.segment_trim)
        awaitEnabled(R.id.trim_range)
        onScreen {
            val slider = it.findViewById<RangeSlider>(R.id.trim_range)
            slider.requestRectangleOnScreen(android.graphics.Rect(0, 0, slider.width, slider.height))
        }
        instrumentation.waitForIdleSync()
        onScreen {
            val slider = it.findViewById<RangeSlider>(R.id.trim_range)
            assertTrue(slider.width > 0 && slider.isEnabled)
            val oldStart = slider.values.first()
            val down = SystemClock.uptimeMillis()
            for ((action, x, elapsed) in listOf(
                Triple(MotionEvent.ACTION_DOWN, slider.width * .10f, 0L),
                Triple(MotionEvent.ACTION_MOVE, slider.width * .18f, 50L),
                Triple(MotionEvent.ACTION_UP, slider.width * .18f, 100L),
            )) {
                val event = MotionEvent.obtain(down, down + elapsed, action, x, slider.height / 2f, 0)
                try { slider.dispatchTouchEvent(event) } finally { event.recycle() }
            }
            assertNotEquals("The primary source trim handle must respond to a real drag.", oldStart, slider.values.first())
        }
        assertEquals("Dragging must not silently save an unreviewed full sequence.", before, saved())
        click(R.id.trim_exact_times_toggle)
        input(R.id.trim_start, "-")
        input(R.id.trim_end, "400")
        scenario!!.recreate()
        await("Invalid selected source time was not retained across recreation.") {
            onScreen { it.findViewById<EditText>(R.id.trim_start)?.text.toString() == "-" }
        }
        assertEquals(before, saved())
        awaitEnabled(R.id.trim_start)
        input(R.id.trim_start, "300")
        awaitEnabled(R.id.selected_trim_review)
        click(R.id.selected_trim_review)
        awaitEnabled(R.id.selected_trim_apply)
        click(R.id.selected_trim_apply)
        await("The selected source range was not durably trimmed.") {
            saved().project.sequence.clips[1].sourceStartUs == 300_000L &&
                saved().project.sequence.clips[1].sourceEndUs == 400_000L
        }
        val accepted = saved()
        val trimmed = listOf(clips[0], clips[1].copy(sourceStartUs = 300_000, sourceEndUs = 400_000),
            clips[2].copy(projectStartUs = 300_000))
        val expected = before.project.copy(sequence = EditSequence(before.project.sequence.id,
            before.project.sources, trimmed, CanvasVisual(), title,
            graphicAssets = listOf(asset), graphicOverlays = listOf(graphic)))
        assertEquals(expected, accepted.project)
        assertEquals(clips[1].id, accepted.selectedClipId)
        assertEquals(400_000L, accepted.project.outputDurationUs)
        scenario!!.recreate()
        awaitEnabled(R.id.selected_trim_back)
        assertEquals(accepted, saved())
        click(R.id.selected_trim_back)
        awaitFrame()
        click(R.id.segment_undo)
        await("Selected trim Undo did not restore exact source ranges, placement and settings.") {
            saved().project == before.project && saved().selectedClipId == before.selectedClipId
        }
        awaitFrame()
        click(R.id.segment_redo)
        await("Selected trim Redo changed the reviewed candidate.") { saved().project == expected }
        awaitFrame()
        prepareDestination()
        awaitFrame()
        click(R.id.segment_export)
        await("Selected trim export review did not appear.") { dialogButton("Confirm and choose destination") != null }
        assertEquals(expected, requireNotNull(journal.load().renderApproval).project)
        pickerResult(Picker.EXPORT, "video/mp4", requireNotNull(destination), outputFlags) {
            instrumentation.runOnMainSync { requireNotNull(dialogButton("Confirm and choose destination")).performClick() }
        }
        await("No selected trim service job was queued.") { jobs.record.value?.destination == destination.toString() }
        scenario!!.moveToState(Lifecycle.State.CREATED)
        await("Selected trim background export did not finish.") { !jobs.isBusy }
        val record = requireNotNull(jobs.record.value)
        assertEquals(record.message, ExportJobState.COMPLETE, record.state)
        assertEquals(expected, record.approval.project)
        val expectedOrdinals = intArrayOf(0, 1, 2, 9, 9, 10, 10, 11, 11, 15, 16, 17)
        val decoded = SequenceRenderOracle.decode(context, requireNotNull(destination), 1,
            assertFrames = { frames ->
                assertEquals(12, frames.size)
                frames.forEachIndexed { index, frame ->
                    assertEquals(1, frame.source); assertEquals(expectedOrdinals[index], frame.sourceFrame)
                    assertTrue(kotlin.math.abs(frame.timeUs - renderFrameTimeUs(index)) <= 1)
                }
            }, expectedDurationUs = 400_000, expectedFrameCount = 12, verifyPrimaryAudioMarkers = false)
        assertEquals(19_200L, requireNotNull(decoded.audioCoveredFrames).toLong())
        assertEquals(sourceHash, SequenceRenderFixtures.hash(context, Uri.parse(source.uri)))
        assertEquals(probe.sha256, GraphicAssetProbe(context).probe(graphicUri).sha256)
        ledger.put("decodedVideoFrames", 12).put("decodedAudioFrames", decoded.audioCoveredFrames)
            .put("reviewedSourceFrameOrdinals", JSONArray(expectedOrdinals.toList())).put("actualPrimaryDrag", true)
            .put("acceptedProject", GraphicProjectJson.encodeObject(expected))
            .put("sourceAndPngHashesUnchanged", true).put("workflowPassed", true)
    }

    @Test fun selectedDuplicateRetainsOneStableNewIdAndExportsCopiedRangeWithoutCopyingOverlays() {
        ledger.put("qualificationScope", "Seeded short retimed three-clip project; actual reviewed Duplicate with " +
            "stable new ID, raw transaction recreation, exact Undo/Redo and independently decoded service order.")
        val source = fixtureVideo
        val graphicUri = Uri.parse("content://org.libreframe.app.test.media/render-graphic-1.png")
        check(store.sourceUsage(graphicUri.toString()) == SourceUsage.UNUSED)
        GraphicRenderFixtures.publish(context, 1)
        freshReadOffer(graphicUri)
        MediaAccess(context).acquireRead(graphicUri, MediaFixtures.flags)
        val probe = GraphicAssetProbe(context).probe(graphicUri)
        val asset = GraphicAsset(id(), probe.uri, probe.displayName, probe.width, probe.height,
            probe.encodedBytes, probe.sha256, rightsConfirmed = true)
        val clips = listOf(
            SequenceClip(id(), source.id, 0, 100_000, 0),
            SequenceClip(id(), source.id, 200_000, 300_000, 100_000, speed = ClipSpeed.HALF),
            SequenceClip(id(), source.id, 500_000, 600_000, 300_000),
        )
        val title = StaticTitle(id(), "Fixed", 0, 100_000, box = TitleBox(.05, .75, .3, .15))
        val graphic = GraphicOverlay(id(), asset.id, 0, 400_000, centerX = .9, centerY = .85, sizeFraction = .06)
        project = EditProject(id(), "Reviewed duplicate acceptance", EditSequence(id(), listOf(source), clips,
            CanvasVisual(), title, graphicAssets = listOf(asset), graphicOverlays = listOf(graphic)))
        seedMetadataProject()
        val before = store.selectClip(project.id, saved().revision, id(), clips[1].id)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        awaitFrame()
        click(R.id.segment_duplicate)
        awaitEnabled(R.id.selected_duplicate_review)
        scenario!!.recreate()
        awaitEnabled(R.id.selected_duplicate_review)
        click(R.id.selected_duplicate_review)
        awaitEnabled(R.id.selected_duplicate_apply)
        assertEquals(before, saved())
        click(R.id.selected_duplicate_apply)
        await("Duplicate was not durably acknowledged.") { saved().project.sequence.clips.size == 4 }
        val accepted = saved()
        val duplicateId = requireNotNull(accepted.selectedClipId)
        assertTrue(clips.none { it.id == duplicateId })
        val copied = clips[1].copy(id = duplicateId, projectStartUs = 300_000)
        val duplicated = listOf(clips[0], clips[1], copied, clips[2].copy(projectStartUs = 500_000))
        val expected = before.project.copy(sequence = EditSequence(before.project.sequence.id,
            before.project.sources, duplicated, CanvasVisual(), title,
            graphicAssets = listOf(asset), graphicOverlays = listOf(graphic)))
        assertEquals(expected, accepted.project)
        assertEquals(600_000L, accepted.project.outputDurationUs)
        assertEquals(before.project.sources, accepted.project.sources)
        scenario!!.recreate()
        awaitEnabled(R.id.selected_duplicate_back)
        assertEquals(accepted, saved())
        click(R.id.selected_duplicate_back)
        awaitFrame()
        click(R.id.segment_undo)
        await("Duplicate Undo did not restore original selection and exact graph.") {
            saved().project == before.project && saved().selectedClipId == before.selectedClipId
        }
        awaitFrame()
        click(R.id.segment_redo)
        await("Duplicate Redo allocated a different ID or changed the reviewed graph.") {
            saved().project == expected && saved().selectedClipId == duplicateId
        }
        awaitFrame()
        prepareDestination()
        awaitFrame()
        click(R.id.segment_export)
        await("Duplicate sequence export review did not appear.") { dialogButton("Confirm and choose destination") != null }
        assertEquals(expected, requireNotNull(journal.load().renderApproval).project)
        pickerResult(Picker.EXPORT, "video/mp4", requireNotNull(destination), outputFlags) {
            instrumentation.runOnMainSync { requireNotNull(dialogButton("Confirm and choose destination")).performClick() }
        }
        await("No duplicate-sequence service job was queued.") { jobs.record.value?.destination == destination.toString() }
        scenario!!.moveToState(Lifecycle.State.CREATED)
        await("Duplicate-sequence background export did not finish.") { !jobs.isBusy }
        val record = requireNotNull(jobs.record.value)
        assertEquals(record.message, ExportJobState.COMPLETE, record.state)
        assertEquals(expected, record.approval.project)
        val expectedOrdinals = intArrayOf(0, 1, 2, 6, 6, 7, 7, 8, 8, 6, 6, 7, 7, 8, 8, 15, 16, 17)
        val decoded = SequenceRenderOracle.decode(context, requireNotNull(destination), 1,
            assertFrames = { frames ->
                assertEquals(18, frames.size)
                frames.forEachIndexed { index, frame ->
                    assertEquals(1, frame.source); assertEquals(expectedOrdinals[index], frame.sourceFrame)
                    assertTrue(kotlin.math.abs(frame.timeUs - renderFrameTimeUs(index)) <= 1)
                }
            }, expectedDurationUs = 600_000, expectedFrameCount = 18, verifyPrimaryAudioMarkers = false)
        assertEquals(28_800L, requireNotNull(decoded.audioCoveredFrames).toLong())
        assertEquals(sourceHash, SequenceRenderFixtures.hash(context, Uri.parse(source.uri)))
        assertEquals(probe.sha256, GraphicAssetProbe(context).probe(graphicUri).sha256)
        ledger.put("decodedVideoFrames", 18).put("decodedAudioFrames", decoded.audioCoveredFrames)
            .put("reviewedSourceFrameOrdinals", JSONArray(expectedOrdinals.toList())).put("duplicateClipId", duplicateId)
            .put("acceptedProject", GraphicProjectJson.encodeObject(expected))
            .put("sourceAndPngHashesUnchanged", true).put("workflowPassed", true)
    }

    @Test fun selectedMoveLaterPreservesSettingsAndExportsReviewedOrderWithFixedOverlays() {
        ledger.put("qualificationScope", "Seeded short retimed three-clip project; actual Move later candidate " +
            "review/Apply/recreation/Undo/Redo and independently decoded full-graph service order.")
        val source = fixtureVideo
        val graphicUri = Uri.parse("content://org.libreframe.app.test.media/render-graphic-1.png")
        check(store.sourceUsage(graphicUri.toString()) == SourceUsage.UNUSED)
        GraphicRenderFixtures.publish(context, 1)
        freshReadOffer(graphicUri)
        MediaAccess(context).acquireRead(graphicUri, MediaFixtures.flags)
        val probe = GraphicAssetProbe(context).probe(graphicUri)
        val asset = GraphicAsset(id(), probe.uri, probe.displayName, probe.width, probe.height,
            probe.encodedBytes, probe.sha256, rightsConfirmed = true)
        val clips = listOf(
            SequenceClip(id(), source.id, 0, 100_000, 0),
            SequenceClip(id(), source.id, 200_000, 300_000, 100_000, speed = ClipSpeed.HALF),
            SequenceClip(id(), source.id, 500_000, 600_000, 300_000),
        )
        val title = StaticTitle(id(), "Fixed", 0, 100_000, box = TitleBox(.05, .75, .3, .15))
        val graphic = GraphicOverlay(id(), asset.id, 0, 400_000, centerX = .9, centerY = .85, sizeFraction = .06)
        project = EditProject(id(), "Reviewed reorder acceptance", EditSequence(id(), listOf(source), clips,
            CanvasVisual(), title, graphicAssets = listOf(asset), graphicOverlays = listOf(graphic)))
        seedMetadataProject()
        val before = store.selectClip(project.id, saved().revision, id(), clips[1].id)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        awaitFrame()
        click(R.id.segment_move_later)
        awaitEnabled(R.id.selected_move_review)
        click(R.id.selected_move_review)
        awaitEnabled(R.id.selected_move_apply)
        assertEquals(before, saved())
        click(R.id.selected_move_apply)
        await("Move later was not durably acknowledged.") {
            saved().project.sequence.clips.map { it.id } == listOf(clips[0].id, clips[2].id, clips[1].id)
        }
        val accepted = saved()
        val reordered = listOf(clips[0], clips[2].copy(projectStartUs = 100_000), clips[1].copy(projectStartUs = 200_000))
        val expected = before.project.copy(sequence = EditSequence(before.project.sequence.id,
            before.project.sources, reordered, CanvasVisual(), title,
            graphicAssets = listOf(asset), graphicOverlays = listOf(graphic)))
        assertEquals(expected, accepted.project)
        assertEquals(clips[1].id, accepted.selectedClipId)
        assertEquals(before.project.outputDurationUs, accepted.project.outputDurationUs)
        scenario!!.recreate()
        awaitEnabled(R.id.selected_move_back)
        assertEquals(accepted, saved())
        click(R.id.selected_move_back)
        awaitFrame()
        click(R.id.segment_undo)
        await("Move Undo did not restore the exact original order/settings.") {
            saved().project == before.project && saved().selectedClipId == before.selectedClipId
        }
        awaitFrame()
        click(R.id.segment_redo)
        await("Move Redo did not restore the exact reviewed order/settings.") { saved().project == expected }
        awaitFrame()
        prepareDestination()
        awaitFrame()
        click(R.id.segment_export)
        await("Reordered sequence export review did not appear.") { dialogButton("Confirm and choose destination") != null }
        assertEquals(expected, requireNotNull(journal.load().renderApproval).project)
        pickerResult(Picker.EXPORT, "video/mp4", requireNotNull(destination), outputFlags) {
            instrumentation.runOnMainSync { requireNotNull(dialogButton("Confirm and choose destination")).performClick() }
        }
        await("No reordered-sequence service job was queued.") { jobs.record.value?.destination == destination.toString() }
        scenario!!.moveToState(Lifecycle.State.CREATED)
        await("Reordered-sequence background export did not finish.") { !jobs.isBusy }
        val record = requireNotNull(jobs.record.value)
        assertEquals(record.message, ExportJobState.COMPLETE, record.state)
        assertEquals(expected, record.approval.project)
        val expectedOrdinals = intArrayOf(0, 1, 2, 15, 16, 17, 6, 6, 7, 7, 8, 8)
        val decoded = SequenceRenderOracle.decode(context, requireNotNull(destination), 1,
            assertFrames = { frames ->
                assertEquals(12, frames.size)
                frames.forEachIndexed { index, frame ->
                    assertEquals(1, frame.source); assertEquals(expectedOrdinals[index], frame.sourceFrame)
                    assertTrue(kotlin.math.abs(frame.timeUs - renderFrameTimeUs(index)) <= 1)
                }
            }, expectedDurationUs = 400_000, expectedFrameCount = 12, verifyPrimaryAudioMarkers = false)
        assertEquals(19_200L, requireNotNull(decoded.audioCoveredFrames).toLong())
        assertEquals(sourceHash, SequenceRenderFixtures.hash(context, Uri.parse(source.uri)))
        assertEquals(probe.sha256, GraphicAssetProbe(context).probe(graphicUri).sha256)
        ledger.put("decodedVideoFrames", 12).put("decodedAudioFrames", decoded.audioCoveredFrames)
            .put("reviewedSourceFrameOrdinals", JSONArray(expectedOrdinals.toList()))
            .put("acceptedProject", GraphicProjectJson.encodeObject(expected))
            .put("sourceAndPngHashesUnchanged", true).put("workflowPassed", true)
    }

    @Test fun selectedDeleteCloseGapRetainsFixedOverlaysAndExportsExactSurvivorOrder() {
        ledger.put("qualificationScope", "Seeded short retimed three-clip project; actual Close gap review/native " +
            "Apply/recreate/Undo/Redo, legal fixed-clock PNG/title and independently decoded service survivor order.")
        val source = fixtureVideo
        val graphicUri = Uri.parse("content://org.libreframe.app.test.media/render-graphic-1.png")
        check(store.sourceUsage(graphicUri.toString()) == SourceUsage.UNUSED)
        GraphicRenderFixtures.publish(context, 1)
        freshReadOffer(graphicUri)
        MediaAccess(context).acquireRead(graphicUri, MediaFixtures.flags)
        val probe = GraphicAssetProbe(context).probe(graphicUri)
        val asset = GraphicAsset(id(), probe.uri, probe.displayName, probe.width, probe.height,
            probe.encodedBytes, probe.sha256, rightsConfirmed = true)
        val clips = listOf(
            SequenceClip(id(), source.id, 0, 100_000, 0),
            SequenceClip(id(), source.id, 200_000, 300_000, 100_000, speed = ClipSpeed.HALF),
            SequenceClip(id(), source.id, 500_000, 600_000, 300_000),
        )
        val title = StaticTitle(id(), "Keep", 0, 100_000, box = TitleBox(.05, .75, .3, .15))
        val graphic = GraphicOverlay(id(), asset.id, 0, 200_000, centerX = .9, centerY = .85, sizeFraction = .06)
        project = EditProject(id(), "Reviewed deletion acceptance", EditSequence(id(), listOf(source), clips,
            CanvasVisual(), title, graphicAssets = listOf(asset), graphicOverlays = listOf(graphic)))
        seedMetadataProject()
        val before = store.selectClip(project.id, saved().revision, id(), clips[1].id)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        awaitFrame()
        click(R.id.segment_delete)
        awaitEnabled(R.id.selected_delete_review)
        click(R.id.selected_delete_review)
        awaitEnabled(R.id.selected_delete_apply)
        assertEquals(before, saved())
        click(R.id.selected_delete_apply)
        await("Close gap deletion was not durably acknowledged.") { saved().project.sequence.clips.size == 2 }
        val accepted = saved()
        val survivors = listOf(clips[0], clips[2].copy(projectStartUs = 100_000))
        val expected = before.project.copy(sequence = EditSequence(before.project.sequence.id,
            before.project.sources, survivors, CanvasVisual(), title,
            graphicAssets = listOf(asset), graphicOverlays = listOf(graphic)))
        assertEquals(expected, accepted.project)
        assertEquals(clips[2].id, accepted.selectedClipId)
        assertEquals(200_000L, accepted.project.outputDurationUs)
        assertEquals(before.cursor + 1, accepted.cursor)
        scenario!!.recreate()
        awaitEnabled(R.id.selected_delete_back)
        assertEquals(accepted, saved())
        click(R.id.selected_delete_back)
        awaitFrame()
        click(R.id.segment_undo)
        await("Delete Undo did not restore exact graph and original selection.") {
            saved().project == before.project && saved().selectedClipId == before.selectedClipId
        }
        awaitFrame()
        click(R.id.segment_redo)
        await("Delete Redo did not restore the accepted graph and survivor selection.") {
            saved().project == expected && saved().selectedClipId == clips[2].id
        }
        awaitFrame()
        prepareDestination()
        awaitFrame()
        click(R.id.segment_export)
        await("Deletion survivor export review did not appear.") { dialogButton("Confirm and choose destination") != null }
        assertEquals(expected, requireNotNull(journal.load().renderApproval).project)
        pickerResult(Picker.EXPORT, "video/mp4", requireNotNull(destination), outputFlags) {
            instrumentation.runOnMainSync { requireNotNull(dialogButton("Confirm and choose destination")).performClick() }
        }
        await("No delete-survivor service job was queued.") { jobs.record.value?.destination == destination.toString() }
        scenario!!.moveToState(Lifecycle.State.CREATED)
        await("Delete-survivor background export did not finish.") { !jobs.isBusy }
        val record = requireNotNull(jobs.record.value)
        assertEquals(record.message, ExportJobState.COMPLETE, record.state)
        assertEquals(expected, record.approval.project)
        val decoded = SequenceRenderOracle.decode(context, requireNotNull(destination), 1,
            assertFrames = { frames ->
                assertEquals(6, frames.size)
                frames.forEachIndexed { index, frame ->
                    assertEquals(1, frame.source)
                    assertEquals(intArrayOf(0, 1, 2, 15, 16, 17)[index], frame.sourceFrame)
                    assertTrue(kotlin.math.abs(frame.timeUs - renderFrameTimeUs(index)) <= 1)
                }
            }, expectedDurationUs = 200_000, expectedFrameCount = 6, verifyPrimaryAudioMarkers = false)
        assertEquals(9600L, requireNotNull(decoded.audioCoveredFrames).toLong())
        assertEquals(sourceHash, SequenceRenderFixtures.hash(context, Uri.parse(source.uri)))
        assertEquals(probe.sha256, GraphicAssetProbe(context).probe(graphicUri).sha256)
        ledger.put("decodedVideoFrames", 6).put("decodedAudioFrames", decoded.audioCoveredFrames)
            .put("survivorSourceFrameOrdinals", JSONArray(listOf(0, 1, 2, 15, 16, 17)))
            .put("acceptedProject", GraphicProjectJson.encodeObject(expected))
            .put("exactSelectionUndoRedo", true).put("sourceAndPngHashesUnchanged", true).put("workflowPassed", true)
    }

    @Test fun projectMusicPickerOnRetimedSequencePreservesClipsAndExportsTheReviewedFullMix() {
        ledger.put("qualificationScope", "Seeded short retimed three-clip/PNG/title project; actual request-bound music " +
            "picker, raw recreation, full mix review/Apply/Undo/Redo and independently decoded service output.")
        val sourceUri = Uri.parse("content://org.libreframe.app.test.media/render-speed-aligned-stereo.mp4")
        val musicUri = Uri.parse("content://org.libreframe.app.test.media/render-f35-music-stereo.m4a")
        val graphicUri = Uri.parse("content://org.libreframe.app.test.media/render-graphic-1.png")
        listOf(sourceUri, musicUri, graphicUri).forEach { check(store.sourceUsage(it.toString()) == SourceUsage.UNUSED) }
        val qualified = SequenceSpeedAudioFixtures.alignedSource(context)
        val source = qualified.source
        val musicSource = MusicAudioFixtures.acceptanceSource(context)
        val musicPcm = MusicAudioFixtures.decode(context, musicSource)
        GraphicRenderFixtures.publish(context, 1)
        freshReadOffer(graphicUri)
        MediaAccess(context).acquireRead(graphicUri, MediaFixtures.flags)
        val probe = GraphicAssetProbe(context).probe(graphicUri)
        val asset = GraphicAsset(id(), probe.uri, probe.displayName, probe.width, probe.height,
            probe.encodedBytes, probe.sha256, rightsConfirmed = true)
        val clips = listOf(
            SequenceClip(id(), source.id, 300_000, 400_000, 0),
            SequenceClip(id(), source.id, 300_000, 400_000, 100_000,
                audio = ClipAudio(false, -6000), speed = ClipSpeed.HALF),
            SequenceClip(id(), source.id, 300_000, 400_000, 300_000, audio = ClipAudio(muted = true)),
        )
        val title = StaticTitle(id(), "Music", 0, 400_000, box = TitleBox(.05, .75, .3, .15))
        val graphic = GraphicOverlay(id(), asset.id, 0, 400_000, centerX = .9, centerY = .85, sizeFraction = .06)
        project = EditProject(id(), "Sequence music acceptance", EditSequence(id(), listOf(source), clips,
            CanvasVisual(), title, graphicAssets = listOf(asset), graphicOverlays = listOf(graphic)))
        sourceHash = SequenceRenderFixtures.hash(context, sourceUri)
        val musicHash = SequenceRenderFixtures.hash(context, musicUri)
        seedMetadataProject()
        val before = store.selectClip(project.id, saved().revision, id(), clips[1].id)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        awaitFrame()
        click(R.id.sequence_music_entry)
        awaitEnabled(R.id.editor_audio_add)
        freshReadOffer(musicUri)
        pickerResult(Picker.MUSIC, "audio/*", musicUri, MediaFixtures.flags) { click(R.id.editor_audio_add) }
        await("The sequence music request did not retain the chosen provider metadata.") {
            journal.load().pendingMusic?.source != null
        }
        awaitEnabled(R.id.editor_audio_music_gain_input)
        click(R.id.editor_audio_exact)
        inputs(linkedMapOf(
            R.id.editor_audio_start_input to "0", R.id.editor_audio_end_input to "400000",
            R.id.editor_audio_placement_input to "0", R.id.editor_audio_music_gain_input to "-",
            R.id.editor_audio_fade_in_input to "0", R.id.editor_audio_fade_out_input to "0",
        ))
        scenario!!.recreate()
        await("Sequence music raw gain did not survive recreation with its pending request.") {
            onScreen { it.findViewById<EditText>(R.id.editor_audio_music_gain_input)?.text.toString() == "-" }
        }
        assertEquals(before, saved())
        input(R.id.editor_audio_music_gain_input, "-18")
        awaitEnabled(R.id.editor_audio_review)
        click(R.id.editor_audio_review)
        awaitEnabled(R.id.editor_audio_apply)
        click(R.id.editor_audio_apply)
        await("The music-only full-sequence edit was not durably acknowledged.") {
            saved().project.sequence.musicTrack != null && journal.load().pendingMusic == null
        }
        val accepted = saved()
        assertEquals(before.project.sequence.clips, accepted.project.sequence.clips)
        assertEquals(before.project.sequence.canvas, accepted.project.sequence.canvas)
        assertEquals(before.project.sequence.staticTitle, accepted.project.sequence.staticTitle)
        assertEquals(before.project.sequence.graphicAssets, accepted.project.sequence.graphicAssets)
        assertEquals(before.project.sequence.graphicOverlays, accepted.project.sequence.graphicOverlays)
        assertEquals(before.selectedClipId, accepted.selectedClipId)
        val music = requireNotNull(accepted.project.sequence.musicTrack)
        assertEquals(400_000L, music.projectEndUs); assertEquals(-18_000, music.gainMilliDb)
        onScreen { it.onBackPressedDispatcher.onBackPressed() }
        awaitFrame()
        click(R.id.segment_undo)
        await("Music Undo did not restore the entire original graph.") { saved().project == before.project }
        awaitFrame()
        click(R.id.segment_redo)
        await("Music Redo did not restore the exact accepted graph.") { saved().project == accepted.project }
        scenario!!.recreate()
        awaitFrame()
        prepareDestination()
        awaitFrame()
        click(R.id.segment_export)
        await("Whole-graph music render review did not appear.") { dialogButton("Confirm and choose destination") != null }
        val approval = requireNotNull(journal.load().renderApproval)
        assertEquals(accepted.project, approval.project)
        val reference = SelectedSoundAcceptanceOracle.reference(accepted.project, qualified.pcm, musicPcm)
        assertEquals(SelectedSoundAcceptanceOracle.hash(reference), approval.plan.audioMixProof!!.analysis.pcmSha256)
        pickerResult(Picker.EXPORT, "video/mp4", requireNotNull(destination), outputFlags) {
            instrumentation.runOnMainSync { requireNotNull(dialogButton("Confirm and choose destination")).performClick() }
        }
        await("No sequence music service job was queued.") { jobs.record.value?.destination == destination.toString() }
        scenario!!.moveToState(Lifecycle.State.CREATED)
        await("Sequence music background service export did not finish.") { !jobs.isBusy }
        val record = requireNotNull(jobs.record.value)
        assertEquals(record.message, ExportJobState.COMPLETE, record.state)
        assertEquals(accepted.project, record.approval.project)
        val decoded = SequenceRenderOracle.decode(context, requireNotNull(destination), 2,
            assertFrames = { frames ->
                assertEquals(12, frames.size)
                frames.forEachIndexed { index, frame ->
                    val ordinal = when { index < 3 -> 9 + index; index < 9 -> 9 + (index - 3) / 2; else -> index }
                    assertEquals(1, frame.source); assertEquals(ordinal, frame.sourceFrame)
                    assertTrue(kotlin.math.abs(frame.timeUs - renderFrameTimeUs(index)) <= 1)
                }
            }, expectedDurationUs = 400_000, expectedFrameCount = 12, verifyPrimaryAudioMarkers = false)
        assertEquals(19_200L, requireNotNull(decoded.audioCoveredFrames).toLong())
        val output = File(context.cacheDir, "sequence-music-${id()}.mp4").also(ownedFiles::add)
        context.contentResolver.openInputStream(requireNotNull(destination)).use { input ->
            requireNotNull(input).use { stream -> output.outputStream().use(stream::copyTo) }
        }
        SelectedSoundAcceptanceOracle.assertOutput(reference, SelectedSoundAcceptanceOracle.decode(output, ledger), ledger)
        assertEquals(sourceHash, SequenceRenderFixtures.hash(context, sourceUri))
        assertEquals(musicHash, SequenceRenderFixtures.hash(context, musicUri))
        assertEquals(probe.sha256, GraphicAssetProbe(context).probe(graphicUri).sha256)
        ledger.put("actualRequestBoundMusicPicker", true).put("decodedVideoFrames", 12)
            .put("preparedPcmSha256", SelectedSoundAcceptanceOracle.hash(reference))
            .put("sourceAndMusicAndPngHashesUnchanged", true)
            .put("acceptedProject", GraphicProjectJson.encodeObject(accepted.project)).put("workflowPassed", true)
    }

    @Test fun projectTitleOnRetimedSequenceRetainsRawTextAndExportsOnlyItsProjectInterval() {
        ledger.put("qualificationScope", "Seeded short retimed three-clip project with PNG; actual one-project-title " +
            "controls/recreation/Undo/Redo and background service output, independent video decoding.")
        val sourceFile = File(context.cacheDir, "sequence-title-source-${id()}.mp4").also(ownedFiles::add)
        VisualRenderFixtures.write(sourceFile)
        val sourceUri = Uri.parse("content://org.libreframe.app.test.media/render-picture.mp4")
        val graphicUri = Uri.parse("content://org.libreframe.app.test.media/render-graphic-1.png")
        listOf(sourceUri, graphicUri).forEach { check(store.sourceUsage(it.toString()) == SourceUsage.UNUSED) }
        ParcelFileDescriptor.open(sourceFile, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
            val result = context.contentResolver.call(Uri.parse("content://org.libreframe.app.test.media"),
                "publishCorpus", sourceUri.lastPathSegment, Bundle().apply { putParcelable("source", descriptor) })
            check(result?.getBoolean("published") == true)
        }
        freshReadOffer(sourceUri)
        MediaAccess(context).acquireRead(sourceUri, MediaFixtures.flags)
        GraphicRenderFixtures.publish(context, 1)
        freshReadOffer(graphicUri)
        MediaAccess(context).acquireRead(graphicUri, MediaFixtures.flags)
        val probe = GraphicAssetProbe(context).probe(graphicUri)
        val asset = GraphicAsset(id(), probe.uri, probe.displayName, probe.width, probe.height,
            probe.encodedBytes, probe.sha256, rightsConfirmed = true)
        val source = ProjectSource(id(), sourceUri.toString(), "render-picture.mp4", 1_000_000)
        val clips = listOf(
            SequenceClip(id(), source.id, 0, 100_000, 0),
            SequenceClip(id(), source.id, 200_000, 300_000, 100_000, speed = ClipSpeed.HALF),
            SequenceClip(id(), source.id, 500_000, 600_000, 300_000),
        )
        val graphic = GraphicOverlay(id(), asset.id, 0, 400_000, centerX = .9, centerY = .85, sizeFraction = .06)
        project = EditProject(id(), "Sequence title acceptance", EditSequence(id(), listOf(source), clips,
            CanvasVisual(), graphicAssets = listOf(asset), graphicOverlays = listOf(graphic)))
        sourceHash = SequenceRenderFixtures.hash(context, sourceUri)
        seedMetadataProject()
        val before = store.selectClip(project.id, saved().revision, id(), clips[1].id)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        awaitFrame()
        click(R.id.sequence_title_entry)
        awaitEnabled(R.id.editor_title_add)
        click(R.id.editor_title_add)
        input(R.id.editor_title_text, "H\u0301H")
        click(R.id.editor_title_exact)
        inputs(linkedMapOf(
            R.id.editor_title_start_input to "100000", R.id.editor_title_end_input to "-",
            R.id.editor_title_size_input to ".12", R.id.editor_title_left_input to ".05",
            R.id.editor_title_top_input to ".1", R.id.editor_title_width_input to ".2",
            R.id.editor_title_height_input to ".2",
        ))
        scenario!!.recreate()
        await("Sequence-title incomplete timing and exact combining text did not survive recreation.") {
            onScreen {
                it.findViewById<EditText>(R.id.editor_title_end_input)?.text.toString() == "-" &&
                    it.findViewById<EditText>(R.id.editor_title_text)?.text.toString() == "H\u0301H"
            }
        }
        assertEquals(before, saved())
        input(R.id.editor_title_end_input, "300000")
        awaitEnabled(R.id.editor_title_review)
        click(R.id.editor_title_review)
        awaitEnabled(R.id.editor_title_apply)
        click(R.id.editor_title_apply)
        await("The project-clock title was not saved on the complete sequence.") {
            saved().project.sequence.staticTitle?.text == "H\u0301H"
        }
        val accepted = saved()
        val title = requireNotNull(accepted.project.sequence.staticTitle)
        assertEquals(100_000L, title.startUs); assertEquals(300_000L, title.endUs)
        assertEquals(before.selectedClipId, accepted.selectedClipId)
        assertEquals(before.project, accepted.project.copy(sequence = EditSequence(
            accepted.project.sequence.id, accepted.project.sequence.sources, accepted.project.sequence.clips,
            accepted.project.sequence.canvas, musicTrack = accepted.project.sequence.musicTrack,
            graphicAssets = accepted.project.sequence.graphicAssets, graphicOverlays = accepted.project.sequence.graphicOverlays)))
        onScreen { it.onBackPressedDispatcher.onBackPressed() }
        awaitFrame()
        click(R.id.segment_undo)
        await("Sequence-title Undo did not restore the exact graph.") { saved().project == before.project }
        awaitFrame()
        click(R.id.segment_redo)
        await("Sequence-title Redo did not restore the exact accepted graph.") { saved().project == accepted.project }
        scenario!!.recreate()
        awaitFrame()
        assertEquals(accepted.project, saved().project)
        val point = StaticTitleLayout.rasterize(title, CanvasVisual()).use { raster ->
            var found: Pair<Int, Int>? = null
            loop@ for (y in 74 until 214) for (x in 66 until 318) {
                if ((-1..1).all { dy -> (-1..1).all { dx ->
                        raster.bitmap.getPixel(x + dx, y + dy) ushr 24 == 255
                    } }) { found = x to y; break@loop }
            }
            requireNotNull(found) { "The title fixture needs an interior opaque glyph on a dark source patch." }
        }
        prepareDestination()
        awaitFrame()
        click(R.id.segment_export)
        await("Sequence-title render review did not appear.") { dialogButton("Confirm and choose destination") != null }
        onScreen {
            assertNull("A restored segment panel must not restart preview while export approval owns the handoff.",
                it.findViewById<SelectedSegmentEditorView>(R.id.segment_editor).image.drawable)
            assertFalse(it.findViewById<Button>(R.id.segment_next).isEnabled)
        }
        assertEquals(accepted.project, requireNotNull(journal.load().renderApproval).project)
        pickerResult(Picker.EXPORT, "video/mp4", requireNotNull(destination), outputFlags) {
            instrumentation.runOnMainSync { requireNotNull(dialogButton("Confirm and choose destination")).performClick() }
        }
        await("No title-sequence durable job was queued.") { jobs.record.value?.destination == destination.toString() }
        scenario!!.moveToState(Lifecycle.State.CREATED)
        await("The background title-sequence export did not finish.") { !jobs.isBusy }
        val record = requireNotNull(jobs.record.value)
        assertEquals(record.message, ExportJobState.COMPLETE, record.state)
        assertEquals(accepted.project, record.approval.project)
        val output = File(context.cacheDir, "sequence-title-output-${id()}.mp4").also(ownedFiles::add)
        context.contentResolver.openInputStream(requireNotNull(destination)).use { input ->
            requireNotNull(input).use { stream -> output.outputStream().use(stream::copyTo) }
        }
        val decoded = VisualRenderFixtures.decode(output, 1280, 720, 12)
        try {
            decoded.forEachIndexed { index, bitmap ->
                val pixel = bitmap.getPixel(point.first, point.second)
                if (index in 3..8) VisualRenderFixtures.assertRgb(0xffffffff.toInt(), pixel, "project title frame $index")
                else assertTrue("Project title leaked outside its end-exclusive interval at frame $index.",
                    (pixel shr 16 and 255) < 70 && (pixel shr 8 and 255) < 70 && (pixel and 255) < 70)
            }
        } finally { decoded.forEach(Bitmap::recycle) }
        assertEquals(sourceHash, SequenceRenderFixtures.hash(context, sourceUri))
        assertEquals(probe.sha256, GraphicAssetProbe(context).probe(graphicUri).sha256)
        ledger.put("decodedVideoFrames", 12).put("titleVisibleFrameIndices", JSONArray(listOf(3, 4, 5, 6, 7, 8)))
            .put("exactCombiningTextRetained", true).put("acceptedProject", GraphicProjectJson.encodeObject(accepted.project))
            .put("sourceAndPngHashesUnchanged", true).put("workflowPassed", true)
    }

    @Test fun selectedSoundMuteGainRecreationAndWholeGraphExportPreserveMusicAndNeighbours() {
        ledger.put("qualificationScope", "Seeded NORMAL/HALF/NORMAL graph; actual selected mute/gain controls, " +
            "invalid raw recreation, audition, Undo/Redo and service export with independent complete PCM/reference decoding.")
        val sourceUri = Uri.parse("content://org.libreframe.app.test.media/render-speed-aligned-stereo.mp4")
        val musicUri = Uri.parse("content://org.libreframe.app.test.media/render-f35-music-stereo.m4a")
        val graphicUri = Uri.parse("content://org.libreframe.app.test.media/render-graphic-1.png")
        listOf(sourceUri, musicUri, graphicUri).forEach {
            check(store.sourceUsage(it.toString()) == SourceUsage.UNUSED)
        }
        val qualified = SequenceSpeedAudioFixtures.alignedSource(context)
        val source = qualified.source
        val musicSource = MusicAudioFixtures.acceptanceSource(context)
        val musicPcm = MusicAudioFixtures.decode(context, musicSource)
        GraphicRenderFixtures.publish(context, 1)
        freshReadOffer(graphicUri)
        MediaAccess(context).acquireRead(graphicUri, MediaFixtures.flags)
        val probe = GraphicAssetProbe(context).probe(graphicUri)
        val asset = GraphicAsset(id(), probe.uri, probe.displayName, probe.width, probe.height,
            probe.encodedBytes, probe.sha256, rightsConfirmed = true)
        val clips = listOf(
            SequenceClip(id(), source.id, 300_000, 400_000, 0),
            SequenceClip(id(), source.id, 300_000, 400_000, 100_000, speed = ClipSpeed.HALF),
            SequenceClip(id(), source.id, 300_000, 400_000, 300_000, audio = ClipAudio(muted = true)),
        )
        val title = StaticTitle(id(), "Sound", 0, 400_000, box = TitleBox(.05, .75, .3, .15))
        val music = MusicTrack(id(), musicSource.id, 0, 400_000, 0, -18_000)
        val graphic = GraphicOverlay(id(), asset.id, 0, 400_000, centerX = .9, centerY = .85, sizeFraction = .06)
        project = EditProject(id(), "Selected sound acceptance", EditSequence(id(), listOf(source, musicSource),
            clips, CanvasVisual(), title, music, listOf(asset), listOf(graphic)))
        sourceHash = SequenceRenderFixtures.hash(context, sourceUri)
        val hashes = listOf(source, musicSource).associate { it.uri to SequenceRenderFixtures.hash(context, Uri.parse(it.uri)) }
        seedMetadataProject()
        val before = store.selectClip(project.id, saved().revision, id(), clips[1].id)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        awaitFrame()
        click(R.id.segment_sound)
        awaitEnabled(R.id.selected_sound_muted)
        click(R.id.selected_sound_muted)
        awaitEnabled(R.id.selected_sound_review)
        click(R.id.selected_sound_review)
        awaitEnabled(R.id.selected_sound_apply)
        click(R.id.selected_sound_apply)
        await("Selected mute did not save.") { saved().project.sequence.clips[1].audio.muted }
        val muted = saved()
        assertEquals(ClipAudio(), muted.project.sequence.clips[0].audio)
        assertEquals(before.project.sequence.clips[2], muted.project.sequence.clips[2])
        awaitEnabled(R.id.selected_sound_undo)
        click(R.id.selected_sound_undo)
        await("Mute Undo did not restore the complete graph.") { saved().project == before.project }
        click(R.id.selected_sound_exact)
        input(R.id.selected_sound_gain_input, "-")
        scenario!!.recreate()
        await("Incomplete sound gain was not retained across recreation.") {
            onScreen { it.findViewById<EditText>(R.id.selected_sound_gain_input)?.text.toString() == "-" }
        }
        assertEquals(before.project, saved().project)
        input(R.id.selected_sound_gain_input, "-6")
        awaitEnabled(R.id.selected_sound_review)
        click(R.id.selected_sound_review)
        awaitEnabled(R.id.selected_sound_listen)
        click(R.id.selected_sound_listen)
        await("The real full-graph audio-over-still audition did not start.") {
            val phase = onScreen {
                androidx.lifecycle.ViewModelProvider(it)[EditorViewModel::class.java].audioAuditionState.value.phase
            }
            phase in setOf(AudioAuditionPhase.PLAYING, AudioAuditionPhase.ENDED)
        }
        click(R.id.selected_sound_stop)
        awaitEnabled(R.id.selected_sound_apply)
        click(R.id.selected_sound_apply)
        await("Selected gain was not durably saved.") {
            saved().project.sequence.clips[1].audio == ClipAudio(false, -6000)
        }
        val expected = before.project.copy(sequence = EditSequence(before.project.sequence.id,
            before.project.sequence.sources,
            before.project.sequence.clips.map { if (it.id == clips[1].id) it.copy(audio = ClipAudio(false, -6000)) else it },
            before.project.sequence.canvas, title, music, listOf(asset), listOf(graphic)))
        assertEquals(expected, saved().project)
        assertEquals(clips[1].id, saved().selectedClipId)
        scenario!!.recreate()
        awaitEnabled(R.id.selected_sound_undo)
        assertEquals(expected, saved().project)
        click(R.id.selected_sound_undo)
        await("Gain Undo did not restore the original complete graph.") { saved().project == before.project }
        click(R.id.selected_sound_redo)
        await("Gain Redo did not restore the exact accepted graph.") { saved().project == expected }
        onScreen { it.onBackPressedDispatcher.onBackPressed() }
        awaitFrame()
        prepareDestination()
        awaitFrame()
        awaitEnabled(R.id.segment_export)
        click(R.id.segment_export)
        await("The selected-sound export review was not shown.") { dialogButton("Confirm and choose destination") != null }
        val approval = requireNotNull(journal.load().renderApproval)
        assertEquals(expected, approval.project)
        val reference = SelectedSoundAcceptanceOracle.reference(expected, qualified.pcm, musicPcm)
        assertEquals(SelectedSoundAcceptanceOracle.hash(reference), approval.plan.audioMixProof!!.analysis.pcmSha256)
        pickerResult(Picker.EXPORT, "video/mp4", requireNotNull(destination), outputFlags) {
            instrumentation.runOnMainSync { requireNotNull(dialogButton("Confirm and choose destination")).performClick() }
        }
        await("No selected-sound service job was queued.") { jobs.record.value?.destination == destination.toString() }
        scenario!!.moveToState(Lifecycle.State.CREATED)
        await("Selected-sound background service export did not finish.") { !jobs.isBusy }
        val record = requireNotNull(jobs.record.value)
        assertEquals(record.message, ExportJobState.COMPLETE, record.state)
        assertEquals(expected, record.approval.project)
        val decoded = SequenceRenderOracle.decode(context, requireNotNull(destination), 2,
            assertFrames = { frames ->
                assertEquals(12, frames.size)
                frames.forEachIndexed { index, frame ->
                    val ordinal = when { index < 3 -> 9 + index; index < 9 -> 9 + (index - 3) / 2; else -> index }
                    assertEquals(1, frame.source)
                    assertEquals(ordinal, frame.sourceFrame)
                    assertTrue(kotlin.math.abs(frame.timeUs - renderFrameTimeUs(index)) <= 1)
                }
            }, expectedDurationUs = 400_000, expectedFrameCount = 12, verifyPrimaryAudioMarkers = false)
        assertEquals(19_200L, requireNotNull(decoded.audioCoveredFrames).toLong())
        val output = File(context.cacheDir, "selected-sound-${id()}.mp4").also(ownedFiles::add)
        context.contentResolver.openInputStream(requireNotNull(destination)).use { input ->
            requireNotNull(input).use { stream -> output.outputStream().use(stream::copyTo) }
        }
        SelectedSoundAcceptanceOracle.assertOutput(reference, SelectedSoundAcceptanceOracle.decode(output, ledger), ledger)
        hashes.forEach { (uri, hash) -> assertEquals(hash, SequenceRenderFixtures.hash(context, Uri.parse(uri))) }
        assertEquals(probe.sha256, GraphicAssetProbe(context).probe(graphicUri).sha256)
        ledger.put("acceptedProject", GraphicProjectJson.encodeObject(expected)).put("preparedPcmSha256",
            SelectedSoundAcceptanceOracle.hash(reference)).put("decodedVideoFrames", 12)
            .put("sourceAndMusicAndPngHashesUnchanged", true).put("workflowPassed", true)
    }

    @Test fun selectedPictureControlsPreserveOtherSegmentsAndRenderTheAcceptedGraph() {
        ledger.put("qualificationScope", "Seeded 12-frame three-segment graph with HALF middle, PNG and title; " +
            "actual selected-picture authoring/recreation/undo/redo/service export and independent pixel decoding.")
        val sourceFile = File(context.cacheDir, "selected-picture-${id()}.mp4").also(ownedFiles::add)
        VisualRenderFixtures.write(sourceFile)
        val sourceUri = Uri.parse("content://org.libreframe.app.test.media/render-picture.mp4")
        check(store.sourceUsage(sourceUri.toString()) == SourceUsage.UNUSED)
        ParcelFileDescriptor.open(sourceFile, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
            val published = context.contentResolver.call(Uri.parse("content://org.libreframe.app.test.media"),
                "publishCorpus", sourceUri.lastPathSegment, Bundle().apply { putParcelable("source", descriptor) })
            check(published?.getBoolean("published") == true)
        }
        freshReadOffer(sourceUri)
        MediaAccess(context).acquireRead(sourceUri, MediaFixtures.flags)
        val graphicUri = Uri.parse("content://org.libreframe.app.test.media/render-graphic-1.png")
        check(store.sourceUsage(graphicUri.toString()) == SourceUsage.UNUSED)
        assertEquals(graphicUri, GraphicRenderFixtures.publish(context, 1))
        freshReadOffer(graphicUri)
        MediaAccess(context).acquireRead(graphicUri, MediaFixtures.flags)
        val probe = GraphicAssetProbe(context).probe(graphicUri)
        val asset = GraphicAsset(id(), probe.uri, probe.displayName, probe.width, probe.height,
            probe.encodedBytes, probe.sha256, rightsConfirmed = true)
        val source = ProjectSource(id(), sourceUri.toString(), "render-picture.mp4", 1_000_000)
        val clips = listOf(
            SequenceClip(id(), source.id, 0, 100_000, 0),
            SequenceClip(id(), source.id, 200_000, 300_000, 100_000, speed = ClipSpeed.HALF),
            SequenceClip(id(), source.id, 500_000, 600_000, 300_000),
        )
        val title = StaticTitle(id(), "HH", 0, 400_000, box = TitleBox(.75, .02, .20, .12))
        val graphic = GraphicOverlay(id(), asset.id, 0, 400_000,
            centerX = .9, centerY = .85, sizeFraction = .06)
        project = EditProject(id(), "Selected picture acceptance", EditSequence(
            id(), listOf(source), clips, CanvasVisual(), title,
            graphicAssets = listOf(asset), graphicOverlays = listOf(graphic)))
        sourceHash = SequenceRenderFixtures.hash(context, sourceUri)
        seedMetadataProject()
        val initial = saved()
        val before = store.selectClip(project.id, initial.revision, id(), clips[1].id)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        awaitFrame()
        click(R.id.segment_picture_entry)
        awaitEnabled(R.id.editor_visual_rotate_right)
        click(R.id.editor_visual_rotate_right)
        click(R.id.editor_visual_mirror_x)
        click(R.id.editor_visual_exact_picture)
        input(R.id.editor_visual_scale_input, "1e")
        scenario!!.recreate()
        await("Invalid selected-picture text was not retained across recreation.") {
            onScreen { it.findViewById<EditText>(R.id.editor_visual_scale_input)?.text.toString() == "1e" }
        }
        assertEquals(before, saved())
        input(R.id.editor_visual_scale_input, ".5")
        click(R.id.editor_visual_adjust)
        click(R.id.editor_visual_exact_adjust)
        input(R.id.editor_visual_exposure_input, ".5")
        val visual = ClipVisual(rotationDegrees = 90, mirrorX = true, scale = .5, exposureEv = .5)
        awaitEnabled(R.id.selected_picture_review)
        click(R.id.selected_picture_review)
        awaitEnabled(R.id.selected_picture_apply)
        val previewPixel = onScreen {
            assertEquals(it.getString(R.string.selected_picture_selected, 2, 3, "0.1", "0.3"),
                it.findViewById<TextView>(R.id.selected_picture_selected).text.toString())
            val bitmap = (it.findViewById<SelectedPictureEditorView>(R.id.selected_picture_editor).image.drawable as BitmapDrawable).bitmap
            bitmap.getPixel(589, 405)
        }
        click(R.id.selected_picture_apply)
        await("The selected picture was not durably saved.") {
            saved().project.sequence.clips[1].visual == visual
        }
        val accepted = saved()
        val expected = before.project.copy(sequence = EditSequence(
            before.project.sequence.id, before.project.sequence.sources,
            before.project.sequence.clips.map { if (it.id == clips[1].id) it.copy(visual = visual) else it },
            before.project.sequence.canvas, title, before.project.sequence.musicTrack,
            before.project.sequence.graphicAssets, before.project.sequence.graphicOverlays))
        assertEquals(expected, accepted.project)
        assertEquals(before.selectedClipId, accepted.selectedClipId)
        assertEquals(before.cursor + 1, accepted.cursor)
        scenario!!.recreate()
        awaitEnabled(R.id.editor_visual_rotate_right)
        await("The reopened selected picture did not present a native frame.") {
            onScreen { it.findViewById<SelectedPictureEditorView>(R.id.selected_picture_editor)?.image?.drawable != null }
        }
        assertEquals(accepted, saved())
        instrumentation.runOnMainSync {
            instrumentation.uiAutomation.takeScreenshot().usePictureCapture()
        }
        onScreen { it.onBackPressedDispatcher.onBackPressed() }
        awaitFrame()
        click(R.id.segment_undo)
        await("Picture Undo did not restore the exact graph and selection.") {
            saved().project == before.project && saved().selectedClipId == before.selectedClipId
        }
        awaitFrame()
        click(R.id.segment_redo)
        await("Picture Redo did not restore the exact accepted graph.") { saved().project == expected }
        awaitFrame()
        prepareDestination()
        awaitFrame()
        awaitEnabled(R.id.segment_export)
        click(R.id.segment_export)
        await("The whole-graph picture export review did not appear.") {
            dialogButton("Confirm and choose destination") != null
        }
        assertEquals(expected, requireNotNull(journal.load().renderApproval).project)
        pickerResult(Picker.EXPORT, "video/mp4", requireNotNull(destination), outputFlags) {
            instrumentation.runOnMainSync { requireNotNull(dialogButton("Confirm and choose destination")).performClick() }
        }
        await("No durable selected-picture export job was queued.") { jobs.record.value?.destination == destination.toString() }
        scenario!!.moveToState(Lifecycle.State.CREATED)
        await("Selected-picture service export did not finish.") { !jobs.isBusy }
        val record = requireNotNull(jobs.record.value)
        assertEquals(record.message, ExportJobState.COMPLETE, record.state)
        assertEquals(expected, record.approval.project)
        val output = File(context.cacheDir, "selected-picture-output-${id()}.mp4").also(ownedFiles::add)
        context.contentResolver.openInputStream(requireNotNull(destination)).use { input ->
            requireNotNull(input).use { stream -> output.outputStream().use(stream::copyTo) }
        }
        val reference = VisualRenderFixtures.decode(sourceFile, 320, 180, 30)
        val decoded = VisualRenderFixtures.decode(output, 1280, 720, 12)
        try {
            VisualRenderFixtures.assertRgb(VisualRenderFixtures.reference(reference[0].getPixel(120, 135), visual),
                previewPixel, "selected native preview")
            for (index in decoded.indices) {
                if (index in 3..8) {
                    // Mirrored source patch (120,135), rotated 90 degrees at half Fit scale.
                    VisualRenderFixtures.assertRgb(VisualRenderFixtures.reference(reference[0].getPixel(120, 135), visual),
                        decoded[index].getPixel(589, 405), "selected middle frame $index")
                    VisualRenderFixtures.assertRgb(0xff000000.toInt(), decoded[index].getPixel(480, 180),
                        "selected geometry background frame $index")
                } else {
                    VisualRenderFixtures.assertRgb(reference[0].getPixel(120, 135),
                        decoded[index].getPixel(480, 540), "untouched neighbour frame $index")
                }
            }
        } finally {
            reference.forEach(Bitmap::recycle)
            decoded.forEach(Bitmap::recycle)
        }
        assertEquals(sourceHash, SequenceRenderFixtures.hash(context, sourceUri))
        assertEquals(probe.sha256, GraphicAssetProbe(context).probe(graphicUri).sha256)
        ledger.put("decodedFrames", 12).put("selectedFrames", "3..8").put("acceptedProject", GraphicProjectJson.encodeObject(expected))
            .put("sourceHashUnchanged", true).put("graphicHashUnchanged", true).put("workflowPassed", true)
    }

    private fun Bitmap.usePictureCapture() {
        try {
            val file = File(context.filesDir, "selected-picture-ui.png")
            file.outputStream().use { assertTrue(compress(Bitmap.CompressFormat.PNG, 100, it)) }
            ledger.put("uiCapture", file.name)
        } finally { recycle() }
    }

    @Test fun captureActualSelectedSegmentPanelConfiguration() {
        ledger.put("qualificationScope", "Actual accepted import and pre-split project frame 0; " +
            "native light/dark, font-scale and window-orientation reachability capture only, not cut/export qualification.")
        val environment = SelectedSegmentAcceptanceOracle.CaptureEnvironment(context)
        try {
            val uri = Uri.parse(fixtureVideo.uri)
            freshReadOffer(uri)
            scenario = ActivityScenario.launch(MainActivity::class.java)
            await("The requested capture configuration is not the actual Activity/window configuration.") {
                onScreen {
                    ledger.put("captureConfigurationAtLaunch", environment.describe(it))
                    environment.matches(it)
                }
            }
            pickerResult(Picker.IMPORT, "video/*", uri, MediaFixtures.flags) { click(R.id.create_project) }
            await("The actual import did not acknowledge a project.") {
                val imported = journal.load().projectId?.let(store::readEditState)
                if (imported?.project?.videoSources?.singleOrNull()?.uri == fixtureVideo.uri) {
                    project = imported.project
                    if (project.id !in ownedProjects) ownedProjects += project.id
                    true
                } else false
            }
            awaitEnabled(R.id.editor_visual_fit)
            val accepted = saved()
            click(R.id.segment_entry)
            await("The actual pre-split frame 0 was not presented.") {
                presentation()?.let { it.frameIndex == 0 && it.projectTimeUs == 0L && it.projectRevision == accepted.revision } == true
            }
            SelectedSegmentAcceptanceOracle.captureResponsivePanel(onScreen { it }, environment, ledger)
            assertEquals("Visual capture must not edit or split the graph.", accepted, saved())
            assertNull(journal.load().pendingSegmentSplit)
        } finally {
            try { environment.close(scenario) } finally {
                ledger.put("captureEnvironmentRestoration", environment.restoration())
                scenario = null
            }
        }
    }

    @Test fun invalidRawSplitReopensWithStableIdsAndSelectionRequiresExplicitDiscard() {
        ledger.put("qualificationScope", "Seeded metadata fixture for raw-draft/discard/navigation recovery only; not split/render qualification.")
        seedMetadataProject()
        val before = saved()
        store.commit(project.id, before.revision, id(),
            EditAction.SplitClip(requireNotNull(before.selectedClipId), 2_000_000, id()))
        scenario = ActivityScenario.launch(MainActivity::class.java)
        awaitFrame()
        click(R.id.segment_numeric)
        onScreen { it.findViewById<SelectedSegmentEditorView>(R.id.segment_editor).timeInput.setText("invalid"); true }
        await("Invalid raw text was not durably staged.") { journal.load().pendingSegmentSplit?.rawProjectTimeUs == "invalid" }
        val retained = requireNotNull(journal.load().pendingSegmentSplit)
        scenario!!.recreate()
        await("The pending raw split was not rehydrated.") {
            onScreen { it.findViewById<SelectedSegmentEditorView>(R.id.segment_editor)?.timeInput?.text.toString() == "invalid" }
        }
        awaitEnabled(R.id.segment_discard)
        assertEquals(retained, journal.load().pendingSegmentSplit)
        selectRow(0)
        await("Selection did not ask before discarding the split.") { dialogButton(context.getString(R.string.segment_keep_draft)) != null }
        instrumentation.runOnMainSync { dialogButton(context.getString(R.string.segment_keep_draft))!!.performClick() }
        assertEquals(retained.selectedClipId, saved().selectedClipId)
        assertEquals(retained, journal.load().pendingSegmentSplit)
        selectRow(0)
        await("Discard confirmation did not reopen.") { dialogButton(context.getString(R.string.segment_discard)) != null }
        instrumentation.runOnMainSync { dialogButton(context.getString(R.string.segment_discard))!!.performClick() }
        await("Confirmed discard/navigation did not persist.") {
            journal.load().pendingSegmentSplit == null && saved().selectedClipId == saved().project.sequence.clips.first().id
        }
        assertEquals(2, saved().project.sequence.clips.size)
    }

    @Test fun alreadySavedSplitWithColdPendingJournalReconcilesWithoutReadableMediaOrPreview() {
        ledger.put("qualificationScope", "Seeded accepted receipt plus pending journal; metadata-only cold acknowledgement without readable media or native priming.")
        val base = EditProject.create("Offline split", "content://org.libreframe.app.test.media/missing-${id()}.mp4",
            "missing.mp4", 4_000_000)
        val clipId = base.sequence.clips.single().id
        val musicSource = ProjectSource(id(), "content://org.libreframe.app.test.media/missing-${id()}.m4a",
            "missing-music.m4a", 4_000_000)
        val music = MusicTrack(id(), musicSource.id, 100_000, 2_000_000, 500_000,
            gainMilliDb = -12_000, fadeInUs = 200_000, fadeOutUs = 200_000)
        val missing = base.withVisuals(VisualChange(canvas = CanvasVisual(),
            clips = mapOf(clipId to ClipVisual(exposureEv = .5))))
            .withTitle(TitleChange(StaticTitle(id(), "Inherited offline title", 500_000, 3_000_000)))
            .withAudio(AudioChange(mapOf(clipId to ClipAudio(gainMilliDb = -6_000)), MusicEdit.Put(musicSource, music)))
        store.create(missing)
        ownedProjects += missing.id
        val before = requireNotNull(store.readEditState(missing.id))
        val pending = PendingSegmentSplit(missing.id, before.revision, requireNotNull(before.selectedClipId), id(), id(), "2000000")
        val accepted = store.commit(missing.id, before.revision, pending.operationId,
            EditAction.SplitClip(pending.selectedClipId, 2_000_000, pending.rightClipId))
        journal.save(EditorSession(projectId = missing.id, pendingSegmentSplit = pending))
        scenario = ActivityScenario.launch(MainActivity::class.java)
        awaitEnabled(R.id.segment_apply)
        onScreen {
            val widget = it.findViewById<SelectedSegmentEditorView>(R.id.segment_editor)
            assertNull(widget.image.drawable)
            assertEquals(it.getString(R.string.segment_reconcile), widget.findViewById<MaterialButton>(R.id.segment_apply).text)
            true
        }
        click(R.id.segment_apply)
        await("Exact accepted receipt did not clear the cold pending journal.") { journal.load().pendingSegmentSplit == null }
        assertEquals(accepted, store.readEditState(missing.id))
        assertEquals(music, accepted.project.sequence.musicTrack)
        assertEquals(missing.sequence.staticTitle, accepted.project.sequence.staticTitle)
    }

    @Test fun alreadySavedSpeedColdJournalReconcilesWithoutReadableMediaOrPreview() {
        ledger.put("qualificationScope", "Seeded speed receipt and pending journal; metadata-only acknowledgement without source access or new preview.")
        val missing = EditProject.create("Offline speed", "content://org.libreframe.app.test.media/missing-${id()}.mp4",
            "missing.mp4", 4_000_000)
        store.create(missing)
        ownedProjects += missing.id
        val before = requireNotNull(store.readEditState(missing.id))
        val pending = PendingSegmentSpeed(missing.id, before.revision, requireNotNull(before.selectedClipId),
            id(), ClipSpeed.HALF)
        val accepted = store.commit(missing.id, before.revision, pending.operationId,
            EditAction.SetSpeed(pending.selectedClipId, pending.speed))
        journal.save(EditorSession(projectId = missing.id, pendingSegmentSpeed = pending))
        scenario = ActivityScenario.launch(MainActivity::class.java)
        awaitEnabled(R.id.segment_apply)
        onScreen {
            val widget = it.findViewById<SelectedSegmentEditorView>(R.id.segment_editor)
            assertNull(widget.image.drawable)
            assertEquals(it.getString(R.string.segment_speed_reconcile),
                widget.findViewById<MaterialButton>(R.id.segment_apply).text)
            true
        }
        click(R.id.segment_apply)
        await("Exact accepted speed receipt did not clear the cold journal.") { journal.load().pendingSegmentSpeed == null }
        assertEquals(accepted, store.readEditState(missing.id))
        assertEquals(8_000_000L, accepted.project.outputDurationUs)
    }

    private fun saved() = requireNotNull(store.readEditState(project.id))
    private fun completedSixFrameRenderForDelivery(): ExportJobRecord {
        val source = fixtureVideo
        val clip = SequenceClip(id(), source.id, 100_000, 300_000, 0, ClipVisual(exposureEv = .1))
        project = EditProject(id(), "Completed output delivery acceptance",
            EditSequence(id(), listOf(source), listOf(clip), CanvasVisual()))
        seedMetadataProject()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        awaitEnabled(R.id.segment_entry)
        click(R.id.segment_entry)
        awaitFrame()
        prepareDestination()
        awaitFrame()
        awaitEnabled(R.id.segment_export)
        click(R.id.segment_export)
        await("Short rendered-output review was not shown.") { dialogButton("Confirm and choose destination") != null }
        pickerResult(Picker.EXPORT, "video/mp4", requireNotNull(destination), outputFlags) {
            instrumentation.runOnMainSync { requireNotNull(dialogButton("Confirm and choose destination")).performClick() }
        }
        await("No short rendered-output job was queued.") { jobs.record.value?.destination == destination.toString() }
        scenario!!.moveToState(Lifecycle.State.CREATED)
        await("The rendered-output service did not finish.") { !jobs.isBusy }
        return requireNotNull(jobs.record.value).also {
            assertEquals(it.message, ExportJobState.COMPLETE, it.state)
            assertNotNull(it.completedOutput)
        }
    }

    private fun seedMetadataProject() {
        store.create(project)
        ownedProjects += project.id
        journal.save(EditorSession(projectId = project.id))
    }

    private fun authorM3ThroughControls(): M3OfflineWorkflowFixtures {
        val sourceUri = Uri.parse(fixtureVideo.uri)
        freshReadOffer(sourceUri)
        pickerResult(Picker.IMPORT, "video/*", sourceUri, MediaFixtures.flags) { click(R.id.create_project) }
        await("The actual import did not create its acknowledged project.") {
            val id = journal.load().projectId
            val imported = id?.let(store::readEditState)
            if (imported?.project?.videoSources?.singleOrNull()?.uri == fixtureVideo.uri) {
                project = imported.project
                if (project.id !in ownedProjects) ownedProjects += project.id
                true
            } else false
        }
        assertEquals(0L, saved().revision)
        awaitEnabled(R.id.editor_visual_fit)
        click(R.id.trim_exact_times_toggle)
        input(R.id.trim_start, "100")
        await("Start trim was not saved.") { saved().revision == 1L }
        input(R.id.trim_end, "1800")
        await("End trim was not saved.") { saved().revision == 2L }
        awaitEnabled(R.id.editor_visual_fit)
        click(R.id.editor_visual_picture)
        click(R.id.editor_visual_fit)
        click(R.id.editor_visual_rotate_right)
        click(R.id.editor_visual_mirror_x)
        click(R.id.editor_visual_exact_picture)
        inputs(linkedMapOf(
            R.id.editor_visual_crop_left_input to ".02", R.id.editor_visual_crop_top_input to ".02",
            R.id.editor_visual_crop_right_input to ".98", R.id.editor_visual_crop_bottom_input to ".98",
            R.id.editor_visual_scale_input to ".8", R.id.editor_visual_position_x_input to ".05",
            R.id.editor_visual_position_y_input to "-.025",
        ))
        click(R.id.editor_visual_canvas)
        click(R.id.editor_visual_ratio_portrait)
        click(R.id.editor_visual_adjust)
        click(R.id.editor_visual_exact_adjust)
        inputs(linkedMapOf(
            R.id.editor_visual_exposure_input to ".5", R.id.editor_visual_contrast_input to ".75",
            R.id.editor_visual_saturation_input to "1",
        ))
        click(R.id.editor_visual_apply)
        await("Actual picture controls were not acknowledged.") { saved().revision == 3L }
        awaitEnabled(R.id.editor_title_add)
        click(R.id.editor_title_add)
        input(R.id.editor_title_text, "HH")
        click(R.id.editor_title_exact)
        inputs(linkedMapOf(
            R.id.editor_title_start_input to "100000", R.id.editor_title_end_input to "1600000",
            R.id.editor_title_size_input to ".06", R.id.editor_title_left_input to ".1",
            R.id.editor_title_top_input to ".1", R.id.editor_title_width_input to ".35",
            R.id.editor_title_height_input to ".15",
        ))
        click(R.id.editor_title_align_center)
        click(R.id.editor_title_review)
        awaitEnabled(R.id.editor_title_apply)
        click(R.id.editor_title_apply)
        await("Actual title Apply was not acknowledged.") { saved().revision == 4L }
        awaitEnabled(R.id.editor_audio_add)
        val musicUri = Uri.parse("content://org.libreframe.app.test.media/render-f35-music-stereo.m4a")
        check(store.sourceUsage(musicUri.toString()) == SourceUsage.UNUSED) { "Another project references the music fixture." }
        val music = MusicAudioFixtures.acceptanceSource(context)
        freshReadOffer(Uri.parse(music.uri))
        awaitEnabled(R.id.editor_audio_add)
        pickerResult(Picker.MUSIC, "audio/*", Uri.parse(music.uri), MediaFixtures.flags) { click(R.id.editor_audio_add) }
        await("Actual music document result was not retained.") { journal.load().pendingMusic?.source != null }
        click(R.id.editor_audio_exact)
        click(R.id.editor_audio_source_on)
        inputs(linkedMapOf(
            R.id.editor_audio_source_gain_input to "-6", R.id.editor_audio_start_input to "0",
            R.id.editor_audio_end_input to "1350000", R.id.editor_audio_placement_input to "350000",
            R.id.editor_audio_music_gain_input to "-6", R.id.editor_audio_fade_in_input to "600000",
            R.id.editor_audio_fade_out_input to "300000",
        ))
        click(R.id.editor_audio_review)
        awaitEnabled(R.id.editor_audio_apply)
        click(R.id.editor_audio_apply)
        await("Actual source/music Apply was not acknowledged.") { saved().revision == 5L && journal.load().pendingMusic == null }
        ledger.put("uiAuthoredPreSplitGraph", AudioProjectJson.encodeObject(saved().project))
            .put("uiAuthoredRevision", saved().revision)
        return M3OfflineWorkflowFixtures(fixtureVideo, music, listOf(fixtureVideo, music).associate {
            it.uri to SequenceRenderFixtures.hash(context, Uri.parse(it.uri))
        })
    }

    private fun input(id: Int, value: String) = onScreen {
        it.findViewById<EditText>(id).setText(value)
    }
    private fun inputs(values: Map<Int, String>) = onScreen { screen ->
        values.forEach { (id, value) -> screen.findViewById<EditText>(id).setText(value) }
    }
    private fun freshReadOffer(uri: Uri) {
        if (uri !in oldGrants) MediaAccess(context).releaseRead(uri)
        assertEquals(uri, MediaFixtures.grant(requireNotNull(uri.lastPathSegment)))
    }
    private fun pickerResult(kind: Picker, mime: String, uri: Uri, flags: Int, launch: () -> Unit) {
        val hits = AtomicInteger()
        val rejection = AtomicReference<Throwable?>()
        val monitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                val action = if (kind == Picker.EXPORT || kind == Picker.SUBTITLE_EXPORT)
                    Intent.ACTION_CREATE_DOCUMENT else Intent.ACTION_OPEN_DOCUMENT
                if (intent.action != action) return null
                return try {
                    assertEquals(1, hits.incrementAndGet())
                    assertEquals(mime, intent.type)
                    assertEquals(kind, journal.load().picker)
                    Instrumentation.ActivityResult(Activity.RESULT_OK,
                        Intent().setData(uri).addFlags(flags).apply { clipData = ClipData.newRawUri("source", uri) })
                } catch (error: Throwable) {
                    rejection.set(error)
                    Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
                }
            }
        }
        instrumentation.addMonitor(monitor)
        try {
            launch()
            await("The real UI did not launch $kind.") { hits.get() == 1 }
            rejection.get()?.let { throw it }
        } finally { instrumentation.removeMonitor(monitor) }
    }

    private fun click(id: Int) = onScreen { requireNotNull(it.findViewById<Button>(id)).performClick() }
    private fun selectRow(index: Int) = onScreen {
        (it.findViewById<ViewGroup>(R.id.segment_clip_list).getChildAt(index) as MaterialButton).performClick()
    }
    private fun presentation(): SelectedSegmentPresentation? = onScreen {
        val widget = it.findViewById<SelectedSegmentEditorView>(R.id.segment_editor)
        val bitmap = (widget?.image?.drawable as? BitmapDrawable)?.bitmap
        if (bitmap == null || bitmap.isRecycled) null
        else requireNotNull(widget).image.getTag(R.id.segment_presentation) as? SelectedSegmentPresentation
    }
    private fun awaitFrame() = await("An actual project frame was not presented.") { presentation() != null }
    private fun awaitEnabled(id: Int) = await("Control $id did not become enabled.") {
        onScreen { it.findViewById<View>(id)?.isEnabled == true }
    }
    private fun accessibleSlider(id: Int, value: Float, thumb: Int = 0) {
        awaitEnabled(id)
        onScreen {
            val slider = it.findViewById<View>(id)
            slider.requestRectangleOnScreen(android.graphics.Rect(0, 0, slider.width, slider.height))
            val args = Bundle().apply {
                putFloat(android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, value)
            }
            assertTrue("The labelled slider must support an accessible progress action.",
                requireNotNull(slider.accessibilityNodeProvider).performAction(thumb,
                    android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id, args))
        }
    }
    private fun assertUnsupportedInspectorsAbsent() = onScreen {
        for (id in listOf(R.id.editor_trim_controls, R.id.editor_title_text, R.id.editor_audio_source_gain_input)) {
            assertNull(it.findViewById<View>(id))
        }
        true
    }
    private fun awaitDeliveryLifecycle(
        matches: (MainActivity, Stage) -> Boolean,
        action: () -> Unit,
    ) {
        val reached = CountDownLatch(1)
        val monitor = ActivityLifecycleMonitorRegistry.getInstance()
        val callback = ActivityLifecycleCallback { activity, stage ->
            if (activity is MainActivity && matches(activity, stage)) reached.countDown()
        }
        instrumentation.runOnMainSync {
            monitor.addLifecycleCallback(callback)
        }
        try {
            instrumentation.runOnMainSync(action)
            check(reached.await(10, TimeUnit.SECONDS)) { "Delivery Activity did not reach its expected lifecycle state." }
        } finally {
            instrumentation.runOnMainSync { monitor.removeLifecycleCallback(callback) }
        }
    }

    private fun <T> onScreen(block: (MainActivity) -> T): T {
        if (boundedDeliveryObservation) {
            val result = AtomicReference<Result<T>>()
            val done = CountDownLatch(1)
            Handler(Looper.getMainLooper()).post {
                result.set(runCatching {
                    val monitor = androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                    val activity = listOf(androidx.test.runner.lifecycle.Stage.RESUMED,
                        androidx.test.runner.lifecycle.Stage.STARTED, androidx.test.runner.lifecycle.Stage.STOPPED,
                        androidx.test.runner.lifecycle.Stage.CREATED).asSequence()
                        .flatMap { monitor.getActivitiesInStage(it).asSequence() }
                        .filterIsInstance<MainActivity>().firstOrNull()
                        ?: error("No live delivery-test Activity is available.")
                    activityRoot = activity.window.decorView.rootView
                    block(activity)
                })
                done.countDown()
            }
            check(done.await(10, TimeUnit.SECONDS)) { "Delivery UI observation did not reach the main looper." }
            return requireNotNull(result.get()).getOrThrow()
        }
        val value = AtomicReference<T>()
        requireNotNull(scenario).onActivity { activityRoot = it.window.decorView.rootView; value.set(block(it)) }
        return value.get()
    }
    private fun dialogButton(label: String): Button? {
        fun find(view: View): Button? {
            if (view is Button && view.text.toString() == label) return view
            if (view is ViewGroup) for (index in 0 until view.childCount) find(view.getChildAt(index))?.let { return it }
            return null
        }

        return WindowInspector.getGlobalWindowViews().filter { it.rootView !== activityRoot }.firstNotNullOfOrNull(::find)
    }
    private fun dialogList(): ListView? {
        fun find(view: View): ListView? {
            if (view is ListView) return view
            if (view is ViewGroup) for (index in 0 until view.childCount) find(view.getChildAt(index))?.let { return it }
            return null
        }
        return WindowInspector.getGlobalWindowViews().filter { it.rootView !== activityRoot }.firstNotNullOfOrNull(::find)
    }
    private fun await(message: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 120_000
        while (!condition() && SystemClock.elapsedRealtime() < deadline) Thread.sleep(50)
        val satisfied = condition()
        if (!satisfied) ledger.put("failure", message).put("lastUiDiagnostics", onScreen { it.editorUiDiagnostics() })
        assertTrue(message + "\n" + jobs.record.value?.message.orEmpty() +
            onScreen { "\n" + it.editorUiDiagnostics() }, satisfied)
    }
    private val outputFlags get() = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
    private fun prepareDestination(extension: String = "mp4") {
        require(extension in setOf("mp4", "srt", "vtt"))
        documentId = "${id()}.$extension"
        destination = Uri.parse("content://${ServiceExportProvider.AUTHORITY}/document/$documentId")
        admin("fixture-create")
        val token = id()
        val complete = AtomicBoolean()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.getStringExtra("completionToken") == token) complete.set(true)
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter("org.libreframe.app.test.GRANT_COMPLETE"),
            ContextCompat.RECEIVER_EXPORTED)
        try {
            instrumentation.context.startActivity(Intent()
                .setClassName("org.libreframe.app.test", FixtureGrantActivity::class.java.name)
                .setData(destination).putExtra("write", true).putExtra("completionToken", token)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            await("Fresh output read/write offer did not finish.") { complete.get() }
        } finally { context.unregisterReceiver(receiver) }
    }
    private fun admin(method: String): Bundle {
        val done = CountDownLatch(1)
        var code = Activity.RESULT_CANCELED
        var response: Bundle? = null
        context.sendOrderedBroadcast(Intent(ServiceExportAdminReceiver.ACTION).apply {
            component = ComponentName("org.libreframe.app.test", ServiceExportAdminReceiver::class.java.name)
            putExtra(ServiceExportAdminReceiver.EXTRA_METHOD, method)
            putExtra(ServiceExportAdminReceiver.EXTRA_DOCUMENT_ID, requireNotNull(documentId))
        }, null, object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                code = resultCode
                response = getResultExtras(false)
                done.countDown()
            }
        }, Handler(Looper.getMainLooper()), Activity.RESULT_CANCELED, null, null)
        check(done.await(10, TimeUnit.SECONDS) && code == Activity.RESULT_OK) { "Owned output fixture rejected $method." }
        return requireNotNull(response?.getBundle(ServiceExportAdminReceiver.EXTRA_RESULT))
    }
    private fun id() = UUID.randomUUID().toString()
}
