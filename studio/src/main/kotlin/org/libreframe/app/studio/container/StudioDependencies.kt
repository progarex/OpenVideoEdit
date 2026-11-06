package org.libreframe.app.studio.container

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import org.libreframe.app.studio.data.OutputPublisher
import org.libreframe.app.studio.data.ThumbnailProvider
import org.libreframe.app.studio.data.VoiceRecorder
import org.libreframe.app.studio.domain.port.ExportEngine
import org.libreframe.app.studio.domain.port.IdGenerator
import org.libreframe.app.studio.domain.port.MediaProbe
import org.libreframe.app.studio.domain.port.ProjectStore
import org.libreframe.app.studio.domain.port.UuidIdGenerator
import org.libreframe.app.studio.domain.port.WaveformProvider
import org.libreframe.app.studio.media.PreviewEngine

/**
 * Everything [org.libreframe.app.studio.presentation.EditorViewModel] needs from the outside world, as plain ports and
 * factories so JVM tests can inject fakes. [StudioContainer] builds the real instances.
 */
class StudioDependencies(
    val projectStore: ProjectStore,
    val mediaProbe: MediaProbe,
    val thumbnails: ThumbnailProvider,
    val waveforms: WaveformProvider,
    val outputPublisher: OutputPublisher,
    val voiceRecorder: VoiceRecorder,
    val exportEngine: ExportEngine,
    /** Called once per ViewModel; the ViewModel owns the engine and releases it. */
    val previewEngineFactory: () -> PreviewEngine,
    val ids: IdGenerator = UuidIdGenerator(),
    val clock: () -> Long = System::currentTimeMillis,
    /** Keeps read access to a picked URI across process death when the provider offers a persistable grant. */
    val persistReadGrant: (uri: String) -> Unit = {},
    /** Deletes voice takes no clip references (abandoned recordings); runs once after a draft restore. */
    val pruneRecordings: suspend (referencedUris: Set<String>) -> Unit = {},
    val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    /** Suspends until the next display frame; the playhead loop samples the preview position once per frame. */
    val awaitFrame: suspend () -> Unit = { delay(FALLBACK_FRAME_MS) },
    val autosaveDebounceMs: Long = DEFAULT_AUTOSAVE_DEBOUNCE_MS,
) {
    companion object {
        const val DEFAULT_AUTOSAVE_DEBOUNCE_MS = 3_000L
        private const val FALLBACK_FRAME_MS = 16L
    }
}
