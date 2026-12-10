package org.libreframe.app.studio.container

import android.content.Context
import android.os.Build
import android.view.Choreographer
import kotlinx.coroutines.suspendCancellableCoroutine
import org.libreframe.app.studio.data.OutputPublisher
import org.libreframe.app.studio.data.StudioData
import org.libreframe.app.studio.data.ThumbnailProvider
import org.libreframe.app.studio.data.VoiceRecorder
import org.libreframe.app.studio.domain.port.ExportEngine
import org.libreframe.app.studio.domain.port.GraphicProbe
import org.libreframe.app.studio.domain.port.MediaProbe
import org.libreframe.app.studio.domain.port.ProjectLibrary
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

    /** Every Studio project on the device; the first use moves the old single draft into it. */
    val library: ProjectLibrary by lazy { StudioData.createProjectLibrary(appContext) }

    private val mediaProbe: MediaProbe by lazy { StudioData.createMediaProbe(appContext) }
    private val outputPublisher: OutputPublisher by lazy { StudioData.createOutputPublisher(appContext) }
    private val voiceRecorder: VoiceRecorder by lazy { StudioData.createVoiceRecorder(appContext) }
    private val graphicProbe: GraphicProbe by lazy { StudioMedia.createGraphicProbe(appContext) }
    private val exportEngine: ExportEngine by lazy {
        StudioMedia.createExportEngine(appContext, StudioMedia.createExportErrorReporter(appContext))
    }

    /** Services for an editor session on library project [projectId] (a new id starts an empty project). */
    fun editorDependencies(projectId: String): StudioDependencies = StudioDependencies(
        projectStore = library.store(projectId),
        mediaProbe = mediaProbe,
        thumbnails = thumbnails,
        waveforms = waveforms,
        outputPublisher = outputPublisher,
        voiceRecorder = voiceRecorder,
        exportEngine = exportEngine,
        previewEngineFactory = { StudioMedia.createPreviewEngine(appContext) },
        persistReadGrant = { uri -> StudioData.persistReadGrant(appContext, uri) },
        pruneRecordings = { uris -> pruneUnreferencedRecordings(uris) },
        awaitFrame = ::awaitDisplayFrame,
        graphicProbe = graphicProbe,
        transitionPreviewUnavailableReason = if (Build.VERSION.SDK_INT < 28) {
            "Transitions need Android 9 or newer for live preview. Existing transitions can still be removed."
        } else {
            null
        },
    )

    /**
     * Deletes voice takes that neither [alsoReferenced] (the open, possibly unsaved project) nor any stored project
     * uses. When some project can't be read, its references are unknown, so nothing is deleted.
     */
    suspend fun pruneUnreferencedRecordings(alsoReferenced: Set<String> = emptySet()) {
        val stored = library.referencedSources() ?: return
        StudioData.pruneRecordings(appContext, stored + alsoReferenced)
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
