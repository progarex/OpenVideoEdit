package org.libreframe.app.studio.media

import android.content.Context
import org.libreframe.app.studio.domain.port.ExportEngine
import org.libreframe.app.studio.domain.port.ExportErrorReporter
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
}
