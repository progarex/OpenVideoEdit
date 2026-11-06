package org.libreframe.app

import java.io.Closeable

/** Operating expiry must stop media work, not prevent acknowledgement of native-owner shutdown. */
internal fun awaitPreviewStopAcknowledgement(await: (timeoutMs: Long) -> Boolean) {
    check(await(5_000L)) { "Native renderer stop was not acknowledged within the existing bounded cleanup interval." }
}

/** SingleInputVideoGraph creates its processor during registerInput, not graph construction. */
internal inline fun flushInitializedPreviewInput(
    inputRegistered: Boolean,
    flush: () -> Unit,
    pendingInputCount: () -> Int,
): Int {
    if (!inputRegistered) return 0
    flush()
    return pendingInputCount()
}

/** Uncertain native ownership retains its app looper and input leases instead of closing live callbacks. */
internal inline fun <T : Closeable, R> T.useAcknowledgedPreviewResource(
    isReleased: () -> Boolean,
    retain: (T) -> Unit,
    block: (T) -> R,
): R {
    var failure: Throwable? = null
    try {
        return block(this)
    } catch (error: Throwable) {
        failure = error
        throw error
    } finally {
        try {
            if (isReleased()) {
                try { close() } catch (error: Throwable) {
                    retain(this)
                    throw error
                }
            } else retain(this)
        } catch (error: Throwable) {
            if (failure == null) throw error else failure.addSuppressed(error)
        }
    }
}
