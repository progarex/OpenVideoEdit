package org.libreframe.app

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.Collections
import kotlin.math.max

enum class SubtitleFormat { SRT, WEBVTT }

data class SubtitleParsedCue(
    val identifier: String?,
    val text: String,
    val startUs: Long,
    val endUs: Long,
    val line: Int,
)

data class SubtitleDiagnostic(val line: Int, val cueIndex: Int?, val message: String)

data class SubtitleParseResult(
    val cues: List<SubtitleParsedCue>,
    val diagnostics: List<SubtitleDiagnostic>,
) {
    val canImport: Boolean get() = cues.isNotEmpty() && diagnostics.isEmpty()
}

data class SubtitleSerialization(
    val text: String,
    val roundedCueCount: Int,
    val maxRoundingUs: Long,
    val styleLossText: String,
)

/** Bounded plaintext adapters only; importing and saving require separate explicit approvals. */
object SubtitleFormats {
    const val MAX_INPUT_BYTES = 256 * 1024
    const val MAX_LINES = 4352
    const val MAX_DIAGNOSTICS = 64
    const val STYLE_LOSS_TEXT =
        "Sidecar contains text and times only; no caption style or geometry is included. " +
            "Font, color, size, alignment and placement are omitted. Millisecond rounding does not change project cue times."

    private val srtTime = Regex("[0-9]{2,10}:[0-9]{2}:[0-9]{2},[0-9]{3}")
    private val vttTime = Regex("(?:[0-9]{2,10}:)?[0-9]{2}:[0-9]{2}\\.[0-9]{3}")
    private val timingSeparator = Regex("[ \\t]+-->[ \\t]+")
    private val srtIdentifier = Regex("[1-9][0-9]*")
    private val markup = Regex(
        "</?[A-Za-z][^<>]*(?:>|$)|<[!?][^<>]*(?:>|$)|<[0-9]{2}(?::[0-9]{2}){1,2}\\.[0-9]{3}>|" +
            "&(?:#[0-9]+|#[xX][0-9A-Fa-f]+|[A-Za-z][A-Za-z0-9]*);|\\{\\\\[^}]*\\}",
    )

    fun parse(bytes: ByteArray, format: SubtitleFormat): SubtitleParseResult {
        val diagnostics = mutableListOf<SubtitleDiagnostic>()
        val cues = mutableListOf<SubtitleParsedCue>()
        var errorCount = 0
        fun error(line: Int, cue: Int?, message: String) {
            errorCount++
            if (diagnostics.size < MAX_DIAGNOSTICS) diagnostics += SubtitleDiagnostic(line, cue, message)
        }
        fun result() = SubtitleParseResult(
            Collections.unmodifiableList(cues.toList()),
            Collections.unmodifiableList(diagnostics.toList()),
        )
        if (bytes.size > MAX_INPUT_BYTES) {
            error(1, null, "Subtitle file exceeds 256 KiB. No content was shortened.")
            return result()
        }
        val decoded = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF")
        } catch (_: CharacterCodingException) {
            error(1, null, "Subtitle file is not valid UTF-8. Choose UTF-8 with an optional BOM.")
            return result()
        }
        val normalized = decoded.replace("\r\n", "\n")
        val lines = normalized.lineSequence().take(MAX_LINES + 1).toList()
        if (lines.size > MAX_LINES) {
            error(MAX_LINES + 1, null, "Subtitle file exceeds the bounded line count.")
            return result()
        }
        var forbiddenLine = 1
        normalized.forEach {
            if (it == '\u0000' || it == '\r') {
                error(forbiddenLine, null, "NUL and lone carriage returns are unsupported; use LF or CRLF line separators.")
            }
            if (it == '\n') forbiddenLine++
        }
        if (diagnostics.isNotEmpty()) return result()

        var position = 0
        if (format == SubtitleFormat.WEBVTT) {
            if (lines.firstOrNull() != "WEBVTT") {
                error(1, null, "WebVTT requires an exact WEBVTT header; header metadata is unsupported.")
                return result()
            }
            if (lines.size < 2 || lines[1].isNotEmpty()) {
                error(2, null, "A blank line must follow WEBVTT; styles, regions and header metadata are unsupported.")
                return result()
            }
            position = 2
        }
        val identifiers = mutableSetOf<String>()
        var cueIndex = 0
        var textUnits = 0
        var previousEnd: Long? = null
        while (position < lines.size) {
            if (lines[position].isEmpty()) {
                position++
                continue
            }
            val blockStart = position
            while (position < lines.size && lines[position].isNotEmpty()) position++
            cueIndex++
            if (cueIndex > CaptionTrack.MAX_CUES) {
                error(blockStart + 1, cueIndex, "Subtitle file exceeds 32 cues. No cues were silently dropped.")
                break
            }
            val first = lines[blockStart]
            if (format == SubtitleFormat.WEBVTT && (
                first == "STYLE" || first == "REGION" || first == "NOTE" ||
                    first.startsWith("NOTE ") || first.startsWith("NOTE\t")
                )) {
                error(blockStart + 1, cueIndex, "WebVTT STYLE, REGION and NOTE blocks are unsupported.")
                continue
            }
            val diagnosticCount = errorCount
            val hasIdentifier = format == SubtitleFormat.SRT || !first.contains("-->")
            val identifier = if (hasIdentifier) first else null
            val timingLine = blockStart + if (hasIdentifier) 1 else 0
            if (identifier != null) {
                if (format == SubtitleFormat.SRT) {
                    if (!srtIdentifier.matches(identifier) || identifier.toIntOrNull() != cueIndex) {
                        error(blockStart + 1, cueIndex, "SRT identifiers must be positive sequential counters starting at 1.")
                    }
                } else if (identifier.length > CaptionCue.MAX_TEXT_UNITS || identifier.isBlank() ||
                    identifier != identifier.trim() || identifier.any { it < ' ' || it == '\u007f' } ||
                    identifier.contains("-->") || markup.containsMatchIn(identifier)
                ) {
                    error(blockStart + 1, cueIndex, "Malformed WebVTT cue identifier.")
                }
                if (!identifiers.add(identifier)) {
                    error(blockStart + 1, cueIndex, "Duplicate cue identifier; no identifier was normalized.")
                }
            }
            if (timingLine >= position) {
                error(timingLine + 1, cueIndex, "Missing cue timing line.")
                continue
            }
            val timing = parseTiming(lines[timingLine], format)
            if (timing == null) {
                error(timingLine + 1, cueIndex, "Malformed cue times; use nonnegative millisecond timestamps without settings.")
                continue
            }
            val (startUs, endUs) = timing
            if (endUs <= startUs) {
                error(timingLine + 1, cueIndex, "Cue end must be later than its start; no timing was changed.")
            }
            if (previousEnd != null && startUs < previousEnd) {
                error(timingLine + 1, cueIndex, "Cue overlaps or is out of sequence; no timing was reordered.")
            }
            previousEnd = endUs
            val textLine = timingLine + 1
            var cueUnits = max(0, position - textLine - 1)
            for (index in textLine until position) cueUnits += lines[index].length
            if (cueUnits > CaptionCue.MAX_TEXT_UNITS) {
                error(textLine + 1, cueIndex, "Caption exceeds 256 UTF-16 units. Text was not shortened.")
                continue
            }
            if (textUnits + cueUnits > CaptionTrack.MAX_TEXT_UNITS) {
                error(textLine + 1, cueIndex, "Captions exceed 4096 total UTF-16 units. Text was not shortened.")
                continue
            }
            val text = lines.subList(textLine, position).joinToString("\n")
            val textError = textError(text)
            if (textError != null) {
                val badLine = (textLine until position).firstOrNull {
                    markup.containsMatchIn(lines[it])
                } ?: textLine
                error(badLine + 1, cueIndex, textError)
            }
            if (errorCount == diagnosticCount) {
                cues += SubtitleParsedCue(identifier, text, startUs, endUs, blockStart + 1)
                textUnits += text.length
            }
        }
        if (cues.isEmpty() && diagnostics.isEmpty()) {
            error(if (format == SubtitleFormat.WEBVTT) 3 else 1, null, "No caption cues were found. Empty import cannot clear the ledger.")
        }
        return result()
    }

    fun serialize(track: CaptionTrack, format: SubtitleFormat): SubtitleSerialization {
        val output = StringBuilder()
        if (format == SubtitleFormat.WEBVTT) output.append("WEBVTT\n\n")
        var roundedCount = 0
        var maxError = 0L
        var previousEndMs = 0L
        track.cues.forEachIndexed { index, cue ->
            require(cue.text.length <= CaptionCue.MAX_TEXT_UNITS) { "Caption ${index + 1} exceeds the plaintext cue limit." }
            require(textError(cue.text) == null) { "Caption ${index + 1}: ${textError(cue.text)}" }
            val startMs = roundMilliseconds(cue.startUs)
            val endMs = roundMilliseconds(cue.endUs)
            require(endMs > startMs) {
                "Caption ${index + 1} collapses after millisecond rounding. Project timing was not changed."
            }
            require(startMs >= previousEndMs) { "Caption ${index + 1} overlaps after millisecond rounding." }
            require(startMs <= Long.MAX_VALUE / 1000 && endMs <= Long.MAX_VALUE / 1000) {
                "Caption ${index + 1} rounded timestamp exceeds the supported microsecond range."
            }
            previousEndMs = endMs
            if (cue.startUs % 1000 != 0L || cue.endUs % 1000 != 0L) roundedCount++
            maxError = max(maxError, max(roundingError(cue.startUs), roundingError(cue.endUs)))
            if (format == SubtitleFormat.SRT) output.append(index + 1).append('\n')
            output.append(timestamp(startMs, format)).append(" --> ").append(timestamp(endMs, format))
                .append('\n').append(cue.text).append("\n\n")
        }
        return SubtitleSerialization(output.toString(), roundedCount, maxError, STYLE_LOSS_TEXT)
    }

    private fun parseTiming(line: String, format: SubtitleFormat): Pair<Long, Long>? {
        val parts = timingSeparator.split(line, limit = 3)
        if (parts.size != 2) return null
        val start = parseTimestamp(parts[0], format) ?: return null
        val end = parseTimestamp(parts[1], format) ?: return null
        return start to end
    }

    private fun parseTimestamp(value: String, format: SubtitleFormat): Long? {
        if (!(if (format == SubtitleFormat.SRT) srtTime else vttTime).matches(value)) return null
        val fields = value.replace(',', '.').split(':', '.')
        val hours = if (fields.size == 4) fields[0].toLongOrNull() ?: return null else 0L
        val offset = if (fields.size == 4) 1 else 0
        val minutes = fields[offset].toInt()
        val seconds = fields[offset + 1].toInt()
        val millis = fields[offset + 2].toInt()
        if (minutes > 59 || seconds > 59) return null
        return try {
            val totalSeconds = Math.addExact(Math.multiplyExact(hours, 3600), (minutes * 60L) + seconds)
            Math.addExact(Math.multiplyExact(totalSeconds, 1_000_000), millis * 1000L)
        } catch (_: ArithmeticException) {
            null
        }
    }

    private fun textError(text: String): String? = when {
        text.isBlank() -> "A caption needs nonblank user-authored text."
        text.any { it == '\u0000' || it == '\r' } -> "NUL and carriage returns are unsupported in plaintext cue text."
        text.split('\n').any { it.isEmpty() } -> "Empty cue text lines cannot round-trip in the plaintext subset."
        !validUtf16(text) -> "Caption text contains an unmatched UTF-16 surrogate."
        markup.containsMatchIn(text) -> "Caption tags, entities, inline timestamps and style overrides are unsupported; text was not stripped."
        else -> null
    }

    private fun validUtf16(text: String): Boolean {
        var index = 0
        while (index < text.length) {
            val character = text[index++]
            if (Character.isHighSurrogate(character)) {
                if (index >= text.length || !Character.isLowSurrogate(text[index++])) return false
            } else if (Character.isLowSurrogate(character)) return false
        }
        return true
    }

    private fun roundMilliseconds(microseconds: Long): Long {
        require(microseconds >= 0) { "Subtitle timestamps cannot be negative." }
        return microseconds / 1000 + if (microseconds % 1000 >= 500) 1 else 0
    }

    private fun roundingError(microseconds: Long): Long =
        (microseconds % 1000).let { if (it >= 500) 1000 - it else it }

    private fun timestamp(milliseconds: Long, format: SubtitleFormat): String {
        val hours = (milliseconds / 3_600_000).toString().padStart(2, '0')
        val minutes = (milliseconds / 60_000 % 60).toString().padStart(2, '0')
        val seconds = (milliseconds / 1000 % 60).toString().padStart(2, '0')
        val fraction = (milliseconds % 1000).toString().padStart(3, '0')
        return "$hours:$minutes:$seconds${if (format == SubtitleFormat.SRT) ',' else '.'}$fraction"
    }
}
