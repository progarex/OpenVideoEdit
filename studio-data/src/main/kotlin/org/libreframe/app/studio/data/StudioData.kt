package org.libreframe.app.studio.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import org.libreframe.app.studio.domain.port.MediaProbe
import org.libreframe.app.studio.domain.port.ProjectLibrary
import org.libreframe.app.studio.domain.port.ProjectStore
import org.libreframe.app.studio.domain.port.WaveformProvider
import java.io.File

/**
 * Factory surface of the data module; `:studio` only depends on these entry points.
 * Implementations are owned by E-Data. All instances are process-singletons held by the caller (StudioContainer).
 */
object StudioData {
    /**
     * The legacy single editor draft under filesDir/studio/draft (atomic writes). [createProjectLibrary] migrates it
     * into the project library on first listing; new code should open projects through the library instead.
     */
    fun createProjectStore(context: Context): ProjectStore =
        JsonProjectStore(File(context.applicationContext.filesDir, "studio/draft"))

    /**
     * Every project under filesDir/studio/projects, one atomic draft folder per project; moves the legacy single
     * draft in on first use. Hold a single instance per process: it owns the per-project store locks.
     */
    fun createProjectLibrary(context: Context): ProjectLibrary {
        val appContext = context.applicationContext
        return JsonProjectLibrary(
            root = File(appContext.filesDir, "studio/projects"),
            legacyDraftDir = File(appContext.filesDir, "studio/draft"),
        )
    }

    fun createMediaProbe(context: Context): MediaProbe = AndroidMediaProbe(context)

    fun createThumbnailProvider(context: Context): ThumbnailProvider = CachingThumbnailProvider(context)

    fun createWaveformProvider(context: Context): WaveformProvider = DiskWaveformProvider(
        cacheDir = File(context.applicationContext.cacheDir, "studio-waveforms"),
        decoder = AudioPeakDecoder(context),
    )

    fun createOutputPublisher(context: Context): OutputPublisher = MediaStoreOutputPublisher(context)

    /** The recorder also implements [InterruptibleVoiceRecorder]; cast to observe why a take ended early. */
    fun createVoiceRecorder(context: Context): VoiceRecorder {
        val appContext = context.applicationContext
        return MediaRecorderVoiceRecorder(
            directory = RecordingFiles.directory(appContext.filesDir),
            environment = AndroidRecordingEnvironment(appContext),
        )
    }

    /** Takes a persistable read grant when the provider offers one (document/picker URIs). Never throws. */
    fun persistReadGrant(context: Context, uri: String) {
        tryPersistReadGrant(context, uri)
    }

    /**
     * Same as [persistReadGrant] but reports whether the grant was taken. False is normal: Photo Picker and many
     * provider URIs refuse persistable grants and are readable only for the current session.
     */
    fun tryPersistReadGrant(context: Context, uri: String): Boolean = try {
        val parsed = Uri.parse(uri)
        if (parsed == null || !"content".equals(parsed.scheme, ignoreCase = true)) {
            false
        } else {
            context.contentResolver.takePersistableUriPermission(parsed, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            true
        }
    } catch (e: Exception) {
        false
    }

    /**
     * Deletes voice takes under filesDir/studio/recordings that no draft clip references (abandoned or crashed
     * recordings). Takes younger than ten minutes and the take being recorded are kept. Returns how many were deleted.
     * Call it after a draft restore, with every clip URI of the restored project.
     */
    fun pruneRecordings(context: Context, referencedUris: Collection<String>): Int = try {
        RecordingFiles.prune(RecordingFiles.directory(context.applicationContext.filesDir), referencedUris)
    } catch (e: Exception) {
        0
    }
}
