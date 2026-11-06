package org.libreframe.app

import android.content.Context
import android.net.Uri
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.system.Os
import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException

/** Called only by the existing foreground-service render worker, with its durable full approval. */
internal class NativeTwoInputSequenceRenderer(private val context: Context) {
    fun execute(
        approval: RenderApproval, destination: Uri, workspace: RenderWorkspace, isCancelled: () -> Boolean,
    ): SequenceRenderReceipt {
        check(Looper.myLooper() != Looper.getMainLooper()) { "Native two-input export requires the service worker." }
        require(approval.confirmed)
        val overlayProof = approval.plan.videoOverlayProof
        val transitionProof = approval.plan.transitionProof
        val layeredProof = approval.plan.layeredVideoProof
        val label = if (layeredProof != null) "LAYERED_VIDEO" else if (overlayProof == null) "TRANSITION" else "VIDEO_OVERLAY"
        require(listOfNotNull(overlayProof, transitionProof, layeredProof).size == 1)
        overlayProof?.requireMatches(approval.plan)
        transitionProof?.requireMatches(approval.plan)
        layeredProof?.requireMatches(approval.plan)
        require(workspace.sourceIds == approval.plan.allRenderSources.map { it.sourceId })
        val trace = SequenceRenderTrace.forJob(workspace.jobId)
        val diagnostics = SequenceExportDiagnostics()
        SequenceExportDiagnostics.register(workspace.jobId, diagnostics)
        val deadline = SystemClock.elapsedRealtime() + SequenceRenderLimits.SESSION_TIMEOUT_MS
        val cancelled = { isCancelled() || SystemClock.elapsedRealtime() >= deadline }
        val store = ExportJobStore(context)
        val pin = "transition-service-${workspace.jobId}"
        store.pinSourceUris(pin, approval.project.renderSourceUris)
        try {
            return diagnostics.guarded {
                checkExportCancellation(cancelled)
                diagnostics.stage("NATIVE_${label}_STAGE")
                val receipt = if (layeredProof != null)
                    PlatformLayeredVideoRenderer(context).exportServiceStage(layeredProof.nativePlan, workspace, cancelled)
                else if (overlayProof != null)
                    PlatformVideoOverlayRenderer(context).exportServiceStage(overlayProof.nativePlan, workspace, cancelled)
                else PlatformDissolveRenderer(context).exportServiceStage(requireNotNull(transitionProof).nativePlan, workspace, cancelled)
                require(receipt.resourceSnapshot.allResourcesReleased &&
                    receipt.resourceSnapshot.peakTotalDecoders <= (if (layeredProof != null) 3 else 2) &&
                    receipt.resourceSnapshot.peakTotalEncoders <= 1)
                diagnostics.stage("REVALIDATE_COMPLETE_$label")
                val current = SequenceRenderPlanner(context).plan(approval.project, approval.projectRevision,
                    approval.plan.profile, trace, cancelled)
                require(current == approval.plan) {
                    "${label}_APPROVAL_STALE: Complete graph, source, PCM, font or image proof changed; no destination was accessed."
                }
                val files = RenderWorkspaceFiles(context, workspace, trace = trace)
                val stage = File(files.directory, "transition-native.mp4")
                require(files.directory.canonicalFile == files.directory.absoluteFile &&
                    stage.canonicalFile == stage.absoluteFile && stage.isFile && stage.length() == receipt.byteCount)
                verifySequenceOutput(stage, approval.plan, cancelled)
                SequenceRenderSession.acquire(trace).use { lease ->
                    lease.withOwner {
                        SequenceRenderSession.pin(workspace.jobId)
                        val originals = mutableListOf<ParcelFileDescriptor>()
                        var prepared: PreparedRenderSources? = null
                        try {
                            val copies = linkedMapOf<String, File>()
                            approval.plan.allRenderSources.forEach { source ->
                                checkExportCancellation(cancelled)
                                val descriptor = requireNotNull(context.contentResolver.openFileDescriptor(Uri.parse(source.uri), "r"))
                                originals += descriptor
                                trace?.acquired("originalDescriptor")
                                require(Os.fstat(descriptor.fileDescriptor).st_size == source.byteCount &&
                                    renderFileDigest(descriptor.fileDescriptor, source.byteCount, cancelled) == source.sha256)
                                val copy = File(files.directory, "${source.sourceId}.${if (source.isGraphic) "png" else "mp4"}")
                                require(copy.canonicalFile == copy.absoluteFile && copy.isFile)
                                ParcelFileDescriptor.open(copy, ParcelFileDescriptor.MODE_READ_ONLY).useSequenceResource(trace, "workspaceFile") {
                                    require(renderFileDigest(it.fileDescriptor, source.byteCount, cancelled) == source.sha256)
                                }
                                copies[source.sourceId] = copy
                            }
                            prepared = PreparedRenderSources(files.directory, copies, originals, trace)
                            SequenceRenderOutputTransfer(context).transfer(approval.plan, destination, prepared!!,
                                stage, cancelled, trace, diagnostics, receipt.sha256) { receipt.videoFrameCount }
                        } finally {
                            try {
                                if (prepared != null) prepared!!.close() else {
                                    var failure: Throwable? = null
                                    originals.forEach {
                                        try { it.close(); trace?.released("originalDescriptor") } catch (error: Throwable) {
                                            SequenceRenderSession.poison(error)
                                            if (failure == null) failure = error else failure!!.addSuppressed(error)
                                        }
                                    }
                                    failure?.let { throw it }
                                }
                            } catch (error: Throwable) {
                                SequenceRenderSession.poison(error)
                                SequenceRenderSession.retainPoisonedResources(listOf(originals, lease))
                                throw error
                            } finally {
                                if (!SequenceRenderSession.isPoisoned()) SequenceRenderSession.unpin(workspace.jobId)
                                else SequenceRenderSession.retainPoisonedResources(listOf(originals, lease))
                            }
                        }
                    }
                }
            }
        } catch (error: CancellationException) {
            if (!isCancelled() && SystemClock.elapsedRealtime() >= deadline)
                throw IOException("${label}_TIMEOUT: The unchanged 120-second whole-operation bound expired.", error)
            throw error
        } finally {
            if (!SequenceRenderSession.isPoisoned()) store.unpinSources(pin)
        }
    }
}

internal class TransitionSequenceRenderer(private val context: Context) {
    fun execute(
        approval: RenderApproval, destination: Uri, workspace: RenderWorkspace, isCancelled: () -> Boolean,
    ): SequenceRenderReceipt {
        require(approval.plan.transitionProof != null && approval.plan.videoOverlayProof == null &&
            approval.plan.layeredVideoProof == null)
        return NativeTwoInputSequenceRenderer(context).execute(approval, destination, workspace, isCancelled)
    }
}

internal class VideoOverlaySequenceRenderer(private val context: Context) {
    fun execute(
        approval: RenderApproval, destination: Uri, workspace: RenderWorkspace, isCancelled: () -> Boolean,
    ): SequenceRenderReceipt {
        require(approval.plan.videoOverlayProof != null && approval.plan.transitionProof == null &&
            approval.plan.layeredVideoProof == null)
        return NativeTwoInputSequenceRenderer(context).execute(approval, destination, workspace, isCancelled)
    }
}

internal class LayeredVideoSequenceRenderer(private val context: Context) {
    fun execute(
        approval: RenderApproval, destination: Uri, workspace: RenderWorkspace, isCancelled: () -> Boolean,
    ): SequenceRenderReceipt {
        require(approval.plan.layeredVideoProof != null && approval.plan.videoOverlayProof == null &&
            approval.plan.transitionProof == null)
        return NativeTwoInputSequenceRenderer(context).execute(approval, destination, workspace, isCancelled)
    }
}
