package org.libreframe.app.studio.media

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.libreframe.app.studio.domain.port.ExportEngine
import org.libreframe.app.studio.domain.port.ExportErrorReporter
import org.libreframe.app.studio.domain.port.GraphicProbe
import org.libreframe.app.studio.domain.port.GraphicProbeResult
import org.libreframe.app.studio.media.effects.GraphicImages
import org.libreframe.app.studio.media.effects.GraphicRejected
import org.libreframe.app.studio.media.engine.StudioExportEngine
import org.libreframe.app.studio.media.engine.StudioExportErrorReporter
import org.libreframe.app.studio.media.engine.StudioPreviewEngine

/**
 * Factory surface of the media module; `:studio` only depends on these entry points.
 * Implementations are owned by the media engineers.
 */
object StudioMedia {
    /** Creates the one preview engine of an editor session. Call on the main thread; the owner calls `release()`. */
    fun createPreviewEngine(context: Context): PreviewEngine = StudioPreviewEngine(context)

    fun createExportEngine(context: Context, reporter: ExportErrorReporter): ExportEngine =
        StudioExportEngine(context, reporter)

    /** Default reporter: logcat plus a bounded local log file under filesDir; never uses the network. */
    fun createExportErrorReporter(context: Context): ExportErrorReporter = StudioExportErrorReporter(context)

    /**
     * Reads a picked image's header (size after EXIF orientation, byte size, name) on the IO dispatcher without decoding
     * its pixels, refusing files over the import limits. Never throws for unreadable files.
     */
    fun createGraphicProbe(context: Context): GraphicProbe {
        val images = GraphicImages(context)
        return GraphicProbe { uri ->
            withContext(Dispatchers.IO) {
                try {
                    val header = images.header(uri)
                    GraphicProbeResult.Ok(header.width, header.height, header.sizeBytes, header.displayName)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: GraphicRejected) {
                    GraphicProbeResult.Failed(e.message.orEmpty())
                } catch (e: Exception) {
                    // Blank: the caller shows its own plain-language "couldn't read" message.
                    GraphicProbeResult.Failed("")
                }
            }
        }
    }
}
