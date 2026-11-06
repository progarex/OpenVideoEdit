package org.libreframe.app.studio.container

import android.content.Context
import android.view.Choreographer
import kotlinx.coroutines.suspendCancellableCoroutine
import org.libreframe.app.studio.data.OutputPublisher
import org.libreframe.app.studio.data.StudioData
import org.libreframe.app.studio.data.ThumbnailProvider
import org.libreframe.app.studio.data.VoiceRecorder
import org.libreframe.app.studio.domain.port.MediaProbe
import org.libreframe.app.studio.domain.port.ProjectStore
import org.libreframe.app.studio.domain.port.WaveformProvider
import org.libreframe.app.studio.media.StudioMedia
import kotlin.coroutines.resume

/**
 * Builds the real ports lazily and keeps them as process singletons, so caches (thumbnails, waveforms) survive
 * ViewModel and Activity re-creation. Obtain it with [get]; nothing here touches the UI.
 */
class StudioContainer(context: Context) {
    private val appContext: Context = context.applicationContext

    val thumbnails: ThumbnailProvider by lazy { StudioData.createThumbnailProvider(appContext) }
    val waveforms: WaveformProvider by lazy { StudioData.createWaveformProvider(appContext) }

    private val projectStore: ProjectStore by lazy { StudioData.createProjectStore(appContext) }
    private val mediaProbe: MediaProbe by lazy { StudioData.createMediaProbe(appContext) }
    private val outputPublisher: OutputPublisher by lazy { StudioData.createOutputPublisher(appContext) }
    private val voiceRecorder: VoiceRecorder by lazy { StudioData.createVoiceRecorder(appContext) }

    val dependencies: StudioDependencies by lazy {
        val reporter = StudioMedia.createExportErrorReporter(appContext)
        StudioDependencies(
            projectStore = projectStore,
            mediaProbe = mediaProbe,
            thumbnails = thumbnails,
            waveforms = waveforms,
            outputPublisher = outputPublisher,
            voiceRecorder = voiceRecorder,
            exportEngine = StudioMedia.createExportEngine(appContext, reporter),
            previewEngineFactory = { StudioMedia.createPreviewEngine(appContext) },
            persistReadGrant = { uri -> StudioData.persistReadGrant(appContext, uri) },
            pruneRecordings = { uris -> StudioData.pruneRecordings(appContext, uris) },
            awaitFrame = ::awaitDisplayFrame,
        )
    }

    companion object {
        @Volatile
        private var instance: StudioContainer? = null

        fun get(context: Context): StudioContainer =
            instance ?: synchronized(this) { instance ?: StudioContainer(context).also { instance = it } }
    }
}

/**
 * `withFrameNanos` needs a MonotonicFrameClock, which a ViewModel scope does not have, so the playhead loop waits on
 * the Choreographer directly. Must be called from a thread that has a Looper (the main thread).
 */
private suspend fun awaitDisplayFrame() = suspendCancellableCoroutine<Unit> { continuation ->
    val choreographer = Choreographer.getInstance()
    val callback = Choreographer.FrameCallback { continuation.resume(Unit) }
    choreographer.postFrameCallback(callback)
    continuation.invokeOnCancellation { choreographer.removeFrameCallback(callback) }
}
