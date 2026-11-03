package org.libreframe.app

import android.graphics.drawable.BitmapDrawable
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.widget.ImageView
import android.widget.TextView
import android.widget.VideoView
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.button.MaterialButton
import com.google.android.material.radiobutton.MaterialRadioButton
import com.google.android.material.slider.RangeSlider
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest

/** Real editor integration, distinct from media-engine/export qualification. */
@RunWith(AndroidJUnit4::class)
class EditorVisualIntegrationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private var originalJournal: ByteArray? = null
    private var journalCaptured = false
    private var scenario: ActivityScenario<MainActivity>? = null
    private var project: EditProject? = null
    private var oldGrants = emptySet<String>()
    private var sourceHash: String? = null

    @Before
    fun openTaggedGrantedFixture() {
        assertFalse("Do not interrupt an existing export.", ExportJobs.get(context).isBusy)
        originalJournal = AtomicTextFile(File(context.filesDir, "editor-session.json")).readBytes()
        journalCaptured = true
        oldGrants = context.contentResolver.persistedUriPermissions.map { it.uri.toString() }.toSet()
        val source = SequenceRenderFixtures.source(context, sourceId = 1, labelledColor = true)
        val media = ProjectMedia(ProjectStore(context), MediaAccess(context))
        val imported = media.import(media.select(android.net.Uri.parse(source.uri), MediaFixtures.flags))
        project = imported
        sourceHash = hash(imported)
        EditorJournal(context).save(EditorSession(projectId = imported.id))
        scenario = ActivityScenario.launch(MainActivity::class.java)
        requireNotNull(scenario).onActivity {
            check(it.findViewById<View>(R.id.editor_trim_controls) != null) {
                "The editor did not construct: ${it.editorUiDiagnostics()}"
            }
        }
        await("The tagged source/profile did not enable the real visual inspector.") {
            var enabled = false
            requireNotNull(scenario).onActivity {
                enabled = it.findViewById<MaterialRadioButton>(R.id.editor_visual_fit)?.isEnabled == true
            }
            enabled
        }
    }

    @After
    fun restoreOwnedFixtureState() {
        try {
            scenario?.close()
            project?.let { sourceHash?.let { expected -> assertEquals(expected, hash(it)) } }
        } finally {
            try {
                project?.let { ProjectStore(context).delete(it.id) }
            } finally {
                try {
                    if (journalCaptured) {
                        val journal = File(context.filesDir, "editor-session.json")
                        originalJournal?.let { AtomicTextFile(journal).writeBytes(it) } ?: journal.delete()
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
    fun editorStartsWithCompactHeaderCenteredSourceAndSecondaryExactFields() {
        requireNotNull(scenario).onActivity {
            assertNull("The large editor logo must not precede the preview.", it.findViewById<View>(R.id.brand_logo))
            val trim = it.findViewById<TrimRangeView>(R.id.editor_trim_controls)
            assertFalse(trim.isExactInputExpanded)
            assertTrue(it.findViewById<View>(R.id.trim_range).isShown)
            assertTrue(it.findViewById<View>(R.id.source_preview) is VideoView)
            val frame = it.findViewById<EditorPreviewFrame>(R.id.editor_preview_frame)
            val bounds = frame.contentBounds
            assertEquals(frame.previewStage.width / 2.0, bounds.exactCenterX().toDouble(), 1.0)
            assertEquals(frame.previewStage.height / 2.0, bounds.exactCenterY().toDouble(), 1.0)
        }
    }

    @Test
    fun cancelledTrimDoesNotWriteAndReleasedTrimIsDurableBeforeAcknowledgement() {
        val imported = requireNotNull(project)
        val store = ProjectStore(context)
        val before = requireNotNull(store.readEditState(imported.id))
        requireNotNull(scenario).onActivity {
            drag(it.findViewById(R.id.trim_range), cancelled = true)
        }
        assertEquals(before, store.readEditState(imported.id))
        requireNotNull(scenario).onActivity {
            drag(it.findViewById(R.id.trim_range), cancelled = false)
        }
        await("Released trim was not acknowledged.") {
            var saved = false
            requireNotNull(scenario).onActivity {
                saved = it.findViewById<TextView>(R.id.draft_status).text.toString() == it.getString(R.string.draft_saved)
            }
            saved && store.readEditState(imported.id)?.revision == before.revision + 1
        }
        val accepted = requireNotNull(store.readEditState(imported.id))
        assertTrue(accepted.project.trimStartUs > 0)
        assertEquals(imported.trimEndUs, accepted.project.trimEndUs)
        assertEquals(before.history.size + 1, accepted.history.size)
    }

    @Test
    fun failedReleaseRetainsCandidateAndRetryCommitsItsOriginalOperation() {
        val imported = requireNotNull(project)
        val store = ProjectStore(context)
        val before = requireNotNull(store.readEditState(imported.id))
        val file = File(File(context.filesDir, "projects"), "${imported.id}.json")
        var candidate: TrimRangeCandidate? = null
        withDeniedWrite(file) {
            requireNotNull(scenario).onActivity { drag(it.findViewById(R.id.trim_range), cancelled = false) }
            await("Denied trim write was not shown as unsaved.") {
                var failed = false
                requireNotNull(scenario).onActivity {
                    failed = it.findViewById<TextView>(R.id.draft_status).text.startsWith("Not saved:")
                    candidate = it.findViewById<TrimRangeView>(R.id.editor_trim_controls).candidateForRetry
                }
                failed && candidate != null
            }
            assertEquals(before, store.readEditState(imported.id))
        }
        requireNotNull(scenario).onActivity {
            it.findViewById<MaterialButton>(R.id.trim_retry).performClick()
        }
        await("Retry did not commit the retained trim.") {
            store.readEditState(imported.id)?.project?.trimStartUs == candidate?.startUs
        }
        val accepted = requireNotNull(store.readEditState(imported.id))
        assertEquals(before.revision + 1, accepted.revision)
        assertEquals(requireNotNull(candidate).endUs, accepted.project.trimEndUs)
    }

    @Test
    fun acceptedSquareCanvasShowsOwnedComposedFrameAndUndoRedoRestoreTheGraph() {
        val imported = requireNotNull(project)
        chooseSquareAndApply()
        awaitComposedSquare(imported.id)
        val square = requireNotNull(ProjectStore(context).readEditState(imported.id))
        assertEquals(CanvasAspect.SQUARE, square.project.sequence.canvas?.aspect)
        requireNotNull(scenario).onActivity { it.findViewById<MaterialButton>(R.id.editor_undo).performClick() }
        await("Undo did not restore the original graph.") {
            val restored = ProjectStore(context).readEditState(imported.id)?.let {
                it.revision == square.revision + 1 && !it.project.hasVisualEdits
            } == true
            var ready = false
            requireNotNull(scenario).onActivity { ready = it.findViewById<MaterialButton>(R.id.editor_redo).isEnabled }
            restored && ready
        }
        requireNotNull(scenario).onActivity { it.findViewById<MaterialButton>(R.id.editor_redo).performClick() }
        awaitComposedSquare(imported.id)
        val redone = requireNotNull(ProjectStore(context).readEditState(imported.id))
        assertEquals(square.revision + 2, redone.revision)
        assertEquals(square.project.sequence, redone.project.sequence)
    }

    @Test
    fun visualExportCreatesOnlyTheTypedSquareRenderApproval() {
        val imported = requireNotNull(project)
        chooseSquareAndApply()
        awaitComposedSquare(imported.id)
        requireNotNull(scenario).onActivity {
            requireNotNull(findButton(it.window.decorView, it.getString(R.string.editor_ui_export_visual))).performClick()
        }
        await("The rendered export review was not prepared.") {
            var ready = false
            requireNotNull(scenario).onActivity {
                val owner = ViewModelProvider(it)[EditorViewModel::class.java]
                ready = !owner.isMediaBusy && owner.session.renderApproval != null
                if (ready) {
                    assertNull(owner.session.exportApproval)
                    assertFalse(requireNotNull(owner.session.renderApproval).confirmed)
                    assertEquals(720, requireNotNull(owner.session.renderApproval).plan.profile.width)
                    assertEquals(720, requireNotNull(owner.session.renderApproval).plan.profile.height)
                }
            }
            ready
        }
    }

    @Test
    fun visualRelinkReviewShowsProbedGeometryAndRetainedValuesBeforeAcceptance() {
        val id = requireNotNull(project).id
        chooseSquareAndApply()
        awaitComposedSquare(id)
        val before = requireNotNull(ProjectStore(context).readEditState(id))
        val replacement = beginVisualRelink(labelled = true)
        await("The visual source/geometry review was not shown.") {
            var ready = false
            requireNotNull(scenario).onActivity {
                val text = WindowInspector.getGlobalWindowViews().joinToString("\n", transform = ::viewText)
                ready = text.contains("coded 720 × 1280") && text.contains("metadata rotation 90") &&
                    text.contains("oriented 1280 × 720") && text.contains("Delivery canvas: 720 × 720") &&
                    text.contains("No crop, pose or visual parameter is silently adjusted")
            }
            ready
        }
        assertEquals(before, ProjectStore(context).readEditState(id))
        clickRelinkAccept()
        await("The reviewed visual source was not saved.") {
            ProjectStore(context).get(id)?.sourceUri == replacement.uri
        }
        val accepted = requireNotNull(ProjectStore(context).get(id))
        assertEquals(before.project.sequence.canvas, accepted.sequence.canvas)
        assertEquals(before.project.sequence.clips.single().visual, accepted.sequence.clips.single().visual)
    }

    @Test
    fun unsupportedVisualRelinkNeverOffersASuccessShapedConfirmation() {
        val id = requireNotNull(project).id
        chooseSquareAndApply()
        awaitComposedSquare(id)
        val before = requireNotNull(ProjectStore(context).readEditState(id))
        beginVisualRelink(labelled = false)
        await("Unsupported replacement did not report its review failure.") {
            var failed = false
            requireNotNull(scenario).onActivity {
                failed = it.editorUiDiagnostics().contains("Source replacement is not approved:")
                if (failed) assertTrue(WindowInspector.getGlobalWindowViews().none { root ->
                    findDialogButton(root, "Replace source and save") != null
                })
            }
            failed
        }
        assertEquals(before, ProjectStore(context).readEditState(id))
        requireNotNull(scenario).onActivity { assertNotNull(ViewModelProvider(it)[EditorViewModel::class.java].session.relink) }
    }

    @Test
    fun staleVisualRelinkReviewCannotOverwriteANewerGeometryRevision() {
        val id = requireNotNull(project).id
        chooseSquareAndApply()
        awaitComposedSquare(id)
        val before = requireNotNull(ProjectStore(context).readEditState(id))
        beginVisualRelink(labelled = true)
        await("No visual relink confirmation was shown.") {
            var ready = false
            requireNotNull(scenario).onActivity {
                ready = WindowInspector.getGlobalWindowViews().any { root -> findDialogButton(root, "Replace source and save") != null }
            }
            ready
        }
        val newer = ProjectStore(context).commit(id, before.revision, java.util.UUID.randomUUID().toString(),
            EditAction.ReplaceProject(before.project.withTrim(100_000, 700_000), EditKind.TRIM))
        clickRelinkAccept()
        await("The stale review was not refused.") {
            var refused = false
            requireNotNull(scenario).onActivity {
                refused = it.editorUiDiagnostics().contains("revision", ignoreCase = true)
            }
            refused
        }
        assertEquals(newer, ProjectStore(context).readEditState(id))
        assertEquals(before.project.sourceUri, newer.project.sourceUri)
    }

    private fun beginVisualRelink(labelled: Boolean): ProjectSource {
        val replacement = SequenceRenderFixtures.source(context, sourceId = 2, rotation = 90, labelledColor = labelled)
        var owner: EditorViewModel? = null
        requireNotNull(scenario).onActivity { owner = ViewModelProvider(it)[EditorViewModel::class.java] }
        requireNotNull(owner).prepareRelink(requireNotNull(project).id, android.net.Uri.parse(replacement.uri), MediaFixtures.flags)
        requireNotNull(scenario).recreate()
        return replacement
    }

    private fun clickRelinkAccept() {
        requireNotNull(scenario).onActivity {
            val button = WindowInspector.getGlobalWindowViews().firstNotNullOfOrNull { root -> findDialogButton(root, "Replace source and save") }
            requireNotNull(button).performClick()
        }
    }

    private fun viewText(view: View): String {
        val own = (view as? TextView)?.text?.toString().orEmpty()
        return if (view is ViewGroup) own + "\n" + (0 until view.childCount).joinToString("\n") { viewText(view.getChildAt(it)) } else own
    }

    private fun findDialogButton(view: View, label: String): android.widget.Button? {
        if (view is android.widget.Button && view.text.toString() == label) return view
        if (view is ViewGroup) for (index in 0 until view.childCount) findDialogButton(view.getChildAt(index), label)?.let { return it }
        return null
    }

    private fun chooseSquareAndApply() {
        requireNotNull(scenario).onActivity {
            it.findViewById<VisualInspectorView>(R.id.editor_visual_inspector).selectSection(VisualInspectorSection.CANVAS)
            it.findViewById<MaterialRadioButton>(R.id.editor_visual_ratio_square).performClick()
            it.findViewById<MaterialButton>(R.id.editor_visual_apply).performClick()
        }
    }

    private fun awaitComposedSquare(projectId: String) {
        await("No actual current-token square bitmap was presented.") {
            var ready = false
            requireNotNull(scenario).onActivity {
                val image = it.findViewById<View>(R.id.source_preview) as? ImageView
                val bitmap = (image?.drawable as? BitmapDrawable)?.bitmap
                val receipt = image?.getTag(R.id.editor_preview_presentation) as? EditorPresentedFrame
                ready = image != null && bitmap != null && receipt != null &&
                    !bitmap.isRecycled && bitmap.width == 720 && bitmap.height == 720 &&
                    receipt.token.projectId == projectId &&
                    receipt.token.revision == ProjectStore(context).readEditState(projectId)?.revision && image.isShown
                if (ready) {
                    assertEquals(0f, image!!.rotation, 0f)
                    assertEquals(1f, image.scaleX, 0f)
                    assertEquals(1f, image.scaleY, 0f)
                }
            }
            ready
        }
    }

    private fun drag(slider: RangeSlider, cancelled: Boolean) {
        val down = SystemClock.uptimeMillis()
        for ((offset, action, fraction) in listOf(
            Triple(0L, MotionEvent.ACTION_DOWN, 0.08f),
            Triple(20L, MotionEvent.ACTION_MOVE, 0.30f),
            Triple(40L, if (cancelled) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP, 0.30f),
        )) {
            val event = MotionEvent.obtain(down, down + offset, action, slider.width * fraction, slider.height / 2f, 0)
            try { slider.dispatchTouchEvent(event) } finally { event.recycle() }
        }
    }

    private fun await(message: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 60_000
        while (!condition()) {
            if (SystemClock.elapsedRealtime() >= deadline) {
                var diagnostics = ""
                scenario?.onActivity { diagnostics = it.editorUiDiagnostics() }
                error("$message UI: $diagnostics")
            }
            SystemClock.sleep(100)
        }
    }

    private fun findButton(view: View, label: String): MaterialButton? {
        if (view is MaterialButton && view.text.toString() == label) return view
        if (view is ViewGroup) for (index in 0 until view.childCount) findButton(view.getChildAt(index), label)?.let { return it }
        return null
    }

    private fun hash(project: EditProject): String {
        val digest = MessageDigest.getInstance("SHA-256")
        requireNotNull(context.contentResolver.openInputStream(android.net.Uri.parse(project.sourceUri))).use {
            val buffer = ByteArray(8_192)
            while (true) {
                val count = it.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }
}
