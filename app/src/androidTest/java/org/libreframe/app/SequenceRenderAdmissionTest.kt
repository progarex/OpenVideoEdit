package org.libreframe.app

import android.content.ContextWrapper
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class SequenceRenderAdmissionTest {
    private lateinit var context: ContextWrapper
    private lateinit var root: File
    private var previousGrants = emptySet<Uri>()
    private val sources = mutableListOf<ProjectSource>()

    @Before fun setUp() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(base.cacheDir, "render-admission-${id()}").apply { check(mkdirs()) }
        context = object : ContextWrapper(base) {
            override fun getFilesDir() = File(root, "files").apply { check(isDirectory || mkdirs()) }
            override fun getCacheDir() = File(root, "cache").apply { check(isDirectory || mkdirs()) }
        }
        previousGrants = base.contentResolver.persistedUriPermissions.map { it.uri }.toSet()
    }

    @After fun tearDown() {
        sources.map { Uri.parse(it.uri) }.distinct().filter { it !in previousGrants }.forEach {
            MediaAccess(context).releaseRead(it)
        }
        assertTrue(root.deleteRecursively())
    }

    @Test fun nestedPlannerAndExportRetainOneValidatedAdmission() {
        val project = project()
        val trace = SequenceRenderTrace()
        val workspace = RenderWorkspace(id(), project.sources.map { it.id })
        val output = File(root, "nested-export.mp4").apply { check(createNewFile()) }
        val renderer = Media3SequenceRenderer(context)
        try {
            SequenceRenderSession.acquire(trace).use { owner ->
                owner.withOwner {
                    val plan = SequenceRenderPlanner(context).plan(project, 0)
                    val receipt = renderer.execute(RenderApproval(plan, true), Uri.fromFile(output), workspace) { false }
                    assertEquals(18, receipt.videoFrameCount)
                    assertEquals(1, trace.snapshot().activeResources.getValue("session"))
                    assertFalse(trace.snapshot().workspacePinned)
                }
            }
        } finally { renderer.cleanup(workspace, trace) }
        assertClosed(trace)
        assertEquals(output.length(), trace.snapshot().destinationBytesWritten)
    }

    @Test fun nestedPlannerAndActualPreviewRetainOneValidatedAdmission() {
        val project = project()
        val trace = SequenceRenderTrace()
        SequenceRenderSession.acquire(trace).use { owner ->
            owner.withOwner {
                val plan = SequenceRenderPlanner(context).plan(project, 0)
                val frame = Media3HeadlessSequencePreview(context).captureFrame(plan, 0, { false })
                try { assertEquals(0L, frame.actualPresentationTimeUs) } finally { frame.bitmap.recycle() }
                assertEquals(1, trace.snapshot().activeResources.getValue("session"))
            }
        }
        assertClosed(trace)
    }

    @Test fun nestedAudioReviewAndAuditionCloseOwnerBeforeReleasingAdmission() {
        val project = project(channels = 2)
        val store = ProjectStore(context)
        store.create(project)
        val trace = SequenceRenderTrace()
        try {
            SequenceRenderSession.acquire(trace).use { owner ->
                owner.withOwner {
                    val review = store.reviewAudio(project.id, 0, id(),
                        AudioChange(mapOf(project.sequence.clips.single().id to ClipAudio(false, -6000))))
                    assertTrue(review.diagnostics.toString(), review.canAudition)
                    SequenceAudioAudition(context).prepare(review, { false }, { true }).use {
                        val active = trace.snapshot()
                        assertTrue(active.workspacePinned)
                        assertEquals(1, active.activeResources.getValue("auditionTrack"))
                        assertEquals(1, active.activeResources.getValue("engineOwner"))
                    }
                    assertEquals(1, trace.snapshot().activeResources.getValue("session"))
                    assertFalse(trace.snapshot().workspacePinned)
                    assertEquals(0, trace.snapshot().activeResources.getValue("engineOwner"))
                }
            }
        } finally { store.delete(project.id) }
        assertClosed(trace)
        assertTrue(trace.snapshot().peakPcmBytes > 0)
    }

    @Test fun competingPlannerRejectsBeforeOpeningAnySource() {
        val source = ProjectSource(id(), "content://unavailable/source", "missing.mp4", 1_000_000)
        val project = EditProject(id(), "Admission", EditSequence(id(), listOf(source),
            listOf(SequenceClip(id(), source.id, 0, 1_000_000, 0))))
        val trace = SequenceRenderTrace()
        SequenceRenderSession.acquire(trace).use { owner ->
            owner.withOwner {
                val failure = AtomicReference<Throwable?>()
                val worker = Thread {
                    try { SequenceRenderPlanner(context).plan(project, 0) }
                    catch (error: Throwable) { failure.set(error) }
                }
                worker.start()
                worker.join(5_000)
                assertFalse(worker.isAlive)
                assertTrue(failure.get()?.message.orEmpty(), failure.get() is IllegalStateException)
                assertTrue(failure.get()?.message.orEmpty().contains("Only one sequence"))
                assertEquals(0, trace.snapshot().peakResources.getValue("originalDescriptor"))
            }
        }
        assertClosed(trace)
    }

    private fun project(channels: Int = 0): EditProject {
        val source = SequenceRenderFixtures.source(context, 1, channels = channels).also(sources::add)
        return EditProject(id(), "Nested admission", EditSequence(id(), listOf(source),
            listOf(SequenceClip(id(), source.id, 100_000, 700_000, 0))))
    }

    private fun assertClosed(trace: SequenceRenderTrace) {
        val snapshot = trace.snapshot()
        assertTrue(snapshot.toString(), snapshot.activeResources.values.all { it == 0 })
        assertEquals(0L, snapshot.pcmBytes)
        assertEquals(0L, snapshot.workspaceBytes)
        assertFalse(snapshot.workspacePinned)
        assertEquals(1, snapshot.peakResources.getValue("session"))
    }

    private fun id() = UUID.randomUUID().toString()
}
