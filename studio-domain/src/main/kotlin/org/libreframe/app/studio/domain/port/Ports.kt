package org.libreframe.app.studio.domain.port

import kotlinx.coroutines.flow.Flow
import org.libreframe.app.studio.domain.model.ExportSettings
import org.libreframe.app.studio.domain.model.MediaInfo
import org.libreframe.app.studio.domain.model.Project
import java.util.UUID

/** Identifier source; injected so tests are deterministic. */
interface IdGenerator {
    fun newId(): String
}

class UuidIdGenerator : IdGenerator {
    override fun newId(): String = UUID.randomUUID().toString()
}

sealed interface ProbeResult {
    data class Ok(val info: MediaInfo) : ProbeResult
    data class Failed(val reason: String) : ProbeResult
}

interface MediaProbe {
    /** Reads duration/size/rotation/frame rate/track presence. Must never throw for unreadable media. */
    suspend fun probe(uri: String): ProbeResult

    /** Cheap readability check used when restoring a draft (URI grants can be revoked). */
    suspend fun isReadable(uri: String): Boolean
}

sealed interface ProjectLoadResult {
    data object Empty : ProjectLoadResult
    data class Loaded(val project: Project) : ProjectLoadResult

    /** Corrupt or unparseable draft. [quarantinedAs] is where the bad file was moved (never silently deleted). */
    data class Unreadable(val reason: String, val quarantinedAs: String?) : ProjectLoadResult

    /** Draft written by a newer app version; left untouched. */
    data class NewerSchema(val foundVersion: Int) : ProjectLoadResult
}

/** Durable draft storage. Writes are atomic (a crash leaves the previous draft intact). */
interface ProjectStore {
    suspend fun load(): ProjectLoadResult
    suspend fun save(project: Project)
    suspend fun clear()
}

/**
 * Peak amplitudes (0..1, where 1.0 is digital full scale) for the WHOLE source at [peaksPerSecond] resolution.
 * Absolute, not normalised per file: quiet sources have small peaks, so the UI scales them for display.
 */
class Waveform(val peaksPerSecond: Int, val peaks: FloatArray)

interface WaveformProvider {
    /** Memory/disk-cached waveform if already generated; never blocks on decoding. */
    fun cached(uri: String): Waveform?

    /** Generates in the background (bounded decoding, disk cache) and returns null if the source has no audio. */
    suspend fun load(uri: String, durationUs: Long): Waveform?
}

data class ExportError(
    /** Stable machine key, e.g. ENCODER_FAILED, DECODER_FAILED, IO, UNSUPPORTED, TIMEOUT, UNKNOWN. */
    val code: String,
    /** Plain-language message for the user. */
    val message: String,
    /** Technical detail (exception chain, Media3 error code name) for diagnostics. */
    val technical: String? = null,
)

sealed interface ExportProgress {
    data object Started : ExportProgress
    data class Running(val fraction: Float) : ExportProgress
    data class Completed(val filePath: String, val sizeBytes: Long) : ExportProgress
    data class Failed(val error: ExportError) : ExportProgress
    data object Cancelled : ExportProgress
}

interface ExportEngine {
    /**
     * Cold flow: collecting starts the export, cancelling the collector cancels the export and deletes the partial
     * file. Emits Started, Running*, then exactly one terminal item (Completed/Failed/Cancelled).
     */
    fun export(project: Project, settings: ExportSettings): Flow<ExportProgress>
}

data class ExportErrorReport(
    val timestampMs: Long,
    val projectId: String,
    val settings: ExportSettings,
    val elapsedMs: Long,
    val error: ExportError,
    val device: String,
)

/** Error reporting hook for the export pipeline (logcat + bounded local log by default; no network). */
interface ExportErrorReporter {
    fun report(report: ExportErrorReport)
}
