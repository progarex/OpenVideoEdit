package org.libreframe.app.studio.data

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.TrackType
import org.libreframe.app.studio.domain.model.TransitionRules
import org.libreframe.app.studio.domain.port.ProjectLoadResult
import org.libreframe.app.studio.domain.port.ProjectStore
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

/**
 * Single-draft JSON store with crash-safe writes: bytes go to draft.json.tmp, are forced to disk and verified, and only
 * then renamed over draft.json, so a crash or failed write leaves the previous draft intact. Files this store cannot
 * use are preserved, never destroyed: corrupt drafts move to quarantine/ (newest three kept) and drafts written by a
 * newer app version are left untouched on load and moved to newer/ before they could be overwritten.
 * Every operation is serialised; [save], [clear], [update] and [deleteDirectory] finish even if the caller is cancelled
 * mid-way.
 */
internal class JsonProjectStore(
    private val directory: File,
    private val clock: () -> Long = System::currentTimeMillis,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ProjectStore {
    private val draftFile = File(directory, DRAFT_NAME)
    private val tempFile = File(directory, "$DRAFT_NAME.tmp")
    private val quarantineDir = File(directory, QUARANTINE_DIR)
    private val newerDir = File(directory, "newer")
    private val mutex = Mutex()

    // True once the file on disk is known to be ours (loaded, or written by this process); guarded by [mutex].
    private var existingDraftChecked = false
    private var migrationBackupChecked = false

    private sealed interface Draft {
        data object Missing : Draft
        data class Valid(val project: Project) : Draft
        data class Newer(val version: Int) : Draft
        data class Corrupt(val reason: String) : Draft
        data class Unavailable(val reason: String) : Draft
    }

    override suspend fun load(): ProjectLoadResult = mutex.withLock {
        withContext(dispatcher) { loadLocked() }
    }

    override suspend fun save(project: Project) {
        withContext(NonCancellable) {
            mutex.withLock { withContext(dispatcher) { saveLocked(project) } }
        }
    }

    override suspend fun clear() {
        withContext(NonCancellable) {
            mutex.withLock { withContext(dispatcher) { clearLocked() } }
        }
    }

    /**
     * Loads the draft and, only when it is one of ours, saves `transform(project)` within the same lock acquisition so
     * no other writer can interleave. Returns the saved project as [ProjectLoadResult.Loaded], or the unchanged load
     * result (nothing written) otherwise. Like [save] it finishes even if the caller is cancelled and throws
     * [IOException] when the write fails, leaving the previous draft intact.
     */
    internal suspend fun update(transform: (Project) -> Project): ProjectLoadResult = withContext(NonCancellable) {
        mutex.withLock {
            withContext(dispatcher) {
                when (val loaded = loadLocked()) {
                    is ProjectLoadResult.Loaded -> {
                        val updated = transform(loaded.project).copy(schemaVersion = Project.SCHEMA_VERSION)
                        saveLocked(updated)
                        ProjectLoadResult.Loaded(updated)
                    }
                    else -> loaded
                }
            }
        }
    }

    /**
     * Removes the store's whole folder (draft, temporary, quarantine/ and newer/) under the store lock. Links are
     * removed as entries and never followed, so nothing outside the folder is touched. Returns true when the folder
     * no longer exists. Finishes even if the caller is cancelled; a later [save] starts a fresh folder.
     */
    internal suspend fun deleteDirectory(): Boolean = withContext(NonCancellable) {
        mutex.withLock {
            withContext(dispatcher) {
                existingDraftChecked = false
                migrationBackupChecked = false
                deleteDirectoryLocked()
            }
        }
    }

    private fun loadLocked(): ProjectLoadResult {
        tempFile.delete()
        return when (val draft = inspect()) {
            Draft.Missing -> {
                existingDraftChecked = true
                ProjectLoadResult.Empty
            }
            is Draft.Valid -> {
                existingDraftChecked = true
                ProjectLoadResult.Loaded(draft.project)
            }
            is Draft.Newer -> ProjectLoadResult.NewerSchema(draft.version)
            is Draft.Unavailable -> ProjectLoadResult.Unreadable(draft.reason, null)
            is Draft.Corrupt -> {
                val moved = quarantine()
                if (moved != null) existingDraftChecked = true
                ProjectLoadResult.Unreadable(draft.reason, moved)
            }
        }
    }

    private fun saveLocked(project: Project) {
        TransitionRules.validate(project)?.let { throw IOException("The draft has an invalid transition: $it") }
        for (track in project.tracks) {
            for (clip in track.clips) {
                clip.effects.videoEffect.validationError()?.let {
                    throw IOException("The draft has an invalid video effect: $it")
                }
            }
        }
        directory.mkdirs()
        if (!directory.isDirectory) throw IOException("Cannot create the draft folder ${directory.path}")
        if (!existingDraftChecked) {
            preserveExistingDraft()
            existingDraftChecked = true
        }
        if (!migrationBackupChecked) {
            preserveOlderDraft()
            migrationBackupChecked = true
        }
        // Always stamp the current schema: a draft that now holds newer features must not claim an older version.
        val current = if (project.schemaVersion == Project.SCHEMA_VERSION) project else project.copy(schemaVersion = Project.SCHEMA_VERSION)
        val bytes = json.encodeToString(Project.serializer(), current).toByteArray(Charsets.UTF_8)
        try {
            AtomicFiles.writeDurably(tempFile, bytes)
            if (!tempFile.readBytes().contentEquals(bytes)) throw IOException("The draft did not verify after writing")
            AtomicFiles.replace(tempFile, draftFile)
        } catch (e: IOException) {
            tempFile.delete()
            throw e
        }
        AtomicFiles.syncDirectory(directory)
    }

    private fun clearLocked() {
        tempFile.delete()
        preserveExistingDraft(deleteValid = true)
        existingDraftChecked = true
        migrationBackupChecked = false
    }

    private fun preserveOlderDraft() {
        val draft = inspect()
        if (draft !is Draft.Valid || draft.project.schemaVersion >= Project.SCHEMA_VERSION) return
        val bytes = draftFile.readBytes()
        val backups = File(directory, "migrations")
        backups.mkdirs()
        if (!backups.isDirectory) throw IOException("Cannot preserve the draft before its schema upgrade")
        val target = uniqueFile(backups, "draft-v${draft.project.schemaVersion}-%013d".format(clock()))
        val pending = File(backups, "${target.name}.tmp")
        AtomicFiles.writeDurably(pending, bytes)
        if (!pending.readBytes().contentEquals(bytes)) throw IOException("The pre-upgrade draft copy did not verify")
        AtomicFiles.moveAside(pending, target)
        AtomicFiles.syncDirectory(backups)
    }

    private fun deleteDirectoryLocked(): Boolean {
        val path = directory.toPath().toAbsolutePath().normalize()
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return true
        val realParent = try {
            path.parent?.toRealPath() ?: return false
        } catch (_: IOException) {
            return false
        }
        deleteEntry(path, realParent)
        return !Files.exists(path, LinkOption.NOFOLLOW_LINKS)
    }

    /**
     * Deletes [entry], whose containing folder really is [realParent]. A folder is only descended into when its real
     * location is exactly that child, so symbolic links and junctions are removed themselves, never their targets.
     * Failures are tolerated here; the caller checks what is left.
     */
    private fun deleteEntry(entry: Path, realParent: Path) {
        if (Files.isDirectory(entry, LinkOption.NOFOLLOW_LINKS)) {
            val real = try {
                entry.toRealPath()
            } catch (_: IOException) {
                null
            }
            val name = entry.fileName?.toString()
            if (real != null && name != null && real == realParent.resolve(name)) {
                val children = try {
                    Files.newDirectoryStream(entry).use { it.toList() }
                } catch (_: Exception) {
                    emptyList()
                }
                children.forEach { deleteEntry(it, real) }
            }
        }
        try {
            Files.deleteIfExists(entry)
        } catch (_: IOException) {
            // reported through the final existence check
        }
    }

    /** Makes sure nothing unrecognised is overwritten: such files are moved aside, unreadable ones block the write. */
    private fun preserveExistingDraft(deleteValid: Boolean = false) {
        when (val draft = inspect()) {
            Draft.Missing -> Unit
            is Draft.Valid -> if (deleteValid && !draftFile.delete()) throw IOException("The draft could not be deleted")
            is Draft.Newer -> moveNewerAside(draft.version)
            is Draft.Corrupt -> quarantine() ?: throw IOException("The damaged draft could not be preserved")
            is Draft.Unavailable -> throw IOException("The existing draft cannot be read: ${draft.reason}")
        }
    }

    private fun inspect(): Draft {
        if (!draftFile.exists()) return Draft.Missing
        if (draftFile.length() > MAX_DRAFT_BYTES) return Draft.Corrupt("The saved draft is unusually large.")
        val bytes = try {
            draftFile.readBytes()
        } catch (e: IOException) {
            return Draft.Unavailable(e.message ?: "I/O error")
        }
        val text = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (_: CharacterCodingException) {
            return Draft.Corrupt("The saved draft is not valid text.")
        }
        val element = try {
            json.parseToJsonElement(text)
        } catch (e: Exception) {
            return Draft.Corrupt("The saved draft is not valid JSON: ${e.message.orEmpty().take(MAX_REASON)}")
        }
        val version = ((element as? JsonObject)?.get("schemaVersion") as? JsonPrimitive)?.intOrNull
        if (version != null && version > Project.SCHEMA_VERSION) return Draft.Newer(version)
        if (version != null && version < 1) return Draft.Corrupt("The saved draft has an invalid version ($version).")
        val project = try {
            json.decodeFromJsonElement(Project.serializer(), element)
        } catch (e: Exception) {
            return Draft.Corrupt("The saved draft could not be decoded: ${e.message.orEmpty().take(MAX_REASON)}")
        }
        if (project.tracks.none { it.type == TrackType.VIDEO }) {
            return Draft.Corrupt("The saved draft has no main video track.")
        }
        TransitionRules.validate(project)?.let { return Draft.Corrupt("The saved draft has an invalid transition: $it") }
        for (track in project.tracks) {
            for (clip in track.clips) {
                clip.effects.videoEffect.validationError()?.let {
                    return Draft.Corrupt("The saved draft has an invalid video effect: $it")
                }
            }
        }
        return Draft.Valid(project)
    }

    /** Moves the unusable draft into quarantine/ and returns its new path, or null if that was impossible. */
    private fun quarantine(): String? = try {
        quarantineDir.mkdirs()
        val target = uniqueFile(quarantineDir, "draft-%013d".format(clock()))
        AtomicFiles.moveAside(draftFile, target)
        pruneQuarantine()
        target.path
    } catch (_: IOException) {
        null
    }

    private fun moveNewerAside(version: Int) {
        newerDir.mkdirs()
        AtomicFiles.moveAside(draftFile, uniqueFile(newerDir, "draft-%013d-v%d".format(clock(), version)))
    }

    private fun pruneQuarantine() {
        val files = quarantineDir.listFiles { file -> file.isFile && file.name.startsWith("draft-") } ?: return
        files.sortedByDescending { it.name }.drop(MAX_QUARANTINED).forEach { it.delete() }
    }

    private fun uniqueFile(dir: File, stem: String): File {
        var candidate = File(dir, "$stem.json")
        var counter = 1
        while (candidate.exists()) {
            candidate = File(dir, "$stem-$counter.json")
            counter++
        }
        return candidate
    }

    companion object {
        const val DRAFT_NAME = "draft.json"
        const val QUARANTINE_DIR = "quarantine"
        private const val MAX_DRAFT_BYTES = 32L * 1024 * 1024
        private const val MAX_QUARANTINED = 3
        private const val MAX_REASON = 160

        private val json = Json {
            encodeDefaults = true
            ignoreUnknownKeys = true
            allowSpecialFloatingPointValues = true
        }
    }
}
