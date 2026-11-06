package org.libreframe.app.studio.data

import java.io.File
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** File naming, protection and pruning rules for voice takes stored under filesDir/studio/recordings. */
internal object RecordingFiles {
    const val EXTENSION = ".m4a"

    /** Takes younger than this are never pruned: the project may not reference them yet. */
    const val PRUNE_GRACE_MS = 10 * 60_000L

    private val protectedPaths = ConcurrentHashMap.newKeySet<String>()

    fun directory(filesDir: File): File = File(filesDir, "studio/recordings")

    /** A fresh, not-yet-existing file name inside [dir]. */
    fun newFile(dir: File, nowMs: Long): File {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(nowMs))
        var candidate = File(dir, "voice_$stamp$EXTENSION")
        var counter = 1
        while (candidate.exists()) {
            candidate = File(dir, "voice_${stamp}_$counter$EXTENSION")
            counter++
        }
        return candidate
    }

    /** Marks a take that is being recorded (or finished but not yet handed over) so pruning cannot touch it. */
    fun protect(file: File) {
        protectedPaths.add(canonical(file))
    }

    fun unprotect(file: File) {
        protectedPaths.remove(canonical(file))
    }

    /**
     * Deletes voice takes in [dir] that no draft clip references: abandoned or crashed recordings. Files outside
     * [dir], non-m4a files, protected takes and takes newer than [graceMs] are left alone. Returns how many were deleted.
     */
    fun prune(
        dir: File,
        referencedUris: Collection<String>,
        nowMs: Long = System.currentTimeMillis(),
        graceMs: Long = PRUNE_GRACE_MS,
    ): Int {
        val referenced = referencedUris.mapNotNullTo(HashSet()) { pathOf(it) }
        val candidates = dir.listFiles { file -> file.isFile && file.name.endsWith(EXTENSION) } ?: return 0
        var deleted = 0
        for (file in candidates) {
            val path = canonical(file)
            if (path in referenced || path in protectedPaths) continue
            if (nowMs - file.lastModified() < graceMs) continue
            if (file.delete()) deleted++
        }
        return deleted
    }

    /** The file:///absolute/path form the rest of the app expects for a take (same shape as Uri.fromFile). */
    fun uriOf(file: File): String = "file://" + file.absoluteFile.toURI().rawPath

    /** Canonical file path behind a file:// URI or plain path; null for anything else (content://, http...). */
    fun pathOf(uri: String): String? {
        val file = try {
            when {
                uri.startsWith("file:", ignoreCase = true) -> File(URI(uri))
                uri.contains("://") -> return null
                else -> File(uri)
            }
        } catch (_: Exception) {
            return null
        }
        return canonical(file)
    }

    private fun canonical(file: File): String = try {
        file.canonicalPath
    } catch (_: Exception) {
        file.absolutePath
    }
}
