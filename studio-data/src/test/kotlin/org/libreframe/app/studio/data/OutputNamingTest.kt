package org.libreframe.app.studio.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.TimeZone

class OutputNamingTest {
    private val utc = TimeZone.getTimeZone("UTC")

    @Test
    fun defaultNameUsesTheLocalTimestamp() {
        assertEquals("Corto_19700101_000000.mp4", OutputNaming.defaultName(0L, utc))
        assertEquals("Corto_20240229_235959.mp4", OutputNaming.defaultName(1_709_251_199_000L, utc))
    }

    @Test
    fun aPlainNameGetsTheMp4Extension() {
        assertEquals("My Clip.mp4", OutputNaming.resolve("My Clip", 0L, utc))
        assertEquals("My Clip.mp4", OutputNaming.resolve("My Clip.MP4", 0L, utc))
        assertEquals("a.b.mp4", OutputNaming.resolve("a.b", 0L, utc))
    }

    @Test
    fun pathsAndIllegalCharactersAreRemoved() {
        assertEquals("c d e.mp4", OutputNaming.resolve("a/b\\c:d*e?.mp4", 0L, utc))
        assertEquals("a b.mp4", OutputNaming.resolve("a\u0001b", 0L, utc))
        assertEquals("evil.mp4", OutputNaming.resolve("../../evil", 0L, utc))
        assertEquals("one two.mp4", OutputNaming.resolve("  one    two  ", 0L, utc))
    }

    @Test
    fun anUnusableRequestFallsBackToTheDefaultName() {
        val default = OutputNaming.defaultName(0L, utc)
        assertEquals(default, OutputNaming.resolve("", 0L, utc))
        assertEquals(default, OutputNaming.resolve("   ", 0L, utc))
        assertEquals(default, OutputNaming.resolve("...", 0L, utc))
        assertEquals(default, OutputNaming.resolve(".mp4", 0L, utc))
        assertEquals(default, OutputNaming.resolve("a/", 0L, utc))
    }

    @Test
    fun longNamesAreTruncatedWithoutSplittingASurrogatePair() {
        assertEquals("x".repeat(100) + ".mp4", OutputNaming.resolve("x".repeat(150), 0L, utc))
        val name = OutputNaming.resolve("a".repeat(99) + "\uD83D\uDE00 tail", 0L, utc)
        assertEquals("a".repeat(99) + ".mp4", name)
    }

    @Test
    fun uniqueAddsTheFirstFreeCounter() {
        assertEquals("a.mp4", OutputNaming.unique("a.mp4", emptyList()))
        assertEquals("a (1).mp4", OutputNaming.unique("a.mp4", listOf("a.mp4")))
        assertEquals("a (2).mp4", OutputNaming.unique("a.mp4", listOf("a.mp4", "a (1).mp4")))
        assertEquals("a (1).mp4", OutputNaming.unique("a.mp4", listOf("a.mp4", "a (2).mp4")))
    }

    @Test
    fun uniquenessIgnoresCase() {
        assertEquals("Clip (1).mp4", OutputNaming.unique("Clip.mp4", listOf("CLIP.MP4")))
    }
}

class RecordingFilesTest {
    @get:Rule
    val scratch = ScratchDir()

    private val now = 1_700_000_000_000L

    private fun take(dir: File, name: String, ageMs: Long) = File(dir, name).apply {
        writeText("audio")
        setLastModified(now - ageMs)
    }

    @Test
    fun recordingsLiveUnderTheStudioFolder() {
        assertEquals(File(File("files"), "studio/recordings"), RecordingFiles.directory(File("files")))
    }

    @Test
    fun newFilesGetACollisionSuffix() {
        val dir = scratch.dir("rec")
        val first = RecordingFiles.newFile(dir, now)
        assertTrue(first.name, first.name.startsWith("voice_") && first.name.endsWith(".m4a"))
        first.writeText("x")

        val second = RecordingFiles.newFile(dir, now)
        assertNotEquals(first, second)
        assertTrue(second.name, second.name.endsWith("_1.m4a"))
    }

    @Test
    fun uriAndPathRoundTripIncludingSpaces() {
        val file = File(scratch.dir("rec folder"), "voice one.m4a")
        val uri = RecordingFiles.uriOf(file)

        assertTrue(uri, uri.startsWith("file:///"))
        assertEquals(file.canonicalPath, RecordingFiles.pathOf(uri))
        assertEquals(file.canonicalPath, RecordingFiles.pathOf(file.path))
    }

    @Test
    fun onlyLocalFilesHaveAPath() {
        assertNull(RecordingFiles.pathOf("content://media/external/audio/media/5"))
        assertNull(RecordingFiles.pathOf("https://example.com/a.m4a"))
        assertNull(RecordingFiles.pathOf("file:///has a space.m4a"))
    }

    @Test
    fun pruneDeletesOnlyOldUnreferencedUnprotectedTakes() {
        val dir = scratch.dir("rec")
        val old = take(dir, "old.m4a", 3_600_000L)
        val referenced = take(dir, "referenced.m4a", 3_600_000L)
        val guarded = take(dir, "guarded.m4a", 3_600_000L)
        val young = take(dir, "young.m4a", 60_000L)
        val notATake = take(dir, "notes.txt", 3_600_000L)
        RecordingFiles.protect(guarded)
        try {
            val deleted = RecordingFiles.prune(
                dir,
                listOf(RecordingFiles.uriOf(referenced), "content://media/external/audio/media/1"),
                nowMs = now,
            )

            assertEquals(1, deleted)
            assertFalse(old.exists())
            assertTrue(referenced.exists())
            assertTrue(guarded.exists())
            assertTrue(young.exists())
            assertTrue(notATake.exists())
        } finally {
            RecordingFiles.unprotect(guarded)
        }

        assertEquals(1, RecordingFiles.prune(dir, listOf(RecordingFiles.uriOf(referenced)), nowMs = now))
        assertFalse(guarded.exists())
        assertTrue(referenced.exists())
    }

    @Test
    fun pruneIgnoresAMissingFolder() {
        assertEquals(0, RecordingFiles.prune(File(scratch.root, "nothing"), emptyList(), nowMs = now))
    }
}
