package org.libreframe.app

import android.graphics.drawable.BitmapDrawable
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inspector.WindowInspector
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.lifecycle.ViewModelProvider
import com.google.android.material.button.MaterialButton
import com.google.android.material.radiobutton.MaterialRadioButton
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class EditorTitleIntegrationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private var scenario: ActivityScenario<MainActivity>? = null
    private var project: EditProject? = null
    private var journal: ByteArray? = null
    private var captured = false
    private var oldGrants = emptySet<String>()
    private var originalHash: String? = null
    private val store get() = ProjectStore(context)

    @Before
    fun openGrantedTitleFixture() {
        assertFalse(ExportJobs.get(context).isBusy)
        journal = AtomicTextFile(File(context.filesDir, "editor-session.json")).readBytes()
        captured = true
        oldGrants = context.contentResolver.persistedUriPermissions.map { it.uri.toString() }.toSet()
        val source = SequenceRenderFixtures.source(context, sourceId = 1, labelledColor = true)
        val media = ProjectMedia(store, MediaAccess(context))
        project = media.import(media.select(android.net.Uri.parse(source.uri), MediaFixtures.flags))
        originalHash = hash()
        EditorJournal(context).save(EditorSession(projectId = requireNotNull(project).id))
        scenario = ActivityScenario.launch(MainActivity::class.java)
        await("The source did not qualify.") {
            var ready = false
            requireNotNull(scenario).onActivity {
                ready = it.findViewById<MaterialRadioButton>(R.id.editor_visual_fit)?.isEnabled == true
            }
            ready
        }
    }

    @After
    fun restoreOnlyOwnedState() {
        try {
            scenario?.close()
            originalHash?.let { assertEquals("Title editing changed the original.", it, hash()) }
        } finally {
            try { project?.let { store.delete(it.id) } } finally {
                try {
                    if (captured) {
                        val file = File(context.filesDir, "editor-session.json")
                        journal?.let { AtomicTextFile(file).writeBytes(it) } ?: file.delete()
                    }
                } finally {
                    context.contentResolver.persistedUriPermissions.filter {
                        it.uri.toString() !in oldGrants && it.uri.authority == "org.libreframe.app.test.media"
                    }.forEach { MediaAccess(context).releaseRead(it.uri) }
                }
            }
        }
    }

    @Test
    fun composingUnicodeSelectionAndInvalidTimingSurviveRecreationWithoutSave() {
        val before = saved()
        val text = "العربية 123\nעברית A\u0301 👩🏽‍💻 中文"
        TitleImeTrace.start()
        try {
            requireNotNull(scenario).onActivity {
                it.findViewById<MaterialButton>(R.id.editor_title_add).performClick()
                val input = it.findViewById<TitleTextInput>(R.id.editor_title_text)
                input.requestFocus()
                val connection = requireNotNull(input.onCreateInputConnection(EditorInfo()))
                connection.setComposingText(text, 1)
                connection.setSelection(2, 5)
                it.findViewById<TitleTextInput>(R.id.editor_title_end_input).setText("")
                assertEquals("Prepared live composition.\n${TitleImeTrace.dump()}", 0,
                    BaseInputConnection.getComposingSpanStart(checkNotNull(input.text)))
                val outgoing = checkNotNull(captureBundle(it).getBundle("titleRaw"))
                assertEquals("Outgoing composition before recreation.\n${TitleImeTrace.dump()}", 0, outgoing.getInt("composingStart"))
            }
            requireNotNull(scenario).recreate()
            requireNotNull(scenario).onActivity {
                val input = it.findViewById<TitleTextInput>(R.id.editor_title_text)
                assertEquals(text, input.text.toString())
                assertEquals(2, input.selectionStart)
                assertEquals(5, input.selectionEnd)
                val editable = checkNotNull(input.text)
                assertEquals("Restored live composition.\n${TitleImeTrace.dump()}", 0, BaseInputConnection.getComposingSpanStart(editable))
                assertEquals(text.length, BaseInputConnection.getComposingSpanEnd(editable))
                assertEquals("", it.findViewById<TitleTextInput>(R.id.editor_title_end_input).text.toString())
                assertFalse(it.findViewById<MaterialButton>(R.id.editor_title_apply).isEnabled)
                assertFalse(it.findViewById<MaterialButton>(R.id.editor_title_review).isEnabled)
            }
            assertEquals(before, saved())
        } finally { TitleImeTrace.stop() }
    }

    @Test
    fun legacyCanvasConsentCancellationIsNoOpAndApplyIsDurableBeforeAcknowledgement() {
        val before = saved()
        enter("Title 123")
        requestReview()
        dialog(R.string.editor_ui_keep_editing)
        assertEquals(before, saved())
        assertNull(saved().project.sequence.canvas)
        requestReview()
        dialog(R.string.editor_title_adopt_canvas)
        awaitReviewedFrame()
        assertEquals(before, saved())
        apply()
        awaitSaved(before.revision + 1)
        val accepted = saved()
        assertEquals(CanvasVisual(), accepted.project.sequence.canvas)
        assertEquals("Title 123", accepted.project.sequence.staticTitle?.text)
        assertEquals(1, accepted.history.size - before.history.size)
        assertTrue(accepted.lastOperation?.action is EditAction.SetTitle)
        requireNotNull(scenario).onActivity {
            assertEquals(it.getString(R.string.editor_title_saved),
                it.findViewById<TextView>(R.id.editor_title_status).text.toString())
        }
    }

    @Test
    fun applyUndoRedoAndDeleteKeepCanvasAndExactTitleGraph() {
        addAndApply()
        val accepted = saved()
        requireNotNull(scenario).onActivity { it.findViewById<MaterialButton>(R.id.editor_undo).performClick() }
        await("Undo did not restore the title-free legacy graph.") {
            saved().revision == accepted.revision + 1 && saved().project.sequence.staticTitle == null
        }
        await("Redo did not become reachable.") { buttonEnabled(R.id.editor_redo) }
        requireNotNull(scenario).onActivity { it.findViewById<MaterialButton>(R.id.editor_redo).performClick() }
        awaitSaved(accepted.revision + 2)
        assertEquals(accepted.project.sequence, saved().project.sequence)
        requireNotNull(scenario).onActivity { it.findViewById<MaterialButton>(R.id.editor_title_delete).performClick() }
        assertEquals("Opening the confirmation must not delete the title.", accepted.project.sequence, saved().project.sequence)
        dialog(R.string.editor_title_delete)
        await("Delete was not durable.") {
            saved().revision == accepted.revision + 3 && saved().project.sequence.staticTitle == null
        }
        assertEquals(accepted.project.sequence.canvas, saved().project.sequence.canvas)
        assertEquals(accepted.history.size + 1, saved().history.size)
    }

    @Test
    fun failedApplyRetainsExactOperationThroughRecreationAndRetryAddsOneHistoryEntry() {
        val before = saved()
        enter("Retry 123")
        requestReview()
        dialog(R.string.editor_title_adopt_canvas)
        awaitReviewedFrame()
        var operation: String? = null
        val file = File(File(context.filesDir, "projects"), "${before.project.id}.json")
        withDeniedWrite(file) {
            apply()
            await("Denied title write was not shown as failed.") {
                var failed = false
                requireNotNull(scenario).onActivity {
                    failed = it.findViewById<TextView>(R.id.editor_title_status).text.startsWith("Not saved:")
                    if (failed) operation = captureBundle(it).getString("titleOperation")
                }
                failed
            }
            assertNotNull(operation)
            assertEquals(before, saved())
        }
        requireNotNull(scenario).recreate()
        requireNotNull(scenario).onActivity {
            assertEquals("Retry 123", it.findViewById<TitleTextInput>(R.id.editor_title_text).text.toString())
            assertEquals(operation, captureBundle(it).getString("titleOperation"))
            it.findViewById<MaterialButton>(R.id.editor_title_retry).performClick()
        }
        awaitSaved(before.revision + 1)
        assertEquals(operation, saved().lastOperation?.operationId)
        assertEquals(before.history.size + 1, saved().history.size)
    }

    @Test
    fun staleReviewedTitleCannotOverwriteANewerRevisionOrLoseRawText() {
        val before = saved()
        enter("Retained raw title")
        requestReview()
        dialog(R.string.editor_title_adopt_canvas)
        awaitReviewedFrame()
        val newer = store.commit(before.project.id, before.revision, UUID.randomUUID().toString(),
            EditAction.ReplaceProject(before.project.withTrim(100_000, 1_600_000), EditKind.TRIM))
        apply()
        await("Stale title was not refused.") {
            var stale = false
            requireNotNull(scenario).onActivity {
                stale = it.findViewById<TextView>(R.id.editor_title_status).text.toString().contains("older project revision") ||
                    it.editorUiDiagnostics().contains("revision", true)
            }
            stale
        }
        assertEquals(newer, saved())
        requireNotNull(scenario).onActivity {
            assertEquals("Retained raw title", it.findViewById<TitleTextInput>(R.id.editor_title_text).text.toString())
            assertFalse(it.findViewById<MaterialButton>(R.id.editor_title_apply).isEnabled)
        }
    }

    @Test
    fun overflowReceiptBlocksApplyAndPreservesCompleteTextAcrossRecreation() {
        val before = saved()
        val text = "Long line 123 ".repeat(250)
        enter(text)
        requestReview()
        dialog(R.string.editor_title_adopt_canvas)
        await("No layout rejection receipt was shown.") {
            var ready = false
            requireNotNull(scenario).onActivity {
                ready = it.findViewById<TextView>(R.id.editor_title_receipt).text.isNotBlank()
            }
            ready
        }
        requireNotNull(scenario).onActivity {
            assertEquals(text, it.findViewById<TitleTextInput>(R.id.editor_title_text).text.toString())
            assertFalse(it.findViewById<MaterialButton>(R.id.editor_title_apply).isEnabled)
        }
        assertEquals(before, saved())
        requireNotNull(scenario).recreate()
        requireNotNull(scenario).onActivity {
            assertEquals(text, it.findViewById<TitleTextInput>(R.id.editor_title_text).text.toString())
            assertFalse(it.findViewById<MaterialButton>(R.id.editor_title_apply).isEnabled)
        }
        assertEquals(before, saved())
    }

    @Test
    fun adjustmentOnlyCompareKeepsTheActualTitleAndDoesNotMutateTheGraph() {
        addAndApply()
        val accepted = saved()
        await("No saved title frame was presented.") { savedFrameReady() }
        var bitmap: android.graphics.Bitmap? = null
        try {
            requireNotNull(scenario).onActivity {
                val image = it.findViewById<ImageView>(R.id.source_preview)
                bitmap = requireNotNull((image.drawable as BitmapDrawable).bitmap.copy(android.graphics.Bitmap.Config.ARGB_8888, false))
                it.findViewById<VisualInspectorView>(R.id.editor_visual_inspector).selectSection(VisualInspectorSection.ADJUST)
                it.findViewById<MaterialButton>(R.id.editor_visual_compare).performClick()
            }
            await("Compare did not present its actual composed frame.") { savedFrameReady() }
            requireNotNull(scenario).onActivity {
                val image = it.findViewById<ImageView>(R.id.source_preview)
                assertTrue("Neutral adjustment Compare removed or changed title pixels.",
                    requireNotNull(bitmap).sameAs((image.drawable as BitmapDrawable).bitmap))
            }
            assertEquals(accepted, saved())
        } finally { bitmap?.recycle() }
    }

    @Test
    fun savedTitleRoutesTheEditorOnlyToTypedRenderedExportReview() {
        addAndApply()
        await("Rendered export action did not become available.") {
            var ready = false
            requireNotNull(scenario).onActivity {
                ready = findButton(it.window.decorView, it.getString(R.string.editor_title_export))?.isEnabled == true
            }
            ready
        }
        requireNotNull(scenario).onActivity {
            requireNotNull(findButton(it.window.decorView, it.getString(R.string.editor_title_export))).performClick()
        }
        await("Title export did not create an immutable typed render review.") {
            var ready = false
            requireNotNull(scenario).onActivity {
                val owner = ViewModelProvider(it)[EditorViewModel::class.java]
                ready = !owner.isMediaBusy && owner.session.renderApproval != null
                if (ready) {
                    assertNull(owner.session.exportApproval)
                    assertEquals(saved().project, owner.session.renderApproval?.project)
                    assertNotNull(owner.session.renderApproval?.plan?.titleProof)
                }
            }
            ready
        }
    }

    private fun addAndApply() {
        val revision = saved().revision
        enter("Title 123")
        requestReview()
        dialog(R.string.editor_title_adopt_canvas)
        awaitReviewedFrame()
        apply()
        awaitSaved(revision + 1)
    }

    private fun enter(text: String) {
        requireNotNull(scenario).onActivity {
            it.findViewById<MaterialButton>(R.id.editor_title_add).performClick()
            it.findViewById<TitleTextInput>(R.id.editor_title_text).setText(text)
        }
    }

    private fun requestReview() {
        requireNotNull(scenario).onActivity { it.findViewById<MaterialButton>(R.id.editor_title_review).performClick() }
    }

    private fun apply() {
        requireNotNull(scenario).onActivity { it.findViewById<MaterialButton>(R.id.editor_title_apply).performClick() }
    }

    private fun awaitReviewedFrame() = await("A current-token actual title review frame was not presented.") {
        var ready = false
        requireNotNull(scenario).onActivity {
            val image = it.findViewById<View>(R.id.source_preview) as? ImageView
            val frame = image?.getTag(R.id.editor_preview_presentation) as? EditorPresentedFrame
            val bitmap = (image?.drawable as? BitmapDrawable)?.bitmap
            ready = buttonEnabledOn(it, R.id.editor_title_apply) && frame != null && bitmap != null && !bitmap.isRecycled &&
                frame.token.projectId == requireNotNull(project).id && frame.token.revision == saved().revision &&
                it.findViewById<TextView>(R.id.editor_preview_precision).text.toString().startsWith("Unapplied title review")
        }
        ready
    }

    private fun awaitSaved(revision: Long) = await("Title change was not durably acknowledged.") {
        saved().revision == revision && buttonEnabled(R.id.editor_undo)
    }

    private fun buttonEnabled(id: Int): Boolean {
        var enabled = false
        requireNotNull(scenario).onActivity { enabled = buttonEnabledOn(it, id) }
        return enabled
    }

    private fun buttonEnabledOn(activity: MainActivity, id: Int) = activity.findViewById<View>(id)?.isEnabled == true

    private fun savedFrameReady(): Boolean {
        var ready = false
        requireNotNull(scenario).onActivity {
            val image = it.findViewById<View>(R.id.source_preview) as? ImageView
            val receipt = image?.getTag(R.id.editor_preview_presentation) as? EditorPresentedFrame
            ready = receipt?.token?.revision == saved().revision &&
                image?.getTag(R.id.editor_title_presentation) == null &&
                (image?.drawable as? BitmapDrawable)?.bitmap?.isRecycled == false &&
                it.findViewById<TextView>(R.id.editor_preview_message)?.visibility != View.VISIBLE
        }
        return ready
    }

    private fun saved(): ProjectEditState = requireNotNull(store.readEditState(requireNotNull(project).id))

    private fun captureBundle(activity: MainActivity): Bundle {
        // Inspect the outgoing recovery payload without advancing the real Activity lifecycle.
        val capture = MainActivity::class.java.getDeclaredMethod("captureEditorBundle")
        capture.isAccessible = true
        return capture.invoke(activity) as Bundle
    }

    private fun dialog(label: Int) {
        await("Dialog action is unavailable: ${context.getString(label)}") {
            var clicked = false
            requireNotNull(scenario).onActivity {
                WindowInspector.getGlobalWindowViews().firstNotNullOfOrNull { root ->
                    listOf(android.R.id.button1, android.R.id.button2, android.R.id.button3).firstNotNullOfOrNull { id ->
                        root.findViewById<Button>(id)?.takeIf { button ->
                            button.isShown && button.text.toString().equals(context.getString(label), true)
                        }
                    }
                }
                    ?.let { clicked = it.performClick() }
            }
            clicked
        }
    }

    private fun findButton(view: View, label: String): Button? {
        if (view is Button && view.text.toString().equals(label, true)) return view
        if (view is ViewGroup) for (index in 0 until view.childCount) findButton(view.getChildAt(index), label)?.let { return it }
        return null
    }

    private fun await(message: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 30_000
        while (!condition()) {
            if (SystemClock.elapsedRealtime() >= deadline) {
                var diagnostics = ""
                scenario?.onActivity { diagnostics = it.editorUiDiagnostics() }
                error("$message $diagnostics")
            }
            SystemClock.sleep(50)
        }
    }

    private fun hash(): String {
        val digest = MessageDigest.getInstance("SHA-256")
        requireNotNull(context.contentResolver.openInputStream(android.net.Uri.parse(requireNotNull(project).sourceUri))).use {
            val bytes = ByteArray(8192)
            while (true) {
                val count = it.read(bytes)
                if (count < 0) break
                digest.update(bytes, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }
}
