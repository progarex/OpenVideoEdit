package org.libreframe.app.studio.presentation.home

import androidx.compose.runtime.Immutable
import org.libreframe.app.studio.domain.port.CoverFrame
import org.libreframe.app.studio.domain.port.ProjectEntryState

/** One project tile on the home screen; every string is ready to draw or to read aloud. */
@Immutable
data class ProjectCardUi(
    val id: String,
    val state: ProjectEntryState,
    val title: String,
    /** "1:05 · 3 clips" for projects with content, drawn on the cover; null when there is nothing to time. */
    val lengthLabel: String?,
    /** "Edited 5 min ago", "Empty project", or why the project cannot be opened. */
    val subtitle: String,
    /** "9:16" canvas label; null for projects that cannot be read. */
    val aspectLabel: String?,
    val cover: CoverFrame?,
    /** Complete TalkBack sentence for the tile. */
    val description: String,
) {
    val canOpen: Boolean get() = state == ProjectEntryState.READY
}

sealed interface HomeDialog {
    data class Rename(val projectId: String, val currentName: String) : HomeDialog
    data class ConfirmDelete(val projectId: String, val title: String) : HomeDialog
    data object Help : HomeDialog
}

@Immutable
data class HomeUiState(
    /** True until the first listing has finished. */
    val loading: Boolean = true,
    val projects: List<ProjectCardUi> = emptyList(),
    val dialog: HomeDialog? = null,
    /** A rename, duplicate or delete is being written; actions are disabled meanwhile. */
    val busy: Boolean = false,
)

sealed interface HomeIntent {
    data object Refresh : HomeIntent
    data object NewProject : HomeIntent
    data class Open(val projectId: String) : HomeIntent
    data class RequestRename(val projectId: String) : HomeIntent
    data class Rename(val projectId: String, val name: String) : HomeIntent
    data class Duplicate(val projectId: String) : HomeIntent
    data class RequestDelete(val projectId: String) : HomeIntent
    data class ConfirmDelete(val projectId: String) : HomeIntent
    data object DismissDialog : HomeIntent
    data object OpenHelp : HomeIntent
    data object RateApp : HomeIntent
}

sealed interface HomeEffect {
    /** [isNew] projects open straight into the video picker. */
    data class OpenEditor(val projectId: String, val isNew: Boolean) : HomeEffect
    data class Message(val text: String) : HomeEffect
    data object RateApp : HomeEffect
}
