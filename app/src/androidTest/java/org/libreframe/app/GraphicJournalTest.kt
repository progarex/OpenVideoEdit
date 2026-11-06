package org.libreframe.app

import android.content.ContextWrapper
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

@RunWith(AndroidJUnit4::class)
class GraphicJournalTest {
    private lateinit var root: File
    private lateinit var journal: EditorJournal
    private lateinit var isolated: ContextWrapper

    @Before fun prepare() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(context.cacheDir, "graphic-journal-${id()}").apply { check(mkdirs()) }
        isolated = object : ContextWrapper(context) { override fun getFilesDir() = root }
        journal = EditorJournal(isolated)
    }

    @After fun cleanup() { check(root.deleteRecursively()) }

    @Test fun requestUnprobedSelectionAndReviewedChangeRoundTripWithExactIds() {
        val request = request()
        val selecting = EditorSession(projectId = request.projectId, picker = Picker.GRAPHIC,
            pendingProjectId = request.projectId, graphicPicker = request)
        journal.save(selecting)
        assertEquals(selecting, EditorJournal(isolated).load())
        val pending = PendingGraphicSelection(request, "content://fixture/png", 65, false)
        journal.save(EditorSession(projectId = request.projectId, pendingGraphicSelection = pending))
        assertNull(journal.load().pendingGraphicSelection!!.source)
        val source = GraphicImportMetadata(pending.uri, "My image.png", 64, 32, 1024, "a".repeat(64))
        val confirmed = pending.copy(source = source, rightsConfirmed = true)
        val asset = source.confirmedAsset(request.assetId)
        val node = GraphicOverlay(request.nodeId, asset.id, request.defaultStartUs, request.defaultEndUs, opacity = .5)
        val proposal = PendingGraphicEdit(request.projectId, request.expectedRevision, request.operationId,
            node.id, GraphicChange(listOf(asset), listOf(node)))
        val state = EditorSession(projectId = request.projectId, pendingGraphicSelection = confirmed, pendingGraphicEdit = proposal)
        journal.save(state)
        assertEquals(state, EditorJournal(isolated).load())
    }

    @Test fun changedVersionSevenSavePreservesByteExactOriginal() {
        journal.save(EditorSession())
        val file = File(root, "editor-session.json")
        val previous = (" \n" + JSONObject(file.readText()).put("schemaVersion", 7).apply {
            remove("graphicPicker"); remove("pendingGraphicSelection"); remove("pendingGraphicEdit")
        }.toString(2) + "\n").toByteArray(Charsets.UTF_8)
        file.writeBytes(previous)
        assertEquals(EditorSession(), journal.load())
        assertArrayEquals(previous, file.readBytes())
        val request = request()
        journal.save(EditorSession(projectId = request.projectId, picker = Picker.GRAPHIC,
            pendingProjectId = request.projectId, graphicPicker = request))
        assertArrayEquals(previous, File(root, "editor-session.json.v7").readBytes())
        assertEquals(8, JSONObject(file.readText()).getInt("schemaVersion"))
    }

    @Test fun missingUnknownOrLegacyGraphicStateCannotBeOverwritten() {
        val request = request()
        journal.save(EditorSession(projectId = request.projectId, picker = Picker.GRAPHIC,
            pendingProjectId = request.projectId, graphicPicker = request))
        val file = File(root, "editor-session.json")
        val valid = JSONObject(file.readText())
        for (invalid in listOf(
            JSONObject(valid.toString()).put("schemaVersion", 99),
            JSONObject(valid.toString()).put("schemaVersion", 7),
            JSONObject(valid.toString()).apply { remove("pendingGraphicEdit") },
            JSONObject(valid.toString()).apply { getJSONObject("graphicPicker").put("unexpected", true) },
        )) {
            val bytes = invalid.toString().toByteArray(Charsets.UTF_8)
            file.writeBytes(bytes)
            assertThrows(Exception::class.java) { journal.load() }
            assertThrows(Exception::class.java) { journal.save(EditorSession()) }
            assertArrayEquals(bytes, file.readBytes())
        }
    }

    private fun request() = GraphicPickerContext(id(), 9, id(), id(), id(), GraphicPickerPurpose.ADD, id(), 33_333, 1_666_667)
    private fun id() = UUID.randomUUID().toString()
}
