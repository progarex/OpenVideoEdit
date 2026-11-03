package org.libreframe.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import android.media.MediaExtractor
import android.media.MediaFormat
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class SequenceRenderContractTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun perTrackRewindReadsAudioFromOriginAfterVideoEos() {
        val file = File(context.cacheDir, "render-rewind-${id()}.mp4")
        val extractor = MediaExtractor()
        try {
            ExportAudioFixtures.write(context, MediaFixtures.grant("long.mp4"), file, 1)
            extractor.setDataSource(file.path)
            val video = (0 until extractor.trackCount).single {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == "video/avc"
            }
            val audio = (0 until extractor.trackCount).single {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == "audio/mp4a-latm"
            }
            selectRenderTrackFromStart(extractor, video)
            while (extractor.advance()) { /* Walk the video cursor completely to EOS. */ }
            assertEquals(-1, extractor.sampleTrackIndex)
            extractor.unselectTrack(video)
            selectRenderTrackFromStart(extractor, audio)
            assertEquals(audio, extractor.sampleTrackIndex)
            assertEquals(0L, extractor.sampleTime)
            repeat(8) { packet ->
                assertTrue(kotlin.math.abs(extractor.sampleTime - packet * 1_024_000_000L / 48_000) <= 2)
                assertTrue(extractor.advance())
            }
        } finally {
            extractor.release()
            if (file.exists()) assertTrue(file.delete())
        }
    }

    @OptIn(markerClass = [UnstableApi::class])
    @Test fun sharedCompositionCarriesFullVerifiedSourceDurationAndExactClipBounds() {
        val source = ProjectSource(id(), "content://fixture/source", "source.mp4", 1_000_000)
        val project = EditProject(id(), "duration", EditSequence(id(), listOf(source), listOf(
            SequenceClip(id(), source.id, 100_000, 700_000, 0),
        )))
        val proof = SequenceSourceSnapshot(
            source.id, source.uri, source.durationUs, 1024, "a".repeat(64), "b".repeat(64),
            1280, 720, 0, (0 until 30).map { it * 1_000_000L / 30 }, 0, 0,
        )
        val plan = SequenceRenderPlan(project, 0, SequenceRenderProfile.P720P30_V1, listOf(proof))
        val directory = File(context.cacheDir, "unallocated-composition-${id()}")
        val sources = PreparedRenderSources(directory, mapOf(source.id to File(directory, "${source.id}.mp4")), emptyList())
        val composition = sequenceComposition(plan, sources)
        val item = composition.sequences.single().editedMediaItems.single()
        assertEquals(1_000_000L, item.durationUs)
        assertEquals(androidx.media3.common.C.RATE_UNSET_INT, item.frameRate)
        assertEquals(100_000L, item.mediaItem.clippingConfiguration.startPositionUs)
        assertEquals(700_000L, item.mediaItem.clippingConfiguration.endPositionUs)
        assertEquals(600_000L, plan.schedule.durationUs)
        assertEquals(18, plan.schedule.frameCount)
        assertFalse(directory.exists())
    }

    @Test fun strictApprovalRoundTripRejectsUnknownSchemaTypesAndChangedProof() {
        val source = ProjectSource(id(), "content://fixture/source", "source.mp4", 1_000_000)
        val project = EditProject(id(), "render", EditSequence(id(), listOf(source),
            listOf(SequenceClip(id(), source.id, 100_000, 700_000, 0))))
        val proof = SequenceSourceSnapshot(source.id, source.uri, source.durationUs, 1024,
            "a".repeat(64), "b".repeat(64), 1280, 720, 0, (0 until 30).map { it * 1_000_000L / 30 }, 0, 0)
        val approval = RenderApproval(SequenceRenderPlan(project, 4, SequenceRenderProfile.P720P30_V1, listOf(proof)), true)
        val text = RenderApprovalJson.encode(approval)
        val decoded = RenderApprovalJson.decode(text)
        assertTrue(decoded.confirmed)
        assertEquals(approval, decoded)
        assertEquals(approval.hashCode(), decoded.hashCode())
        assertEquals(approval.plan.fingerprint, decoded.plan.fingerprint)
        assertEquals(approval.plan.schedule, decoded.plan.schedule)
        assertThrows(IllegalArgumentException::class.java) {
            RenderApprovalJson.decode(JSONObject(text).put("schemaVersion", 2))
        }
        assertThrows(IllegalArgumentException::class.java) {
            RenderApprovalJson.decode(JSONObject(text).put("confirmed", "true"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            RenderApprovalJson.decode(JSONObject(text).put("projectRevision", 5))
        }
        assertThrows(IllegalArgumentException::class.java) {
            RenderApprovalJson.decode(JSONObject(text).put("path", "/untrusted"))
        }
    }

    @Test fun workspaceCodecsAndCleanupNeverAcceptImportedPaths() {
        val descriptor = RenderWorkspace(id(), listOf(id()))
        assertEquals(descriptor, RenderWorkspaceJson.decode(RenderWorkspaceJson.encode(descriptor)))
        assertThrows(IllegalArgumentException::class.java) {
            RenderWorkspaceJson.decode(JSONObject(RenderWorkspaceJson.encode(descriptor)).put("path", context.filesDir.path))
        }
        val workspace = RenderWorkspaceFiles(context, descriptor)
        try {
            assertTrue(workspace.directory.mkdirs())
            File(workspace.directory, "partial").writeBytes(byteArrayOf(1, 2, 3))
            workspace.cleanup()
            assertFalse(workspace.directory.exists())
            workspace.cleanup()
        } finally { workspace.cleanup() }
    }

    @Test fun muxerOutputEnforcesHardByteCapBeforeWriting() {
        val workspace = RenderWorkspaceFiles(context, RenderWorkspace(id(), listOf(id())))
        try {
            assertTrue(workspace.directory.mkdirs())
            CappedSequenceOutput(workspace).use { output ->
                output.setPosition(SequenceRenderLimits.OUTPUT_BYTES - 1)
                assertThrows(IOException::class.java) { output.write(ByteBuffer.wrap(byteArrayOf(1, 2))) }
                assertEquals(0L, output.getSize())
                assertThrows(IOException::class.java) { output.setPosition(SequenceRenderLimits.OUTPUT_BYTES + 1) }
                assertEquals(0L, output.getSize())
            }
        } finally { workspace.cleanup() }
    }

    @Test fun aggregateBudgetIncludesBookkeepingAndPartialSources() {
        val workspace = RenderWorkspaceFiles(context, RenderWorkspace(id(), listOf(id(), id())))
        try {
            assertTrue(workspace.directory.mkdirs())
            java.io.RandomAccessFile(File(workspace.directory, "first.partial"), "rw").use {
                it.setLength(SequenceRenderLimits.SOURCE_BYTES)
            }
            java.io.RandomAccessFile(File(workspace.directory, "second.mp4"), "rw").use {
                it.setLength(SequenceRenderLimits.SOURCE_BYTES)
            }
            File(workspace.directory, "owner.json").writeText("owned")
            val stage = workspace.stage
            assertThrows(IOException::class.java) {
                workspace.checkGrowth(stage, SequenceRenderLimits.OUTPUT_BYTES, SequenceRenderLimits.OUTPUT_BYTES)
            }
            workspace.checkGrowth(stage, SequenceRenderLimits.OUTPUT_BYTES - 5, SequenceRenderLimits.OUTPUT_BYTES)
        } finally { workspace.cleanup() }
    }

    @Test fun cleanupDoesNotFollowAnOwnedDirectorySymlink() {
        val workspace = RenderWorkspaceFiles(context, RenderWorkspace(id(), listOf(id())))
        val protected = File(context.cacheDir, "render-contract-${id()}").apply { mkdir() }
        val original = File(protected, "original.bin").apply { writeBytes(byteArrayOf(3, 2, 1)) }
        try {
            requireNotNull(workspace.directory.parentFile).mkdirs()
            android.system.Os.symlink(protected.path, workspace.directory.path)
            workspace.cleanup()
            assertTrue(original.readBytes().contentEquals(byteArrayOf(3, 2, 1)))
        } finally {
            workspace.cleanup()
            original.delete()
            protected.delete()
        }
    }

    private fun id(): String = UUID.randomUUID().toString()
}
