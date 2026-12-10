package org.libreframe.app.studio.media.engine

import android.content.Context
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.DefaultGlFrameProcessor
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.libreframe.app.studio.domain.model.ExportSettings
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.port.ExportEngine
import org.libreframe.app.studio.domain.port.ExportError
import org.libreframe.app.studio.domain.port.ExportErrorReport
import org.libreframe.app.studio.domain.port.ExportErrorReporter
import org.libreframe.app.studio.domain.port.ExportProgress
import org.libreframe.app.studio.media.effects.GraphicImages

/**
 * Media3 Transformer export of a [Project] using the same [CompositionBuilder] as the preview (P9).
 *
 * The returned flow is cold: collecting it validates the project, starts one Transformer export into the app cache and
 * emits [ExportProgress.Started], monotone [ExportProgress.Running] values and exactly one of
 * [ExportProgress.Completed] / [ExportProgress.Failed]. Cancelling the collector cancels the Transformer and deletes the
 * partial file, so [ExportProgress.Cancelled] is never delivered by this engine (nobody is left to receive it).
 *
 * Every failure, including the preflight refusals, goes through the [ExportErrorReporter]. Finished files stay in
 * `cacheDir/studio-export/` until the caller deletes them; only abandoned partial files are purged here.
 */
@OptIn(markerClass = [UnstableApi::class, ExperimentalApi::class])
internal class StudioExportEngine(
    context: Context,
    private val reporter: ExportErrorReporter,
) : ExportEngine {
    private val appContext: Context = context.applicationContext

    override fun export(project: Project, settings: ExportSettings): Flow<ExportProgress> =
        callbackFlow<ExportProgress> {
            val run = ExportRun(project, settings, this)
            try {
                run.begin()
                awaitClose()
            } finally {
                run.dispose()
            }
        }.flowOn(Dispatchers.Main)

    private class Prepared(val plan: LayerPlan, val frameRate: Int, val dropToFrameRate: Float?)

    private class Rejected(val error: ExportError) : Exception(error.message)

    private inner class ExportRun(
        private val project: Project,
        private val settings: ExportSettings,
        private val out: ProducerScope<ExportProgress>,
    ) {
        private val main = Handler(Looper.getMainLooper())
        private val startedAtMs = SystemClock.elapsedRealtime()
        private val finished = AtomicBoolean(false)
        private val progress = ProgressHolder()
        private var ownsActive = false
        private var transformer: Transformer? = null
        private var partial: File? = null
        private var target: File? = null
        private var lastFraction = 0f

        private val pollTask = object : Runnable {
            override fun run() {
                if (finished.get()) return
                val running = transformer ?: return
                if (running.getProgress(progress) == Transformer.PROGRESS_STATE_AVAILABLE) {
                    val fraction = (progress.progress / 100f).coerceIn(0f, MAX_RUNNING_FRACTION)
                    if (fraction >= lastFraction + MIN_PROGRESS_STEP) {
                        lastFraction = fraction
                        out.trySend(ExportProgress.Running(fraction))
                    }
                }
                main.postDelayed(this, POLL_INTERVAL_MS)
            }
        }

        private val listener = object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) = complete()

            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                fail(ExportErrorMapper.fromExportException(exportException.errorCode, exportException.errorCodeName, exportException))
            }
        }

        suspend fun begin() {
            out.trySend(ExportProgress.Started)
            if (!ACTIVE.compareAndSet(false, true)) {
                fail(ExportError(ExportErrorKeys.UNKNOWN, "Another export is already running. Wait for it to finish, then try again."))
                return
            }
            ownsActive = true
            val prepared = try {
                withContext(Dispatchers.IO) { prepare() }
            } catch (rejected: Rejected) {
                fail(rejected.error)
                return
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                fail(ExportErrorMapper.fromThrowable(e))
                return
            }
            startTransformer(prepared)
        }

        fun dispose() {
            main.removeCallbacks(pollTask)
            if (finished.compareAndSet(false, true)) {
                // The collector left (or the flow broke) before a terminal item: stop the export and drop its partial file.
                runCatching { transformer?.cancel() }
                partial?.delete()
            }
            if (ownsActive) {
                ownsActive = false
                ACTIVE.set(false)
            }
        }

        /** Runs on a background thread: validation that must not block the main thread. */
        private fun prepare(): Prepared {
            val canvas = Canvas.forProject(project, settings.resolution.shortSide)
            val plan = LayerPlanner.plan(project, canvas, RenderPurpose.EXPORT)
            if (plan.transitionWindows.isNotEmpty() && Build.VERSION.SDK_INT < 28) {
                throw Rejected(ExportError(ExportErrorKeys.UNSUPPORTED, "Transitions require Android 9 (API 28) or later."))
            }
            plan.issues.firstOrNull()?.let { issue ->
                val key = if (issue.kind == IssueKind.MISSING_MEDIA) ExportErrorKeys.IO else ExportErrorKeys.UNSUPPORTED
                throw Rejected(ExportError(key, PlanMessages.exportBlocker(issue), "plan issue ${issue.kind}"))
            }
            if (plan.isEmpty) {
                throw Rejected(ExportError(ExportErrorKeys.UNSUPPORTED, "There's nothing to export yet. Add a clip to the timeline first."))
            }
            val videoClips = plan.videoLanes.flatMap { lane -> lane.items.filterIsInstance<ClipItem>() }
                .filter { it.keepVideo && it.clip.media?.hasVideo == true }
            rejectHdr(videoClips)
            val rates = ExportGuards.frameRatePlan(settings.frameRate, videoClips.mapNotNull { it.clip.media?.frameRate })
            encoderGap(canvas, rates.encoderRate)?.let { message ->
                throw Rejected(ExportError(ExportErrorKeys.UNSUPPORTED, message, "no ${settings.codec.mimeType} encoder for ${canvas.width}x${canvas.height}"))
            }
            return Prepared(plan, rates.encoderRate, rates.outputRate.takeIf { rates.dropsFrames })
        }

        private fun rejectHdr(videoClips: List<ClipItem>) {
            val probed = HashSet<String>()
            for (item in videoClips) {
                val media = item.clip.media ?: continue
                if (!probed.add(media.uri)) continue
                val hdr = try {
                    isHdrOrWideColor(media.uri)
                } catch (e: SecurityException) {
                    throw Rejected(ExportErrorMapper.fromThrowable(e))
                } catch (e: FileNotFoundException) {
                    throw Rejected(ExportErrorMapper.fromThrowable(e))
                }
                if (hdr) {
                    throw Rejected(ExportError(ExportErrorKeys.UNSUPPORTED, ExportGuards.hdrMessage(media.displayName), "HDR or BT.2020 source"))
                }
            }
        }

        /** Probe failures other than a lost grant or a missing file do not reject: Media3 may still read the source. */
        private fun isHdrOrWideColor(uri: String): Boolean {
            val extractor = MediaExtractor()
            return try {
                extractor.setDataSource(appContext, Uri.parse(uri), null)
                (0 until extractor.trackCount).any { index ->
                    val format = extractor.getTrackFormat(index)
                    format.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true &&
                        ExportGuards.isHdrOrWideColor(
                            colorTransfer = format.intOrNull(MediaFormat.KEY_COLOR_TRANSFER),
                            colorStandard = format.intOrNull(MediaFormat.KEY_COLOR_STANDARD),
                        )
                }
            } catch (e: SecurityException) {
                throw e
            } catch (e: FileNotFoundException) {
                throw e
            } catch (e: Exception) {
                false
            } finally {
                extractor.release()
            }
        }

        private fun MediaFormat.intOrNull(key: String): Int? = if (containsKey(key)) getInteger(key) else null

        /** Null when some encoder accepts the size; otherwise the plain-language reason. */
        private fun encoderGap(canvas: Canvas, frameRate: Int): String? {
            val mime = settings.codec.mimeType
            var anyEncoder = false
            for (info in MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos) {
                if (!info.isEncoder || info.supportedTypes.none { it.equals(mime, ignoreCase = true) }) continue
                anyEncoder = true
                val video = runCatching { info.getCapabilitiesForType(mime).videoCapabilities }.getOrNull() ?: continue
                if (video.isSizeSupported(canvas.width, canvas.height)) return null
            }
            return ExportGuards.encoderMessage(settings.codec.label, canvas.width, canvas.height, frameRate, anyEncoder)
        }

        /** Main thread. */
        private fun startTransformer(prepared: Prepared) {
            try {
                val registry = LiveRegistry()
                val composition = CompositionBuilder(
                    prepared.plan,
                    registry::forClip,
                    prepared.dropToFrameRate,
                    GraphicImages(appContext),
                ).build()
                if (composition == null) {
                    fail(ExportError(ExportErrorKeys.UNSUPPORTED, "There's nothing to export yet. Add a clip to the timeline first."))
                    return
                }
                val directory = File(appContext.cacheDir, EXPORT_DIR).also { it.mkdirs() }
                purgeStalePartials(directory)
                val stamp = System.currentTimeMillis()
                val partialFile = File(directory, "export-$stamp$PARTIAL_SUFFIX")
                val targetFile = File(directory, "export-$stamp.mp4")
                partialFile.delete()
                targetFile.delete()
                partial = partialFile
                target = targetFile

                val running = Transformer.Builder(appContext)
                    .apply {
                        if (prepared.plan.transitionWindows.isNotEmpty() && Build.VERSION.SDK_INT >= 28) {
                            setFrameProcessorFactory(DefaultGlFrameProcessor.Factory.Builder(appContext).build())
                            setMuxerFactory(CompositionEndMuxer.Factory(prepared.plan.durationUs))
                        }
                    }
                    .setVideoMimeType(settings.codec.mimeType)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .setEncoderFactory(DefaultEncoderFactory.Builder(appContext).setEnableFallback(false).build())
                    .setMaxDelayBetweenMuxerSamplesMs(MUXER_STALL_MS)
                    .addListener(listener)
                    .build()
                transformer = running
                Log.i(
                    TAG,
                    "export start ${prepared.plan.canvas.width}x${prepared.plan.canvas.height}@${prepared.frameRate} " +
                        "requested=${settings.frameRate} dropTo=${prepared.dropToFrameRate ?: "none"} " +
                        "${settings.codec.mimeType} layers=${prepared.plan.videoLanes.size} audio=${prepared.plan.audioLanes.size} " +
                        "titles=${prepared.plan.textEntries.size} graphics=${prepared.plan.graphicEntries.size}",
                )
                running.start(composition, partialFile.absolutePath)
                out.trySend(ExportProgress.Running(0f))
                main.postDelayed(pollTask, POLL_INTERVAL_MS)
            } catch (e: Exception) {
                fail(ExportErrorMapper.fromThrowable(e))
            }
        }

        private fun complete() {
            if (!finished.compareAndSet(false, true)) return
            main.removeCallbacks(pollTask)
            val from = partial
            val to = target
            if (from == null || to == null || !from.exists() || from.length() == 0L || !from.renameTo(to)) {
                from?.delete()
                finished.set(false)
                fail(ExportError(ExportErrorKeys.IO, "The exported file couldn't be saved. Check that the device has free storage and try again.", "finalize"))
                return
            }
            Log.i(TAG, "export completed in ${SystemClock.elapsedRealtime() - startedAtMs} ms")
            deliver(ExportProgress.Completed(to.absolutePath, to.length()))
        }

        private fun fail(error: ExportError) {
            if (!finished.compareAndSet(false, true)) return
            main.removeCallbacks(pollTask)
            partial?.delete()
            runCatching {
                reporter.report(
                    ExportErrorReport(
                        timestampMs = System.currentTimeMillis(),
                        projectId = project.id,
                        settings = settings,
                        elapsedMs = SystemClock.elapsedRealtime() - startedAtMs,
                        error = error,
                        device = "${Build.MANUFACTURER} ${Build.MODEL} (API ${Build.VERSION.SDK_INT})",
                    ),
                )
            }
            deliver(ExportProgress.Failed(error))
        }

        /** The terminal item must not be dropped when the buffer is full of progress, so it is sent, not offered. */
        private fun deliver(item: ExportProgress) {
            out.launch {
                runCatching { out.send(item) }
                out.close()
            }
        }
    }

    private fun purgeStalePartials(directory: File) {
        directory.listFiles { file -> file.name.endsWith(PARTIAL_SUFFIX) }?.forEach { it.delete() }
    }

    companion object {
        private const val TAG = "StudioExport"
        private const val EXPORT_DIR = "studio-export"
        private const val PARTIAL_SUFFIX = ".partial.mp4"
        private const val POLL_INTERVAL_MS = 250L
        private const val MIN_PROGRESS_STEP = 0.005f
        private const val MAX_RUNNING_FRACTION = 0.99f
        private const val MUXER_STALL_MS = 30_000L

        /** One export at a time per process; a second collector fails fast instead of fighting over the encoder. */
        private val ACTIVE = AtomicBoolean(false)
    }
}
