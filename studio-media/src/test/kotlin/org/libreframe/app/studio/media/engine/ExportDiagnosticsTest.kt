package org.libreframe.app.studio.media.engine

import androidx.media3.common.PlaybackException
import androidx.media3.transformer.ExportException
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportDiagnosticsTest {
    private fun map(code: Int, name: String = "NAME", cause: Throwable? = null) =
        ExportErrorMapper.fromExportException(code, name, cause)

    @Test
    fun media3ExportCodesMapToStableKeys() {
        assertEquals("ENCODER_FAILED", map(ExportException.ERROR_CODE_ENCODER_INIT_FAILED).code)
        assertEquals("ENCODER_FAILED", map(ExportException.ERROR_CODE_ENCODING_FAILED).code)
        assertEquals("UNSUPPORTED", map(ExportException.ERROR_CODE_ENCODING_FORMAT_UNSUPPORTED).code)
        assertEquals("DECODER_FAILED", map(ExportException.ERROR_CODE_DECODER_INIT_FAILED).code)
        assertEquals("DECODER_FAILED", map(ExportException.ERROR_CODE_DECODING_FAILED).code)
        assertEquals("UNSUPPORTED", map(ExportException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED).code)
        assertEquals("IO", map(ExportException.ERROR_CODE_IO_FILE_NOT_FOUND).code)
        assertEquals("IO", map(ExportException.ERROR_CODE_IO_NO_PERMISSION).code)
        assertEquals("IO", map(ExportException.ERROR_CODE_MUXING_FAILED).code)
        assertEquals("IO", map(ExportException.ERROR_CODE_MUXING_APPEND).code)
        assertEquals("TIMEOUT", map(ExportException.ERROR_CODE_MUXING_TIMEOUT).code)
        assertEquals("UNKNOWN", map(ExportException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED).code)
        assertEquals("UNKNOWN", map(ExportException.ERROR_CODE_AUDIO_PROCESSING_FAILED).code)
        assertEquals("UNKNOWN", map(ExportException.ERROR_CODE_UNSPECIFIED).code)
        assertEquals("UNKNOWN", map(ExportException.ERROR_CODE_FAILED_RUNTIME_CHECK).code)
        assertEquals("UNKNOWN", map(12345).code)
    }

    @Test
    fun everyMappedErrorHasAPlainLanguageMessageAndTechnicalDetail() {
        val codes = listOf(1000, 1001, 2000, 2005, 3001, 3002, 3003, 4001, 4002, 4003, 5001, 6001, 7001, 7002, 7003)
        for (code in codes) {
            val error = map(code, "CODE_$code")
            assertTrue("message for $code", error.message.length > 20)
            assertFalse(error.message.contains("Exception"))
            assertTrue(error.technical!!.startsWith("CODE_$code ($code)"))
        }
        assertTrue(map(ExportException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED).message.contains("HDR"))
    }

    @Test
    fun outOfMemoryAnywhereInTheCauseChainWins() {
        val error = map(
            ExportException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED,
            cause = RuntimeException("wrapper", IllegalStateException("x", OutOfMemoryError("heap"))),
        )
        assertEquals("UNKNOWN", error.code)
        assertTrue(error.message.contains("memory"))
        assertTrue(error.technical!!.contains("OutOfMemoryError"))
    }

    @Test
    fun noSpaceLeftIsAStorageProblem() {
        val error = map(
            ExportException.ERROR_CODE_MUXING_FAILED,
            cause = IOException("write failed: ENOSPC (No space left on device)"),
        )
        assertEquals("IO", error.code)
        assertTrue(error.message.contains("storage"))
        val decoder = map(ExportException.ERROR_CODE_DECODING_FAILED, cause = IOException("No space left on device"))
        assertEquals("IO", decoder.code)
    }

    @Test
    fun technicalDetailIsRedactedAndBounded() {
        val error = map(
            ExportException.ERROR_CODE_IO_FILE_NOT_FOUND,
            "ERROR_CODE_IO_FILE_NOT_FOUND",
            IOException("open failed: content://com.android.providers.media/external/video/media/42 and /storage/emulated/0/DCIM/a.mp4"),
        )
        val technical = error.technical!!
        assertFalse(technical.contains("content://"))
        assertFalse(technical.contains("/storage/"))
        assertTrue(technical.startsWith("ERROR_CODE_IO_FILE_NOT_FOUND (2005)"))

        val huge = map(1000, cause = RuntimeException("x".repeat(10_000)))
        assertTrue(huge.technical!!.length <= 601)
    }

    @Test
    fun plainThrowablesMapToReasonableKeys() {
        assertEquals("IO", ExportErrorMapper.fromThrowable(SecurityException("denied")).code)
        assertEquals("IO", ExportErrorMapper.fromThrowable(IOException("disk")).code)
        assertEquals("UNKNOWN", ExportErrorMapper.fromThrowable(IllegalStateException("boom")).code)
        assertEquals("UNKNOWN", ExportErrorMapper.fromThrowable(OutOfMemoryError()).code)
        assertTrue(ExportErrorMapper.fromThrowable(IllegalStateException("boom")).technical!!.startsWith("IllegalStateException"))
    }

    @Test
    fun playbackMessagesAreFriendly() {
        assertTrue(ExportErrorMapper.playbackMessage(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND).contains("couldn't be read"))
        assertTrue(ExportErrorMapper.playbackMessage(PlaybackException.ERROR_CODE_DECODING_FAILED).contains("decode"))
        assertTrue(ExportErrorMapper.playbackMessage(PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED).contains("HDR"))
        assertTrue(ExportErrorMapper.playbackMessage(PlaybackException.ERROR_CODE_TIMEOUT).contains("timed out"))
        assertTrue(ExportErrorMapper.playbackMessage(PlaybackException.ERROR_CODE_UNSPECIFIED).contains("playback error"))
        assertTrue(ExportErrorMapper.playbackMessage(PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED).contains("Audio"))
    }

    @Test
    fun redactorStripsUrisAndPaths() {
        val out = Redactor.redact(
            "Failed to open content://media/external/video/media/123, file:///storage/emulated/0/DCIM/x.mp4 and /data/user/0/org.libreframe.app/cache/a.tmp now",
        )
        assertFalse(out.contains("content://"))
        assertFalse(out.contains("file://"))
        assertFalse(out.contains("/storage/"))
        assertFalse(out.contains("/data/user"))
        assertTrue(out.contains("<uri>"))
        assertTrue(out.contains("<path>"))
    }

    @Test
    fun redactorKeepsRatiosAndMimeTypes() {
        val text = "aspect 16/9 with video/avc and application/octet-stream at 30/1"
        assertEquals(text, Redactor.redact(text))
    }

    @Test
    fun redactorFlattensNewlinesAndTruncates() {
        assertEquals("a b c", Redactor.redact("a\nb\r\nc").replace("  ", " "))
        val out = Redactor.redact("y".repeat(5000))
        assertEquals(601, out.length)
        assertTrue(out.endsWith("…"))
        assertEquals("abc", Redactor.redact("abcdef", maxLength = 3).removeSuffix("…"))
    }

    private fun line(project: String = "p1", technical: String? = "X (4001)") = ExportLogFormat.line(
        timestampMs = 1_700_000_000_000L,
        projectId = project,
        resolution = "720p",
        frameRate = 30,
        codecMime = "video/avc",
        elapsedMs = 1234L,
        errorCode = "ENCODER_FAILED",
        technical = technical,
        device = "Google Pixel (API 34)",
        sdk = 34,
    )

    @Test
    fun logLineIsOneCompactJsonObject() {
        assertEquals(
            "{\"t\":1700000000000,\"project\":\"p1\",\"resolution\":\"720p\",\"fps\":30,\"codec\":\"video/avc\"," +
                "\"elapsedMs\":1234,\"code\":\"ENCODER_FAILED\",\"technical\":\"X (4001)\"," +
                "\"device\":\"Google Pixel (API 34)\",\"sdk\":34}",
            line(),
        )
        assertTrue(line(technical = null).contains("\"technical\":null"))
    }

    @Test
    fun logLineEscapesSpecialCharacters() {
        val out = line(project = "a\"b\\c\nd\te\u0001f\u2028g")
        assertFalse(out.contains('\n'))
        assertTrue(out.contains("a\\\"b\\\\c\\nd\\te\\u0001f\\u2028g"))
    }

    @Test
    fun logAppendKeepsTheNewestLinesWithinTheBound() {
        assertEquals("line\n", ExportLogFormat.append("", "line"))
        assertEquals("x\ny\nz\n", ExportLogFormat.append("x\n\n  \ny\n", "z", maxBytes = 100))
        assertEquals("b\nc\n", ExportLogFormat.append("a\nb\n", "c", maxBytes = 4))
        // A single over-long line is still kept so the latest failure is never lost.
        assertEquals("long-line\n", ExportLogFormat.append("a\n", "long-line", maxBytes = 3))

        var log = ""
        repeat(2000) { log = ExportLogFormat.append(log, line(project = "p$it")) }
        assertTrue(log.toByteArray(Charsets.UTF_8).size <= ExportLogFormat.MAX_BYTES)
        assertTrue(log.contains("\"project\":\"p1999\""))
        assertFalse(log.contains("\"project\":\"p0\""))
        assertTrue(log.endsWith("}\n"))
    }

    @Test
    fun hdrPredicateMatchesPqHlgAndBt2020() {
        assertTrue(ExportGuards.isHdrOrWideColor(6, null))
        assertTrue(ExportGuards.isHdrOrWideColor(7, null))
        assertTrue(ExportGuards.isHdrOrWideColor(null, 6))
        assertTrue(ExportGuards.isHdrOrWideColor(3, 6))
        assertFalse(ExportGuards.isHdrOrWideColor(3, 1))
        assertFalse(ExportGuards.isHdrOrWideColor(null, null))
        assertFalse(ExportGuards.isHdrOrWideColor(0, 2))
    }

    @Test
    fun frameRateCanOnlyBeThinnedToEveryNthFrameAndNeverExceedsTheSources() {
        // Never above the fastest source, whatever is requested.
        assertEquals(30, ExportGuards.frameRatePlan(60, listOf(29.97f)).encoderRate)
        assertFalse(ExportGuards.frameRatePlan(60, listOf(29.97f)).dropsFrames)
        assertEquals(60, ExportGuards.frameRatePlan(60, listOf(24f, 59.94f)).encoderRate)
        // Unknown or invalid source rates count as 30.
        assertEquals(30, ExportGuards.frameRatePlan(60, emptyList()).encoderRate)
        assertEquals(30, ExportGuards.frameRatePlan(30, listOf(0f, Float.NaN)).encoderRate)
        // 24 cannot be produced from 30 fps by dropping frames, so the nearest cadence (30) is kept.
        val keepAll = ExportGuards.frameRatePlan(24, listOf(30f))
        assertEquals(1, keepAll.dropFactor)
        assertFalse(keepAll.dropsFrames)
        assertEquals(30, keepAll.encoderRate)
        // Every second frame: 30 -> 15, 60 -> 30.
        val half = ExportGuards.frameRatePlan(15, listOf(30f))
        assertEquals(2, half.dropFactor)
        assertTrue(half.dropsFrames)
        assertEquals(15f, half.outputRate, 0f)
        assertEquals(30, ExportGuards.frameRatePlan(30, listOf(60f)).encoderRate)
        // A tie between two cadences keeps the higher rate: 60 -> 24 is 30 (not 20), 30 -> 20 is 30 (not 15).
        assertEquals(30, ExportGuards.frameRatePlan(24, listOf(60f)).encoderRate)
        assertEquals(30, ExportGuards.frameRatePlan(20, listOf(30f)).encoderRate)
        assertEquals(20, ExportGuards.frameRatePlan(19, listOf(60f)).encoderRate)
        // NTSC rates round up for the encoder but are thinned from the exact source rate.
        val ntsc = ExportGuards.frameRatePlan(15, listOf(29.97f))
        assertEquals(2, ntsc.dropFactor)
        assertEquals(15, ntsc.encoderRate)
        assertEquals(29.97f / 2, ntsc.outputRate, 1e-4f)
        // The fastest source decides: a 60 fps clip next to a 30 fps clip can be thinned to 30.
        assertEquals(2, ExportGuards.frameRatePlan(30, listOf(30f, 60f)).dropFactor)
        // An invalid request keeps every frame instead of dividing by zero or dropping almost everything.
        assertEquals(1, ExportGuards.frameRatePlan(0, listOf(30f)).dropFactor)
        assertEquals(1, ExportGuards.frameRatePlan(-5, listOf(30f)).dropFactor)
    }

    @Test
    fun guardMessagesNameTheProblem() {
        assertTrue(ExportGuards.hdrMessage("Beach").contains("\"Beach\""))
        assertTrue(ExportGuards.hdrMessage("").contains("\"video\""))
        assertTrue(ExportGuards.encoderMessage("H.265", 3840, 2160, 60, anyEncoderForCodec = false).contains("H.264"))
        assertTrue(ExportGuards.encoderMessage("H.265", 3840, 2160, 60, anyEncoderForCodec = true).contains("3840x2160"))
    }

    @Test
    fun planMessagesDescribeNoticesAndBlockers() {
        assertNull(PlanMessages.noticeLine(emptySet()))
        val both = PlanMessages.noticeLine(setOf(PlanNotice.OVERLAYS_EXPORT_ONLY, PlanNotice.BLEND_NOT_PREVIEWED))!!
        assertTrue(both.contains("exported video"))
        assertTrue(both.contains("Screen and Multiply"))
        val blend = PlanMessages.exportBlocker(PlanIssue(IssueKind.UNSUPPORTED_BLEND, "c1", "Beach", "Screen"))
        assertTrue(blend.contains("\"Beach\"") && blend.contains("Screen"))
        for (kind in IssueKind.entries) {
            assertTrue(PlanMessages.exportBlocker(PlanIssue(kind, "c", "")).startsWith("A clip"))
        }
    }
}
