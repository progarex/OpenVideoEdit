package org.libreframe.app

import java.util.Collections

internal enum class SequenceVideoDiagnosticMode { OFF, TIMESTAMPS, PIXELS }

internal enum class SequenceVideoDiagnosticStage {
    DECODER_CREATED, DECODER_RELEASE, DECODER_RELEASED, INPUT_STREAM, INPUT_ADMISSION,
    FRAME_READY, SURFACE_SAMPLED_PIXELS, PRE_ENCODER_PIXELS, PROBE_ERROR,
}

internal data class SequenceVideoDiagnosticEvent(
    val stage: SequenceVideoDiagnosticStage,
    val timeUs: Long? = null,
    val requestedTimeUs: Long? = null,
    val sourceId: String? = null,
    val stream: Int? = null,
    val source: Int? = null,
    val sourceFrame: Int? = null,
    val flash: Boolean? = null,
    val render: Boolean? = null,
    val pendingFrames: Int? = null,
    val accepted: Boolean? = null,
    val note: String? = null,
)

internal data class SequenceVideoDiagnosticRow(
    val sequence: Long,
    val elapsedNs: Long,
    val threadId: Long,
    val event: SequenceVideoDiagnosticEvent,
)

internal data class SequenceVideoDiagnosticSnapshot(
    val rows: List<SequenceVideoDiagnosticRow>,
    val counts: Map<SequenceVideoDiagnosticStage, Long>,
    val dropped: Map<SequenceVideoDiagnosticStage, Long>,
)

/** Injected only by diagnostics. Separate stage budgets keep admission polling from evicting pixel evidence. */
internal class SequenceVideoDiagnostic(
    val mode: SequenceVideoDiagnosticMode,
    private val rowsPerStage: Int = 512,
    private val nanoTime: () -> Long = System::nanoTime,
) {
    private val startedNs = nanoTime()
    private val rows = mutableListOf<SequenceVideoDiagnosticRow>()
    private val counts = SequenceVideoDiagnosticStage.values().associateWith { 0L }.toMutableMap()
    private var sequence = 0L

    init { require(rowsPerStage in 1..512) }

    @Synchronized
    fun record(event: SequenceVideoDiagnosticEvent) {
        if (mode == SequenceVideoDiagnosticMode.OFF) return
        val count = counts.getValue(event.stage)
        counts[event.stage] = count + 1
        val index = sequence++
        if (count < rowsPerStage) {
            rows += SequenceVideoDiagnosticRow(index, nanoTime() - startedNs, Thread.currentThread().id,
                event.copy(sourceId = event.sourceId?.take(64), note = event.note?.take(512)))
        }
    }

    @Synchronized
    fun snapshot(): SequenceVideoDiagnosticSnapshot = SequenceVideoDiagnosticSnapshot(
        Collections.unmodifiableList(rows.toList()),
        Collections.unmodifiableMap(counts.toMap()),
        Collections.unmodifiableMap(counts.mapValues { (_, count) -> maxOf(0L, count - rowsPerStage) }),
    )
}

internal data class SequenceVideoDiagnosticCase(
    val phase: String,
    val round: Int,
    val rotation: Int,
    val mode: SequenceVideoDiagnosticMode,
)

internal object SequenceVideoDiagnosticProtocol {
    const val ID = "normal-surface-2warmups-2rounds-4angles-3modes-v1"
    const val FRAME_TOLERANCE_US = 1L
    const val AV_TOLERANCE_US = 50_000L
    const val ARTIFACT_BYTES = 64L * 1024 * 1024
    const val FILE_BYTES = 4L * 1024 * 1024

    fun cases(): List<SequenceVideoDiagnosticCase> = buildList {
        add(SequenceVideoDiagnosticCase("warmup", -1, 0, SequenceVideoDiagnosticMode.OFF))
        add(SequenceVideoDiagnosticCase("warmup", -1, 270, SequenceVideoDiagnosticMode.OFF))
        repeat(2) { round ->
            val modes = SequenceVideoDiagnosticMode.values().toList().let { if (round == 0) it else it.reversed() }
            for (rotation in listOf(0, 90, 180, 270)) for (mode in modes) {
                add(SequenceVideoDiagnosticCase("stress", round, rotation, mode))
            }
        }
    }

    fun primaryFrameErrors(frames: List<SequenceVideoDiagnosticEvent>): List<String> = buildList {
        if (frames.size != 51) add("Expected 51 frames; observed ${frames.size}.")
        frames.forEachIndexed { index, event ->
            if (index >= 51) return@forEachIndexed
            val source = if (index in 18..38) 2 else 1
            val frame = when (index) {
                in 0..17 -> 3 + index
                in 18..38 -> 6 + index - 18
                else -> 33 + index - 39
            }
            val flash = if (source == 1) frame in 9..11 || frame in 39..41 else frame in 12..14
            val expectedTimeUs = index * 1_000_000L / 30
            if (event.source != source || event.sourceFrame != frame || event.flash != flash ||
                event.timeUs == null || event.timeUs !in
                (expectedTimeUs - FRAME_TOLERANCE_US)..(expectedTimeUs + FRAME_TOLERANCE_US)) {
                add("Output $index expected $expectedTimeUs:$source:$frame:$flash; observed " +
                    "${event.timeUs}:${event.source}:${event.sourceFrame}:${event.flash}.")
            }
        }
    }.take(8)
}
