package org.libreframe.app.studio.presentation

import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.libreframe.app.studio.domain.model.Project
import kotlin.coroutines.cancellation.CancellationException

/**
 * Debounced draft autosave. The ProjectStore does the atomic write; this decides when. Saves are serialized, skipped
 * when the document equals what is already on disk, and never cancelled half-way. A failure is reported once per
 * streak and retried on the next change or flush; the in-memory project is never touched by a failed save.
 */
internal class DraftSync(private val core: EditorCore, initial: Project) {
    private val saveLock = Mutex()
    private var lastSaved: Project = initial
    private var debounce: Job? = null
    private var failureReported = false

    /** Marks [saved] as already on disk (a draft that was just loaded), so it is not written back unchanged. */
    fun adopt(saved: Project) {
        lastSaved = saved
    }

    fun markChanged() {
        debounce?.cancel()
        // Once the UI is stopped the process can die at any moment, so a change is written without waiting.
        val waitMs = if (core.inBackground) 0L else core.deps.autosaveDebounceMs
        debounce = core.scope.launch {
            delay(waitMs)
            withContext(NonCancellable) { saveNow(notify = true) }
        }
    }

    fun flush(): Job = core.scope.launch { flushAndWait(notify = true) }

    /** Saves right now. Returns true when the draft on disk matches the current project afterwards. */
    suspend fun flushAndWait(notify: Boolean): Boolean {
        debounce?.cancel()
        return withContext(NonCancellable) { saveNow(notify) }
    }

    private suspend fun saveNow(notify: Boolean): Boolean = saveLock.withLock {
        val snapshot = core.editor.project
        if (snapshot == lastSaved) {
            failureReported = false
            return@withLock true
        }
        val stamped = snapshot.copy(updatedAtMs = core.deps.clock())
        val saved = try {
            withContext(core.deps.ioDispatcher) { core.deps.projectStore.save(stamped) }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
        if (saved) {
            lastSaved = snapshot
            failureReported = false
        } else if (notify && !failureReported) {
            failureReported = true
            core.snackbar("Couldn't save your draft. Your work is still open and Corto will try again after your next change.")
        }
        saved
    }
}
