package org.libreframe.app.studio.media.effects

import android.graphics.Bitmap
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.OverlaySettings
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.GraphicContent
import org.libreframe.app.studio.domain.model.Transform

/**
 * One sticker or picture as a Media3 overlay, drawn like a title: transform, opacity and the in/out animation are
 * recomputed every frame from [LiveParams] or the clip, and the overlay is invisible outside
 * `[startInTimelineUs, endInTimelineUs)` in composition time.
 *
 * The image is decoded on a background thread once playback is within [PRELOAD_US] of the clip and handed to the GL
 * thread when ready (so the texture is uploaded before the clip appears); if the clip is reached first the GL thread
 * waits for it. Well outside the clip the bitmap is dropped again, so a long project never holds every image at once.
 * When [strict] (export) a decode failure fails the frame instead of silently leaving the image out.
 */
@OptIn(markerClass = [UnstableApi::class])
internal class GraphicOverlay(
    private val clip: Clip,
    private val canvasWidthPx: Int,
    private val canvasHeightPx: Int,
    private val live: LiveParams,
    private val loader: GraphicBitmapLoader,
    private val strict: Boolean,
) : BitmapOverlay() {

    private val graphic: GraphicContent? = clip.graphic
    private val clipDurationUs = clip.durationUs
    private val maxSidePx = GraphicLimits.decodeSide(canvasWidthPx, canvasHeightPx)
    private val anim = TitleAnimState()
    private val hiddenSettings = PlacedSettings(OverlayPlacement.HIDDEN)

    private var frameScale = 1f
    private var pending: Future<Bitmap>? = null
    private var decoded: Bitmap? = null
    private var failed = false
    private var retired: Bitmap? = null
    private var placeholder: Bitmap? = null

    private var frameBitmap: Bitmap? = null
    private var frameTransform: Transform = clip.transform
    private var frameLocalUs = 0L

    override fun configure(videoSize: Size) {
        super.configure(videoSize)
        frameScale = if (canvasHeightPx > 0 && videoSize.height > 0) videoSize.height.toFloat() / canvasHeightPx else 1f
    }

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        // The bitmap dropped during the previous frame has been replaced on the GPU by now and is no longer referenced.
        retired?.recycle()
        retired = null

        val localUs = presentationTimeUs - clip.startInTimelineUs
        frameTransform = live.params?.transform ?: clip.transform
        frameLocalUs = localUs
        frameBitmap = null

        val content = graphic
        if (content == null || failed || canvasWidthPx <= 0 || canvasHeightPx <= 0) return placeholderBitmap()

        val nearby = localUs >= -PRELOAD_US && localUs < clipDurationUs + LINGER_US
        if (!nearby) {
            drop()
            return placeholderBitmap()
        }
        val inWindow = localUs >= 0L && localUs < clipDurationUs
        if (decoded == null) {
            val job = pending ?: DECODER.submit<Bitmap> { loader.load(content, maxSidePx) }.also { pending = it }
            if (inWindow || job.isDone) collect(job, presentationTimeUs)
        }
        val bitmap = decoded ?: return placeholderBitmap()
        if (inWindow) frameBitmap = bitmap
        // Also returned (with hidden settings) just before the clip, so the GPU upload happens ahead of time.
        return bitmap
    }

    override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings {
        val bitmap = frameBitmap ?: return hiddenSettings
        val content = graphic ?: return hiddenSettings
        val placement = OverlayPlacement.computeGraphic(
            transform = frameTransform,
            graphic = content,
            localUs = frameLocalUs,
            clipDurationUs = clipDurationUs,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
            frameScale = frameScale,
            bitmapWidthPx = bitmap.width,
            bitmapHeightPx = bitmap.height,
            anim = anim,
        )
        return if (placement.alpha <= 0f) hiddenSettings else PlacedSettings(placement)
    }

    override fun release() {
        super.release()
        pending?.let { job ->
            job.cancel(false)
            // A decode that finished after cancel() lost the race; its bitmap is never handed out.
            if (job.isDone && !job.isCancelled) runCatching { job.get() }.getOrNull()?.recycle()
        }
        pending = null
        decoded?.recycle()
        decoded = null
        retired?.recycle()
        retired = null
        placeholder?.recycle()
        placeholder = null
        frameBitmap = null
    }

    private fun collect(job: Future<Bitmap>, presentationTimeUs: Long) {
        try {
            decoded = job.get(DECODE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            pending = null
        } catch (e: TimeoutException) {
            fail(e, presentationTimeUs)
        } catch (e: ExecutionException) {
            fail(e.cause ?: e, presentationTimeUs)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            fail(e, presentationTimeUs)
        }
    }

    private fun fail(cause: Throwable, presentationTimeUs: Long) {
        pending?.cancel(true)
        pending = null
        failed = true
        Log.w(TAG, "Sticker '${clip.label}' could not be drawn: ${cause.javaClass.simpleName}: ${cause.message}")
        if (strict) throw VideoFrameProcessingException("Couldn't draw the sticker or picture '${clip.label}'.", cause, presentationTimeUs)
    }

    private fun drop() {
        pending?.let { job ->
            job.cancel(false)
            if (job.isDone && !job.isCancelled) runCatching { job.get() }.getOrNull()?.recycle()
        }
        pending = null
        decoded?.let { retired = it }
        decoded = null
    }

    private fun placeholderBitmap(): Bitmap {
        val existing = placeholder
        if (existing != null) return existing
        return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).also { placeholder = it }
    }

    private companion object {
        const val TAG = "CortoGraphic"

        /** Decode starts this long (composition time) before the clip so the image is ready when it appears. */
        const val PRELOAD_US = 1_500_000L

        /** Kept this long after the clip so scrubbing back and forth across its end doesn't decode again. */
        const val LINGER_US = 1_000_000L

        const val DECODE_TIMEOUT_MS = 15_000L

        /** One low-priority daemon thread shared by every graphic overlay; decodes are short and run one at a time. */
        val DECODER: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "corto-graphic-decode").apply {
                isDaemon = true
                priority = Thread.NORM_PRIORITY - 1
            }
        }
    }
}
