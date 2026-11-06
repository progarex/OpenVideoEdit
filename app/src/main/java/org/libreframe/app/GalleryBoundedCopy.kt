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
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

internal fun copyCompletedOutputToGallery(
    context: Context, receipt: CompletedOutputReceipt, destination: String, isCancelled: () -> Boolean,
) {
    requireGalleryRowUri(destination)
    require(destination != receipt.uri)
    val deadline = SystemClock.elapsedRealtime() + SequenceRenderLimits.SESSION_TIMEOUT_MS
    val signal = CancellationSignal()
    val opened = CopyOnWriteArrayList<ParcelFileDescriptor>()
    val stopped = AtomicReference<Exception?>()
    fun checkCopy() {
        stopped.get()?.let { throw it }
        if (isCancelled()) throw CancellationException("Gallery copy cancelled.")
        if (SystemClock.elapsedRealtime() >= deadline) throw IOException("Gallery copy timed out.")
    }
    val watcher = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "CortoGalleryCopyDeadline").apply { isDaemon = true }
    }
    val watch = watcher.scheduleWithFixedDelay({
        try {
            checkCopy()
        } catch (error: Exception) {
            if (stopped.compareAndSet(null, error)) {
                try { signal.cancel() } finally { opened.forEach { try { it.close() } catch (_: Exception) { } } }
            }
        }
    }, 0, 50, TimeUnit.MILLISECONDS)
    try {
        checkCopy()
        val resolver = context.contentResolver
        require(resolver.getType(Uri.parse(receipt.uri)) == receipt.mimeType) { "Completed output MIME changed." }
        checkCopy()
        val source = resolver.openFileDescriptor(Uri.parse(receipt.uri), "r", signal)
            ?: throw IOException("Completed output is no longer readable.")
        source.use { input ->
            opened.add(input)
            checkCopy()
            val inputStat = Os.fstat(input.fileDescriptor)
            require(OsConstants.S_ISREG(inputStat.st_mode) && inputStat.st_size == receipt.byteCount)
            val target = resolver.openFileDescriptor(Uri.parse(destination), "rw", signal)
                ?: throw IOException("Owned pending gallery row is not writable.")
            target.use { output ->
                opened.add(output)
                checkCopy()
                val targetStat = Os.fstat(output.fileDescriptor)
                require(OsConstants.S_ISREG(targetStat.st_mode) && targetStat.st_size == 0L) {
                    "The fresh pending gallery row is not empty. No bytes were overwritten."
                }
                val bytes = digestCompletedOutput(receipt.byteCount, { buffer, wanted, offset ->
                    val count = Os.pread(input.fileDescriptor, buffer, 0, wanted, offset)
                    if (count > 0 && offset < receipt.byteCount) {
                        var written = 0
                        while (written < count) {
                            checkCopy()
                            val n = Os.pwrite(output.fileDescriptor, buffer, written, count - written, offset + written)
                            check(n > 0) { "Gallery provider stopped accepting bytes." }
                            written += n
                        }
                    }
                    count
                }, { Os.fstat(input.fileDescriptor).st_size }, ::checkCopy)
                require(bytes.sha256 == receipt.sha256) { "Completed output changed while copying. Nothing was published." }
                checkCopy()
                Os.fsync(output.fileDescriptor)
                require(Os.fstat(output.fileDescriptor).st_size == receipt.byteCount)
                checkCopy()
            }
        }
    } finally {
        opened.clear()
        watch.cancel(false)
        watcher.shutdownNow()
    }
}
