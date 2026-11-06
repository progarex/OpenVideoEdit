package org.libreframe.app.studio.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.libreframe.app.studio.domain.model.AspectRatio
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.domain.model.TrackType
import org.libreframe.app.studio.domain.port.CoverFrame
import org.libreframe.app.studio.domain.port.DuplicateResult
import org.libreframe.app.studio.domain.port.IdGenerator
import org.libreframe.app.studio.domain.port.LibraryResult
import org.libreframe.app.studio.domain.port.ProjectEntryState
import org.libreframe.app.studio.domain.port.ProjectLibrary
import org.libreframe.app.studio.domain.port.ProjectLoadResult
import org.libreframe.app.studio.domain.port.ProjectStore
import org.libreframe.app.studio.domain.port.ProjectSummary
import org.libreframe.app.studio.domain.port.UuidIdGenerator
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Multi-project library: `root/<id>/` holds one project, managed by its own [JsonProjectStore] (atomic draft.json,
 * quarantine/ and newer/), so every crash-safety guarantee of the single draft applies per project. Ids are limited to
 * `[A-Za-z0-9_-]{1,64}`, which keeps every project folder a direct child of [root].
 *
 * - One store instance per id (shared lock): the editor and the library never write the same project concurrently.
 * - Listing never throws and never drops a project silently: corrupt drafts are quarantined and listed as DAMAGED,
 *   drafts from a newer app are listed as NEWER_VERSION and left byte-identical.
 * - Rename changes only the name; duplicate writes a new id that shares the same source URIs; delete removes only
 *   the project folder (links inside it are removed, never followed). Source media, recordings and exports live
 *   outside [root] and are never touched.
 * - The legacy single draft in [legacyDraftDir] is moved in once: copied, verified by reloading, and only then removed
 *   (its quarantine/ and newer/ folders stay). A durable marker in [root] records completion; a failed attempt
 *   leaves the legacy draft untouched and is retried on the next call.
 *
 * Hold one instance per process (store instances and the migration lock live here).
 */
internal class JsonProjectLibrary(
    private val root: File,
    private val legacyDraftDir: File?,
    private val ids: IdGenerator = UuidIdGenerator(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ProjectLibrary {
    private val stores = ConcurrentHashMap<String, JsonProjectStore>()
    private val migrationMutex = Mutex()
    private val marker = File(root, MIGRATION_MARKER)

    @Volatile
    private var migrated = false

    override fun newProjectId(): String {
        val candidate = ids.newId()
        return if (isValidId(candidate)) candidate else UUID.randomUUID().toString()
    }

    override fun store(id: String): ProjectStore = storeFor(id)

    override suspend fun list(): List<ProjectSummary> {
        migrateLegacyDraft()
        val folders = projectFolders() ?: emptyList()
        return folders.mapNotNull { summarize(it) }
            .sortedWith(compareByDescending<ProjectSummary> { it.updatedAtMs }.thenBy { it.name }.thenBy { it.id })
    }

    override suspend fun rename(id: String, name: String): LibraryResult {
        if (!isValidId(id)) return LibraryResult.NotFound
        val clean = fitName(name.trim(), ProjectLibrary.MAX_NAME_CHARS)
        if (clean.isEmpty()) return LibraryResult.Failed("The project needs a name.")
        val result = try {
            storeFor(id).update { it.copy(name = clean) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return LibraryResult.Failed("The new name could not be saved. Check the free storage and try again.")
        }
        return when (result) {
            is ProjectLoadResult.Loaded -> LibraryResult.Ok
            ProjectLoadResult.Empty -> LibraryResult.NotFound
            is ProjectLoadResult.NewerSchema -> LibraryResult.Failed(NEWER_REASON)
            is ProjectLoadResult.Unreadable -> LibraryResult.Failed(DAMAGED_REASON)
        }
    }

    override suspend fun duplicate(id: String): DuplicateResult {
        if (!isValidId(id)) return DuplicateResult.NotFound
        val project = try {
            when (val result = storeFor(id).load()) {
                is ProjectLoadResult.Loaded -> result.project
                ProjectLoadResult.Empty -> return DuplicateResult.NotFound
                is ProjectLoadResult.NewerSchema -> return DuplicateResult.Failed(NEWER_REASON)
                is ProjectLoadResult.Unreadable -> return DuplicateResult.Failed(DAMAGED_REASON)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return DuplicateResult.Failed("The project could not be read. Try again.")
        }
        val newId = unusedId()
        val now = clock()
        val copy = project.copy(id = newId, name = copyName(project.name), createdAtMs = now, updatedAtMs = now)
        val target = storeFor(newId)
        try {
            target.save(copy)
        } catch (e: Exception) {
            // The id was unused, so its whole folder is the half-written copy.
            withContext(NonCancellable) {
                try {
                    target.deleteDirectory()
                } catch (_: Exception) {
                    // best effort; an empty or partial folder lists as nothing or DAMAGED, never as a project
                }
            }
            if (e is CancellationException) throw e
            return DuplicateResult.Failed("The copy could not be saved. Check the free storage and try again.")
        }
        return DuplicateResult.Ok(newId)
    }

    override suspend fun delete(id: String): LibraryResult {
        if (!isValidId(id)) return LibraryResult.NotFound
        val exists = try {
            withContext(dispatcher) { File(root, id).isDirectory }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
        if (!exists) return LibraryResult.NotFound
        val removed = try {
            storeFor(id).deleteDirectory()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
        return if (removed) LibraryResult.Ok else LibraryResult.Failed("Some project files could not be removed.")
    }

    override suspend fun referencedSources(): Set<String>? {
        migrateLegacyDraft()
        return try {
            val legacyLeft = legacyDraftDir?.let { dir ->
                withContext(dispatcher) { File(dir, JsonProjectStore.DRAFT_NAME).exists() }
            } ?: false
            if (legacyLeft) return null
            val folders = projectFolders() ?: return null
            val uris = HashSet<String>()
            for (folder in folders) {
                when (val result = storeFor(folder.name).load()) {
                    is ProjectLoadResult.Loaded -> result.project.tracks.forEach { track ->
                        track.clips.forEach { clip -> clip.sourceUri?.let(uris::add) }
                    }
                    ProjectLoadResult.Empty -> Unit
                    is ProjectLoadResult.NewerSchema, is ProjectLoadResult.Unreadable -> return null
                }
            }
            uris
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    private fun storeFor(id: String): JsonProjectStore {
        require(isValidId(id)) { "Not a valid project id" }
        return stores.computeIfAbsent(id) { JsonProjectStore(File(root, it), clock, dispatcher) }
    }

    /** Project folders sorted by name; empty when the library does not exist yet, null when it cannot be listed. */
    private suspend fun projectFolders(): List<File>? = try {
        withContext(dispatcher) {
            if (!root.exists()) {
                emptyList()
            } else {
                root.listFiles()?.filter { it.isDirectory && isValidId(it.name) }?.sortedBy { it.name }
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private suspend fun summarize(folder: File): ProjectSummary? {
        val id = folder.name
        return try {
            when (val result = storeFor(id).load()) {
                is ProjectLoadResult.Loaded -> readySummary(id, result.project)
                is ProjectLoadResult.NewerSchema -> withContext(dispatcher) {
                    fileSummary(id, ProjectEntryState.NEWER_VERSION, File(folder, JsonProjectStore.DRAFT_NAME))
                }
                is ProjectLoadResult.Unreadable -> withContext(dispatcher) {
                    val file = result.quarantinedAs?.let(::File) ?: File(folder, JsonProjectStore.DRAFT_NAME)
                    fileSummary(id, ProjectEntryState.DAMAGED, file)
                }
                ProjectLoadResult.Empty -> withContext(dispatcher) { quarantinedSummary(id, folder) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            blankSummary(id, ProjectEntryState.DAMAGED, 0L)
        }
    }

    private fun readySummary(id: String, project: Project) = ProjectSummary(
        id = id,
        state = ProjectEntryState.READY,
        name = project.name,
        createdAtMs = project.createdAtMs,
        updatedAtMs = project.updatedAtMs,
        durationUs = project.totalDurationUs,
        clipCount = project.tracks.sumOf { it.clips.size },
        aspectRatio = project.aspectRatio,
        cover = coverOf(project),
    )

    /** A folder without a draft is a project only when an earlier draft of it was quarantined. */
    private fun quarantinedSummary(id: String, folder: File): ProjectSummary? {
        val entries = File(folder, JsonProjectStore.QUARANTINE_DIR).listFiles() ?: return null
        if (entries.isEmpty()) return null
        val newest = entries.filter { it.isFile }.maxByOrNull { it.name }
            ?: return blankSummary(id, ProjectEntryState.DAMAGED, 0L)
        return fileSummary(id, ProjectEntryState.DAMAGED, newest)
    }

    /**
     * Best-effort row for a file this app cannot open, read leniently and without changing it. NEWER_VERSION rows take
     * the times stored in the file when present; DAMAGED rows use the file's modification time.
     */
    private fun fileSummary(id: String, state: ProjectEntryState, file: File): ProjectSummary {
        val modified = file.lastModified()
        val fields = readLenient(file) ?: return blankSummary(id, state, modified)
        val stored = if (state == ProjectEntryState.NEWER_VERSION) fields.long("updatedAtMs") else null
        return ProjectSummary(
            id = id,
            state = state,
            name = fields.string("name")?.let { fitName(it.trim(), ProjectLibrary.MAX_NAME_CHARS) }.orEmpty(),
            createdAtMs = fields.long("createdAtMs") ?: 0L,
            updatedAtMs = stored ?: modified,
            durationUs = 0L,
            clipCount = 0,
            aspectRatio = fields.string("aspectRatio")
                ?.let { value -> AspectRatio.entries.firstOrNull { it.name == value } }
                ?: AspectRatio.R16_9,
            cover = null,
        )
    }

    private fun blankSummary(id: String, state: ProjectEntryState, updatedAtMs: Long) = ProjectSummary(
        id = id,
        state = state,
        name = "",
        createdAtMs = 0L,
        updatedAtMs = updatedAtMs,
        durationUs = 0L,
        clipCount = 0,
        aspectRatio = AspectRatio.R16_9,
        cover = null,
    )

    private fun readLenient(file: File): JsonObject? = try {
        if (!file.isFile || file.length() > LENIENT_READ_LIMIT) {
            null
        } else {
            Json.parseToJsonElement(file.readText(Charsets.UTF_8)) as? JsonObject
        }
    } catch (_: Exception) {
        null
    }

    private fun JsonObject.string(key: String): String? = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.long(key: String): Long? = (get(key) as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull

    /** First main-track media clip in timeline order, else the earliest media clip on any visual track. */
    private fun coverOf(project: Project): CoverFrame? {
        val main = project.tracks.firstOrNull { it.type == TrackType.VIDEO }
        val clip = main?.clips.orEmpty().earliestMedia()
            ?: project.tracks.filter { it.isVisual }.flatMap { it.clips }.earliestMedia()
            ?: return null
        val uri = clip.sourceUri ?: return null
        return CoverFrame(uri, clip.sourceInUs)
    }

    private fun List<Clip>.earliestMedia(): Clip? = filter { it.sourceUri != null }.minByOrNull { it.startInTimelineUs }

    /** A valid id with no folder and no live store yet, so a copy can never overwrite an existing project. */
    private suspend fun unusedId(): String = withContext(dispatcher) {
        repeat(MAX_ID_ATTEMPTS) {
            val id = newProjectId()
            if (!stores.containsKey(id) && !File(root, id).exists()) return@withContext id
        }
        UUID.randomUUID().toString()
    }

    private suspend fun migrateLegacyDraft() {
        if (migrated) return
        migrationMutex.withLock {
            if (migrated) return
            migrated = try {
                withContext(NonCancellable) { migrateOnce() }
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Nothing was acknowledged: no marker, the legacy draft stays where it is and the next call retries.
                false
            }
        }
    }

    private suspend fun migrateOnce() {
        if (withContext(dispatcher) { marker.exists() }) return
        val legacyDir = legacyDraftDir
        val hasLegacy = legacyDir != null &&
            withContext(dispatcher) { File(legacyDir, JsonProjectStore.DRAFT_NAME).exists() }
        if (legacyDir != null && hasLegacy) {
            val legacy = JsonProjectStore(legacyDir, clock, dispatcher)
            when (val result = legacy.load()) {
                is ProjectLoadResult.Loaded -> {
                    if (!result.project.isEmpty) copyIntoLibrary(result.project)
                    legacy.clear()
                }
                // A draft that could not even be moved to quarantine may be readable later: retry next time.
                is ProjectLoadResult.Unreadable ->
                    if (result.quarantinedAs == null) throw IOException("The previous draft cannot be read right now")
                ProjectLoadResult.Empty, is ProjectLoadResult.NewerSchema -> Unit
            }
        }
        writeMarker()
    }

    /** Saves [project] into the library and verifies it by reloading; throws if the copy is not exact. */
    private suspend fun copyIntoLibrary(project: Project) {
        val preferred = project.id.takeIf { isValidId(it) }
        val targetId = when {
            preferred == null -> unusedId()
            !withContext(dispatcher) { File(root, preferred).exists() } -> preferred
            // An interrupted earlier attempt already wrote this exact project; finish it instead of duplicating.
            storeFor(preferred).load() == ProjectLoadResult.Loaded(project) -> preferred
            else -> unusedId()
        }
        val copy = project.copy(id = targetId)
        val target = storeFor(targetId)
        target.save(copy)
        if (target.load() != ProjectLoadResult.Loaded(copy)) throw IOException("The moved project did not verify")
    }

    private suspend fun writeMarker() = withContext(dispatcher) {
        root.mkdirs()
        if (!root.isDirectory) throw IOException("Cannot create the projects folder ${root.path}")
        AtomicFiles.writeDurably(marker, MARKER_TEXT.toByteArray(Charsets.UTF_8))
        AtomicFiles.syncDirectory(root)
    }

    private fun copyName(name: String): String =
        (fitName(name.trim(), ProjectLibrary.MAX_NAME_CHARS - COPY_SUFFIX.length) + COPY_SUFFIX).trim()

    companion object {
        const val MIGRATION_MARKER = ".migrated-legacy-draft"
        private const val MARKER_TEXT = "legacy draft migrated\n"
        private const val COPY_SUFFIX = " (copy)"
        private const val MAX_ID_ATTEMPTS = 8
        private const val LENIENT_READ_LIMIT = 8L * 1024 * 1024
        private const val NEWER_REASON =
            "This project was saved by a newer version of Corto. Update the app to change it."
        private const val DAMAGED_REASON = "This project is damaged and cannot be changed."
        private val ID_PATTERN = Regex("^[A-Za-z0-9_-]{1,64}$")

        fun isValidId(id: String): Boolean = ID_PATTERN.matches(id)

        /** At most [maxChars] UTF-16 units of [text] without splitting a surrogate pair, trailing spaces removed. */
        fun fitName(text: String, maxChars: Int): String {
            if (text.length <= maxChars) return text.trimEnd()
            var end = maxChars.coerceAtLeast(0)
            if (end > 0 && Character.isHighSurrogate(text[end - 1])) end--
            return text.substring(0, end).trimEnd()
        }
    }
}
