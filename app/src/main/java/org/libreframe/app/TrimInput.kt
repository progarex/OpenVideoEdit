package org.libreframe.app

internal fun EditProject.withTrimInput(startText: String, endText: String): EditProject {
    val startMs = startText.toLongOrNull() ?: error("Enter a valid trim start in milliseconds.")
    val endMs = endText.toLongOrNull() ?: error("Enter a valid trim end in milliseconds.")
    val startUs = if (startMs == trimStartUs / 1_000L) trimStartUs else Math.multiplyExact(startMs, 1_000L)
    val endUs = if (endMs == trimEndUs / 1_000L) trimEndUs else Math.multiplyExact(endMs, 1_000L)
    require(startUs >= 0 && endUs > startUs && endUs <= sourceDurationUs) {
        "Use 0 <= start < end <= source duration (${sourceDurationUs / 1_000L} ms)."
    }
    return if (startUs == trimStartUs && endUs == trimEndUs) this else withTrim(startUs, endUs)
}
