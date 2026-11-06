package org.libreframe.app

import android.os.SystemClock
import android.util.Log
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

internal object SequencePreviewReleaseDiagnostic {
    private data class Snapshot(
        val startedMs: Long,
        val completedMs: Long,
        val threads: List<OwnedThread>,
    )
    private data class OwnedThread(
        val name: String, val id: Long, val state: Thread.State, val stack: List<StackTraceElement>,
    )

    fun observe(enabled: Boolean, release: () -> Unit) {
        if (!enabled) {
            release()
            return
        }
        val candidates = arrayOfNulls<Thread>(128)
        Thread.currentThread().threadGroup?.enumerate(candidates, true)
        val targets = candidates.filterNotNull().filter {
            it.name == "CompositionPlaybackThread" && it.isAlive
        }.take(32)
        val captured = AtomicReference<Snapshot?>()
        val executor = Executors.newSingleThreadScheduledExecutor { task ->
            Thread(task, "CortoPreviewReleaseDiagnostic")
        }
        val start = SystemClock.elapsedRealtime()
        val snapshot = executor.schedule({
            val began = SystemClock.elapsedRealtime() - start
            val owned = targets.map { thread ->
                OwnedThread(thread.name, thread.id, thread.state, thread.stackTrace.take(24))
            }
            captured.set(Snapshot(began, SystemClock.elapsedRealtime() - start, owned))
        }, 250, TimeUnit.MILLISECONDS)
        try {
            release()
        } finally {
            val returnedAtMs = SystemClock.elapsedRealtime() - start
            snapshot.cancel(false)
            executor.shutdown()
            if (!executor.awaitTermination(2, TimeUnit.SECONDS)) {
                executor.shutdownNow()
                if (!executor.awaitTermination(2, TimeUnit.SECONDS)) {
                    SequenceRenderSession.poison()
                    throw IllegalStateException("The bounded preview release diagnostic did not stop.")
                }
            }
            val result = captured.get()
            Log.i("CortoPreviewRelease", "RELEASE_RETURN elapsedMs=$returnedAtMs targetedThreads=${targets.size} " +
                "threadCap=32 stackCap=24 snapshotCaptured=${result != null}")
            if (result != null) {
                Log.i("CortoPreviewRelease", "SNAPSHOT captureStartMs=${result.startedMs} " +
                    "captureEndMs=${result.completedMs} loggedAfterRelease=true")
                for (thread in result.threads) {
                    Log.i("CortoPreviewRelease", "THREAD name=${thread.name.take(128)} javaId=${thread.id} state=${thread.state}")
                    for (frame in thread.stack)
                        Log.i("CortoPreviewRelease", "  at ${frame.toString().take(256)}")
                }
                Log.i("CortoPreviewRelease", "SNAPSHOT_END")
            }
        }
    }
}
