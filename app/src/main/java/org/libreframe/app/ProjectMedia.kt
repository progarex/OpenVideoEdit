package org.libreframe.app

import android.net.Uri
import java.io.IOException

internal enum class GrantCleanup(val message: String) {
    RELEASED("Unused saved read access released."),
    NONE("No saved read access remained."),
    PREEXISTING("Pre-existing saved read access kept; this selection did not acquire it."),
    SHARED("Read access kept for a saved project, undo history, recovery copy, pending review or export job."),
    UNCERTAIN("Read access kept because unreadable project/recovery files may still use it."),
}

internal class ProjectMedia(
    private val projects: ProjectStore,
    val access: MediaAccess,
) {
    fun select(uri: Uri, flags: Int): SourceMedia = select(uri, flags, music = false)

    fun selectMusic(uri: Uri, flags: Int): SourceMedia = select(uri, flags, music = true)

    private fun select(uri: Uri, flags: Int, music: Boolean): SourceMedia {
        val alreadyGranted = access.hasReadGrant(uri)
        return try {
            access.acquireRead(uri, flags)
            if (music) access.probeMusic(uri) else access.probe(uri)
        } catch (error: Exception) {
            if (!alreadyGranted) failWithCleanup(uri, error)
            throw error
        }
    }

    fun import(source: SourceMedia): EditProject {
        val project = EditProject.create(source.displayName, source.uri, source.displayName, source.durationUs)
        try {
            projects.create(project)
        } catch (error: Exception) {
            failWithCleanup(Uri.parse(source.uri), error)
        }
        return project
    }

    fun releaseUnused(uri: Uri): GrantCleanup = projects.withSourceReferenceLock {
        when (projects.sourceUsage(uri.toString())) {
            SourceUsage.USED -> GrantCleanup.SHARED
            SourceUsage.UNCERTAIN -> GrantCleanup.UNCERTAIN
            SourceUsage.UNUSED -> if (access.releaseRead(uri)) GrantCleanup.RELEASED else GrantCleanup.NONE
        }
    }

    fun delete(id: String): String {
        val removedSources = projects.delete(id)
        return try {
            removedSources.map { releaseUnused(Uri.parse(it)).message }.distinct().joinToString(" ")
        } catch (error: Exception) {
            throw IOException("Project metadata deleted; original media was not deleted. Read-access cleanup failed: ${error.message}", error)
        }
    }

    fun failWithCleanup(uri: Uri, cause: Exception): Nothing {
        val cleanup = try {
            releaseUnused(uri).message
        } catch (error: Exception) {
            cause.addSuppressed(error)
            "Read-access cleanup also failed: ${error.message}"
        }
        throw IOException("${cause.message}. $cleanup", cause)
    }
}
