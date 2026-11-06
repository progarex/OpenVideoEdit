package org.libreframe.app

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

@OptIn(markerClass = [UnstableApi::class, ExperimentalApi::class])
internal class Media3SequenceRenderer(
    private val context: Context,
    private val visualProbe: VisualEncoderProbe? = null,
) {
    fun execute(
        approval: RenderApproval,
        destination: Uri,
        workspace: RenderWorkspace,
        isCancelled: () -> Boolean,
    ): SequenceRenderReceipt = execute(
        approval, destination, workspace, SequenceRenderTrace.forJob(workspace.jobId), isCancelled,
    )

    fun execute(
        approval: RenderApproval,
        destination: Uri,
        workspace: RenderWorkspace,
        trace: SequenceRenderTrace?,
        isCancelled: () -> Boolean,
    ): SequenceRenderReceipt {
        check(Looper.myLooper() != Looper.getMainLooper()) { "Render execute requires a worker thread." }
        require(approval.plan.layeredVideoProof == null && !approval.project.requiresLayeredVideoRender) {
            "LAYERED_VIDEO_DISPATCH_REQUIRED: Legacy Media3 export cannot flatten the approved layered graph."
        }
        require(approval.plan.videoOverlayProof == null && approval.project.sequence.videoOverlay == null) {
            "VIDEO_OVERLAY_DISPATCH_REQUIRED: Legacy Media3 export cannot flatten approved PiP."
        }
        require(approval.plan.transitionProof == null && approval.project.sequence.crossDissolve == null) {
            "TRANSITION_DISPATCH_REQUIRED: Legacy Media3 export cannot flatten an approved transition."
        }
        require(approval.confirmed)
        require(approval.plan.audioMixProof?.analysis?.hasClipping != true) { "AUDIO_CLIPPING: Export is blocked until gains are reduced." }
        val diagnostics = SequenceExportDiagnostics()
        SequenceExportDiagnostics.register(workspace.jobId, diagnostics)
        return diagnostics.guarded { SequenceRenderSession.acquire(trace).use { lease ->
          lease.withOwner {
            val resourceTrace = SequenceRenderSession.currentTrace()
            val cancelled = resourceTrace?.cancellation(isCancelled) ?: isCancelled
            checkExportCancellation(cancelled)
            resourceTrace?.checkpoint(SequenceRenderPhase.ADMISSION)
            verifiedTitleRaster(approval.plan, cancelled)?.close()
            verifyCaptionRasters(approval.plan, cancelled)
            val sourcePinStore = ExportJobStore(context)
            val sourcePinId = "render-engine-${workspace.jobId}"
            var sourcePinned = false
            var sourceFailure: Throwable? = null
            SequenceRenderSession.pin(workspace.jobId)
            try {
                sourcePinStore.pinSourceUris(sourcePinId, approval.project.renderSourceUris)
                sourcePinned = true
                diagnostics.stage("SOURCE_PREPARATION")
                val files = RenderWorkspaceFiles(context, workspace, trace = resourceTrace)
                files.prepare(approval, cancelled).use { prepared ->
                    diagnostics.stage(if (approval.project.requiresPcmPreparation) "PCM_PREPARATION" else "LEGACY_NATIVE_AUDIO")
                    val preparedAudio = if (approval.project.requiresPcmPreparation)
                        SequenceAudioPreparation.prepare(approval.plan, prepared, files, cancelled) else null
                    return@withOwner SequenceRenderOutputTransfer(context).transfer(approval.plan, destination,
                        prepared, files.stage, cancelled, resourceTrace, diagnostics) {
                        val muxer = SequenceCappedMuxerFactory(files, approval.plan, diagnostics)
                        diagnostics.stage(if (preparedAudio == null) "ENCODE_NATIVE" else "ENCODE_PREPARED_PCM")
                        encode(approval.plan, prepared, files, muxer, cancelled, preparedAudio, diagnostics)
                        diagnostics.stage("VERIFY_STAGE")
                        require(muxer.videoFrames == approval.plan.schedule.frameCount)
                        verifySequenceOutput(files.stage, approval.plan, cancelled)
                        muxer.videoFrames
                    }
                }
            } catch (error: Throwable) {
                diagnostics.retain(error)
                sourceFailure = error
                throw error
            } finally {
                if (!SequenceRenderSession.isPoisoned()) {
                    try {
                        if (sourcePinned) sourcePinStore.unpinSources(sourcePinId)
                        SequenceRenderSession.unpin(workspace.jobId)
                    } catch (error: Throwable) {
                        SequenceRenderSession.poison()
                        val failure = IOException(
                            "Render source release was not acknowledged; owned workspace ${workspace.jobId} is retained.",
                            sourceFailure ?: error,
                        )
                        if (sourceFailure != null) failure.addSuppressed(error)
                        throw failure
                    } }
                }
            }
          }
        }
    }

    fun cleanup(workspace: RenderWorkspace, trace: SequenceRenderTrace? = SequenceRenderTrace.forJob(workspace.jobId)) =
        RenderWorkspaceFiles(context, workspace, trace = trace).cleanup()

    private fun encode(
        plan: SequenceRenderPlan, sources: PreparedRenderSources, files: RenderWorkspaceFiles,
        muxer: SequenceCappedMuxerFactory, isCancelled: () -> Boolean,
        preparedAudio: PreparedSequenceAudio?,
        diagnostics: SequenceExportDiagnostics,
    ) {
        SequenceEngineThread("CortoSequenceExport", files.trace).use { engine ->
            val done = CountDownLatch(1)
            val failure = AtomicReference<Throwable?>()
            var transformer: Transformer? = null
            var primaryFailure: Throwable? = null
            try {
                engine.call {
                    transformer = Transformer.Builder(context).setLooper(engine.looper)
                        .setVideoMimeType(MimeTypes.VIDEO_H264).setAudioMimeType(MimeTypes.AUDIO_AAC)
                        .setPortraitEncodingEnabled(true)
                        .experimentalSetTrimOptimizationEnabled(false).experimentalSetMaxFramesInEncoder(1)
                        .setVideoFrameProcessorFactory(sequenceFrameProcessorFactory(plan))
                        .setEncoderFactory(StrictSequenceEncoderFactory(context, plan.outputAudioChannels, plan.profile,
                            if (plan.requiresVisualPipeline) plan.schedule else null, visualProbe))
                        .setMuxerFactory(muxer)
                        .setAssetLoaderFactory(sequenceAssetLoaderFactory(context, sources, plan, preparedAudio))
                        .addListener(object : Transformer.Listener {
                            override fun onCompleted(composition: Composition, exportResult: ExportResult) { done.countDown() }
                            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                                diagnostics.engineError(exportException.errorCode)
                                diagnostics.retain(exportException)
                                failure.set(exportException)
                                done.countDown()
                            }
                            override fun onFallbackApplied(
                                composition: Composition,
                                originalTransformationRequest: androidx.media3.transformer.TransformationRequest,
                                fallbackTransformationRequest: androidx.media3.transformer.TransformationRequest,
                            ) {
                                failure.compareAndSet(null, IOException("Engine fallback was requested; approved profile is immutable."))
                                transformer?.cancel()
                                done.countDown()
                            }
                        }).build()
                    transformer!!.start(sequenceComposition(plan, sources, preparedAudio = preparedAudio, trace = files.trace), files.stage.absolutePath)
                }
                files.trace?.checkpoint(SequenceRenderPhase.ENCODE)
                engine.await(done, isCancelled)
                failure.get()?.let { throw it }
            } catch (error: Throwable) {
                diagnostics.retain(error)
                primaryFailure = error
                throw error
            } finally {
                try { engine.call { transformer?.cancel() } } catch (error: Throwable) {
                    SequenceRenderSession.poison()
                    val cleanup = IOException("Transformer cleanup was not acknowledged.", primaryFailure ?: error)
                    if (primaryFailure != null) cleanup.addSuppressed(error)
                    throw cleanup
                }
            }
        }
    }

}

internal fun verifySequenceOutput(file: File, plan: SequenceRenderPlan, isCancelled: () -> Boolean) {
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(file.path)
        val channels = plan.outputAudioChannels
        val audioClock = if (channels == 0) null else {
            FileInputStream(file).useSequenceResource(SequenceRenderSession.currentTrace(), "workspaceFile") {
                SequenceAacPresentationClock.inspect(it.channel)
            }.also { it.requireExpectedDuration(plan.schedule.durationUs) }
        }
        require(extractor.trackCount == if (channels == 0) 1 else 2)
        var videoCount = 0
        for (track in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(track)
            if (format.getString(MediaFormat.KEY_MIME) == MimeTypes.VIDEO_H264) {
                videoCount++
                require(format.getInteger(MediaFormat.KEY_WIDTH) == plan.profile.width && format.getInteger(MediaFormat.KEY_HEIGHT) == plan.profile.height)
                require(!format.containsKey(MediaFormat.KEY_ROTATION) || format.getInteger(MediaFormat.KEY_ROTATION) == 0)
                require(format.getInteger(MediaFormat.KEY_COLOR_STANDARD) == 1 &&
                    format.getInteger(MediaFormat.KEY_COLOR_TRANSFER) == 3 && format.getInteger(MediaFormat.KEY_COLOR_RANGE) == 2)
                renderValidateSps(requireNotNull(format.getByteBuffer("csd-0")), output = true)
                require(abs(format.getLong(MediaFormat.KEY_DURATION) - plan.schedule.durationUs) <= 1)
                selectRenderTrackFromStart(extractor, track)
                var index = 0
                while (extractor.sampleTrackIndex >= 0) {
                    checkExportCancellation(isCancelled)
                    require(index < plan.schedule.frameCount &&
                        abs(extractor.sampleTime - (if (plan.layeredVideoProof != null) renderFrameTimeUs(index)
                            else plan.schedule.frame(index).projectTimeUs)) <= 1)
                    index++
                    if (!extractor.advance()) break
                }
                require(index == plan.schedule.frameCount)
                extractor.unselectTrack(track)
            } else {
                require(channels in 1..2 && format.getString(MediaFormat.KEY_MIME) == MimeTypes.AUDIO_AAC &&
                    format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) == channels && format.getInteger(MediaFormat.KEY_SAMPLE_RATE) == 48_000)
                val config = requireNotNull(format.getByteBuffer("csd-0")).duplicate()
                require(config.remaining() >= 2 && (config.get().toInt() and 255) ushr 3 == 2)
                val clock = requireNotNull(audioClock)
                val domain = clock.nativeDomain(format.getLong(MediaFormat.KEY_DURATION))
                selectRenderTrackFromStart(extractor, track)
                var previous = Long.MIN_VALUE
                var first = Long.MIN_VALUE
                var firstNative = Long.MIN_VALUE
                var count = 0
                var packetDelta = 0L
                while (extractor.sampleTrackIndex >= 0) {
                    checkExportCancellation(isCancelled)
                    val nativeTime = extractor.sampleTime
                    val time = clock.projectTimeUs(nativeTime, domain)
                    require(time > previous && time >= -64_000 && time < plan.schedule.durationUs) {
                        "Encoded AAC sample is outside the project clock: first=$first, packet=$count, " +
                            "time=$time, previous=$previous, duration=${plan.schedule.durationUs}."
                    }
                    if (count == 0) {
                        first = time
                        firstNative = nativeTime
                    }
                    // Only the final partial/EOS AAC packet may use the encoder's end timestamp.
                    require(count == 0 || abs(packetDelta) <= 48_000) {
                        "Encoded AAC departed from the 1024-sample packet clock: " +
                            "first=$first, packet=${count - 1}, time=$previous, delta=$packetDelta."
                    }
                    packetDelta = (nativeTime - firstNative) * 48_000 - count * 1_024_000_000L
                    previous = time
                    require(++count <= 472)
                    if (!extractor.advance()) break
                }
                require(abs(packetDelta) <= 1_024_000_000L) {
                    "Final AAC packet timestamp differs from its sample clock by more than one packet."
                }
                require(count > 0 && first <= 21_334 && previous + 21_334 >= plan.schedule.durationUs - 21_334) {
                    "Encoded AAC does not cover the approved project clock: " +
                        "first=$first, last=$previous, count=$count, duration=${plan.schedule.durationUs}."
                }
                extractor.unselectTrack(track)
            }
        }
        require(videoCount == 1)
    } finally { extractor.release() }
}
