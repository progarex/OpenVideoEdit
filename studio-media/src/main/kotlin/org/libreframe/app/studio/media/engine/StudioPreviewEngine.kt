package org.libreframe.app.studio.media.engine

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.DefaultGlFrameProcessor
import androidx.media3.transformer.CompositionPlayer
import kotlin.math.abs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.libreframe.app.studio.domain.model.LiveClipParams
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.media.PreviewEngine
import org.libreframe.app.studio.media.PreviewStatus
import org.libreframe.app.studio.media.effects.GraphicImages

/**
 * [PreviewEngine] on one stable Media3 [CompositionPlayer], fed by the same [CompositionBuilder] as the export.
 *
 * API 28+ uses Media3's supported seekable frame processor, including decoded two-input transition windows.
 * Projects without transitions retain their existing single-lane plan and explicit overlay-video preview limitation.
 * API 26/27 keeps the legacy single-input pipeline and explicitly refuses transition preview.
 *
 * A CompositionPlayer that reported an error stays failed for good in Media3 1.11.1 (the error is never cleared), so a
 * fatal error is surfaced through [PreviewStatus.error] with [PreviewStatus.fatal] set, and the owner must [release] this
 * engine and create a new one.
 *
 * Rebuilds do not overlap. Setting a composition releases the previous one's decoders, and releasing a player that is
 * still initialising its decoder (slow on software codecs, 4K and HEVC) exceeds ExoPlayer's fixed 500 ms release timeout,
 * which Media3 reports as a fatal ERROR_CODE_TIMEOUT. A project that arrives while a rebuild is in flight therefore
 * waits for it to become ready (several edits in a row coalesce into one rebuild), for at most [REBUILD_PATIENCE_MS].
 *
 * The [player] handed to the UI is a [SurfaceAwarePlayer]: when its SurfaceView is created or resized the paused frame is
 * redrawn (the composition player does not do it), debounced so a burst of callbacks costs one extra seek. The preview UI
 * fixes the buffer size, so in practice that means a new surface (rotation, return from the background).
 *
 * Main thread only.
 */
@OptIn(markerClass = [UnstableApi::class, ExperimentalApi::class])
internal class StudioPreviewEngine(context: Context) : PreviewEngine {
    private val appContext = context.applicationContext
    private val graphicImages = GraphicImages(appContext)
    private val handler = Handler(Looper.getMainLooper())
    private val registry = LiveRegistry()
    private val compositionPlayer: CompositionPlayer =
        CompositionPlayer.Builder(appContext).setLooper(Looper.getMainLooper())
            .apply {
                if (Build.VERSION.SDK_INT >= 28) {
                    setFrameProcessorFactory(DefaultGlFrameProcessor.Factory.Builder(appContext).build())
                }
            }.build()

    private val surfaceAwarePlayer = SurfaceAwarePlayer(compositionPlayer) { scheduleSurfaceRefresh() }

    override val player: Player get() = surfaceAwarePlayer

    private val statusFlow = MutableStateFlow(PreviewStatus())
    override val status: StateFlow<PreviewStatus> = statusFlow.asStateFlow()

    private var released = false
    private var applied = false
    private var pendingProject: Project? = null
    private var appliedPlan: LayerPlan? = null
    private var hasComposition = false
    private var needsPrepare = true
    private var rebuilding = false
    private var rebuildStartedAtMs = 0L
    private var wantPlay = false
    private var pendingSeekUs: Long? = null
    private var nudgePending = false
    private var nudgeAnchorMs: Long? = null
    private var seekScheduled = false
    private var lastSeekAtMs = 0L
    private var fatalError: String? = null
    private var buildError: String? = null
    private var stalled = false
    private val deferredClears = LinkedHashSet<String>()

    private val applyTask = Runnable { applyPending() }
    private val surfaceRefreshTask = Runnable { nudgeFrame() }
    private val seekTask = Runnable {
        seekScheduled = false
        dispatchSeek()
    }
    private val watchdogTask = Runnable {
        if (!rebuilding) return@Runnable
        rebuilding = false
        stalled = true
        Log.w(TAG, "preview did not become ready within ${REBUILD_WATCHDOG_MS} ms")
        flushDeferredClears()
        publish()
    }

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY || playbackState == Player.STATE_ENDED) settled()
            publish()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) = publish()

        override fun onPlayerError(error: PlaybackException) {
            Log.w(TAG, "preview player error ${error.errorCodeName} (${error.errorCode})")
            fatalError = ExportErrorMapper.playbackMessage(error.errorCode)
            settled()
            publish()
        }
    }

    init {
        compositionPlayer.addListener(listener)
    }

    override fun setProject(project: Project) {
        if (released) return
        pendingProject = project
        handler.removeCallbacks(applyTask)
        if (!applied) applyPending() else handler.postDelayed(applyTask, SET_PROJECT_DEBOUNCE_MS)
    }

    override fun setLive(clipId: String, params: LiveClipParams?) {
        if (released) return
        if (params == null) {
            if (pendingProject != null || rebuilding) {
                // A commit is on its way: keep showing the dragged value until the rebuilt composition is ready, so the
                // picture does not flash back to the pre-edit value.
                deferredClears += clipId
                return
            }
            registry.set(clipId, null)
        } else {
            deferredClears -= clipId
            registry.set(clipId, params)
        }
        nudgeFrame()
    }

    override fun play() {
        if (released || fatalError != null) return
        wantPlay = true
        nudgeAnchorMs = null
        if (!hasComposition) return
        if (compositionPlayer.playbackState == Player.STATE_ENDED) {
            pendingSeekUs = 0L
            dispatchSeek()
        }
        compositionPlayer.playWhenReady = true
    }

    override fun pause() {
        if (released) return
        wantPlay = false
        if (hasComposition) compositionPlayer.playWhenReady = false
    }

    override fun seekTo(positionUs: Long) {
        if (released) return
        pendingSeekUs = positionUs.coerceAtLeast(0L)
        scheduleSeek()
    }

    override fun currentPositionUs(): Long {
        pendingSeekUs?.let { return it }
        if (released || !hasComposition) return 0L
        return shownPositionMs() * 1000L
    }

    override fun release() {
        if (released) return
        released = true
        handler.removeCallbacksAndMessages(null)
        surfaceAwarePlayer.stopWatching()
        runCatching { compositionPlayer.removeListener(listener) }
        runCatching { compositionPlayer.release() }
        registry.clear()
        deferredClears.clear()
        statusFlow.value = PreviewStatus()
    }

    private fun applyPending() {
        val project = pendingProject ?: return
        applied = true
        if (released) {
            pendingProject = null
            return
        }
        if (fatalError != null) {
            // The player cannot recover; the owner has to create a new engine.
            pendingProject = null
            publish()
            return
        }
        val plan = LayerPlanner.plan(project, Canvas.forProject(project, PREVIEW_SHORT_SIDE), RenderPurpose.PREVIEW)
        if (plan == appliedPlan && buildError == null && !stalled) {
            // Nothing that is rendered changed (selection, naming, ...): keep the prepared composition.
            pendingProject = null
            flushDeferredClears()
            if (pendingSeekUs != null || nudgePending) scheduleSeek()
            publish()
            return
        }
        if (waitsForRebuild()) return
        pendingProject = null
        val admissionError = plan.issues.firstOrNull {
            it.kind == IssueKind.INVALID_TRANSITION || it.kind == IssueKind.INVALID_EFFECT || plan.transitionWindows.isNotEmpty()
        }?.let(PlanMessages::exportBlocker) ?: if (plan.transitionWindows.isNotEmpty() && Build.VERSION.SDK_INT < 28) {
            "Transition preview requires Android 9 (API 28) or later."
        } else null
        if (admissionError != null) {
            if (hasComposition) compositionPlayer.stop()
            hasComposition = false
            needsPrepare = true
            appliedPlan = null
            buildError = admissionError
            settled()
            publish()
            return
        }
        val composition = try {
            CompositionBuilder(plan, registry::forClip, graphics = graphicImages).build()
        } catch (e: Exception) {
            failBuild(e)
            return
        }
        if (composition == null) {
            showNothing(plan)
            return
        }

        val startMs = (pendingSeekUs?.let { ceilMs(it) } ?: shownPositionMs())
            .coerceIn(0L, maxOf(0L, plan.durationUs / 1000L - 1L))
        pendingSeekUs = null
        nudgePending = false
        nudgeAnchorMs = null
        buildError = null
        stalled = false
        rebuilding = true
        rebuildStartedAtMs = SystemClock.uptimeMillis()
        handler.removeCallbacks(watchdogTask)
        handler.postDelayed(watchdogTask, REBUILD_WATCHDOG_MS)
        try {
            compositionPlayer.setComposition(composition, startMs)
            hasComposition = true
            appliedPlan = plan
            compositionPlayer.playWhenReady = wantPlay
            if (needsPrepare) {
                compositionPlayer.prepare()
                needsPrepare = false
            }
        } catch (e: Exception) {
            failBuild(e)
            return
        }
        publish()
    }

    /**
     * True while the composition set before is still being prepared and the pending project should wait for it. The
     * wait ends when [settled] runs the pending project, or at [REBUILD_PATIENCE_MS] so a rebuild that never gets ready
     * cannot hold the preview back.
     */
    private fun waitsForRebuild(): Boolean {
        if (!rebuilding) return false
        val waitedMs = SystemClock.uptimeMillis() - rebuildStartedAtMs
        if (waitedMs >= REBUILD_PATIENCE_MS) return false
        handler.removeCallbacks(applyTask)
        handler.postDelayed(applyTask, REBUILD_PATIENCE_MS - waitedMs)
        return true
    }

    private fun showNothing(plan: LayerPlan) {
        if (hasComposition) {
            compositionPlayer.playWhenReady = false
            compositionPlayer.stop()
        }
        wantPlay = false
        hasComposition = false
        needsPrepare = true
        appliedPlan = plan
        pendingSeekUs = null
        nudgePending = false
        nudgeAnchorMs = null
        buildError = null
        settled()
        publish()
    }

    private fun failBuild(error: Exception) {
        Log.w(TAG, "preview composition could not be set: ${error.javaClass.simpleName}")
        rebuilding = false
        handler.removeCallbacks(watchdogTask)
        buildError = "The preview couldn't be built for this project. Edit the project to try again."
        flushDeferredClears()
        publish()
    }

    /** The new composition is ready (or failed): release the held live overrides, pick up queued seeks and a project that waited. */
    private fun settled() {
        val wasRebuilding = rebuilding
        rebuilding = false
        stalled = false
        handler.removeCallbacks(watchdogTask)
        flushDeferredClears()
        if (pendingSeekUs != null || nudgePending) scheduleSeek()
        if (wasRebuilding && pendingProject != null) {
            // Posted, not run: this is usually called from a player callback, which must not set a composition itself.
            handler.removeCallbacks(applyTask)
            handler.post(applyTask)
        }
    }

    private fun flushDeferredClears() {
        if (deferredClears.isEmpty()) return
        deferredClears.forEach { registry.set(it, null) }
        deferredClears.clear()
        nudgeFrame()
    }

    /**
     * Re-renders the paused frame so a live edit shows up; playing frames refresh on their own. ExoPlayer ignores a seek
     * to the position it is already at, so [dispatchSeek] moves by 1 ms (see [nudgeTarget]).
     */
    private fun nudgeFrame() {
        if (!hasComposition || needsPrepare || rebuilding || pendingProject != null || fatalError != null) return
        if (compositionPlayer.isPlaying) return
        nudgePending = true
        scheduleSeek()
    }

    /** A resized or re-created surface starts empty: waits for the resize to settle, then redraws the paused frame. */
    private fun scheduleSurfaceRefresh() {
        if (released) return
        handler.removeCallbacks(surfaceRefreshTask)
        handler.postDelayed(surfaceRefreshTask, SURFACE_REFRESH_DEBOUNCE_MS)
    }

    /** Alternates between the paused position and the next millisecond (the previous one at the very end), never drifting. */
    private fun nudgeTarget(positionMs: Long, lastMs: Long): Long {
        val anchor = nudgeAnchorMs?.takeIf { abs(positionMs - it) <= 1L } ?: positionMs
        nudgeAnchorMs = anchor
        return when {
            positionMs != anchor -> anchor
            anchor + 1L <= lastMs -> anchor + 1L
            else -> maxOf(0L, anchor - 1L)
        }
    }

    private fun scheduleSeek() {
        if (seekScheduled || released) return
        seekScheduled = true
        val wait = (lastSeekAtMs + SEEK_MIN_INTERVAL_MS - SystemClock.uptimeMillis()).coerceAtLeast(0L)
        handler.postDelayed(seekTask, wait)
    }

    private fun dispatchSeek() {
        val target = pendingSeekUs
        val nudge = nudgePending
        val plan = appliedPlan
        if (target == null && !nudge) return
        if (released || plan == null || !hasComposition || needsPrepare || fatalError != null) return
        // While a composition is being (re)built the seek stays pending and is applied by settled().
        if (rebuilding || pendingProject != null) return
        pendingSeekUs = null
        nudgePending = false
        lastSeekAtMs = SystemClock.uptimeMillis()
        val lastUs = maxOf(0L, plan.durationUs - 1L)
        val positionMs = currentPlayerPositionMs()
        val targetMs = target?.let { ceilMs(it.coerceIn(0L, lastUs)) }
        val seekMs = if (targetMs == null || (nudge && targetMs == positionMs)) {
            nudgeTarget(positionMs, ceilMs(lastUs))
        } else {
            nudgeAnchorMs = null
            targetMs
        }
        compositionPlayer.seekTo(seekMs)
    }

    private fun currentPlayerPositionMs(): Long =
        if (hasComposition) compositionPlayer.currentPosition.coerceAtLeast(0L) else 0L

    /** The player position without the 1 ms a live-edit nudge moved it by: the position the caller paused at. */
    private fun shownPositionMs(): Long {
        val positionMs = currentPlayerPositionMs()
        return nudgeAnchorMs?.takeIf { abs(positionMs - it) <= 1L } ?: positionMs
    }

    private fun publish() {
        if (released) return
        val state = compositionPlayer.playbackState
        statusFlow.value = PreviewStatus(
            isPlaying = hasComposition && compositionPlayer.isPlaying,
            isReady = hasComposition && fatalError == null && (state == Player.STATE_READY || state == Player.STATE_ENDED),
            ended = hasComposition && fatalError == null && state == Player.STATE_ENDED,
            error = fatalError ?: buildError ?: if (stalled) STALLED_MESSAGE else null,
            notice = appliedPlan?.let { PlanMessages.noticeLine(it.notices) },
            fatal = fatalError != null,
        )
    }

    /** Milliseconds for Media3's seek API, rounded UP so a frame at 33 333 us lands on that frame and not the one before. */
    private fun ceilMs(us: Long): Long = (us + 999L) / 1000L

    private companion object {
        const val TAG = "StudioPreview"
        const val PREVIEW_SHORT_SIDE = 720
        const val SET_PROJECT_DEBOUNCE_MS = 150L
        const val SEEK_MIN_INTERVAL_MS = 80L
        const val SURFACE_REFRESH_DEBOUNCE_MS = 120L
        const val REBUILD_WATCHDOG_MS = 20_000L
        const val REBUILD_PATIENCE_MS = 5_000L
        const val STALLED_MESSAGE = "The preview is taking too long to load. Edit the project to try again."
    }
}
