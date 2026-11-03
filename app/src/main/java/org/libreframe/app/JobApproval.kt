package org.libreframe.app

internal enum class ExportMode { COPY, RENDER }

internal sealed interface JobApproval {
    val mode: ExportMode
    val project: EditProject
    val projectRevision: Long
    val confirmed: Boolean
    val boundsText: String
}
