package org.libreframe.app

internal data class ExportPlan(
    val requestedStartUs: Long,
    val requestedEndUs: Long,
    val effectiveStartUs: Long,
    val effectiveEndUs: Long,
    val sourceFingerprint: String,
    val sourceUri: String,
    val outputDurationUs: Long,
    val trackFingerprints: List<String> = emptyList(),
    val formatFingerprints: List<String> = emptyList(),
) {
    val requiresConfirmation: Boolean
        get() = requestedStartUs != effectiveStartUs || requestedEndUs != effectiveEndUs
}

/** Constant-space full-GOP boundary selection; the end is exclusive. */
internal class SyncSampleBounds(private val startUs: Long, private val endUs: Long) {
    private var start: Long? = null
    private var end: Long? = null

    fun acceptSync(timeUs: Long) {
        if (timeUs <= startUs) start = timeUs
        if (timeUs >= endUs && end == null) end = timeUs
    }

    fun finish(validatedEndUs: Long): Pair<Long, Long> {
        require(endUs <= validatedEndUs) { "Requested end exceeds the validated video duration." }
        val first = requireNotNull(start) { "No preceding independently decodable video sync sample." }
        val last = end ?: validatedEndUs
        require(last > first) { "The effective export range is empty." }
        return first to last
    }
}
