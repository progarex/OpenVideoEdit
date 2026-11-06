package org.libreframe.app.studio.media.engine

import android.content.Context
import android.os.Build
import android.util.AtomicFile
import android.util.Log
import java.io.File
import java.io.IOException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import org.libreframe.app.studio.domain.port.ExportErrorReport
import org.libreframe.app.studio.domain.port.ExportErrorReporter

/**
 * Default [ExportErrorReporter]: one logcat line plus a bounded (about 64 KB) JSON-lines file under filesDir that a
 * user can attach to a bug report. Nothing leaves the device, URIs and paths are redacted, and [report] never throws or
 * blocks: the file is written on a single daemon thread.
 */
internal class StudioExportErrorReporter(
    context: Context,
    private val logFile: File = File(context.applicationContext.filesDir, LOG_PATH),
) : ExportErrorReporter {
    private val executor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "studio-export-log").apply { isDaemon = true }
    }

    override fun report(report: ExportErrorReport) {
        val technical = report.error.technical?.let { Redactor.redact(it) }
        val line = ExportLogFormat.line(
            timestampMs = report.timestampMs,
            projectId = report.projectId,
            resolution = report.settings.resolution.label,
            frameRate = report.settings.frameRate,
            codecMime = report.settings.codec.mimeType,
            elapsedMs = report.elapsedMs,
            errorCode = report.error.code,
            technical = technical,
            device = report.device,
            sdk = Build.VERSION.SDK_INT,
        )
        Log.w(TAG, "export failed: ${report.error.code} ${technical.orEmpty()}")
        try {
            executor.execute { append(line) }
        } catch (_: RejectedExecutionException) {
            // Shut down: dropping the diagnostic line is better than failing the caller.
        }
    }

    /** Waits for the queued writes; for tests and diagnostics. */
    fun flush() {
        executor.submit(Runnable { }).get(FLUSH_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    }

    /** The log as written so far (call [flush] first); empty when nothing was reported. */
    fun readAll(): String = try {
        if (logFile.exists()) String(AtomicFile(logFile).readFully(), Charsets.UTF_8) else ""
    } catch (e: IOException) {
        Log.w(TAG, "could not read the export error log", e)
        ""
    }

    private fun append(line: String) {
        try {
            logFile.parentFile?.mkdirs()
            val atomic = AtomicFile(logFile)
            val existing = if (logFile.exists()) String(atomic.readFully(), Charsets.UTF_8) else ""
            val updated = ExportLogFormat.append(existing, line)
            val stream = atomic.startWrite()
            try {
                stream.write(updated.toByteArray(Charsets.UTF_8))
                atomic.finishWrite(stream)
            } catch (e: IOException) {
                atomic.failWrite(stream)
                throw e
            }
        } catch (e: Exception) {
            Log.w(TAG, "could not write the export error log", e)
        }
    }

    companion object {
        const val LOG_PATH = "studio/export-errors.jsonl"
        private const val TAG = "StudioExport"
        private const val FLUSH_TIMEOUT_SECONDS = 5L
    }
}
