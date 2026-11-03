package org.libreframe.app

import android.app.Activity
import android.app.Instrumentation
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.widget.Button
import android.widget.TextView
import android.widget.EditText
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.button.MaterialButton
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
    private val journalNames = listOf("editor-session.json", "export-job.json") +
        (1..5).map { "editor-session.json.v$it" } + (1..2).map { "export-job.json.v$it" }
    private var originals = emptyMap<String, ByteArray?>()
    private var scenario: ActivityScenario<MainActivity>? = null
    private var activityRoot: View? = null
    private lateinit var project: EditProject
    private var sourceHash: String? = null
    private var oldGrants = emptySet<Uri>()
    private val ownedProjects = mutableListOf<String>()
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
        val job = ExportJobStore(context).load().record
        check(job?.workspace == null && (job?.ownedDestinationFlags ?: 0) == 0) { "A prior job still owns resources." }
        val previous = journal.load()
        check(previous.picker == null && previous.relink == null && previous.pendingMusic == null &&
            previous.pendingSegmentSplit == null) { "Do not discard a pre-existing pending edit." }
        originals = journalNames.associateWith { AtomicTextFile(File(context.filesDir, it)).readBytes() }
        oldGrants = context.contentResolver.persistedUriPermissions.map { it.uri }.toSet()
        val fixtureUri = Uri.parse("content://org.libreframe.app.test.media/render-a-mono.mp4")
        check(store.sourceUsage(fixtureUri.toString()) == SourceUsage.UNUSED) { "The fixture is referenced by another project." }
        val source = SequenceRenderFixtures.source(context, 1, channels = 1)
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
            scenario?.close()
            sourceHash?.let { assertEquals(it, SequenceRenderFixtures.hash(context, Uri.parse(project.sources.first().uri))) }
        } finally {
            try {
                ownedProjects.forEach { if (store.get(it) != null) store.delete(it) }
                if (documentId != null) admin("fixture-cleanup")
            } finally {
                originals.forEach { (name, bytes) ->
                    val file = File(context.filesDir, name)
                    if (bytes == null) { if (file.exists()) check(file.delete()) }
                    else AtomicTextFile(file).writeBytes(bytes)
                }
                if (originals.isNotEmpty()) jobs.restore()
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

    private fun saved() = requireNotNull(store.readEditState(project.id))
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
                if (intent.action != Intent.ACTION_OPEN_DOCUMENT) return null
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
        onScreen { it.findViewById<Button>(id)?.isEnabled == true }
    }
    private fun assertUnsupportedInspectorsAbsent() = onScreen {
        for (id in listOf(R.id.editor_trim_controls, R.id.editor_title_text, R.id.editor_audio_source_gain_input)) {
            assertNull(it.findViewById<View>(id))
        }
        true
    }
    private fun <T> onScreen(block: (MainActivity) -> T): T {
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
    private fun prepareDestination() {
        documentId = "${id()}.mp4"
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
