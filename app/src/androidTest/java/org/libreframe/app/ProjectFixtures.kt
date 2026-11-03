package org.libreframe.app

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.util.UUID

internal fun writeProjectFixture(context: Context, project: EditProject) {
    AtomicTextFile(File(File(context.filesDir, "projects"), "${project.id}.json")).write(ProjectJson.encode(project))
}

internal fun ProjectStore.commitFixture(project: EditProject, kind: EditKind = EditKind.TRIM): ProjectEditState {
    val current = requireNotNull(readEditState(project.id))
    return commit(project.id, current.revision, UUID.randomUUID().toString(), EditAction.ReplaceProject(project, kind))
}

internal fun legacyProjectJson(project: EditProject, version: Int): String {
    require(version in 1..2)
    return JSONObject()
        .put("schemaVersion", version)
        .apply { if (version == 2) put("timeBase", "microseconds") }
        .put("id", project.id).put("name", project.name)
        .put("sourceUri", project.sourceUri).put("sourceDisplayName", project.sourceDisplayName)
        .put("sourceDurationUs", project.sourceDurationUs)
        .put("trimStartUs", project.trimStartUs).put("trimEndUs", project.trimEndUs)
        .put("createdAtEpochMillis", project.createdAtEpochMillis)
        .put("updatedAtEpochMillis", project.updatedAtEpochMillis)
        .toString(2)
}
