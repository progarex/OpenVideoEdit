package org.libreframe.app

import android.content.ComponentName
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.Metadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.muxer.BufferInfo
import androidx.media3.muxer.Muxer
import androidx.media3.muxer.MuxerException
import androidx.media3.muxer.SeekableMuxerOutput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.CancellationException

/** Injected failures qualify diagnostics/ownership, not the cause of the historical native muxer failure. */
@OptIn(markerClass = [UnstableApi::class])
@RunWith(AndroidJUnit4::class)
class SequenceExportFailureTest {
    @Test fun nestedMuxerFailureIsDurableAndNeverCompleteAfterVerifiedCleanup() = fault(writerFault = false, refuseCleanup = false)

    @Test fun nestedWriterAndSuppressedCloseFailuresKeepBothCausesAndLastAcceptedStereoPts() =
        fault(writerFault = true, refuseCleanup = false)

    @Test fun cleanupRefusalKeepsFrozenApprovalWorkspaceAndSourcesUntilVerifiedRecovery() =
        fault(writerFault = true, refuseCleanup = true)

    @Test fun cancellationRemainsCancelledWithDetailedDurableState() {
        isolated { context, approval ->
            val jobs = ExportJobs(context, render = { _, _, _, _ ->
                throw CancellationException("Injected cancellation").also { SequenceExportDiagnostics().retain(it) }
            }, cleanupRender = {})
            val job = jobs.submit(approval, output())
            jobs.execute(job.id)
            val stored = requireNotNull(ExportJobStore(context).load().record)
            assertEquals(ExportJobState.CANCELLED, stored.state)
            assertTrue(stored.message.contains("CancellationException"))
            assertTrue(stored.message.contains("CONTEXT:"))
            assertNull(stored.workspace)
        }
    }

    private fun fault(writerFault: Boolean, refuseCleanup: Boolean) {
        isolated { context, approval ->
            val beforeApproval = RenderApprovalJson.encode(approval)
            val diagnostics = SequenceExportDiagnostics().apply { stage("ENCODE_NATIVE") }
            val trace = SequenceRenderTrace()
            var cleanupRefused = refuseCleanup
            var writerClosed = false
            var workspace: RenderWorkspaceFiles? = null
            val projects = ProjectStore(context)
            val jobs = ExportJobs(context, render = { _, _, owned, _ ->
                projects.delete(approval.project.id)
                // The live worker pins must still protect sources with the project removed.
                val jobStore = ExportJobStore(context)
                val durable = jobStore.load()
                projects.withSourceReferenceLock {
                    jobStore.save(ExportJobSnapshot())
                    try {
                        for (source in approval.project.sources) {
                            assertEquals(SourceUsage.USED, projects.sourceUsage(source.uri))
                            assertEquals(GrantCleanup.SHARED, ProjectMedia(projects, MediaAccess(context)).releaseUnused(Uri.parse(source.uri)))
                        }
                    } finally { jobStore.save(durable) }
                }
                SequenceRenderSession.acquire(trace).use { lease -> lease.withOwner {
                    assertEquals(1, trace.snapshot().activeResources.getValue("session"))
                    val files = RenderWorkspaceFiles(context, owned, trace = trace).also { workspace = it }
                    check(files.directory.mkdirs())
                    val factory = SequenceCappedMuxerFactory(files, approval.plan, diagnostics,
                        outputFactory = { ownedFiles, state ->
                            val actual = CappedSequenceOutput(ownedFiles, state)
                            object : SeekableMuxerOutput by actual {
                                private var writes = 0
                                override fun write(src: ByteBuffer): Int {
                                    if (++writes == 2 && writerFault) {
                                        val position = actual.getPosition()
                                        val size = actual.getSize()
                                        state.writer("write", position, size, src.remaining())
                                        throw IOException("Injected writer envelope", IOException("EIO_INJECTED_STEREO"))
                                    }
                                    return actual.write(src)
                                }
                                override fun close() { actual.close(); writerClosed = true }
                            }
                        },
                        delegateFactory = { output ->
                            object : Muxer {
                                private var samples = 0
                                override fun addTrack(format: Format) = 0
                                override fun addMetadataEntry(metadataEntry: Metadata.Entry) = Unit
                                override fun writeSampleData(trackId: Int, byteBuffer: ByteBuffer, bufferInfo: BufferInfo) {
                                    if (bufferInfo.size == 0) return
                                    if (++samples == 2 && !writerFault) {
                                        throw MuxerException("Injected nested muxer envelope", IOException("MUXER_SAMPLE_INJECTED"))
                                    }
                                    output.write(byteBuffer)
                                }
                                override fun close() {
                                    if (writerFault) throw IOException("Injected muxer close", IOException("MUXER_CLOSE_INJECTED"))
                                }
                            }
                        })
                    val muxer = factory.create(files.stage.path)
                    var primary: Throwable? = null
                    try {
                        val track = muxer.addTrack(Format.Builder().setSampleMimeType("audio/mp4a-latm")
                            .setChannelCount(2).setSampleRate(48_000)
                            .setInitializationData(listOf(byteArrayOf(0x11, 0x90.toByte()))).build())
                        muxer.writeSampleData(track, ByteBuffer.wrap(byteArrayOf(1)), BufferInfo(-21_333, 1, 0))
                        muxer.writeSampleData(track, ByteBuffer.wrap(byteArrayOf(2)), BufferInfo(0, 1, 0))
                        fail("The predeclared injected sample failure did not fire.")
                    } catch (error: Throwable) {
                        primary = error
                        throw IOException("Muxer error", error)
                    } finally {
                        try { muxer.close() } catch (cleanup: Throwable) {
                            if (primary == null) throw cleanup else primary.addSuppressed(cleanup)
                        }
                    }
                } }
            }, cleanupRender = {
                if (cleanupRefused) throw IOException("Injected staging cleanup refused", IOException("DELETE_EACCES_INJECTED"))
                RenderWorkspaceFiles(context, it, trace = trace).cleanup()
            })
            val queued = jobs.submit(approval, output())
            jobs.execute(queued.id)
            val durable = requireNotNull(ExportJobStore(context).load().record)
            assertEquals(durable.message, ExportJobState.FAILED, durable.state)
            assertFalse(jobs.isBusy)
            assertEquals(beforeApproval, RenderApprovalJson.encode(durable.approval as RenderApproval))
            val expectedRoot = if (writerFault) "EIO_INJECTED_STEREO" else "MUXER_SAMPLE_INJECTED"
            for (detail in listOf(expectedRoot, "Muxer error", "stage=ENCODE_NATIVE", "attemptPtsUs=0",
                "lastAcceptedPtsUs=-21333", "channels=2", "accepted=1")) {
                assertTrue("$detail absent from ${durable.message}", durable.message.contains(detail))
            }
            if (writerFault) assertTrue(durable.message, durable.message.contains("MUXER_CLOSE_INJECTED"))
            assertTrue(writerClosed)
            assertFalse(SequenceRenderSession.isPoisoned())
            assertTrue(trace.snapshot().activeResources.values.all { it == 0 })
            assertEquals(0L, trace.snapshot().pcmBytes)
            SequenceRenderSession.acquire().use { next -> next.withOwner { assertTrue(writerClosed) } }
            if (refuseCleanup) {
                assertEquals(queued.workspace, durable.workspace)
                assertTrue(requireNotNull(workspace).directory.exists())
                assertTrue(durable.message.contains("DELETE_EACCES_INJECTED"))
                approval.project.sources.forEach { assertEquals(SourceUsage.USED, projects.sourceUsage(it.uri)) }
            } else {
                assertNull(durable.workspace)
                assertFalse(requireNotNull(workspace).directory.exists())
            }
            cleanupRefused = false
            jobs.restore()
            val recovered = requireNotNull(ExportJobStore(context).load().record)
            assertEquals(ExportJobState.FAILED, recovered.state)
            assertNull(recovered.workspace)
            assertTrue(recovered.message.contains(expectedRoot))
            approval.project.sources.forEach { assertEquals(SourceUsage.UNUSED, projects.sourceUsage(it.uri)) }
            assertTrue(queued.destination in ExportJobStore(context).load().usedDestinations)
        }
    }

    private fun isolated(block: (ContextWrapper, RenderApproval) -> Unit) {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(base.cacheDir, "export-diagnostics-${id()}").apply { check(mkdirs()) }
        val context = object : ContextWrapper(base) {
            override fun getFilesDir() = root
            override fun getCacheDir() = File(root, "cache").apply { check(isDirectory || mkdirs()) }
            override fun startForegroundService(service: Intent) = ComponentName(base, ExportService::class.java)
        }
        try {
            val sources = (1..2).map { ProjectSource(id(), "content://fixture/stereo-$it", "fixture-$it.mp4", 1_000_000) }
            val project = EditProject(id(), "Synthetic stereo fault", EditSequence(id(), sources, listOf(
                SequenceClip(id(), sources[0].id, 0, 300_000, 0),
                SequenceClip(id(), sources[1].id, 0, 300_000, 300_000),
                SequenceClip(id(), sources[0].id, 600_000, 900_000, 600_000),
            )))
            ProjectStore(context).create(project)
            val proofs = sources.map { source ->
                SequenceSourceSnapshot(source.id, source.uri, source.durationUs, 4096, "a".repeat(64), "b".repeat(64),
                    1280, 720, 0, (0 until 30).map { it * 1_000_000L / 30 }, 2, 48_000)
            }
            block(context, RenderApproval(SequenceRenderPlan(project, 0, SequenceRenderProfile.P720P30_V1, proofs), true))
        } finally {
            check(root.deleteRecursively())
        }
    }

    private fun output() = Uri.parse("content://fixture/diagnostic-output-${id()}")
    private fun id() = UUID.randomUUID().toString()
}
