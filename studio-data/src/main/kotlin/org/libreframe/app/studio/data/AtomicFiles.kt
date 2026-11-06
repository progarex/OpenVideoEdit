package org.libreframe.app.studio.data

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

/** Durable write helpers shared by the draft store and the waveform cache. */
internal object AtomicFiles {
    /** Writes [bytes] to [tmp] and forces them to stable storage; throws [IOException] on any failure. */
    fun writeDurably(tmp: File, bytes: ByteArray) {
        FileOutputStream(tmp).use { stream ->
            stream.write(bytes)
            stream.flush()
            stream.fd.sync()
        }
    }

    /** Renames [tmp] over [target] in one step so readers see either the old or the new file, never a mix. */
    fun replace(tmp: File, target: File) {
        try {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    /** Moves [source] to a not-yet-existing [target]; never overwrites. */
    fun moveAside(source: File, target: File) {
        Files.move(source.toPath(), target.toPath())
    }

    /** Persists the rename itself; not every platform allows opening a directory, so failures are ignored. */
    fun syncDirectory(dir: File) {
        try {
            FileChannel.open(dir.toPath(), StandardOpenOption.READ).use { it.force(true) }
        } catch (_: Exception) {
            // best effort
        }
    }
}
