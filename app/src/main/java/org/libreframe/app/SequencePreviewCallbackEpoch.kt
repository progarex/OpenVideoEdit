package org.libreframe.app

import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger

/** A native flush invalidates textures, but cannot retract listener tasks already posted by GL. */
internal class SequencePreviewCallbackEpoch {
    private val current = AtomicInteger()
    private val delivering = ThreadLocal<Int?>()

    fun executor(delegate: Executor): Executor = Executor { command ->
        val producedIn = current.get()
        delegate.execute {
            val previous = delivering.get()
            delivering.set(producedIn)
            try { command.run() } finally {
                if (previous == null) delivering.remove() else delivering.set(previous)
            }
        }
    }

    fun acknowledgedFlush() { current.incrementAndGet() }
    fun isCurrentOutput(): Boolean = delivering.get() == current.get()
}
