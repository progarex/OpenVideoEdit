package org.libreframe.app

import android.net.Uri
import java.io.IOException

internal enum class GrantCleanup(val message: String) {
    RELEASED("Unused saved read access released."),
    NONE("No saved read access remained."),
    SHARED("Read access kept for a saved project or migration recovery copy."),
    UNCERTAIN("Read access kept because unreadable project/recovery files may still use it."),
}

internal class ProjectMedia(
    private val projects: ProjectStore,
    val access: MediaAccess,
) {
    fun select(uri: Uri, flags: Int): SourceMedia {
        val alreadyGranted = access.hasReadGrant(uri)
        return try {
            access.acquireRead(uri, flags)
            access.probe(uri)
        } catch (error: Exception) {
            if (!alreadyGranted) failWithCleanup(uri, error)
            throw error
        }
    }

    fun import(source: SourceMedia): EditProject {
        val project = EditProject.create(source.displayName, source.uri, source.displayName, source.durationUs)
        try {
            projects.save(project)
        } catch (error: Exception) {
            failWithCleanup(Uri.parse(source.uri), error)
        }
        return project
    }

    fun releaseUnused(uri: Uri): GrantCleanup = when (projects.sourceUsage(uri.toString())) {
        SourceUsage.USED -> GrantCleanup.SHARED
        SourceUsage.UNCERTAIN -> GrantCleanup.UNCERTAIN
        SourceUsage.UNUSED -> if (access.releaseRead(uri)) GrantCleanup.RELEASED else GrantCleanup.NONE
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
