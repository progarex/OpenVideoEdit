package org.libreframe.app

data class EditorWidgetToken(
    val projectId: String,
    val revision: Long,
    val selectedClipId: String? = null,
    val generation: Long = 0,
)

enum class EditorWidgetSaveState { SAVED, DRAFT, SAVING, FAILED, STALE }
