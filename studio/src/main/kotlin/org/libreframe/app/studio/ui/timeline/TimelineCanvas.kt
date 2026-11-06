package org.libreframe.app.studio.ui.timeline

import android.graphics.Paint as NativePaint
import android.graphics.Path as NativePath
import android.graphics.Rect as NativeRect
import android.graphics.RectF as NativeRectF
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import org.libreframe.app.studio.domain.edit.TrimEdge
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.StudioLimits
import org.libreframe.app.studio.domain.model.Track
import org.libreframe.app.studio.domain.model.TrackType
import org.libreframe.app.studio.domain.model.isAudible
import org.libreframe.app.studio.domain.port.Waveform
import org.libreframe.app.studio.ui.theme.CortoInk
import org.libreframe.app.studio.ui.theme.CortoInkRaised
import org.libreframe.app.studio.ui.theme.CortoMutedOnInk
import org.libreframe.app.studio.ui.theme.StudioPalette
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Everything one lanes-canvas frame needs; created per draw so no stale gesture or scroll state is captured. */
internal class LaneFrame(
    val env: TimelineEnv,
    val scale: TimeScale,
    val scrollY: Float,
    val viewportHeight: Float,
    val drag: TimelineDrag?,
    val media: TimelineMedia,
) {
    /** Read while the frame is built, inside the draw lambda, so a frame or waveform that lands redraws the lanes. */
    val mediaRevision: Int = media.revision
}

/**
 * Canvas painter for the ruler and the lanes. It owns reusable scratch objects (paths, rects, a line buffer) so a frame
 * allocates next to nothing, and it never keeps a bitmap: frames are peeked from [TimelineMedia] and drawn at once.
 * Only the visible window of each clip is ever walked, so a 60:00 timeline costs the same as a 10 s one.
 */
internal class TimelineDrawer(
    private val measurer: TextMeasurer,
    private val labelStyle: TextStyle,
    private val smallStyle: TextStyle,
    private val rulerStyle: TextStyle,
    private val hintStyle: TextStyle,
    private val lockIcon: Painter,
    private val mutedIcon: Painter,
    private val warningIcon: Painter,
) {
    private val clipPath = NativePath()
    private val srcRect = NativeRect()
    private val dstRect = NativeRectF()
    private val bitmapPaint = NativePaint(NativePaint.FILTER_BITMAP_FLAG)
    private val linePaint = NativePaint(NativePaint.ANTI_ALIAS_FLAG).apply { strokeCap = NativePaint.Cap.BUTT }
    private var lines = FloatArray(LINE_BUFFER_START)

    // Set once per frame: main-track clips starting at or after this time are shifted by rippleDelta while a trim runs.
    private var rippleFromUs = Long.MAX_VALUE
    private var rippleDeltaUs = 0L
    private var spanLeft = 0f
    private var spanRight = 0f

    // ---- ruler -----------------------------------------------------------------------------------------------

    fun drawRuler(scope: DrawScope, scale: TimeScale, dpPerSecond: Float, fps: Int, density: Float) {
        with(scope) {
            val w = size.width
            val h = size.height
            drawRect(RulerBackground)
            drawOutsideScrim(scale, 0f, h)
            val spec = RulerTicks.spec(dpPerSecond, fps)
            val margin = LABEL_MARGIN_DP * density
            var n = 0
            spec.forEachTick(scale.timeAt(-margin), scale.timeAt(w + margin)) { time, major ->
                val x = scale.xOf(time)
                val length = (if (major) TICK_MAJOR_DP else TICK_MINOR_DP) * density
                n = ensureLines(n + 4)
                lines[n++] = x
                lines[n++] = h
                lines[n++] = x
                lines[n++] = h - length
                if (major) {
                    drawText(
                        measurer.measure(spec.label(time), rulerStyle),
                        color = StudioPalette.rulerTick,
                        topLeft = Offset(x + 4f * density, 2f * density),
                    )
                }
            }
            linePaint.color = StudioPalette.rulerTick.toArgb()
            linePaint.strokeWidth = density
            drawContext.canvas.nativeCanvas.drawLines(lines, 0, n, linePaint)
            val xCap = scale.xOf(StudioLimits.MAX_PROJECT_DURATION_US)
            if (xCap in 0f..w) {
                drawLine(StudioPalette.limitWarning, Offset(xCap, 0f), Offset(xCap, h), strokeWidth = 2f * density)
            }
            drawLine(HairLine, Offset(0f, h - 0.5f), Offset(w, h - 0.5f), strokeWidth = 1f)
        }
    }

    // ---- lanes -----------------------------------------------------------------------------------------------

    fun drawLanes(scope: DrawScope, f: LaneFrame) {
        with(scope) {
            val d = f.env.density
            val w = size.width
            val lanes = f.env.lanes
            val project = f.env.project
            val bottom = f.scrollY + f.viewportHeight
            val range = lanes.visibleRange(f.scrollY, bottom)
            for (i in range) {
                val lane = lanes.lanes[i]
                drawRect(
                    color = if (i % 2 == 0) StudioPalette.laneBackground else StudioPalette.laneBackgroundAlt,
                    topLeft = Offset(0f, lane.top),
                    size = Size(w, lane.height),
                )
            }
            drawOutsideScrim(f.scale, f.scrollY, bottom)

            val trim = f.drag as? TimelineDrag.Trim
            val move = f.drag as? TimelineDrag.Move
            rippleFromUs = Long.MAX_VALUE
            rippleDeltaUs = 0L
            if (trim != null && trim.rippleDeltaUs != 0L) {
                project.clip(trim.clipId)?.let {
                    rippleFromUs = it.endInTimelineUs
                    rippleDeltaUs = trim.rippleDeltaUs
                }
            }

            val margin = CLIP_MARGIN_DP * d
            val fromUs = f.scale.timeAt(-margin) - abs(rippleDeltaUs)
            val toUs = f.scale.timeAt(w + margin) + abs(rippleDeltaUs)
            val selectedId = f.env.selection.clipId
            for (i in range) {
                val lane = lanes.lanes[i]
                val track = project.track(lane.trackId) ?: continue
                val index = f.env.clipIndexes[lane.trackId] ?: continue
                index.forEachIn(fromUs, toUs) { clip ->
                    resolveSpan(f, track, clip)
                    val trail = move != null && move.clipId == clip.id
                    drawClip(f, track, lane, clip, spanLeft, spanRight, ghost = false, trail = trail)
                }
            }

            if (project.tracks.all { it.clips.isEmpty() }) drawEmptyHint(f, w, d)

            val selected = selectedId?.let { id -> project.trackOf(id)?.let { it to it.clip(id) } }
            if (selected != null && selected.second != null && move == null) {
                val (track, clip) = selected
                val lane = lanes.lane(track.id)
                if (clip != null && lane != null && lane.bottom >= f.scrollY && lane.top <= bottom) {
                    resolveSpan(f, track, clip)
                    drawSelection(lane, spanLeft, spanRight, d, showHandles = !track.locked)
                }
            }

            if (move != null) drawMoveGhost(f, move)
            val snapUs = trim?.snapUs ?: move?.snapUs
            if (snapUs != null) {
                val x = f.scale.xOf(snapUs)
                drawLine(CortoInk, Offset(x, f.scrollY), Offset(x, bottom), strokeWidth = 4f * d)
                drawLine(StudioPalette.snapGuide, Offset(x, f.scrollY), Offset(x, bottom), strokeWidth = 2f * d)
            }
            if (trim?.limitMessage != null) drawLimitChip(f, trim, d, w)
        }
    }

    private fun resolveSpan(f: LaneFrame, track: Track, clip: Clip) {
        var startUs = clip.startInTimelineUs
        var endUs = clip.endInTimelineUs
        val trim = f.drag as? TimelineDrag.Trim
        if (trim != null && trim.trackId == track.id) {
            if (clip.id == trim.clipId) {
                startUs = trim.startUs
                endUs = trim.endUs
            } else if (clip.startInTimelineUs >= rippleFromUs) {
                startUs += rippleDeltaUs
                endUs += rippleDeltaUs
            }
        }
        spanLeft = f.scale.xOf(startUs)
        spanRight = f.scale.xOf(endUs)
    }

    private fun DrawScope.drawOutsideScrim(scale: TimeScale, top: Float, bottom: Float) {
        val w = size.width
        val x0 = scale.xOf(0L)
        if (x0 > 0f) drawRect(Scrim, Offset(0f, top), Size(min(x0, w), bottom - top))
        val xCap = max(scale.xOf(StudioLimits.MAX_PROJECT_DURATION_US), 0f)
        if (xCap < w) drawRect(Scrim, Offset(xCap, top), Size(w - xCap, bottom - top))
    }

    private fun DrawScope.drawEmptyHint(f: LaneFrame, width: Float, d: Float) {
        val lane = f.env.lanes.lanes.firstOrNull { it.type == TrackType.VIDEO } ?: return
        val layout = measurer.measure(EMPTY_HINT, hintStyle)
        val x = width / 2f + 14f * d
        drawText(layout, color = CortoMutedOnInk, topLeft = Offset(x, lane.top + (lane.height - layout.size.height) / 2f))
    }

    // ---- one clip --------------------------------------------------------------------------------------------

    private fun DrawScope.drawClip(
        f: LaneFrame,
        track: Track,
        lane: LaneBox,
        clip: Clip,
        leftPx: Float,
        rightPx: Float,
        ghost: Boolean,
        trail: Boolean,
    ) {
        val d = f.env.density
        val w = size.width
        val margin = CLIP_MARGIN_DP * d
        val l = max(leftPx, -margin)
        val r = min(rightPx, w + margin)
        if (r - l < 1f) return
        val inset = TimelineDims.CLIP_INSET * d
        val top = lane.top + inset
        val bottom = lane.bottom - inset
        val radius = CLIP_RADIUS_DP * d
        val media = clip.media
        val missing = (clip.sourceUri ?: clip.graphicUri)?.let { it in f.env.missingSources } == true
        var alpha = when {
            track.isVisual && track.hidden -> DIMMED_ALPHA
            track.type == TrackType.AUDIO && !f.env.project.isAudible(track) -> DIMMED_ALPHA
            track.locked -> LOCKED_ALPHA
            else -> 1f
        }
        if (trail) alpha *= TRAIL_ALPHA
        if (ghost) alpha = GHOST_ALPHA

        val nc = drawContext.canvas.nativeCanvas
        nc.save()
        clipPath.rewind()
        clipPath.addRoundRect(l, top, r, bottom, radius, radius, NativePath.Direction.CW)
        nc.clipPath(clipPath)

        drawRect(
            color = if (missing) MissingFill else baseColor(track.type),
            topLeft = Offset(l, top),
            size = Size(r - l, bottom - top),
            alpha = alpha,
        )
        if (!ghost && !missing && media != null) {
            val originPx = f.scale.xOfD(clip.startInTimelineUs)
            val endPx = f.scale.xOfD(clip.endInTimelineUs)
            when {
                track.type != TrackType.AUDIO && media.hasVideo ->
                    drawThumbnails(f, clip, lane, originPx, endPx, max(l, 0f), min(r, w), top, bottom, alpha)

                track.type == TrackType.AUDIO ->
                    f.media.waveform(media.uri)?.let {
                        drawWaveform(f, it, clip, originPx, endPx, max(l, 0f), min(r, w), top, bottom, alpha)
                    }
            }
        }
        nc.restore()

        drawRoundRect(
            color = ClipOutline,
            topLeft = Offset(l, top),
            size = Size(r - l, bottom - top),
            cornerRadius = CornerRadius(radius),
            style = Stroke(width = d),
        )

        if (rightPx - leftPx < MIN_LABEL_WIDTH_DP * d) return
        val labelX = max(l, 0f) + 4f * d
        val maxRight = min(r, w) - 4f * d
        if (maxRight - labelX < 24f * d) return
        var cursorY = top + 3f * d
        val title = TimelineText.clipTitle(clip)
        if (title.isNotEmpty()) {
            cursorY += drawPill(measurer.measure(title, labelStyle), labelX, cursorY, maxRight, d) + 2f * d
        }
        var cursorX = labelX
        val badgeY = bottom - 3f * d - BADGE_DP * d
        if (!TimelineText.isNormalSpeed(clip.speed) && badgeY >= cursorY - d) {
            val pill = measurer.measure(TimelineText.speedLabel(clip.speed), smallStyle)
            cursorX += drawPill(pill, cursorX, badgeY, maxRight, d, pillWidthOut = true) + 3f * d
        }
        if ((clip.muted || (track.type == TrackType.AUDIO && track.muted)) && cursorX + BADGE_DP * d <= maxRight) {
            drawBadge(mutedIcon, cursorX, badgeY, d, StudioPalette.onClip)
        }
        if (track.locked && min(r, w) - 4f * d - BADGE_DP * d > labelX) {
            drawBadge(lockIcon, min(r, w) - 4f * d - BADGE_DP * d, top + 3f * d, d, StudioPalette.onClip)
        }
        if (missing) {
            val size = BADGE_DP * d * 1.4f
            val x = ((max(l, 0f) + min(r, w)) / 2f - size / 2f).coerceAtLeast(labelX)
            drawBadge(warningIcon, x, lane.top + (lane.height - size) / 2f, d, StudioPalette.limitWarning, size)
        }
    }

    private fun baseColor(type: TrackType): Color = when (type) {
        TrackType.VIDEO -> StudioPalette.mainClip
        TrackType.OVERLAY_VIDEO -> StudioPalette.overlayClip
        TrackType.TEXT -> StudioPalette.textClip
        TrackType.GRAPHIC -> StudioPalette.stickerClip
        TrackType.AUDIO -> StudioPalette.audioClip
    }

    /** An opaque ink pill with [layout] inside it; returns the pill height, or its width when [pillWidthOut]. */
    private fun DrawScope.drawPill(
        layout: TextLayoutResult,
        x: Float,
        y: Float,
        maxRight: Float,
        d: Float,
        pillWidthOut: Boolean = false,
    ): Float {
        val padX = 5f * d
        val padY = 2f * d
        val width = min(layout.size.width + 2f * padX, maxRight - x)
        val height = layout.size.height + 2f * padY
        if (width <= 2f * padX) return if (pillWidthOut) 0f else height
        drawRoundRect(PillColor, Offset(x, y), Size(width, height), CornerRadius(4f * d))
        clipRect(left = x, top = y, right = x + width, bottom = y + height) {
            drawText(layout, color = StudioPalette.onClip, topLeft = Offset(x + padX, y + padY))
        }
        return if (pillWidthOut) width else height
    }

    private fun DrawScope.drawBadge(icon: Painter, x: Float, y: Float, d: Float, tint: Color, sizePx: Float = BADGE_DP * d) {
        drawRoundRect(PillColor, Offset(x - d, y - d), Size(sizePx + 2f * d, sizePx + 2f * d), CornerRadius(4f * d))
        translate(x, y) {
            with(icon) { draw(Size(sizePx, sizePx), colorFilter = ColorFilter.tint(tint)) }
        }
    }

    // ---- strips ----------------------------------------------------------------------------------------------

    private fun DrawScope.drawThumbnails(
        f: LaneFrame,
        clip: Clip,
        lane: LaneBox,
        originPx: Double,
        endPx: Double,
        viewLeft: Float,
        viewRight: Float,
        top: Float,
        bottom: Float,
        alpha: Float,
    ) {
        val uri = clip.media?.uri ?: return
        val innerHeight = lane.height - 2f * TimelineDims.CLIP_INSET * f.env.density
        val geometry = ThumbnailTiles.geometry(clip, innerHeight, f.scale.pxPerUs)
        val tileWidth = geometry.tileWidthPx
        val tileAspect = tileWidth / innerHeight
        val nc = drawContext.canvas.nativeCanvas
        bitmapPaint.alpha = (alpha * 255f).roundToInt().coerceIn(0, 255)
        CellGrid.forEachCell(originPx, endPx, viewLeft, viewRight, tileWidth) { index, cellLeft, cellRight ->
            val timeUs = ThumbnailTiles.sourceTimeUs(clip, index, geometry.tileDurationUs)
            val bitmap = f.media.thumbnail(uri, timeUs, geometry.requestHeightPx)
            if (bitmap != null && !bitmap.isRecycled && bitmap.width > 0 && bitmap.height > 0) {
                val bw = bitmap.width
                val bh = bitmap.height
                val cropW: Int
                val cropH: Int
                if (bw.toFloat() / bh > tileAspect) {
                    cropH = bh
                    cropW = (bh * tileAspect).roundToInt().coerceIn(1, bw)
                } else {
                    cropW = bw
                    cropH = (bw / tileAspect).roundToInt().coerceIn(1, bh)
                }
                val x0 = (bw - cropW) / 2
                val y0 = (bh - cropH) / 2
                val visibleW = (cropW * ((cellRight - cellLeft) / tileWidth).coerceIn(0f, 1f)).roundToInt().coerceIn(1, cropW)
                srcRect.set(x0, y0, x0 + visibleW, y0 + cropH)
                dstRect.set(cellLeft, top, cellRight, bottom)
                nc.drawBitmap(bitmap, srcRect, dstRect, bitmapPaint)
            }
        }
    }

    private fun DrawScope.drawWaveform(
        f: LaneFrame,
        waveform: Waveform,
        clip: Clip,
        originPx: Double,
        endPx: Double,
        viewLeft: Float,
        viewRight: Float,
        top: Float,
        bottom: Float,
        alpha: Float,
    ) {
        val d = f.env.density
        val pitch = WaveformBars.PITCH_DP * d
        val barWidth = WaveformBars.BAR_DP * d
        val sourceUsPerPx = clip.speed / f.scale.pxPerUs
        val mid = (top + bottom) / 2f
        val half = (bottom - top) / 2f * WAVEFORM_FILL
        var n = 0
        CellGrid.forEachCell(originPx, endPx, viewLeft, viewRight, pitch) { index, cellLeft, _ ->
            val fromUs = clip.sourceInUs + index * pitch * sourceUsPerPx
            val peak = WaveformBars.peak(waveform, fromUs, fromUs + pitch * sourceUsPerPx)
            val barHalf = WaveformBars.barFraction(peak) * half
            val x = cellLeft + barWidth / 2f
            n = ensureLines(n + 4)
            lines[n++] = x
            lines[n++] = mid - barHalf
            lines[n++] = x
            lines[n++] = mid + barHalf
        }
        linePaint.color = StudioPalette.onClip.copy(alpha = WAVEFORM_ALPHA * alpha).toArgb()
        linePaint.strokeWidth = barWidth
        drawContext.canvas.nativeCanvas.drawLines(lines, 0, n, linePaint)
    }

    // ---- selection, drag feedback ----------------------------------------------------------------------------

    private fun DrawScope.drawSelection(lane: LaneBox, left: Float, right: Float, d: Float, showHandles: Boolean) {
        val margin = CLIP_MARGIN_DP * d
        val l = max(left, -margin)
        val r = min(right, size.width + margin)
        if (r - l < 1f) return
        val inset = TimelineDims.CLIP_INSET * d
        val top = lane.top + inset
        val bottom = lane.bottom - inset
        drawRoundRect(
            color = StudioPalette.selection,
            topLeft = Offset(l, top),
            size = Size(r - l, bottom - top),
            cornerRadius = CornerRadius(CLIP_RADIUS_DP * d),
            style = Stroke(width = 2f * d),
        )
        if (!showHandles) return
        val handleWidth = min(TimelineDims.HANDLE_VISUAL * d, (right - left) / 2f)
        if (handleWidth < 2f * d) return
        if (left >= -handleWidth && left <= size.width + handleWidth) drawHandle(left, top, bottom, handleWidth, d, start = true)
        if (right >= -handleWidth && right <= size.width + handleWidth) drawHandle(right, top, bottom, handleWidth, d, start = false)
    }

    private fun DrawScope.drawHandle(edgeX: Float, top: Float, bottom: Float, width: Float, d: Float, start: Boolean) {
        val left = if (start) edgeX else edgeX - width
        drawRoundRect(StudioPalette.selection, Offset(left, top), Size(width, bottom - top), CornerRadius(3f * d))
        val centreX = left + width / 2f
        val gripHalf = min((bottom - top) * 0.25f, 10f * d)
        val mid = (top + bottom) / 2f
        for (dx in GRIP_OFFSETS_DP) {
            drawLine(
                color = StudioPalette.selectionEdge,
                start = Offset(centreX + dx * d, mid - gripHalf),
                end = Offset(centreX + dx * d, mid + gripHalf),
                strokeWidth = 1.5f * d,
            )
        }
    }

    private fun DrawScope.drawMoveGhost(f: LaneFrame, move: TimelineDrag.Move) {
        val project = f.env.project
        val track = project.track(move.fromTrackId) ?: return
        val clip = track.clip(move.clipId) ?: return
        val lane = f.env.lanes.lane(move.targetTrackId) ?: return
        val d = f.env.density
        val left = f.scale.xOf(move.ghostStartUs)
        val right = f.scale.xOf(move.ghostStartUs + move.durationUs)
        drawClip(f, track, lane, clip, left, right, ghost = true, trail = false)
        drawSelection(lane, left, right, d, showHandles = false)
        val insertionUs = move.insertionUs
        if (insertionUs != null) {
            val x = f.scale.xOf(insertionUs)
            drawLine(CortoInk, Offset(x, lane.top), Offset(x, lane.bottom), strokeWidth = 5f * d)
            drawLine(StudioPalette.snapGuide, Offset(x, lane.top), Offset(x, lane.bottom), strokeWidth = 3f * d)
        }
    }

    private fun DrawScope.drawLimitChip(f: LaneFrame, trim: TimelineDrag.Trim, d: Float, width: Float) {
        val message = trim.limitMessage ?: return
        val lane = f.env.lanes.lane(trim.trackId) ?: return
        val layout = measurer.measure(message, smallStyle)
        val chipW = layout.size.width + 16f * d
        val chipH = layout.size.height + 8f * d
        val edgeX = f.scale.xOf(if (trim.edge == TrimEdge.START) trim.startUs else trim.endUs)
        val desired = if (trim.edge == TrimEdge.START) edgeX + 8f * d else edgeX - 8f * d - chipW
        val x = desired.coerceIn(4f * d, max(4f * d, width - chipW - 4f * d))
        val y = lane.top + (lane.height - chipH) / 2f
        drawRoundRect(CortoInk, Offset(x, y), Size(chipW, chipH), CornerRadius(chipH / 2f))
        drawRoundRect(
            StudioPalette.limitWarning,
            Offset(x, y),
            Size(chipW, chipH),
            CornerRadius(chipH / 2f),
            style = Stroke(width = 1.5f * d),
        )
        drawText(layout, color = StudioPalette.limitWarning, topLeft = Offset(x + 8f * d, y + 4f * d))
    }

    private fun ensureLines(needed: Int): Int {
        if (needed > lines.size) lines = lines.copyOf(max(needed, lines.size * 2))
        return needed - 4
    }

    private companion object {
        const val LINE_BUFFER_START = 2048
        const val CLIP_RADIUS_DP = 6f
        const val CLIP_MARGIN_DP = 24f
        const val LABEL_MARGIN_DP = 48f
        const val TICK_MAJOR_DP = 12f
        const val TICK_MINOR_DP = 6f
        const val BADGE_DP = 14f
        const val MIN_LABEL_WIDTH_DP = 40f
        const val DIMMED_ALPHA = 0.45f
        const val LOCKED_ALPHA = 0.7f
        const val TRAIL_ALPHA = 0.35f
        const val GHOST_ALPHA = 0.85f
        const val WAVEFORM_FILL = 0.9f
        const val WAVEFORM_ALPHA = 0.8f
        const val EMPTY_HINT = "Add a video to start"
        val GRIP_OFFSETS_DP = floatArrayOf(-2f, 2f)
        val RulerBackground = CortoInkRaised
        val Scrim = Color.Black.copy(alpha = 0.38f)
        val HairLine = Color.Black.copy(alpha = 0.4f)
        val ClipOutline = Color.Black.copy(alpha = 0.35f)
        val PillColor = CortoInk.copy(alpha = 0.92f)
        val MissingFill = Color(0xFF4A4560)
    }
}
