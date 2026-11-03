package org.libreframe.app

import android.accessibilityservice.AccessibilityService
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.VideoView
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class EditorRecoveryTest {
    private lateinit var project: EditProject
    private var originalJournal: String? = null
    private lateinit var scenario: ActivityScenario<MainActivity>

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val journalFile = File(context.filesDir, "editor-session.json")
        originalJournal = AtomicTextFile(journalFile).read()
        project = EditProject.create("Recovery test", "content://missing/test-fixture", "test.mp4", 10_000_123)
        ProjectStore(context).save(project)
        EditorJournal(context).save(EditorSession(projectId = project.id))
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    @After
    fun tearDown() {
        scenario.close()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        for (suffix in listOf(".json", ".json.new", ".json.bak", ".json.v1", ".json.v2", ".json.v3")) {
            File(File(context.filesDir, "projects"), "${project.id}$suffix").delete()
        }
        val file = File(context.filesDir, "editor-session.json")
        originalJournal?.let { AtomicTextFile(file).write(it) } ?: file.delete()
        context.contentResolver.persistedUriPermissions.filter { it.uri.authority == "org.libreframe.app.test.media" }
            .forEach { MediaAccess(context).releaseRead(it.uri) }
    }

    @Test
    fun validEditIsDurableBeforeSavedAcknowledgement() {
        scenario.onActivity { screen ->
            screen.findViewById<EditText>(R.id.trim_start).setText("2000")
            val stored = ProjectStore(screen).get(project.id)!!
            assertEquals(2_000_000L, stored.trimStartUs)
            assertEquals(10_000_123L, stored.trimEndUs)
            assertEquals("Saved on this device.", screen.findViewById<TextView>(R.id.draft_status).text.toString())
            screen.findViewById<EditText>(R.id.trim_end).setText("1000")
            assertTrue(screen.findViewById<TextView>(R.id.draft_status).text.startsWith("Not saved:"))
            assertEquals("1000", screen.findViewById<EditText>(R.id.trim_end).text.toString())
            assertEquals(stored, ProjectStore(screen).get(project.id))
        }
    }

    @Test
    fun recreationKeepsInvalidInputAndLastAcknowledgedEdit() {
        scenario.onActivity { screen ->
            screen.findViewById<EditText>(R.id.trim_start).setText("2000")
            screen.findViewById<EditText>(R.id.trim_end).setText("")
        }
        scenario.recreate()
        scenario.onActivity { screen ->
            assertEquals("2000", screen.findViewById<EditText>(R.id.trim_start).text.toString())
            assertEquals("", screen.findViewById<EditText>(R.id.trim_end).text.toString())
            assertTrue(screen.findViewById<TextView>(R.id.draft_status).text.startsWith("Not saved:"))
            assertEquals(2_000_000L, ProjectStore(screen).get(project.id)!!.trimStartUs)
        }
    }

    @Test
    fun pendingExportPickerKeepsProjectAcrossRecreation() {
        scenario.onActivity { screen ->
            val owner = ViewModelProvider(screen)[EditorViewModel::class.java]
            owner.updateSession(owner.session.copy(picker = Picker.EXPORT, pendingProjectId = project.id))
        }
        scenario.recreate()
        scenario.onActivity { screen ->
            val owner = ViewModelProvider(screen)[EditorViewModel::class.java]
            assertEquals(Picker.EXPORT, owner.session.picker)
            assertEquals(project.id, owner.session.pendingProjectId)
            assertEquals(project.id, EditorJournal(InstrumentationRegistry.getInstrumentation().targetContext).load().pendingProjectId)
        }
    }

    @Test
    fun failedSaveRetainsInputWithoutAcknowledgingIt() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(File(context.filesDir, "projects"), "${project.id}.json")
        withDeniedWrite(file) {
            scenario.onActivity { screen ->
                screen.findViewById<EditText>(R.id.trim_start).setText("2000")
                assertEquals("2000", screen.findViewById<EditText>(R.id.trim_start).text.toString())
                assertTrue(screen.findViewById<TextView>(R.id.draft_status).text.startsWith("Not saved:"))
                assertEquals(0L, ProjectStore(screen).get(project.id)!!.trimStartUs)
            }
        }
    }

    @Test
    fun reopeningSequenceKeepsTheWholeDraftAndDoesNotShowSingleClipTools() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val first = project.sequence.clips.single()
        val second = first.copy(id = java.util.UUID.randomUUID().toString(), projectStartUs = first.projectEndUs)
        project = project.copy(sequence = EditSequence(project.sequence.id, project.sources, listOf(first, second)))
        writeProjectFixture(context, project)
        scenario.recreate()
        scenario.onActivity { screen ->
            assertNull(screen.findViewById<EditText>(R.id.trim_start))
            assertNull(findButton(screen.window.decorView, "Export trimmed MP4"))
            assertNotNull(findButton(screen.window.decorView, project.name))
            assertEquals(project, ProjectStore(screen).get(project.id))
            assertNull(ViewModelProvider(screen)[EditorViewModel::class.java].session.exportApproval)
        }
    }

    @Test
    fun actualExportPickerCancellationClearsRecoveredState() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val uri = MediaFixtures.grant("long.mp4")
        val access = MediaAccess(instrumentation.targetContext)
        access.acquireRead(uri, MediaFixtures.flags)
        val source = access.probe(uri)
        project = ProjectStore(instrumentation.targetContext).commitFixture(
            project.withSource(source.uri, source.displayName, source.durationUs), EditKind.RELINK,
        ).project
        reopenInjectedProject()
        scenario.onActivity { screen ->
            screen.findViewById<EditText>(R.id.trim_end).setText((project.trimEndUs / 1_000L).toString())
        }
        val sourceDeadline = System.currentTimeMillis() + 20_000
        var exportReady = false
        while (!exportReady && System.currentTimeMillis() < sourceDeadline) {
            scenario.onActivity { screen ->
                exportReady = requireNotNull(findButton(screen.window.decorView, "Export trimmed MP4")).isEnabled
            }
            if (!exportReady) Thread.sleep(100)
        }
        assertTrue("Source preflight did not enable export.", exportReady)
        lateinit var originalScreen: MainActivity
        scenario.onActivity { screen ->
            originalScreen = screen
            requireNotNull(findButton(screen.window.decorView, "Export trimmed MP4")).performClick()
        }
        awaitCondition {
            var ready = false
            scenario.onActivity {
                val owner = ViewModelProvider(it)[EditorViewModel::class.java]
                ready = !owner.isMediaBusy && owner.session.exportApproval != null
            }
            ready
        }
        val reviewed = requireNotNull(EditorJournal(instrumentation.targetContext).load().exportApproval)
        assertFalse(reviewed.confirmed)
        assertNull(EditorJournal(instrumentation.targetContext).load().picker)
        scenario.recreate()
        instrumentation.waitForIdleSync()
        scenario.onActivity { originalScreen = it }
        assertEquals(reviewed, EditorJournal(instrumentation.targetContext).load().exportApproval)
        clickDialogButton("Confirm and choose destination")
        awaitCondition { EditorJournal(instrumentation.targetContext).load().picker == Picker.EXPORT }
        assertEquals(Picker.EXPORT, EditorJournal(instrumentation.targetContext).load().picker)
        var pickerPackage = ""
        awaitCondition {
            val root = instrumentation.uiAutomation.rootInActiveWindow ?: return@awaitCondition false
            val packageName = root.packageName?.toString() ?: return@awaitCondition false
            val save = root.findAccessibilityNodeInfosByText("Save").any { it.isClickable }
            if (packageName != instrumentation.targetContext.packageName && save) {
                pickerPackage = packageName
                true
            } else false
        }
        instrumentation.runOnMainSync { originalScreen.recreate() }
        instrumentation.waitForIdleSync()
        awaitCondition { instrumentation.uiAutomation.rootInActiveWindow?.packageName?.toString() == pickerPackage }
        val deadline = System.currentTimeMillis() + 10_000
        var lastBack = 0L
        while (EditorJournal(instrumentation.targetContext).load().picker != null && System.currentTimeMillis() < deadline) {
            if (instrumentation.uiAutomation.rootInActiveWindow?.packageName?.toString() == pickerPackage &&
                System.currentTimeMillis() - lastBack >= 750) {
                assertTrue(instrumentation.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))
                lastBack = System.currentTimeMillis()
            }
            Thread.sleep(100)
        }
        assertNull(activeWindowDescription(), EditorJournal(instrumentation.targetContext).load().picker)
        assertNull(EditorJournal(instrumentation.targetContext).load().pendingProjectId)
        assertEquals(project, ProjectStore(instrumentation.targetContext).get(project.id))
        scenario.onActivity { assertNotSame(originalScreen, it) }
        access.releaseRead(uri)
    }

    @Test
    fun effectiveRangeReviewSurvivesRecreationAndPreviewStopsAtItsEnd() = checkRangePreview(false)

    @Test
    fun effectiveRangePreviewFinishesAtSourceEnd() = checkRangePreview(true)

    private fun checkRangePreview(throughSourceEnd: Boolean) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val uri = MediaFixtures.grant("long.mp4")
        val access = MediaAccess(context)
        access.acquireRead(uri, MediaFixtures.flags)
        val source = access.probe(uri)
        val store = ProjectStore(context)
        project = store.commitFixture(
            project.withSource(source.uri, source.displayName, source.durationUs), EditKind.RELINK,
        ).project
        project = store.commitFixture(
            project.withTrim(100_000, if (throughSourceEnd) source.durationUs else 900_000),
        ).project
        reopenInjectedProject()
        val plan = ExportPlanner(context).plan(project)
        val approval = ExportApproval(
            project, plan.effectiveStartUs, plan.effectiveEndUs, plan.sourceFingerprint,
            projectRevision = requireNotNull(ProjectStore(context).readEditState(project.id)).revision,
        )
        scenario.onActivity {
            val owner = ViewModelProvider(it)[EditorViewModel::class.java]
            owner.updateSession(owner.session.copy(exportApproval = approval))
        }
        scenario.recreate()
        assertEquals(approval, EditorJournal(context).load().exportApproval)
        assertFalse(EditorJournal(context).load().exportApproval!!.confirmed)
        clickDialogButton("Preview range")
        awaitCondition {
            var playing = false
            scenario.onActivity { playing = it.findViewById<VideoView>(R.id.source_preview).isPlaying }
            playing
        }
        var playbackState = "Preview has not been inspected."
        awaitCondition({ playbackState }) {
            var stopped = false
            scenario.onActivity {
                val video = it.findViewById<VideoView>(R.id.source_preview)
                playbackState = "Playing=${video.isPlaying}, position=${video.currentPosition} ms, effective end=${approval.effectiveEndUs} us"
                val complete = it.findViewById<TextView>(R.id.range_preview_status).text.toString() ==
                    it.getString(R.string.range_preview_complete)
                stopped = complete && !video.isPlaying &&
                    (approval.effectiveEndUs == source.durationUs ||
                        video.currentPosition.toLong() * 1_000 >= approval.effectiveEndUs - 50_000)
            }
            stopped
        }
        if (approval.effectiveEndUs != source.durationUs) {
            scenario.onActivity {
                assertTrue(it.findViewById<VideoView>(R.id.source_preview).currentPosition.toLong() * 1_000 <=
                    approval.effectiveEndUs + 100_000)
            }
        }
        assertNull(EditorJournal(context).load().picker)
        assertEquals(approval, EditorJournal(context).load().exportApproval)
        assertFalse(ExportJobs.get(context.applicationContext).isBusy)
        access.releaseRead(uri)
    }

    @Test
    fun missingSourceRemainsEditableAndOffersRelinkWithoutExport() {
        awaitCondition {
            var finished = false
            scenario.onActivity { screen ->
                finished = screen.findViewById<TextView>(R.id.source_status).text.contains("missing or revoked")
            }
            finished
        }
        scenario.onActivity { screen ->
            assertNotNull(findButton(screen.window.decorView, "Relink source video"))
            assertFalse(requireNotNull(findButton(screen.window.decorView, "Export trimmed MP4")).isEnabled)
            screen.findViewById<EditText>(R.id.trim_start).setText("1000")
            assertEquals(1_000_000L, ProjectStore(screen).get(project.id)!!.trimStartUs)
        }
    }

    @Test
    fun replacementDialogSurvivesRecreationAndOnlySavesAfterConfirmation() {
        lateinit var owner: EditorViewModel
        scenario.onActivity { owner = ViewModelProvider(it)[EditorViewModel::class.java] }
        val uri = MediaFixtures.grant("short.mp4")
        owner.prepareRelink(project.id, uri, MediaFixtures.flags)
        scenario.recreate()
        assertEquals(project, ProjectStore(InstrumentationRegistry.getInstrumentation().targetContext).get(project.id))
        scenario.recreate()
        assertEquals(project, ProjectStore(InstrumentationRegistry.getInstrumentation().targetContext).get(project.id))
        clickDialogButton("Replace source and save")
        awaitCondition { !owner.isMediaBusy && owner.session.relink == null }
        val updated = ProjectStore(InstrumentationRegistry.getInstrumentation().targetContext).get(project.id)!!
        assertEquals(project.id, updated.id)
        assertEquals(project.name, updated.name)
        assertEquals(uri.toString(), updated.sourceUri)
        assertEquals(0L, updated.trimStartUs)
        assertEquals(updated.sourceDurationUs, updated.trimEndUs)
    }

    @Test
    fun deletingProjectFromEditorRequiresConfirmation() {
        scenario.onActivity { screen ->
            requireNotNull(findButton(screen.window.decorView, "Delete this project")).performClick()
        }
        assertEquals(project, ProjectStore(InstrumentationRegistry.getInstrumentation().targetContext).get(project.id))
        clickDialogButton("Delete project")
        awaitCondition {
            ProjectStore(InstrumentationRegistry.getInstrumentation().targetContext).get(project.id) == null
        }
        assertNull(EditorJournal(InstrumentationRegistry.getInstrumentation().targetContext).load().projectId)
    }

    private fun reopenInjectedProject() {
        // Fixture replacement is a fresh open, not restoration of the previous revision's raw input.
        scenario.close()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        scenario.onActivity { screen ->
            assertEquals(project, ProjectStore(screen).get(project.id))
            assertEquals(project.id, ViewModelProvider(screen)[EditorViewModel::class.java].session.projectId)
            assertEquals("Saved on this device.", screen.findViewById<TextView>(R.id.draft_status).text.toString())
        }
    }

    private fun clickDialogButton(label: String) {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        awaitCondition(message = { "Dialog button '$label' unavailable. ${activeWindowDescription()}" }) {
            val root = automation.rootInActiveWindow ?: return@awaitCondition false
            val button = root.findAccessibilityNodeInfosByText(label.uppercase()).firstOrNull {
                it.text?.toString()?.equals(label, ignoreCase = true) == true && it.isClickable
            }

            button?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        }
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
    }

    private fun activeWindowDescription(): String {
        val root = InstrumentationRegistry.getInstrumentation().uiAutomation.rootInActiveWindow
            ?: return "No active accessibility window."
        val queue = java.util.ArrayDeque<AccessibilityNodeInfo>().apply { add(root) }
        val labels = mutableListOf<String>()
        var visited = 0
        while (queue.isNotEmpty() && visited++ < 150) {
            val node = queue.removeFirst()
            node.text?.let { labels += it.toString().take(100) }
            for (index in 0 until node.childCount) node.getChild(index)?.let(queue::add)
        }
        return "Active package: ${root.packageName}; labels: $labels"
    }

    private fun awaitCondition(message: () -> String = { "Device condition did not become true." }, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 15_000
        while (!condition()) {
            assertTrue(message(), SystemClock.elapsedRealtime() < deadline)
            Thread.sleep(100)
        }
    }

    private fun findButton(view: View, label: String): Button? {
        if (view is Button && view.text.toString() == label) return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                findButton(view.getChildAt(index), label)?.let { return it }
            }
        }
        return null
    }
}
