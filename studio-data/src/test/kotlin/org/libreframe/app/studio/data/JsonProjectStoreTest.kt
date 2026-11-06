package org.libreframe.app.studio.data

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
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
