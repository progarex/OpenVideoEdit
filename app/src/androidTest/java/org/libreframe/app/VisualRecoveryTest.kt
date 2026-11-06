package org.libreframe.app

import android.content.ContextWrapper
import android.content.ContentResolver
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.Handler
import android.os.HandlerThread
import android.graphics.PixelFormat
import android.media.ImageReader
import android.system.Os
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class VisualRecoveryTest {
    private lateinit var root: File
    private lateinit var context: ContextWrapper
    private lateinit var store: ProjectStore
    private lateinit var project: EditProject
    @Before fun setUp() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(base.filesDir, "visual-recovery-${UUID.randomUUID()}").apply { check(mkdirs()) }
        context = object : ContextWrapper(base) { override fun getFilesDir() = root }
        store = ProjectStore(context)
        project = EditProject.create("Visual", "content://owned/original", "original.mp4", 1_000_000)
    }
    @After fun tearDown() { assertTrue(root.deleteRecursively()) }

    @Test fun readerCloseWaitsUntilOwnerRelinquishesItsCurrentImage() {
        val owner = HandlerThread("VisualOwnedImageTest").apply { start() }
        val handler = Handler(owner.looper)
        val reader = ImageReader.newInstance(4, 4, PixelFormat.RGBA_8888, 2)
        val processing = CountDownLatch(1)
        val finishProcessing = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>()
        var closer: Thread? = null
        try {
            reader.setOnImageAvailableListener({ available ->
                val image = available.acquireNextImage() ?: return@setOnImageAvailableListener
                image.use {
                    try {
                        val nativeTimestamp = it.timestamp
                        processing.countDown()
                        check(finishProcessing.await(5, TimeUnit.SECONDS))
                        assertEquals(nativeTimestamp, it.timestamp)
                    } catch (error: Throwable) { failure.set(error) }
                }
            }, handler)
            val canvas = reader.surface.lockCanvas(null)
            canvas.drawColor(0xff336699.toInt())
            reader.surface.unlockCanvasAndPost(canvas)
            assertTrue(processing.await(5, TimeUnit.SECONDS))
            closer = Thread({
                try { closeVisualReaderOnOwner(reader, handler) } catch (error: Throwable) { failure.set(error) }
                finally { closed.countDown() }
            }, "VisualImageCloseTest").apply { start() }
            assertFalse("Reader closed while its owner still held an Image.", closed.await(50, TimeUnit.MILLISECONDS))
            finishProcessing.countDown()
            assertTrue(closed.await(5, TimeUnit.SECONDS))
            assertNull(failure.get())
        } finally {
            finishProcessing.countDown()
            closer?.join(5_000)
            if (closed.count > 0) closeVisualReaderOnOwner(reader, handler)
            owner.quitSafely()
            owner.join(5_000)
            assertFalse(owner.isAlive)
        }
    }

    @Test fun copyPlannerExporterAndApprovalRejectExplicitNeutralAndNonneutralVisualsBeforeAccess() {
        val guarded = object : ContextWrapper(context) {
            override fun getContentResolver(): ContentResolver =
                throw AssertionError("COPY guard attempted source or destination provider access.")
        }
        val destination = File(root, "existing-output.mp4").apply { writeText("Protected existing output") }
        val original = destination.readBytes()
        val neutral = project.withVisuals(VisualChange(CanvasVisual()))
        val picture = project.withVisuals(VisualChange(
            clips = mapOf(project.sequence.clips.single().id to ClipVisual(mirrorX = true)),
        ))
        val copyPlan = ExportPlan(0, project.sourceDurationUs, 0, project.sourceDurationUs,
            "unused-proof", project.sourceUri, project.sourceDurationUs)
        fun rejectsVisual(action: () -> Unit) {
            val error = assertThrows(IllegalArgumentException::class.java) { action() }
            assertTrue("Wrong COPY rejection: ${error.message}", error.message.orEmpty().contains("visual", ignoreCase = true))
        }
        for (visual in listOf(neutral, picture)) {
            assertTrue(visual.supportsSingleClipWorkflow)
            assertTrue(visual.hasVisualEdits)
            rejectsVisual { ExportApproval(visual, 0, visual.sourceDurationUs, "unused-proof", true) }
            rejectsVisual { ExportPlanner(guarded).plan(visual) }
            rejectsVisual { TrimExporter(guarded).export(visual, Uri.fromFile(destination), { false }) }
            rejectsVisual { TrimExporter(guarded).export(visual, Uri.fromFile(destination), { false }, copyPlan) }
            ParcelFileDescriptor.open(destination, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                rejectsVisual { ExportPlanner(guarded).inspect(descriptor, visual, { false }) }
            }
            assertArrayEquals(original, destination.readBytes())
        }
    }

    @Test fun legacyFourHistoryMigratesWithExactRecoveryBytesAndAllSourceReferences() {
        val initial = ProjectEditState(project)
        val replaced = EditCommands.apply(initial, 0, "relink", EditAction.ReplaceProject(
            project.withSource("content://owned/replacement", "replacement.mp4", 1_000_000), EditKind.RELINK))
        val undone = EditCommands.apply(replaced, 1, "undo", EditAction.Undo)
        val legacy = legacyFour(undone).toString(2).toByteArray(Charsets.UTF_8)
        file().writeBytes(legacy)
        assertEquals(undone, store.readEditState(project.id))
        val changed = store.commit(project.id, 2, "visual", EditAction.SetVisuals(
            VisualChange(CanvasVisual(CanvasAspect.PORTRAIT, 0x336699),
                mapOf(project.sequence.clips.single().id to ClipVisual(rotationDegrees = 270, exposureEv = -.5)))))
        assertArrayEquals(legacy, File(checkNotNull(file().parentFile), "${file().name}.v4").readBytes())
        assertEquals(ProjectEditStateJson.VERSION.toLong(), JSONObject(file().readText()).longValue("schemaVersion"))
        assertEquals(7L, JSONObject(file().readText()).getJSONObject("project").longValue("schemaVersion"))
        assertEquals(changed, ProjectStore(context).readEditState(project.id))
        store.commit(project.id, changed.revision, "reset", EditAction.ResetHistory)
        assertEquals(SourceUsage.USED, store.sourceUsage("content://owned/replacement"))
        val released = store.delete(project.id)
        assertEquals(setOf("content://owned/original", "content://owned/replacement"), released)
        assertFalse(file().exists())
    }

    @Test fun deniedSaveAndBackupOnlyRecoveryKeepAcceptedVisualGraphAndReceipt() {
        val created = store.create(project)
        val changed = store.commit(project.id, created.revision, "visual", EditAction.SetVisuals(VisualChange(
            CanvasVisual(CanvasAspect.SQUARE), mapOf(created.selectedClipId!! to ClipVisual(mirrorX = true)))))
        val bytes = file().readBytes()
        val directory = checkNotNull(file().parentFile)
        val mode = Os.stat(directory.path).st_mode and 0x1ff
        val fileMode = Os.stat(file().path).st_mode and 0x1ff
        try {
            Os.chmod(directory.path, 0x140)
            Os.chmod(file().path, 0x100)
            assertThrows("The real AtomicFile write must be denied before testing the command.", Exception::class.java) {
                AtomicTextFile(file()).writeBytes(bytes)
            }
            assertThrows(Exception::class.java) {
                store.commit(project.id, changed.revision, "denied", EditAction.SetVisuals(VisualChange(CanvasVisual(rgb = 0xffffff))))
            }
        } finally {
            Os.chmod(directory.path, mode)
            file().takeIf(File::exists)?.let { Os.chmod(it.path, fileMode) }
        }
        assertArrayEquals(bytes, file().readBytes())
        assertEquals(changed, ProjectStore(context).readEditState(project.id))
        assertTrue(file().renameTo(File(directory, "${file().name}.bak")))
        file().writeText("{interrupted")
        assertEquals(changed, ProjectStore(context).readEditState(project.id))
        assertArrayEquals(bytes, file().readBytes())
    }

    @Test fun strictCodecsNeverFlattenVisualsOrAcceptUnknownFieldsAndTypes() {
        val created = store.create(project)
        val state = store.commit(project.id, 0, "visual", EditAction.SetVisuals(VisualChange(CanvasVisual(),
            mapOf(created.selectedClipId!! to ClipVisual(exposureEv = 1.0)))))
        assertThrows(IllegalArgumentException::class.java) { ProjectJson.encode(state.project) }
        val original = file().readBytes()
        for (mutate in listOf<(JSONObject) -> Unit>(
            { it.put("schemaVersion", ProjectEditStateJson.VERSION + 1) },
            { it.getJSONObject("project").getJSONObject("sequence").put("futureLayer", true) },
            { it.getJSONObject("project").getJSONObject("sequence").put("canvas", JSONObject.NULL) },
            { it.getJSONObject("project").getJSONObject("sequence").getJSONArray("clips")
                .getJSONObject(0).getJSONObject("visual").put("scale", "1.0") },
        )) {
            val json = JSONObject(String(original, Charsets.UTF_8))
            mutate(json)
            val rejected = json.toString().toByteArray(Charsets.UTF_8)
            file().writeBytes(rejected)
            assertThrows(Exception::class.java) { store.readEditState(project.id) }
            assertThrows(Exception::class.java) { store.commitVisuals(project.id, 1, "bad", VisualChange(CanvasVisual())) }
            assertArrayEquals(rejected, file().readBytes())
        }
    }

    private fun file(): File = File(root, "projects\\${project.id}.json".replace('\\', File.separatorChar)).also {
        val directory = checkNotNull(it.parentFile)
        check(directory.isDirectory || directory.mkdirs())
    }
    private fun legacyFour(state: ProjectEditState): JSONObject {
        fun legacy(json: JSONObject) {
            json.put("schemaVersion", 3)
            val sequence = json.getJSONObject("sequence")
            sequence.remove("staticTitle")
            sequence.remove("musicTrack")
            sequence.remove("canvas")
            val clips = sequence.getJSONArray("clips")
            repeat(clips.length()) {
                clips.getJSONObject(it).remove("visual"); clips.getJSONObject(it).remove("audio")
                clips.getJSONObject(it).remove("speedNumerator"); clips.getJSONObject(it).remove("speedDenominator")
            }
        }
        return JSONObject(ProjectEditStateJson.encode(state)).put("schemaVersion", 4).also { json ->
            legacy(json.getJSONObject("project"))
            val history = json.getJSONArray("history")
            repeat(history.length()) { legacy(history.getJSONObject(it).getJSONObject("before")); legacy(history.getJSONObject(it).getJSONObject("after")) }
            val action = json.optJSONObject("lastOperation")?.optJSONObject("action")
            action?.optJSONObject("project")?.let(::legacy)
        }
    }
}
