package org.libreframe.app

import java.util.Collections
import java.util.IdentityHashMap

/** Durable job messages are bounded summaries, never a stack, media buffer or Format.toString dump. */
internal object ExportFailureDiagnostics {
    const val MAX_CHARS = 8_192
    private const val MAX_CAUSES = 32
    private const val MAX_SUPPRESSED = 8
    private const val MESSAGE_CHARS = 384

    fun describe(error: Throwable): String {
        val seen = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())
        val chain = mutableListOf<Throwable>()
        var current: Throwable? = error
        while (current != null && chain.size < MAX_CAUSES && seen.add(current)) {
            chain += current
            current = current.cause
        }
        val rows = mutableListOf<String>()
        rows += "${if (current == null) "ROOT" else "DEEPEST_OBSERVED (cause traversal bounded/cyclic)"}: ${label(chain.last())}"
        // Preserve the outer envelope as well as the root, without letting wrappers crowd out context.
        chain.dropLast(1).take(7).forEachIndexed { index, cause -> rows += "CAUSE[$index]: ${label(cause)}" }
        if (chain.size > 8) rows += "CAUSE wrappers omitted=${chain.size - 8}"
        val suppressed = ArrayDeque<Pair<String, Throwable>>()
        var omittedSuppressed = 0
        chain.forEachIndexed { index, cause ->
            omittedSuppressed += maxOf(0, cause.suppressed.size - MAX_SUPPRESSED)
            cause.suppressed.take(MAX_SUPPRESSED).forEach { suppressed += "SUPPRESSED@$index" to it }
        }
        var count = 0
        while (suppressed.isNotEmpty() && count < MAX_SUPPRESSED) {
            val (relation, cause) = suppressed.removeFirst()
            if (!seen.add(cause)) continue
            rows += "$relation: ${label(cause)}"
            count++
            cause.cause?.let { suppressed += "SUPPRESSED_CAUSE" to it }
            omittedSuppressed += maxOf(0, cause.suppressed.size - MAX_SUPPRESSED)
            cause.suppressed.take(MAX_SUPPRESSED).forEach { suppressed += "SUPPRESSED_CLEANUP" to it }
        }
        if (suppressed.isNotEmpty() || omittedSuppressed > 0) rows += "SUPPRESSED traversal bounded; omittedAtLeast=$omittedSuppressed"
        // A diagnostic is immutable numeric/enum context and gets a reserved place even with many suppressed errors.
        val context = chain.asSequence().flatMap { it.suppressed.take(256).asSequence() }
            .filterIsInstance<SequenceExportContextFailure>().firstOrNull()
        val body = rows.joinToString("\n")
        val details = context?.let { "\nCONTEXT: ${it.message.orEmpty().take(2_048)}" }.orEmpty()
        return body.take(MAX_CHARS - details.length) + details
    }

    private fun label(error: Throwable): String {
        if (error is SequenceExportContextFailure) return "${error.javaClass.simpleName}: context retained below"
        // Exception text may name local documents. Keep the existing destination envelope separate.
        val text = error.message.orEmpty().take(2_048)
            .replace(Regex("(?:content|file|https?)://\\S+"), "[uri]")
            .replace(Regex("(?:[A-Za-z]:\\\\|/)(?:[^\\s,;]+)"), "[path]")
            .replace(Regex("[\\p{Cntrl}]"), " ").take(MESSAGE_CHARS)
        return "${error.javaClass.name.take(160)}: $text"
    }
}

internal class SequenceExportContextFailure(message: String) : RuntimeException(message, null, false, false)

/** One last-known state, two tracks and one writer; deliberately not an event history. */
internal class SequenceExportDiagnostics {
    private data class Track(
        val id: Int, val format: String, var acceptedSamples: Int = 0,
        var lastAcceptedPtsUs: Long? = null, var skippedTailSamples: Int = 0,
    )
    private var stage = "ADMISSION"
    private var muxerOperation = "not-created"
    private var writerOperation = "not-opened"
    private var attemptedTrack: Int? = null
    private var attemptedPtsUs: Long? = null
    private var attemptedSize: Int? = null
    private var attemptedFlags: Int? = null
    private var position: Long? = null
    private var size: Long? = null
    private var writeBytes: Int? = null
    private var video: Track? = null
    private var audio: Track? = null
    private var firstFailure: String? = null
    private var engineErrorCode: Int? = null
    private var attemptedFormat: String? = null

    @Synchronized fun stage(value: String) { stage = value.take(48) }
    @Synchronized fun muxer(value: String) { muxerOperation = value.take(48) }
    @Synchronized fun engineError(code: Int) {
        engineErrorCode = code
        firstFailure = firstFailure?.replace("engineErrorCode=null", "engineErrorCode=$code")
    }
    @Synchronized fun failureSnapshot(): String? = firstFailure
    @Synchronized fun formatAttempt(value: String) { attemptedFormat = value.take(192) }
    @Synchronized fun format(kind: String, id: Int, value: String) {
        val track = Track(id, value.take(192))
        if (kind == "video") video = track else audio = track
    }
    @Synchronized fun sample(trackId: Int, ptsUs: Long, bytes: Int, flags: Int) {
        attemptedTrack = trackId; attemptedPtsUs = ptsUs; attemptedSize = bytes; attemptedFlags = flags
    }
    @Synchronized fun accepted(trackId: Int, ptsUs: Long, bytes: Int) {
        if (bytes <= 0) return
        track(trackId)?.let { it.acceptedSamples++; it.lastAcceptedPtsUs = ptsUs }
    }
    @Synchronized fun skipped(trackId: Int) { track(trackId)?.let { it.skippedTailSamples++ } }
    private fun track(id: Int) = listOfNotNull(video, audio).firstOrNull { it.id == id }
    @Synchronized fun writer(operation: String, position: Long?, size: Long?, bytes: Int? = null) {
        writerOperation = operation.take(48); this.position = position; this.size = size; writeBytes = bytes
    }
    @Synchronized fun snapshot(): String {
        fun Track?.text() = this?.let {
            "id=${it.id} format={${it.format}} accepted=${it.acceptedSamples} " +
                "lastAcceptedPtsUs=${it.lastAcceptedPtsUs} skippedTail=${it.skippedTailSamples}"
        } ?: "unseen"
        return "stage=$stage engineErrorCode=$engineErrorCode muxer=$muxerOperation writer=$writerOperation " +
            "attemptTrack=$attemptedTrack attemptPtsUs=$attemptedPtsUs attemptBytes=$attemptedSize flags=$attemptedFlags " +
            "writerPosition=$position writerSize=$size writerBytes=$writeBytes attemptedFormat={$attemptedFormat} " +
            "video={${video.text()}} audio={${audio.text()}}"
    }
    @Synchronized fun retain(error: Throwable) {
        val captured = firstFailure ?: snapshot().also { firstFailure = it }
        if (error.suppressed.none { it is SequenceExportContextFailure }) {
            error.addSuppressed(SequenceExportContextFailure(captured))
        }
    }
    inline fun <T> guarded(block: () -> T): T = try { block() } catch (error: Throwable) {
        retain(error)
        throw error
    }

    companion object {
        // Native qualification can persist live snapshots independently of the logcat ring buffer.
        // The service admits one job; retain only the last job, including its final failure state.
        private var latest: Pair<String, SequenceExportDiagnostics>? = null
        @Synchronized fun forJob(jobId: String): SequenceExportDiagnostics? = latest?.takeIf { it.first == jobId }?.second
        @Synchronized fun register(jobId: String, diagnostics: SequenceExportDiagnostics) { latest = jobId to diagnostics }
    }
}
