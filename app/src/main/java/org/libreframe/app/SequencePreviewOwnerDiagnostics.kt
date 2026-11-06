package org.libreframe.app

internal enum class SequenceOwnerPhase {
    UNSPECIFIED, CAPTURE, CLOSE_ADMISSION, FLUSH_GRAPH, REQUEST_STOP, QUEUE_STOP_BARRIER,
    WAIT_STOP_BARRIER, RELEASE_PLAYER, CLOSE_READER, ENGINE_CALL, ENGINE_CLOSE, SOURCE_CLOSE,
}

internal data class SequenceOwnerFailureContext(
    val phase: SequenceOwnerPhase,
    val workspaceId: String? = null,
    val playerCreated: Boolean? = null,
    val graphCreated: Boolean? = null,
    val inputRegistered: Boolean? = null,
    val playbackLooperObserved: Boolean? = null,
    val applicationThreadAlive: Boolean? = null,
    val playbackThreadAlive: Boolean? = null,
    val stopAcknowledged: Boolean? = null,
    val releaseAcknowledged: Boolean? = null,
    val cancellationRequested: Boolean? = null,
    val currentThreadInterrupted: Boolean = Thread.currentThread().isInterrupted,
) {
    fun summary(): String = "phase=$phase workspace=${workspaceId?.take(64)} player=$playerCreated graph=$graphCreated " +
        "input=$inputRegistered playbackObserved=$playbackLooperObserved appAlive=$applicationThreadAlive " +
        "playbackAlive=$playbackThreadAlive stopAck=$stopAcknowledged releaseAck=$releaseAcknowledged " +
        "cancelled=$cancellationRequested interrupted=$currentThreadInterrupted"
}

internal data class SequenceFirstPoisonSnapshot(
    val context: SequenceOwnerFailureContext,
    val cause: String,
    val threadName: String,
    val threadId: Long,
    val nanoTime: Long,
    val origin: List<String>,
    val failureStack: List<String>,
)

/** One immutable first failure, never a project title, media buffer, URI, or unbounded Throwable graph. */
internal class SequenceFirstPoisonRecorder {
    private var first: SequenceFirstPoisonSnapshot? = null

    @Synchronized
    fun retain(error: Throwable?, context: SequenceOwnerFailureContext): SequenceFirstPoisonSnapshot? {
        if (first != null) return null
        val cause = error ?: IllegalStateException("Ownership was poisoned without a supplied cause; inspect the retained origin.")
        return SequenceFirstPoisonSnapshot(context.copy(workspaceId = context.workspaceId?.take(64)),
            ExportFailureDiagnostics.describe(cause), Thread.currentThread().name.take(128),
            Thread.currentThread().id, System.nanoTime(),
            java.util.Collections.unmodifiableList(
                Thread.currentThread().stackTrace.drop(2).take(12).map { it.toString().take(256) }),
            java.util.Collections.unmodifiableList(cause.stackTrace.take(16).map { it.toString().take(256) }))
            .also { first = it }
    }

    @Synchronized fun snapshot(): SequenceFirstPoisonSnapshot? = first
}

internal enum class SequencePreviewCancellationBoundary {
    LIVE_PLAYER_BEFORE_GRAPH_DISCOVERY, BEFORE_INPUT_REGISTRATION, SEEK_SUBMITTED, ACTUAL_FRAME,
}

internal data class SequencePreviewBoundaryEvent(
    val boundary: SequencePreviewCancellationBoundary,
    val context: SequenceOwnerFailureContext,
    val actualFrames: Int,
)
