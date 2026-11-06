package org.libreframe.app.studio.domain.port

import org.libreframe.app.studio.domain.model.AspectRatio

/** Whether a stored project can be opened by this app version. */
enum class ProjectEntryState {
    READY,

    /** The saved file was corrupt and was kept aside (quarantined); the project cannot be opened. */
    DAMAGED,

    /** Saved by a newer Corto; left untouched and not openable here. */
    NEWER_VERSION,
}

/** Source and source-time of the frame that represents a project on the home screen. */
data class CoverFrame(val uri: String, val sourceTimeUs: Long)

/**
 * One row of the projects home, read from the stored file without opening an editor. Fields other than [id] and
 * [state] are best effort for DAMAGED / NEWER_VERSION entries ([name] may be blank, counts zero, [cover] null).
 */
data class ProjectSummary(
    val id: String,
    val state: ProjectEntryState,
    val name: String,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val durationUs: Long,
    val clipCount: Int,
    val aspectRatio: AspectRatio,
    val cover: CoverFrame?,
)

sealed interface LibraryResult {
    data object Ok : LibraryResult
    data object NotFound : LibraryResult

    /** Plain-language reason; nothing was changed on disk. */
    data class Failed(val reason: String) : LibraryResult
}

sealed interface DuplicateResult {
    data class Ok(val newId: String) : DuplicateResult
    data object NotFound : DuplicateResult
    data class Failed(val reason: String) : DuplicateResult
}

/**
 * Every Corto Studio project on this device. Each project is an independent atomic draft (see [ProjectStore]); the
 * library only adds listing and whole-project operations. Deleting a project removes Corto's own project files and
 * never touches the user's source media, recordings referenced elsewhere or exported videos.
 */
interface ProjectLibrary {
    /** Mints the id of a new project. Nothing is written until the editor saves the project for the first time. */
    fun newProjectId(): String

    /** Durable store of one project. The same instance is returned for the same id, so every writer shares one lock. */
    fun store(id: String): ProjectStore

    /** All projects, most recently edited first. Never throws; per-project problems become DAMAGED / NEWER entries. */
    suspend fun list(): List<ProjectSummary>

    /** Renames a READY project (trimmed, at most 80 characters, not blank). Only the name changes. */
    suspend fun rename(id: String, name: String): LibraryResult

    /** Copies a READY project under a new id and a "(copy)" name; both projects share the same source media. */
    suspend fun duplicate(id: String): DuplicateResult

    /** Removes the project's own files (draft, quarantined and newer-version copies). Source media is never touched. */
    suspend fun delete(id: String): LibraryResult

    /**
     * Union of the source URIs of every readable project, or null when some project could not be read right now
     * (callers must then treat nothing as abandoned).
     */
    suspend fun referencedSources(): Set<String>?

    companion object {
        const val MAX_NAME_CHARS = 80
    }
}
