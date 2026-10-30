package org.libreframe.app

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID

data class ProjectReadFailure(val fileName: String, val reason: String)
data class ProjectListing(val projects: List<EditProject>, val failures: List<ProjectReadFailure>)
internal enum class SourceUsage { USED, UNUSED, UNCERTAIN }

class ProjectStore(context: Context) {
    private val directory = File(context.filesDir, "projects")

    @Synchronized
    fun list(): ProjectListing {
        ensureDirectory()
        val files = directory.listFiles() ?: throw IOException("Cannot read the project directory.")
        val names = files.map { it.name.removeSuffix(".bak") }.filter { it.endsWith(".json") }.distinct()
        val projects = mutableListOf<EditProject>()
        val failures = mutableListOf<ProjectReadFailure>()
        names.forEach { name ->
            try {
                projects += read(File(directory, name))
            } catch (error: Exception) {
                failures += ProjectReadFailure(name, error.message ?: error.javaClass.simpleName)
            }
        }
        return ProjectListing(projects.sortedByDescending(EditProject::updatedAtEpochMillis), failures)
    }

    @Synchronized
    fun get(id: String): EditProject? {
        val file = projectFile(id)
        return if (AtomicTextFile(file).read() != null) read(file) else null
    }

    @Synchronized
    fun save(project: EditProject) {
        val file = projectFile(project.id)
        val atomic = AtomicTextFile(file)
        val original = atomic.read()
        if (original != null) {
            val existing = ProjectJson.decode(original)
            require(existing.id == project.id) { "Project identity does not match its file." }
            if (JSONObject(original).longValue("schemaVersion") == 1L) {
                val migrationCopy = AtomicTextFile(File(directory, "${file.name}.v1"))
                if (migrationCopy.read() == null) migrationCopy.write(original)
            }
        }
        atomic.write(ProjectJson.encode(project))
    }

    @Synchronized
    fun original(fileName: String): ByteArray {
        require(File(fileName).name == fileName && fileName.endsWith(".json")) { "Invalid project filename." }
        return AtomicTextFile(File(directory, fileName)).readBytes() ?: throw IOException("Project file is missing.")
    }

    @Synchronized
    fun delete(id: String): Set<String> {
        val project = get(id) ?: throw IOException("The project is already missing.")
        val base = projectFile(id)
        val sourceUris = mutableSetOf(project.sourceUri)
        AtomicTextFile(File(directory, "${base.name}.v1")).read()?.let {
            val snapshot = ProjectJson.decode(it)
            require(snapshot.id == id) { "Migration copy identity mismatch; project kept." }
            sourceUris += snapshot.sourceUri
        }
        val files = listOf(".v1.new", ".v1.bak", ".v1", ".new", ".bak", "")
            .map { File(directory, "${base.name}$it") }
        for (file in files) {
            if (file.exists() && !file.delete()) throw IOException("Cannot delete project metadata: ${file.name}. Original media is unchanged.")
        }
        check(files.none(File::exists)) { "Project metadata deletion could not be verified." }
        return sourceUris
    }

    @Synchronized
    internal fun sourceUsage(uri: String): SourceUsage {
        val listing = list()
        if (listing.projects.any { it.sourceUri == uri }) return SourceUsage.USED
        var uncertain = listing.failures.isNotEmpty()
        val files = directory.listFiles() ?: throw IOException("Cannot inspect source references.")
        val snapshots = files.map { it.name.removeSuffix(".bak") }
            .filter { it.endsWith(".json.v1") }.distinct()
        for (name in snapshots) {
            try {
                val text = AtomicTextFile(File(directory, name)).read() ?: throw IOException("Recovery copy is missing.")
                val snapshot = ProjectJson.decode(text)
                require(name == "${snapshot.id}.json.v1") { "Recovery identity mismatch." }
                if (snapshot.sourceUri == uri) return SourceUsage.USED
            } catch (_: Exception) {
                uncertain = true
            }
        }
        return if (uncertain) SourceUsage.UNCERTAIN else SourceUsage.UNUSED
    }

    private fun read(file: File): EditProject {
        val project = ProjectJson.decode(AtomicTextFile(file).read() ?: throw IOException("Project file is missing."))
        require(file.name == "${project.id}.json") { "Project identity does not match its filename." }
        return project
    }

    private fun projectFile(id: String): File {
        require(UUID.fromString(id).toString() == id) { "Invalid project identity." }
        return File(directory, "$id.json")
    }

    private fun ensureDirectory() {
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Cannot open project storage.")
    }
}
