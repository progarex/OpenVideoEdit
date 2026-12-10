package org.libreframe.app.studio.data

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNoException
import org.junit.Rule
import org.junit.Test
import org.libreframe.app.studio.domain.model.Track
import org.libreframe.app.studio.domain.model.TrackType
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.Transition
import org.libreframe.app.studio.domain.model.TransitionType
import org.libreframe.app.studio.domain.model.VideoEffectSelection
import org.libreframe.app.studio.domain.model.VideoEffectType
import org.libreframe.app.studio.domain.port.ProjectLoadResult
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import kotlin.coroutines.CoroutineContext

/** Parks dispatched work until the test runs it, so a caller can be cancelled while its work is still pending. */
private class ManualDispatcher : CoroutineDispatcher() {
    val queue = ArrayDeque<Runnable>()

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        queue.addLast(block)
    }

    fun runAll() {
        while (queue.isNotEmpty()) queue.removeFirst().run()
    }
}

class JsonProjectStoreTest {
    @get:Rule
    val scratch = ScratchDir()

    private var tick = 1_000L

    private fun draftDir(name: String = "draft") = File(scratch.root, name)

    private fun draftOf(dir: File) = File(dir, "draft.json")

    private fun store(dir: File = draftDir()) =
        JsonProjectStore(dir, clock = { tick++ }, dispatcher = Dispatchers.Unconfined)

    private val json = Json { encodeDefaults = true }

    private fun transitionProject(type: TransitionType = TransitionType.CROSS_DISSOLVE): Project {
        val base = sampleProject()
        val left = base.clip("c1")!!.copy(speed = 1f)
        val right = left.copy(id = "c2", startInTimelineUs = left.endInTimelineUs)
        return base.copy(
            tracks = listOf(base.mainTrack.copy(clips = listOf(left, right))),
            transitions = listOf(Transition("t", left.id, right.id, type, 400_001L)),
        )
    }

    @Test
    fun emptyWhenNothingWasSaved() = runBlocking<Unit> {
        assertEquals(ProjectLoadResult.Empty, store().load())
    }

    @Test
    fun saveThenLoadRoundTripsTheWholeProject() = runBlocking<Unit> {
        val project = sampleProject()
        val s = store()
        s.save(project)
        assertEquals(ProjectLoadResult.Loaded(project), s.load())
    }

    @Test
    fun schemaThreeTransitionsRoundTripWithoutOpeningUnavailableSources() = runBlocking<Unit> {
        for (type in TransitionType.entries) {
            // These content URIs have no provider in this host test; loading is metadata-only.
            val p = transitionProject(type)
            val dir = draftDir(type.name)
            store(dir).save(p)
            assertEquals(ProjectLoadResult.Loaded(p), store(dir).load())
            assertTrue(draftOf(dir).readText().contains("\"schemaVersion\":${Project.SCHEMA_VERSION}"))
        }
    }

    @Test
    fun schemaThreeDefaultsToNoStyleAndNextSaveStampsFour() = runBlocking<Unit> {
        val dir = draftDir("old-three")
        dir.mkdirs()
        val original = json.encodeToString(Project.serializer(), sampleProject()).replace(
            "\"schemaVersion\":4", "\"schemaVersion\":3",
        ).replace("\"videoEffect\":{\"type\":\"NONE\",\"intensity\":1.0,\"version\":1}", "\"legacyUnused\":null")
        assertFalse("The legacy fixture must omit the new style field", original.contains("\"videoEffect\""))
        draftOf(dir).writeText(original)
        val loaded = store(dir).load() as ProjectLoadResult.Loaded
        assertEquals(3, loaded.project.schemaVersion)
        assertEquals(VideoEffectType.NONE, loaded.project.clip("c1")!!.effects.videoEffect.type)
        assertEquals(original, draftOf(dir).readText())
        store(dir).save(loaded.project)
        assertTrue(draftOf(dir).readText().contains("\"schemaVersion\":4"))
        assertEquals(original, File(dir, "migrations").listFiles()!!.single().readText())
    }

    @Test
    fun failedMigrationBackupCannotOverwriteTheOlderDraft() = runBlocking<Unit> {
        val dir = draftDir("blocked-migration")
        dir.mkdirs()
        val original = json.encodeToString(Project.serializer(), sampleProject().copy(schemaVersion = 3))
        draftOf(dir).writeText(original)
        File(dir, "migrations").writeText("blocked")
        val s = store(dir)
        val loaded = s.load() as ProjectLoadResult.Loaded
        assertTrue(runCatching { s.save(loaded.project) }.exceptionOrNull() is IOException)
        assertEquals(original, draftOf(dir).readText())
    }

    @Test
    fun everyVideoStyleSurvivesSaveAndReopenWithoutTouchingItsSource() = runBlocking<Unit> {
        for (type in VideoEffectType.entries) {
            val base = sampleProject()
            val clip = base.clip("c1")!!
            val styled = clip.copy(effects = clip.effects.copy(videoEffect = VideoEffectSelection(type, 0.67f)))
            val project = base.copy(tracks = base.tracks.map { track ->
                track.copy(clips = track.clips.map { if (it.id == clip.id) styled else it })
            })
            val dir = draftDir("style-${type.name}")
            store(dir).save(project)
            val loaded = store(dir).load() as ProjectLoadResult.Loaded
            assertEquals(project, loaded.project)
            assertEquals(clip.media, loaded.project.clip("c1")!!.media)
        }
    }

    @Test
    fun unsupportedStyleVersionIsKeptAsideRatherThanSilentlyRemoved() = runBlocking<Unit> {
        val dir = draftDir("unsupported-style")
        store(dir).save(sampleProject())
        val invalid = draftOf(dir).readText().replace("\"version\":1", "\"version\":99")
        draftOf(dir).writeText(invalid)
        val loaded = store(dir).load()
        assertTrue(loaded is ProjectLoadResult.Unreadable)
        val kept = File((loaded as ProjectLoadResult.Unreadable).quarantinedAs!!)
        assertEquals(invalid, kept.readText())
    }

    @Test
    fun invalidVideoStyleSaveCannotReplaceTheLastAcceptedDraft() = runBlocking<Unit> {
        val dir = draftDir("invalid-style-write")
        val s = store(dir)
        val base = sampleProject()
        s.save(base)
        val before = draftOf(dir).readBytes()
        val invalid = base.copy(tracks = base.tracks.map { track ->
            track.copy(clips = track.clips.map { clip ->
                clip.copy(effects = clip.effects.copy(videoEffect = VideoEffectSelection(VideoEffectType.GLOW, 0.6f, 99)))
            })
        })
        assertTrue(runCatching { s.save(invalid) }.exceptionOrNull() is IOException)
        assertArrayEquals(before, draftOf(dir).readBytes())
        assertEquals(ProjectLoadResult.Loaded(base), s.load())
    }

    @Test
    fun schemaOneAndTwoLoadUnchangedAndTheNextSaveStampsFour() = runBlocking<Unit> {
        for (version in listOf(1, 2)) {
            val dir = draftDir("v$version")
            dir.mkdirs()
            val original = sampleProject().copy(schemaVersion = version)
            val encoded = json.parseToJsonElement(json.encodeToString(Project.serializer(), original)) as JsonObject
            val oldBytes = JsonObject(encoded.filterKeys { it != "transitions" }).toString().toByteArray()
            draftOf(dir).writeBytes(oldBytes)
            val s = store(dir)
            val loaded = s.load() as ProjectLoadResult.Loaded
            assertEquals(original, loaded.project)
            assertTrue(loaded.project.transitions.isEmpty())
            assertArrayEquals(oldBytes, draftOf(dir).readBytes())

            s.save(loaded.project)

            assertEquals(ProjectLoadResult.Loaded(original.copy(schemaVersion = 4)), store(dir).load())
            assertTrue(draftOf(dir).readText().contains("\"schemaVersion\":4"))
            assertArrayEquals(oldBytes, File(dir, "migrations").listFiles()!!.single().readBytes())
        }
    }

    @Test
    fun updatingAnOlderDraftReturnsTheSameCurrentSchemaThatWasSaved() = runBlocking<Unit> {
        val dir = draftDir()
        dir.mkdirs()
        draftOf(dir).writeText(json.encodeToString(Project.serializer(), sampleProject().copy(schemaVersion = 2)))
        val result = store(dir).update { it.copy(name = "updated") }
        assertEquals(ProjectLoadResult.Loaded(sampleProject(name = "updated")), result)
        assertEquals(result, store(dir).load())
    }

    @Test
    fun invalidTransitionSavesAndUpdatesLeaveTheLastAcceptedDraftByteIdentical() = runBlocking<Unit> {
        val p = transitionProject()
        val dir = draftDir()
        val s = store(dir)
        s.save(p)
        val bytes = draftOf(dir).readBytes()
        val invalid = p.copy(transitions = listOf(p.transitions.single().copy(durationUs = 1_000_001L)))

        assertTrue(runCatching { s.save(invalid) }.exceptionOrNull() is IOException)
        assertArrayEquals(bytes, draftOf(dir).readBytes())
        assertTrue(runCatching { s.update { invalid } }.exceptionOrNull() is IOException)
        assertArrayEquals(bytes, draftOf(dir).readBytes())
        assertEquals(ProjectLoadResult.Loaded(p), store(dir).load())
    }

    @Test
    fun failedTransitionWriteRetainsThePreviousGraphExactly() = runBlocking<Unit> {
        val dir = draftDir()
        val s = store(dir)
        val p = transitionProject()
        s.save(p)
        val bytes = draftOf(dir).readBytes()
        assertTrue(File(dir, "draft.json.tmp").mkdirs())
        val changed = p.copy(transitions = listOf(p.transitions.single().copy(type = TransitionType.SLIDE_LEFT)))
        assertTrue(runCatching { s.save(changed) }.exceptionOrNull() is IOException)
        assertArrayEquals(bytes, draftOf(dir).readBytes())
        assertEquals(ProjectLoadResult.Loaded(p), store(dir).load())
    }

    @Test
    fun aNewStoreOverTheSameFolderSeesTheSavedDraft() = runBlocking<Unit> {
        store().save(sampleProject(name = "kept"))
        val loaded = store().load()
        assertEquals("kept", (loaded as ProjectLoadResult.Loaded).project.name)
    }

    @Test
    fun savingTwiceKeepsOnlyTheLatestDraftAndNoTemporary() = runBlocking<Unit> {
        val dir = draftDir()
        val s = store(dir)
        s.save(sampleProject(name = "one"))
        s.save(sampleProject(name = "two"))
        assertEquals("two", (s.load() as ProjectLoadResult.Loaded).project.name)
        assertEquals(listOf("draft.json"), dir.list()!!.sorted())
    }

    @Test
    fun failedWriteLeavesThePreviousDraftByteIdentical() = runBlocking<Unit> {
        val dir = draftDir()
        val s = store(dir)
        s.save(sampleProject(name = "good"))
        val before = draftOf(dir).readBytes()
        val tmp = File(dir, "draft.json.tmp")
        // A folder where the temporary file belongs makes the write fail.
        assertTrue(tmp.mkdirs())

        val failure = runCatching { s.save(sampleProject(name = "lost")) }.exceptionOrNull()

        assertTrue("expected an IOException but was $failure", failure is IOException)
        assertArrayEquals(before, draftOf(dir).readBytes())
        assertFalse(tmp.exists())
        s.save(sampleProject(name = "recovered"))
        assertEquals("recovered", (s.load() as ProjectLoadResult.Loaded).project.name)
    }

    @Test
    fun loadDiscardsAnInterruptedTemporaryAndKeepsTheRealDraft() = runBlocking<Unit> {
        val dir = draftDir()
        store(dir).save(sampleProject(name = "real"))
        File(dir, "draft.json.tmp").writeText("{\"half")

        val loaded = store(dir).load()

        assertEquals("real", (loaded as ProjectLoadResult.Loaded).project.name)
        assertFalse(File(dir, "draft.json.tmp").exists())
    }

    @Test
    fun aTemporaryWithoutADraftLoadsAsEmpty() = runBlocking<Unit> {
        val dir = draftDir()
        dir.mkdirs()
        File(dir, "draft.json.tmp").writeText("{\"half")
        assertEquals(ProjectLoadResult.Empty, store(dir).load())
        assertFalse(File(dir, "draft.json.tmp").exists())
    }

    private fun assertQuarantined(label: String, bytes: ByteArray) = runBlocking<Unit> {
        val dir = draftDir("draft-$label")
        dir.mkdirs()
        draftOf(dir).writeBytes(bytes)

        val result = store(dir).load()

        assertTrue("$label: $result", result is ProjectLoadResult.Unreadable)
        val moved = (result as ProjectLoadResult.Unreadable).quarantinedAs
        assertNotNull(label, moved)
        assertArrayEquals(label, bytes, File(moved!!).readBytes())
        assertFalse(label, draftOf(dir).exists())
    }

    @Test
    fun undecodableDraftsAreQuarantinedWithTheirBytesIntact() {
        assertQuarantined("garbage", "{ not json".toByteArray())
        assertQuarantined("bad-utf8", byteArrayOf(0x7B, 0xC3.toByte(), 0x28, 0x7D))
        assertQuarantined("zero-version", """{"schemaVersion":0}""".toByteArray())
        assertQuarantined("wrong-shape", """{"schemaVersion":1,"tracks":"nope"}""".toByteArray())
        assertQuarantined("array", "[1,2,3]".toByteArray())
    }

    @Test
    fun invalidTransitionShapeAdjacencyAndHandlesAreQuarantinedWithoutLosingTheirBytes() {
        val p = transitionProject()
        val transition = p.transitions.single()
        val invalid = listOf(
            p.copy(transitions = listOf(transition.copy(id = ""))),
            p.copy(transitions = listOf(transition.copy(durationUs = 0L))),
            p.copy(transitions = listOf(transition.copy(durationUs = 1_000_001L))),
            p.copy(transitions = listOf(transition.copy(rightClipId = "missing"))),
            p.copy(transitions = listOf(transition, transition.copy(id = "duplicate-seam"))),
            p.copy(tracks = listOf(p.mainTrack.copy(clips = p.mainTrack.clips.map {
                if (it.id == "c2") it.copy(startInTimelineUs = it.startInTimelineUs + 1L) else it
            }))),
            p.copy(tracks = listOf(p.mainTrack.copy(type = TrackType.OVERLAY_VIDEO), Track("main", TrackType.VIDEO, 0))),
            p.copy(tracks = listOf(p.mainTrack.copy(clips = p.mainTrack.clips.map {
                if (it.id == "c1") it.copy(speed = 2f) else it
            }))),
        )
        for ((index, project) in invalid.withIndex()) {
            assertQuarantined("transition-$index", json.encodeToString(Project.serializer(), project).toByteArray())
        }
        val unknownType = json.encodeToString(Project.serializer(), p).replace("CROSS_DISSOLVE", "FUTURE_TRANSITION")
        assertQuarantined("transition-type", unknownType.toByteArray())
    }

    @Test
    fun newerTransitionSchemaIsRecognisedBeforeDecodingUnknownTransitionFields() = runBlocking<Unit> {
        val dir = draftDir()
        dir.mkdirs()
        val text = """{"schemaVersion":5,"transitions":[{"type":"FUTURE_TRANSITION"}]}"""
        draftOf(dir).writeText(text)
        val s = store(dir)
        assertEquals(ProjectLoadResult.NewerSchema(5), s.load())
        assertEquals(text, draftOf(dir).readText())
        s.save(transitionProject())
        assertEquals(text, File(dir, "newer").listFiles()!!.single().readText())
    }

    @Test
    fun aDraftWithoutAMainVideoTrackIsQuarantined() = runBlocking<Unit> {
        val dir = draftDir()
        store(dir).save(sampleProject().copy(tracks = listOf(Track("a1", TrackType.AUDIO, zIndex = 0))))

        val result = store(dir).load()

        assertTrue(result is ProjectLoadResult.Unreadable)
        assertFalse(draftOf(dir).exists())
        assertNotNull((result as ProjectLoadResult.Unreadable).quarantinedAs)
    }

    @Test
    fun anOversizedDraftIsQuarantinedWithoutBeingReadIntoMemory() = runBlocking<Unit> {
        val dir = draftDir()
        dir.mkdirs()
        val size = 33L * 1024 * 1024
        RandomAccessFile(draftOf(dir), "rw").use { it.setLength(size) }

        val result = store(dir).load()

        val moved = (result as ProjectLoadResult.Unreadable).quarantinedAs
        assertEquals(size, File(moved!!).length())
        assertFalse(draftOf(dir).exists())
    }

    @Test
    fun quarantineKeepsTheNewestThree() = runBlocking<Unit> {
        val dir = draftDir()
        dir.mkdirs()
        val s = store(dir)
        repeat(5) { i ->
            draftOf(dir).writeText("broken $i")
            assertTrue(s.load() is ProjectLoadResult.Unreadable)
        }
        val kept = File(dir, "quarantine").listFiles()!!.map { it.readText() }.sorted()
        assertEquals(listOf("broken 2", "broken 3", "broken 4"), kept)
    }

    @Test
    fun aNewerSchemaDraftIsReportedUntouchedAndPreservedBeforeAnyOverwrite() = runBlocking<Unit> {
        val dir = draftDir()
        dir.mkdirs()
        val newer = """{"schemaVersion":99,"future":true}"""
        draftOf(dir).writeText(newer)
        val s = store(dir)

        val loaded = s.load()

        assertEquals(99, (loaded as ProjectLoadResult.NewerSchema).foundVersion)
        assertEquals(newer, draftOf(dir).readText())

        s.save(sampleProject(name = "mine"))

        val preserved = File(dir, "newer").listFiles()!!.single()
        assertEquals(newer, preserved.readText())
        assertTrue(preserved.name, preserved.name.endsWith("-v99.json"))
        assertEquals("mine", (s.load() as ProjectLoadResult.Loaded).project.name)
    }

    @Test
    fun clearRemovesTheDraftAndReturnsToEmpty() = runBlocking<Unit> {
        val s = store()
        s.save(sampleProject())
        s.clear()
        assertEquals(ProjectLoadResult.Empty, s.load())
    }

    @Test
    fun clearOnAnEmptyFolderIsHarmless() = runBlocking<Unit> {
        val s = store()
        s.clear()
        assertEquals(ProjectLoadResult.Empty, s.load())
    }

    @Test
    fun clearNeverDestroysANewerVersionDraft() = runBlocking<Unit> {
        val dir = draftDir()
        dir.mkdirs()
        val newer = """{"schemaVersion":42}"""
        draftOf(dir).writeText(newer)

        store(dir).clear()

        assertFalse(draftOf(dir).exists())
        assertEquals(newer, File(dir, "newer").listFiles()!!.single().readText())
    }

    @Test
    fun anUnreadableDraftBlocksOverwritingInsteadOfBeingDestroyed() = runBlocking<Unit> {
        val dir = draftDir()
        // A folder cannot be read as a draft.
        draftOf(dir).mkdirs()
        val s = store(dir)

        val loaded = s.load()
        assertTrue(loaded is ProjectLoadResult.Unreadable)
        assertNull((loaded as ProjectLoadResult.Unreadable).quarantinedAs)

        val failure = runCatching { s.save(sampleProject()) }.exceptionOrNull()
        assertTrue("expected an IOException but was $failure", failure is IOException)
        assertTrue(draftOf(dir).isDirectory)
    }

    @Test
    fun unknownKeysFromAnotherBuildAreIgnored() = runBlocking<Unit> {
        val dir = draftDir()
        store(dir).save(sampleProject(name = "x"))
        val text = draftOf(dir).readText()
        draftOf(dir).writeText(text.replaceFirst("{", "{\"addedLater\":{\"a\":1},"))

        val loaded = store(dir).load()

        assertEquals("x", (loaded as ProjectLoadResult.Loaded).project.name)
    }

    @Test
    fun aSaveStillCompletesWhenItsCallerIsCancelled() = runBlocking<Unit> {
        val dir = draftDir()
        val dispatcher = ManualDispatcher()
        val s = JsonProjectStore(dir, clock = { tick++ }, dispatcher = dispatcher)

        val caller = launch(start = CoroutineStart.UNDISPATCHED) { s.save(sampleProject(name = "survivor")) }
        assertEquals("the write has not run yet", 1, dispatcher.queue.size)
        caller.cancel()
        dispatcher.runAll()
        caller.join()

        assertTrue(draftOf(dir).isFile)
        assertTrue(draftOf(dir).readText().contains("survivor"))
    }

    @Test
    fun concurrentSavesNeverLeaveAMixedDraft() = runBlocking<Unit> {
        val dir = draftDir()
        val s = JsonProjectStore(dir, clock = { tick++ }, dispatcher = Dispatchers.IO)

        (1..16).map { i -> async(Dispatchers.Default) { s.save(sampleProject(name = "v$i")) } }.awaitAll()

        val loaded = s.load() as ProjectLoadResult.Loaded
        assertTrue(loaded.project.name, loaded.project.name.matches(Regex("v\\d+")))
        assertFalse(File(dir, "draft.json.tmp").exists())
    }

    @Test
    fun updateSavesTheTransformedProjectAndReturnsIt() = runBlocking<Unit> {
        val s = store()
        s.save(sampleProject(name = "before"))

        val result = s.update { it.copy(name = "after") }

        assertEquals(ProjectLoadResult.Loaded(sampleProject(name = "after")), result)
        assertEquals(ProjectLoadResult.Loaded(sampleProject(name = "after")), store().load())
    }

    @Test
    fun updateWritesNothingWhenThereIsNoDraftOrItIsNotOurs() = runBlocking<Unit> {
        var calls = 0
        val empty = draftDir("empty")
        assertEquals(ProjectLoadResult.Empty, store(empty).update { calls++; it })
        assertFalse(empty.exists())

        val dir = draftDir("newer-one")
        dir.mkdirs()
        val newer = """{"schemaVersion":7}"""
        draftOf(dir).writeText(newer)
        assertEquals(ProjectLoadResult.NewerSchema(7), store(dir).update { calls++; it })
        assertEquals(newer, draftOf(dir).readText())
        assertFalse(File(dir, "newer").exists())

        val broken = draftDir("broken")
        broken.mkdirs()
        draftOf(broken).writeText("{ nope")
        assertTrue(store(broken).update { calls++; it } is ProjectLoadResult.Unreadable)
        assertEquals("{ nope", File(broken, "quarantine").listFiles()!!.single().readText())

        assertEquals(0, calls)
    }

    @Test
    fun aFailedUpdateLeavesThePreviousDraftByteIdentical() = runBlocking<Unit> {
        val dir = draftDir()
        val s = store(dir)
        s.save(sampleProject(name = "good"))
        val before = draftOf(dir).readBytes()

        // The load half of update discards temporaries, so the transform blocks the write with a folder in its place.
        val failure = runCatching {
            s.update {
                File(dir, "draft.json.tmp").mkdirs()
                it.copy(name = "lost")
            }
        }.exceptionOrNull()

        assertTrue("expected an IOException but was $failure", failure is IOException)
        assertArrayEquals(before, draftOf(dir).readBytes())
    }

    @Test
    fun deleteDirectoryRemovesTheWholeFolderAndALaterSaveStartsOver() = runBlocking<Unit> {
        val dir = draftDir()
        val s = store(dir)
        s.save(sampleProject(name = "gone"))
        File(dir, "quarantine").mkdirs()
        File(dir, "quarantine/draft-0000000000001.json").writeText("bad")
        File(dir, "newer").mkdirs()
        File(dir, "newer/draft-0000000000002-v9.json").writeText("""{"schemaVersion":9}""")
        File(dir, "draft.json.tmp").writeText("{\"half")

        assertTrue(s.deleteDirectory())
        assertFalse(dir.exists())
        assertTrue("deleting a missing folder is harmless", s.deleteDirectory())

        s.save(sampleProject(name = "again"))
        assertEquals("again", (store(dir).load() as ProjectLoadResult.Loaded).project.name)
    }

    @Test
    fun deleteDirectoryRemovesLinksWithoutFollowingThem() = runBlocking<Unit> {
        val outside = File(scratch.root, "outside")
        outside.mkdirs()
        val kept = File(outside, "source.mp4")
        kept.writeText("source media")
        val dir = draftDir()
        store(dir).save(sampleProject())
        try {
            Files.createSymbolicLink(File(dir, "link").toPath(), outside.toPath())
        } catch (e: Exception) {
            assumeNoException("symbolic links cannot be created on this machine", e)
        }

        assertTrue(store(dir).deleteDirectory())

        assertFalse(dir.exists())
        assertEquals("source media", kept.readText())
    }
}
