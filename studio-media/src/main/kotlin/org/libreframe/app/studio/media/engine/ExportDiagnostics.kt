package org.libreframe.app.studio.media.engine

import androidx.annotation.OptIn
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.ExportException
import java.io.IOException
import org.libreframe.app.studio.domain.port.ExportError

/*
 * Pure diagnostics helpers shared by the engines and the reporter: error-code mapping, redaction, the bounded
 * JSON-lines format, export guards and user-facing plan messages. Nothing here touches Android or loads Media3 classes
 * (Media3's error codes are compile-time constants), so everything is unit-tested on the JVM.
 */

internal object ExportErrorKeys {
    const val ENCODER_FAILED = "ENCODER_FAILED"
    const val DECODER_FAILED = "DECODER_FAILED"
    const val IO = "IO"
    const val UNSUPPORTED = "UNSUPPORTED"
    const val TIMEOUT = "TIMEOUT"
    const val UNKNOWN = "UNKNOWN"
}

internal object Redactor {
    private const val DEFAULT_MAX = 600

    private val uri = Regex("""\b(?:content|file|http|https)://[^\s,;)"'\]}>]+""")
    private val path = Regex("""(?<![\w:./])/(?:[\w.\-+@]+/)+[\w.\-+@]*""")

    /** Removes URIs and file paths (they can contain names, accounts and locations) and bounds the length. */
    fun redact(text: String, maxLength: Int = DEFAULT_MAX): String {
        val cleaned = path.replace(uri.replace(text, "<uri>"), "<path>")
            .replace('\n', ' ')
            .replace('\r', ' ')
        return if (cleaned.length <= maxLength) cleaned else cleaned.substring(0, maxLength) + "…"
    }
}

@OptIn(markerClass = [UnstableApi::class])
internal object ExportErrorMapper {
    private const val MAX_CAUSES = 6

    fun fromExportException(code: Int, codeName: String, cause: Throwable?): ExportError {
        val technical = technical(codeName, code, cause)
        specialCause(cause)?.let { return it.copy(technical = technical) }
        val (key, message) = when (code) {
            ExportException.ERROR_CODE_DECODER_INIT_FAILED, ExportException.ERROR_CODE_DECODING_FAILED ->
                ExportErrorKeys.DECODER_FAILED to
                    "One of your clips couldn't be decoded. It may be damaged or use a format this device can't play. " +
                    "Try removing that clip and exporting again."
            ExportException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ->
                ExportErrorKeys.UNSUPPORTED to
                    "One of your clips uses a video or audio format this device can't read. " +
                    "Try a different clip, or re-save it as a standard MP4."
            ExportException.ERROR_CODE_ENCODER_INIT_FAILED, ExportException.ERROR_CODE_ENCODING_FAILED ->
                ExportErrorKeys.ENCODER_FAILED to
                    "This device couldn't encode the video. Try a lower resolution or frame rate, or choose H.264."
            ExportException.ERROR_CODE_ENCODING_FORMAT_UNSUPPORTED ->
                ExportErrorKeys.UNSUPPORTED to
                    "This device can't export in that format. Try H.264, or a lower resolution or frame rate."
            ExportException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED ->
                ExportErrorKeys.UNKNOWN to
                    "A video layer or effect couldn't be rendered. Clips in HDR or wide colour aren't supported yet; " +
                    "try removing the clip you added last."
            ExportException.ERROR_CODE_AUDIO_PROCESSING_FAILED ->
                ExportErrorKeys.UNKNOWN to
                    "The audio couldn't be processed. A clip's audio may be damaged; try muting or removing it."
            ExportException.ERROR_CODE_MUXING_TIMEOUT ->
                ExportErrorKeys.TIMEOUT to
                    "The export stalled and was stopped. Try a lower resolution or fewer layers."
            ExportException.ERROR_CODE_MUXING_FAILED, ExportException.ERROR_CODE_MUXING_APPEND ->
                ExportErrorKeys.IO to
                    "The exported file couldn't be written. Check that the device has free storage and try again."
            in 2000..2999 ->
                ExportErrorKeys.IO to
                    "A file couldn't be read or written. A clip may have been moved or deleted, or storage may be full."
            else ->
                ExportErrorKeys.UNKNOWN to "The export failed for an unexpected reason. Try again, or lower the resolution."
        }
        return ExportError(key, message, technical)
    }

    /** For failures that are not Media3 export errors (preflight, setup, unexpected exceptions). */
    fun fromThrowable(error: Throwable): ExportError {
        val technical = Redactor.redact(chainText(error))
        specialCause(error)?.let { return it.copy(technical = technical) }
        return when (error) {
            is SecurityException -> ExportError(
                ExportErrorKeys.IO,
                "Access to a clip was lost. Add the clip again and retry.",
                technical,
            )
            is IOException -> ExportError(
                ExportErrorKeys.IO,
                "A file couldn't be read or written. Check storage space and that your clips still exist.",
                technical,
            )
            else -> ExportError(
                ExportErrorKeys.UNKNOWN,
                "The export couldn't be started. Try again, or lower the resolution.",
                technical,
            )
        }
    }

    /** User-facing text for a preview (playback) error code. */
    fun playbackMessage(code: Int): String = when (code) {
        in 2000..2999 -> "A clip couldn't be read. It may have been moved or deleted, or access to it was lost."
        in 3000..3999 -> "A clip looks damaged or uses a container this device can't open."
        in 4000..4999 -> "This device couldn't decode a clip in the preview. The clip may be damaged or use an unsupported format."
        in 5000..5999 -> "Audio playback failed on this device."
        PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSOR_INIT_FAILED,
        PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED,
        -> "The preview couldn't render a layer or effect. Clips in HDR or wide colour aren't supported yet."
        PlaybackException.ERROR_CODE_TIMEOUT -> "The preview timed out while loading. Edit the project to try again."
        else -> "The preview stopped because of a playback error. Edit the project to try again."
    }

    private fun specialCause(error: Throwable?): ExportError? {
        val chain = causeChain(error)
        if (chain.any { it is OutOfMemoryError }) {
            return ExportError(
                ExportErrorKeys.UNKNOWN,
                "The device ran out of memory. Try a lower resolution or fewer layers.",
            )
        }
        val noSpace = chain.any { t ->
            val m = t.message.orEmpty()
            m.contains("ENOSPC", ignoreCase = true) || m.contains("No space left", ignoreCase = true)
        }
        if (noSpace) {
            return ExportError(
                ExportErrorKeys.IO,
                "There isn't enough free storage to export. Free up some space and try again.",
            )
        }
        return null
    }

    private fun causeChain(error: Throwable?): List<Throwable> {
        val out = ArrayList<Throwable>()
        var t = error
        while (t != null && out.size < MAX_CAUSES && out.none { it === t }) {
            out += t
            t = t.cause
        }
        return out
    }

    private fun chainText(error: Throwable?): String =
        causeChain(error).joinToString(" <- ") { "${it.javaClass.simpleName}: ${it.message.orEmpty()}" }

    private fun technical(name: String, code: Int?, cause: Throwable?): String {
        val head = if (code != null) "$name ($code)" else name
        val chain = chainText(cause)
        return Redactor.redact(if (chain.isEmpty()) head else "$head: $chain")
    }
}

internal object ExportLogFormat {
    const val MAX_BYTES = 64 * 1024

    /**
     * One JSON object on one line. The user-facing message is deliberately not logged (it can name clips); `technical`
     * must already be redacted by the caller.
     */
    fun line(
        timestampMs: Long,
        projectId: String,
        resolution: String,
        frameRate: Int,
        codecMime: String,
        elapsedMs: Long,
        errorCode: String,
        technical: String?,
        device: String,
        sdk: Int,
    ): String = buildString {
        append('{')
        append("\"t\":").append(timestampMs)
        append(",\"project\":").append(jsonString(projectId))
        append(",\"resolution\":").append(jsonString(resolution))
        append(",\"fps\":").append(frameRate)
        append(",\"codec\":").append(jsonString(codecMime))
        append(",\"elapsedMs\":").append(elapsedMs)
        append(",\"code\":").append(jsonString(errorCode))
        append(",\"technical\":").append(if (technical == null) "null" else jsonString(technical))
        append(",\"device\":").append(jsonString(device))
        append(",\"sdk\":").append(sdk)
        append('}')
    }

    /** Appends [line] to [existing] and drops the oldest lines until the UTF-8 size is at most [maxBytes]. */
    fun append(existing: String, line: String, maxBytes: Int = MAX_BYTES): String {
        val lines = ArrayList<String>()
        existing.lineSequence().filterTo(lines) { it.isNotBlank() }
        lines += line
        var total = 0
        var keepFrom = lines.size
        for (i in lines.indices.reversed()) {
            val size = lines[i].toByteArray(Charsets.UTF_8).size + 1
            if (total + size > maxBytes && keepFrom < lines.size) break
            total += size
            keepFrom = i
        }
        return lines.subList(keepFrom, lines.size).joinToString(separator = "\n", postfix = "\n")
    }

    fun jsonString(value: String): String = buildString(value.length + 2) {
        append('"')
        for (ch in value) {
            when {
                ch == '"' -> append("\\\"")
                ch == '\\' -> append("\\\\")
                ch == '\n' -> append("\\n")
                ch == '\r' -> append("\\r")
                ch == '\t' -> append("\\t")
                ch < ' ' || ch == '\u2028' || ch == '\u2029' -> append("\\u").append(String.format("%04x", ch.code))
                else -> append(ch)
            }
        }
        append('"')
    }
}

internal object ExportGuards {
    // android.media.MediaFormat colour constants (kept literal so the JVM tests need no Android classes).
    private const val TRANSFER_ST2084 = 6
    private const val TRANSFER_HLG = 7
    private const val STANDARD_BT2020 = 6

    private const val DEFAULT_SOURCE_FPS = 30f

    /** F71: HDR transfer functions and BT.2020 primaries are rejected instead of silently approximated. */
    fun isHdrOrWideColor(colorTransfer: Int?, colorStandard: Int?): Boolean =
        colorTransfer == TRANSFER_ST2084 || colorTransfer == TRANSFER_HLG || colorStandard == STANDARD_BT2020

    /** What frame dropping can deliver: every [dropFactor]-th source frame, which is [outputRate] frames per second. */
    class FrameRatePlan(val dropFactor: Int, val outputRate: Float) {
        val dropsFrames: Boolean get() = dropFactor > 1

        /** The whole-number rate the encoder has to sustain. */
        val encoderRate: Int get() = kotlin.math.ceil(outputRate.toDouble()).toInt()
    }

    /**
     * Frame dropping only thins the source cadence to every n-th frame; it never resamples or repeats frames. So the
     * output rate is the fastest source rate divided by the n whose interval is nearest the requested one (a tie keeps
     * the higher rate): 30 fps sources can become 30, 15 or 10 fps but never 24. Unknown rates count as 30.
     */
    fun frameRatePlan(requested: Int, sourceRates: List<Float>): FrameRatePlan {
        val fastest = sourceRates.filter { it.isFinite() && it > 0f }.maxOrNull() ?: DEFAULT_SOURCE_FPS
        val factor = if (requested <= 0) 1 else maxOf(1, kotlin.math.ceil(fastest / requested - 0.5f).toInt())
        return FrameRatePlan(factor, fastest / factor)
    }

    fun hdrMessage(label: String): String =
        "The clip \"${label.ifBlank { "video" }}\" is HDR or wide-colour video, which can't be exported yet. " +
            "Remove it or use a standard (SDR) clip."

    fun encoderMessage(codecLabel: String, width: Int, height: Int, frameRate: Int, anyEncoderForCodec: Boolean): String =
        if (!anyEncoderForCodec) {
            "This device can't encode $codecLabel video. Choose H.264 instead."
        } else {
            "This device can't encode $codecLabel at ${width}x$height and $frameRate fps. " +
                "Try a lower resolution or frame rate, or choose H.264."
        }
}

internal object PlanMessages {
    fun notice(notice: PlanNotice): String = when (notice) {
        PlanNotice.OVERLAYS_EXPORT_ONLY -> "Overlay video layers appear in the exported video, not in this preview."
        PlanNotice.BLEND_NOT_PREVIEWED -> "Screen and Multiply blending aren't available yet; those clips are shown with normal blending."
    }

    fun noticeLine(notices: Set<PlanNotice>): String? =
        notices.takeIf { it.isNotEmpty() }?.joinToString(" ") { notice(it) }

    /** Why the export refuses a project the planner had to repair. */
    fun exportBlocker(issue: PlanIssue): String {
        val name = if (issue.label.isBlank()) "A clip" else "The clip \"${issue.label}\""
        return when (issue.kind) {
            IssueKind.INVALID_TRANSITION -> "The transition graph is invalid: ${issue.detail}"
            IssueKind.INVALID_EFFECT -> "$name has an unsupported video effect: ${issue.detail}"
            IssueKind.UNSUPPORTED_BLEND ->
                "$name uses the ${issue.detail} blend mode, which can't be exported yet. Switch it to Normal."
            IssueKind.MISSING_MEDIA -> "$name has no media. Remove it and try again."
            IssueKind.NO_VIDEO_STREAM -> "$name has no video and can't be used on a video layer."
            IssueKind.INVALID_TIMING -> "$name has an invalid start time or duration. Trim it again."
            IssueKind.OVERLAPPING_CLIP -> "$name overlaps another clip on the same track. Move one of them."
        }
    }
}
