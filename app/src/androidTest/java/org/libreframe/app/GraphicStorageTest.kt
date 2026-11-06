package org.libreframe.app

import android.content.ContentResolver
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
class GraphicStorageTest {
    private lateinit var root: File
    private lateinit var context: ContextWrapper
    private lateinit var store: ProjectStore
    private lateinit var project: EditProject

    @Before fun setUp() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(base.filesDir, "graphic-storage-${id()}").apply { check(mkdirs()) }
        context = object : ContextWrapper(base) {
            override fun getFilesDir() = root
            override fun getCacheDir() = File(root, "cache").apply { check(isDirectory || mkdirs()) }
        }
        store = ProjectStore(context)
        project = EditProject.singleSource(id(), "Graphic recovery", "content://missing/video", "v.mp4", 2_000_000,
            createdAtEpochMillis = 7, updatedAtEpochMillis = 11)
    }

    @After fun tearDown() { assertTrue(root.deleteRecursively()) }

    @Test fun contentEightAndRecordTenRoundTripLayerOrderHiddenStateAndExactMixedHistory() {
        val title = StaticTitle(id(), "Always above PNGs", 0, 900_000)
        val musicSource = ProjectSource(id(), "content://missing/music", "m.m4a", 2_000_000)
        project = project.withTitle(TitleChange(title, CanvasVisual())).withAudio(AudioChange(
            mapOf(project.sequence.clips.single().id to ClipAudio(true)),
            MusicEdit.Put(musicSource, MusicTrack(id(), musicSource.id, 100_000, 900_000, 0))))
        var state = store.create(project)
        state = commit(state, EditAction.SetSpeed(state.selectedClipId!!, ClipSpeed.HALF))
        val assets = List(3) { asset() }
        val nodes = assets.mapIndexed { index, asset ->
            GraphicOverlay(id(), asset.id, 100_000L * index, 1_000_000L + index,
                centerX = .2 + index * .2, sizeFraction = .2, rotationDegrees = index * 90,
                opacity = if (index == 1) 0.0 else .7, visible = index != 2)
        }
        state = commit(state, EditAction.SetGraphics(GraphicChange(assets, nodes)))
        state = commit(state, EditAction.SetGraphics(GraphicChange(assets, nodes.reversed())))
        val changed = state
        assertEquals(8L, JSONObject(GraphicProjectJson.encode(state.project)).longValue("schemaVersion"))
        assertEquals(state.project, GraphicProjectJson.decode(GraphicProjectJson.encode(state.project)))
        assertEquals(ProjectEditStateJson.VERSION.toLong(), JSONObject(file().readText()).longValue("schemaVersion"))
        assertEquals(state, ProjectEditStateJson.decode(ProjectEditStateJson.encode(state)))
        assertEquals(state, ProjectStore(context).readEditState(project.id))
        assertEquals(title, state.project.sequence.staticTitle)
        state = commit(state, EditAction.Undo)
        assertEquals(nodes, state.project.sequence.graphicOverlays)
        state = commit(state, EditAction.Redo)
        assertEquals(changed.project, state.project)
        assertEquals(nodes.reversed(), state.project.sequence.graphicOverlays)
        state = commit(state, EditAction.SetGraphics(GraphicChange(emptyList(), emptyList())))
        for (asset in assets) assertEquals(SourceUsage.USED, store.sourceUsage(asset.uri))
        assertEquals(assets.map { it.uri }.toSet() + project.renderSourceUris, store.delete(project.id))
    }

    @Test fun schemaNineNoopAndFailedNativeReviewKeepBytesWhileChangedCommitPreservesV9AndRetrySkipsMedia() {
        val original = (" \n" + JSONObject(ProjectEditStateJson.encode(ProjectEditState(project)))
            .put("schemaVersion", 9).put("project", RetimeProjectJson.encodeObject(project)).toString(2) + "\n")
            .toByteArray(Charsets.UTF_8)
        file().writeBytes(original)
        val noop = store.reviewGraphics(project.id, 0, "noop", GraphicChange(emptyList(), emptyList()))
        assertFalse(noop.canApply)
        assertArrayEquals(original, file().readBytes())
        assertFalse(copy(9).exists())
        val asset = asset()
        val change = GraphicChange(listOf(asset), listOf(GraphicOverlay(id(), asset.id, 0, 1_000_000, visible = false)))
        val blocked = store.reviewGraphics(project.id, 0, "missing-media", change)
        assertFalse(blocked.canApply)
        assertNotNull(blocked.candidate)
        assertArrayEquals(original, file().readBytes())
        assertFalse(copy(9).exists())
        val saved = store.commit(project.id, 0, "accepted", EditAction.SetGraphics(change))
        assertArrayEquals(original, copy(9).readBytes())
        val savedBytes = file().readBytes()
        val noMedia = ProjectStore(object : ContextWrapper(context) {
            override fun getContentResolver(): ContentResolver = error("Accepted retries must not touch providers.")
        })
        val retry = noMedia.reviewGraphics(project.id, 0, "accepted", change)
        assertTrue(retry.canApply)
        assertTrue(retry.alreadyAccepted)
        assertNull(retry.plan)
        assertEquals(saved, noMedia.commitGraphics(retry))
        assertArrayEquals(savedBytes, file().readBytes())
        assertThrows(IllegalArgumentException::class.java) {
            noMedia.reviewGraphics(project.id, 0, "accepted", GraphicChange(emptyList(), emptyList()))
        }
        val removed = commit(saved, EditAction.SetGraphics(GraphicChange(emptyList(), emptyList())))
        assertEquals(SourceUsage.USED, store.sourceUsage(asset.uri))
        val reset = commit(removed, EditAction.ResetHistory)
        assertEquals(SourceUsage.UNUSED, store.sourceUsage(asset.uri))
        assertEquals(reset, ProjectStore(context).readEditState(project.id))
    }

    @Test fun strictGraphicFieldsAndUnknownRecordsRejectWithoutOverwriteOrRecoveryCopy() {
        val asset = asset()
        val saved = EditCommands.apply(ProjectEditState(project), 0, "put", EditAction.SetGraphics(
            GraphicChange(listOf(asset), listOf(GraphicOverlay(id(), asset.id, 0, 1_000_000)))))
        val valid = ProjectEditStateJson.encode(saved)
        val mutations: List<(JSONObject) -> Unit> = listOf(
            { it.put("schemaVersion", ProjectEditStateJson.VERSION + 1) },
            { it.put("schemaVersion", 9) },
            { it.getJSONObject("project").put("schemaVersion", 9) },
            { sequence(it).getJSONArray("graphicAssets").getJSONObject(0).put("rightsConfirmed", false) },
            { sequence(it).getJSONArray("graphicAssets").getJSONObject(0).put("encodedBytes", 1.5) },
            { sequence(it).getJSONArray("graphicAssets").getJSONObject(0).put("width", "64") },
            { sequence(it).getJSONArray("graphicAssets").getJSONObject(0).put("sha256", "z".repeat(64)) },
            { sequence(it).getJSONArray("graphicOverlays").getJSONObject(0).put("visible", "false") },
            { sequence(it).getJSONArray("graphicOverlays").getJSONObject(0).put("endUs", 2_000_001) },
            { sequence(it).getJSONArray("graphicOverlays").getJSONObject(0).put("trackLock", true) },
        )
        for (mutate in mutations) {
            val bytes = JSONObject(valid).also(mutate).toString().toByteArray(Charsets.UTF_8)
            file().writeBytes(bytes)
            assertThrows(Exception::class.java) { store.readEditState(project.id) }
            assertThrows(Exception::class.java) { store.commit(project.id, saved.revision, "overwrite", EditAction.ResetHistory) }
            assertArrayEquals(bytes, file().readBytes())
            assertEquals(SourceUsage.UNCERTAIN, store.sourceUsage(asset.uri))
            assertFalse(copy(9).exists())
        }
    }

    @Test fun frozenCodecsNeverDropGraphicsAndLegacyDecodersDefaultToEmptyLayers() {
        val asset = asset()
        val graphical = project.withGraphics(GraphicChange(listOf(asset), listOf(GraphicOverlay(id(), asset.id, 0, 1_000_000))))
        assertThrows(IllegalArgumentException::class.java) { ProjectJson.encode(graphical) }
        assertThrows(IllegalArgumentException::class.java) { VisualProjectJson.encodeObject(graphical) }
        assertThrows(IllegalArgumentException::class.java) { TitleProjectJson.encodeObject(graphical) }
        assertThrows(IllegalArgumentException::class.java) { AudioProjectJson.encode(graphical) }
        assertThrows(IllegalArgumentException::class.java) { RetimeProjectJson.encode(graphical) }
        assertThrows(IllegalArgumentException::class.java) { ExportApproval(graphical, 0, 2_000_000, "unused", true) }
        val legacy = listOf(ProjectJson.encode(project), VisualProjectJson.encodeObject(project).toString(),
            TitleProjectJson.encodeObject(project).toString(), AudioProjectJson.encode(project), RetimeProjectJson.encode(project))
        for (text in legacy) {
            val restored = GraphicProjectJson.decode(text)
            assertEquals(project, restored)
            assertTrue(restored.sequence.graphicAssets.isEmpty())
            assertTrue(restored.sequence.graphicOverlays.isEmpty())
        }
    }

    private fun commit(state: ProjectEditState, action: EditAction) =
        store.commit(project.id, state.revision, id(), action)
    private fun sequence(json: JSONObject) = json.getJSONObject("project").getJSONObject("sequence")
    private fun asset() = GraphicAsset(id(), "content://missing/png/${id()}", "overlay.png", 64, 32, 123, "a".repeat(64))
    private fun file(): File = File(root, "projects/${project.id}.json").apply { check(parentFile!!.isDirectory || parentFile!!.mkdirs()) }
    private fun copy(version: Int) = File(file().parentFile, "${file().name}.v$version")
    private fun id() = UUID.randomUUID().toString()
}
