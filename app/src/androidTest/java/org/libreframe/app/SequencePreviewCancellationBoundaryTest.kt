package org.libreframe.app

import android.content.Context
import android.net.Uri
import android.os.Build
import android.util.AtomicFile
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** Prefix failures are retained, never reset. Run a failing selector in its own instrumentation process. */
@RunWith(AndroidJUnit4::class)
class SequencePreviewCancellationBoundaryTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun cancellationWithLivePlayerBeforeGraphDiscoverySettlesOwners() =
        cancellation(SequencePreviewCancellationBoundary.LIVE_PLAYER_BEFORE_GRAPH_DISCOVERY)

    @Test fun cancellationBeforeInputRegistrationSettlesOwners() =
        cancellation(SequencePreviewCancellationBoundary.BEFORE_INPUT_REGISTRATION)

    @Test fun cancellationDuringAnActualSubmittedSeekSettlesOwners() =
        cancellation(SequencePreviewCancellationBoundary.SEEK_SUBMITTED)

    @Test fun cancellationAfterAnActualFrameSettlesOwners() =
        cancellation(SequencePreviewCancellationBoundary.ACTUAL_FRAME)

    private fun cancellation(target: SequencePreviewCancellationBoundary) {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("Explicit cancellation forensic selector/arguments required.",
            args.getString("previewCancellationForensics") == "true")
        val inputs = requireNotNull(args.getString("previewSourceInputsSha256"))
        require(inputs.matches(Regex("[a-fA-F0-9]{64}")))
        val backend = requireNotNull(args.getString("previewBackendProfile"))
        require(backend.isNotBlank() && backend.length <= 160)
        check(!SequenceRenderSession.isPoisoned()) { "Use a fresh instrumentation process after a prefix failure; never reset poison." }
        val previous = context.contentResolver.persistedUriPermissions.map { it.uri }.toSet()
        val source = SequenceRenderFixtures.source(context, 1)
        val uri = Uri.parse(source.uri)
        val before = SequenceRenderFixtures.hash(context, uri)
        val project = EditProject(id(), "Native cancellation boundary", EditSequence(id(), listOf(source),
            listOf(SequenceClip(id(), source.id, 100_000, 1_800_000, 0)), CanvasVisual()))
        val plan = SequenceRenderPlanner(context).plan(project, 0)
        val workspace = RenderWorkspace(id(), listOf(source.id))
        val root = File(context.filesDir, "sequence-preview-owner-ledgers").apply { check(isDirectory || mkdirs()) }
        val report = File(root, "${target.name}-${id()}.json")
        val cancelled = AtomicBoolean()
        val reached = AtomicReference<SequencePreviewBoundaryEvent?>()
        val actualFrames = AtomicInteger()
        val ledger = JSONObject().put("scope", "Exact native cancellation boundary; no sleeps/call-count cancellation")
            .put("boundaryRequested", target.name).put("status", "PREDECLARED")
            .put("sourceInputsSha256", inputs).put("backendProfileDeclaredByHost", backend)
            .put("buildFingerprint", Build.FINGERPRINT).put("sdk", Build.VERSION.SDK_INT)
            .put("applicationApks", apkHashes(context))
            .put("testApks", apkHashes(InstrumentationRegistry.getInstrumentation().context))
            .put("workspaceId", workspace.jobId).put("sourceSha256Before", before)
            .put("cancellationMechanism", if (target == SequencePreviewCancellationBoundary.LIVE_PLAYER_BEFORE_GRAPH_DISCOVERY)
                "CancellationException injected at the actual live-player checkpoint, before prepare/graph discovery. " +
                    "This deterministically exercises the existing cleanup branch, not the UI trigger."
                else "Generation-style cancellation predicate set at the actual requested native checkpoint.")
        write(report, ledger)
        var terminal: Throwable? = null
        try {
            val failure = try {
                Media3HeadlessSequencePreview(context, detailedInfoLogging = true, boundaryObserver = { event ->
                    if (event.boundary == target && reached.compareAndSet(null, event)) {
                        cancelled.set(true)
                        if (target == SequencePreviewCancellationBoundary.LIVE_PLAYER_BEFORE_GRAPH_DISCOVERY) {
                            throw CancellationException("Requested cancellation at the actual live-player/pre-graph boundary.")
                        }
                    }
                }).capture(RenderApproval(plan, true), workspace, cancelled::get) { frame ->
                    assertEquals(1280, frame.width)
                    assertEquals(720, frame.height)
                    assertTrue(frame.actualPresentationTimeNs >= 0)
                    actualFrames.incrementAndGet()
                }
                null
            } catch (error: Throwable) {
                error
            }
            val event = reached.get()
            ledger.put("actualBoundary", event?.boundary?.name ?: JSONObject.NULL)
                .put("boundaryContext", event?.context?.summary() ?: JSONObject.NULL)
                .put("boundaryActualFrames", event?.actualFrames ?: JSONObject.NULL)
                .put("actualFramesDelivered", actualFrames.get())
                .put("captureFailure", failure?.let(ExportFailureDiagnostics::describe) ?: JSONObject.NULL)
                .put("firstPoison", poisonJson())
            write(report, ledger)
            assertNotNull("The actual requested boundary was never reached.", event)
            assertEquals(target, event!!.boundary)
            assertEquals(true, event.context.playerCreated)
            when (target) {
                SequencePreviewCancellationBoundary.LIVE_PLAYER_BEFORE_GRAPH_DISCOVERY -> {
                    assertEquals(false, event.context.graphCreated)
                    assertEquals(false, event.context.inputRegistered)
                    assertEquals(false, event.context.playbackLooperObserved)
                    assertEquals(0, event.actualFrames)
                }
                SequencePreviewCancellationBoundary.BEFORE_INPUT_REGISTRATION -> {
                    assertEquals(true, event.context.graphCreated)
                    assertEquals(false, event.context.inputRegistered)
                    assertEquals(true, event.context.playbackLooperObserved)
                    assertEquals(0, event.actualFrames)
                }
                SequencePreviewCancellationBoundary.SEEK_SUBMITTED,
                SequencePreviewCancellationBoundary.ACTUAL_FRAME -> {
                    assertTrue("Cancellation must follow an actual native image, not a guessed decoder count.", event.actualFrames > 0)
                    assertTrue(actualFrames.get() > 0)
                }
            }
            assertFalse("Native owner poisoned. FIRST_CAUSE=${SequenceRenderSession.firstPoisonSnapshot()?.cause}; " +
                "CONTEXT=${SequenceRenderSession.firstPoisonSnapshot()?.context?.summary()}; ledger=${report.absolutePath}",
                SequenceRenderSession.isPoisoned())
            assertTrue("Cancellation was masked by another failure: ${failure?.let(ExportFailureDiagnostics::describe)}",
                failure is CancellationException)
            Media3SequenceRenderer(context).cleanup(workspace)
            SequenceRenderSession.acquire().use { next -> next.withOwner { assertTrue(cancelled.get()) } }
            ledger.put("status", "PASS")
        } catch (error: Throwable) {
            terminal = error
            ledger.put("status", "FAILED").put("failure", ExportFailureDiagnostics.describe(error))
            throw error
        } finally {
            try {
                val after = SequenceRenderFixtures.hash(context, uri)
                ledger.put("sourceSha256After", after).put("sourceUnchanged", before == after)
                    .put("firstPoison", poisonJson()).put("ownerPoisoned", SequenceRenderSession.isPoisoned())
                    .put("workspacePinned", SequenceRenderSession.isPinned(workspace.jobId))
                assertEquals("Cancellation must not change the original source.", before, after)
                if (!SequenceRenderSession.isPoisoned()) {
                    Media3SequenceRenderer(context).cleanup(workspace)
                    if (uri !in previous) MediaAccess(context).releaseRead(uri)
                }
                write(report, ledger)
                Log.i("CortoPreviewOwnerTest", "REPORT path=${report.absolutePath} status=${ledger.getString("status")}")
            } catch (error: Throwable) {
                if (terminal == null) throw error else terminal.addSuppressed(error)
            }
        }
    }

    private fun poisonJson(): Any = SequenceRenderSession.firstPoisonSnapshot()?.let { snapshot ->
        JSONObject().put("phase", snapshot.context.phase.name).put("context", snapshot.context.summary())
            .put("cause", snapshot.cause).put("threadName", snapshot.threadName).put("threadId", snapshot.threadId)
            .put("nanoTime", snapshot.nanoTime).put("origin", JSONArray(snapshot.origin))
    } ?: JSONObject.NULL

    private fun apkHashes(apkContext: Context): JSONArray = JSONArray(
        (listOf(apkContext.applicationInfo.sourceDir) + apkContext.applicationInfo.splitSourceDirs.orEmpty()).map { name ->
            val file = File(name)
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            JSONObject().put("name", file.name).put("sha256", digest.digest().joinToString("") { "%02x".format(it) })
        })

    private fun write(file: File, ledger: JSONObject) {
        val bytes = ledger.toString().toByteArray(Charsets.UTF_8)
        check(bytes.size <= 64 * 1024)
        val atomic = AtomicFile(file)
        val output = atomic.startWrite()
        try {
            output.write(bytes)
            atomic.finishWrite(output)
        } catch (error: Throwable) {
            atomic.failWrite(output)
            throw error
        }
    }

    private fun id(): String = UUID.randomUUID().toString()
}
