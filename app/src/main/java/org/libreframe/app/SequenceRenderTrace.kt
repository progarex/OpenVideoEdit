package org.libreframe.app

import java.io.Closeable
import java.io.File
import java.nio.file.Files
import java.util.Collections

internal enum class SequenceRenderPhase {
    ADMISSION, SOURCE_COPY, PCM_DECODE, PCM_MIX, ENCODE, OUTPUT_COPY, AUDITION, CLEANUP,
}

internal data class SequenceRenderResourceSnapshot(
    val phase: SequenceRenderPhase,
    val activeResources: Map<String, Int>,
    val peakResources: Map<String, Int>,
    val pcmBytes: Long,
    val peakPcmBytes: Long,
    val maxPcmBlockFrames: Int,
    val sourceSnapshotBytes: Long,
    val peakSourceSnapshotBytes: Long,
    val workspaceBytes: Long,
    val peakWorkspaceBytes: Long,
    val stageBytes: Long,
    val peakStageBytes: Long,
    val destinationBytesWritten: Long,
    val cancelObserved: Boolean,
    val workspacePinned: Boolean,
)

/** Counts acknowledged application ownership, not GC reclamation or opaque codec/driver memory. */
internal class SequenceRenderTrace(
    private val onCheckpoint: ((SequenceRenderResourceSnapshot) -> Unit)? = null,
) {
    private val lock = Any()
    private val active = RESOURCE_KEYS.associateWith { 0 }.toMutableMap()
    private val peaks = active.toMutableMap()
    private var phase = SequenceRenderPhase.ADMISSION
    private var pcm = 0L
    private var peakPcm = 0L
    private var block = 0
    private var snapshots = 0L
    private var peakSnapshots = 0L
    private var workspace = 0L
    private var peakWorkspace = 0L
    private var stage = 0L
    private var peakStage = 0L
    private var destination = 0L
    private var cancelled = false
    private var jobId: String? = null

    fun snapshot(): SequenceRenderResourceSnapshot = synchronized(lock) {
        SequenceRenderResourceSnapshot(phase,
            Collections.unmodifiableMap(active.toMap()), Collections.unmodifiableMap(peaks.toMap()),
            pcm, peakPcm, block, snapshots, peakSnapshots, workspace, peakWorkspace, stage, peakStage,
            destination, cancelled, jobId?.let(SequenceRenderSession::isPinned) == true)
    }

    internal fun checkpoint(value: SequenceRenderPhase) {
        synchronized(lock) { phase = value }
        onCheckpoint?.invoke(snapshot())
    }

    internal fun bind(id: String) {
        requireStableId(id)
        synchronized(lock) {
            check(jobId == null || jobId == id) { "A resource trace belongs to one workspace." }
            jobId = id
        }
    }

    internal fun acquired(key: String) = synchronized(lock) {
        val next = active.getValue(key) + 1
        active[key] = next
        peaks[key] = maxOf(peaks.getValue(key), next)
    }

    internal fun released(key: String) = synchronized(lock) {
        val count = active.getValue(key)
        check(count > 0) { "Resource release has no acknowledged acquisition: $key" }
        active[key] = count - 1
    }

    internal fun pcmAcquired(bytes: Long) = synchronized(lock) {
        require(bytes >= 0)
        pcm += bytes
        peakPcm = maxOf(peakPcm, pcm)
    }

    internal fun pcmReleased(bytes: Long) = synchronized(lock) {
        require(bytes in 0..pcm)
        pcm -= bytes
    }

    internal fun processedBlock(frames: Int) = synchronized(lock) {
        require(frames in 0..SequenceAudioClock.BLOCK_FRAMES)
        block = maxOf(block, frames)
    }

    internal fun wroteDestination(bytes: Int) = synchronized(lock) {
        require(bytes > 0)
        destination += bytes
    }

    internal fun measure(directory: File) {
        val entries = if (renderPathExists(directory)) requireNotNull(directory.listFiles()) {
            "Cannot measure owned render workspace."
        }.toList() else emptyList()
        require(entries.all { it.isFile && it.canonicalFile == it.absoluteFile }) {
            "Cannot measure an unexpected render workspace entry."
        }
        val lengths = entries.associateWith { Files.size(it.toPath()) }
        val sourceBytes = entries.filter { it.name.endsWith(".partial") ||
            it.name.endsWith(".png") || it.name.endsWith(".mp4") && it.name != "encoded.mp4" }.sumOf { lengths.getValue(it) }
        val workspaceBytes = lengths.values.sum()
        val stageBytes = entries.singleOrNull { it.name == "encoded.mp4" }?.let(lengths::getValue) ?: 0L
        synchronized(lock) {
            snapshots = sourceBytes; peakSnapshots = maxOf(peakSnapshots, snapshots)
            workspace = workspaceBytes; peakWorkspace = maxOf(peakWorkspace, workspace)
            stage = stageBytes; peakStage = maxOf(peakStage, stage)
        }
    }

    internal fun cancellation(predicate: () -> Boolean): () -> Boolean = {
        predicate().also { if (it) synchronized(lock) { cancelled = true } }
    }

    companion object {
        private val RESOURCE_KEYS = listOf("session", "originalDescriptor", "pcmDecoder", "pcmExtractor",
            "engineOwner", "auditionTrack", "auditionInput", "workspaceFile", "destinationDescriptor",
            "titleBitmap", "captionBitmap", "titleTexture", "captionTexture")
        private val attachments = mutableMapOf<String, SequenceRenderTrace>()

        fun attach(jobId: String, trace: SequenceRenderTrace): Closeable {
            requireStableId(jobId)
            synchronized(attachments) {
                check(attachments.isEmpty()) { "Only one scoped render trace may be attached." }
                trace.bind(jobId)
                attachments[jobId] = trace
            }
            return Closeable {
                synchronized(attachments) {
                    if (attachments[jobId] === trace) attachments.remove(jobId)
                }
            }
        }

        internal fun forJob(jobId: String): SequenceRenderTrace? =
            synchronized(attachments) { attachments[jobId] }
    }
}

internal inline fun <T : Closeable?, R> T.useSequenceResource(
    trace: SequenceRenderTrace?, key: String, block: (T) -> R,
): R {
    if (this != null) trace?.acquired(key)
    var failure: Throwable? = null
    try {
        return block(this)
    } catch (error: Throwable) {
        failure = error
        throw error
    } finally {
        try {
            this?.close()
            if (this != null) trace?.released(key)
        } catch (error: Throwable) {
            SequenceRenderSession.poison()
            if (failure == null) throw error else failure.addSuppressed(error)
        }
    }
}
