package org.libreframe.app

import android.content.Context
import android.net.Uri
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import java.io.IOException
import java.util.concurrent.CancellationException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

internal fun interface CompletedOutputReadback {
    fun read(
        uri: String, expectedBytes: Long?, requireMp4Mime: Boolean, isCancelled: () -> Boolean,
    ): CompletedOutputBytes
}

internal class AndroidCompletedOutputReadback(private val context: Context) : CompletedOutputReadback {
    override fun read(
        uri: String, expectedBytes: Long?, requireMp4Mime: Boolean, isCancelled: () -> Boolean,
    ): CompletedOutputBytes {
        require(Uri.parse(uri).scheme == "content") { "Only the exact completed content URI can be read." }
        val deadline = SystemClock.elapsedRealtime() + SequenceRenderLimits.SESSION_TIMEOUT_MS
        val signal = CancellationSignal()
        val opened = AtomicReference<ParcelFileDescriptor?>()
        val stopped = AtomicReference<Exception?>()
        fun checkReading() {
            stopped.get()?.let { throw it }
            if (isCancelled()) throw CancellationException("Output sharing/readback cancelled; no file was sent.")
            if (SystemClock.elapsedRealtime() >= deadline) {
                throw IOException("Completed-output readback timed out. Check local provider access or export again.")
            }
        }
        val watcher = Executors.newSingleThreadScheduledExecutor { task ->
            Thread(task, "CortoOutputReadbackDeadline").apply { isDaemon = true }
        }
        val watch = watcher.scheduleWithFixedDelay({
            try {
                checkReading()
            } catch (error: Exception) {
                if (stopped.compareAndSet(null, error)) {
                    try { signal.cancel() } finally { opened.get()?.close() }
                }
            }
        }, 0, 50, TimeUnit.MILLISECONDS)
        try {
            checkReading()
            val exact = Uri.parse(uri)
            if (requireMp4Mime) {
                require(context.contentResolver.getType(exact) == CompletedOutputReceipt.MP4_MIME) {
                    "The completed output provider no longer identifies video/mp4. Export a fresh MP4."
                }
            }
            checkReading()
            val descriptor = context.contentResolver.openFileDescriptor(exact, "r", signal)
                ?: throw IOException("Completed output is unreadable. Check access or export a fresh MP4.")
            descriptor.use { output ->
                opened.set(output)
                checkReading()
                val stat = Os.fstat(output.fileDescriptor)
                require(OsConstants.S_ISREG(stat.st_mode) && stat.st_size > 0) {
                    "Completed output must be a readable, bounded, seekable file. Export a fresh MP4."
                }
                val bytes = expectedBytes ?: stat.st_size
                require(bytes > 0 && stat.st_size == bytes) { "Completed output size changed. Export a fresh MP4." }
                return digestCompletedOutput(bytes,
                    { buffer, wanted, offset -> Os.pread(output.fileDescriptor, buffer, 0, wanted, offset) },
                    { Os.fstat(output.fileDescriptor).st_size }, ::checkReading)
            }
        } catch (error: Exception) {
            checkReading()
            if (error is CancellationException) throw error
            throw IOException("Completed output is unavailable: ${error.message}. Check read access or export a fresh MP4.", error)
        } finally {
            opened.set(null)
            watch.cancel(false)
            watcher.shutdownNow()
        }
    }
}
