package org.libreframe.app.studio.presentation.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.libreframe.app.studio.domain.port.DuplicateResult
import org.libreframe.app.studio.domain.port.LibraryResult
import org.libreframe.app.studio.domain.port.ProjectEntryState
import org.libreframe.app.studio.domain.port.ProjectLibrary
import org.libreframe.app.studio.domain.port.ProjectSummary
import kotlin.coroutines.cancellation.CancellationException

/**
 * The projects home: lists the [library] and runs whole-project operations. Opening a project is only an effect;
 * the editor session that edits it lives in its own Activity. [pruneRecordings] removes voice takes no remaining
 * project references and runs after a project is deleted.
 */
class HomeViewModel(
    private val library: ProjectLibrary,
    private val clock: () -> Long = System::currentTimeMillis,
    private val pruneRecordings: suspend () -> Unit = {},
) : ViewModel() {
    private val _state = MutableStateFlow(HomeUiState())
    val state: StateFlow<HomeUiState> = _state.asStateFlow()

    private val _effects = Channel<HomeEffect>(Channel.UNLIMITED)
    val effects: Flow<HomeEffect> = _effects.receiveAsFlow()

    private var summaries: Map<String, ProjectSummary> = emptyMap()
    private var refreshJob: Job? = null

    fun onIntent(intent: HomeIntent) {
        when (intent) {
            HomeIntent.Refresh -> refresh()
            HomeIntent.NewProject -> _effects.trySend(HomeEffect.OpenEditor(library.newProjectId(), isNew = true))
            is HomeIntent.Open -> open(intent.projectId)
            is HomeIntent.RequestRename -> readyProject(intent.projectId)?.let { summary ->
                _state.update { it.copy(dialog = HomeDialog.Rename(summary.id, summary.name)) }
            }
            is HomeIntent.Rename -> rename(intent.projectId, intent.name)
            is HomeIntent.Duplicate -> duplicate(intent.projectId)
            is HomeIntent.RequestDelete -> summaries[intent.projectId]?.let { summary ->
                _state.update { it.copy(dialog = HomeDialog.ConfirmDelete(summary.id, HomeText.displayName(summary))) }
            }
            is HomeIntent.ConfirmDelete -> delete(intent.projectId)
            HomeIntent.DismissDialog -> if (!_state.value.busy) _state.update { it.copy(dialog = null) }
            HomeIntent.OpenHelp -> if (!_state.value.busy) _state.update { it.copy(dialog = HomeDialog.Help) }
            HomeIntent.RateApp -> _effects.trySend(HomeEffect.RateApp)
        }
    }

    private fun refresh() {
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch { reload() }
    }

    private suspend fun reload() {
        val listed = try {
            library.list()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(loading = false) }
            message("Your projects couldn't be read right now. Try again in a moment.")
            return
        }
        summaries = listed.associateBy { it.id }
        val now = clock()
        _state.update { current ->
            current.copy(loading = false, projects = listed.map { HomeText.card(it, now) })
        }
    }

    private fun open(id: String) {
        val summary = summaries[id]
        when {
            summary == null -> {
                message(GONE)
                refresh()
            }
            summary.state != ProjectEntryState.READY -> message(HomeText.openBlockedMessage(summary.state))
            else -> _effects.trySend(HomeEffect.OpenEditor(id, isNew = false))
        }
    }

    private fun readyProject(id: String): ProjectSummary? {
        val summary = summaries[id]
        if (summary == null) {
            message(GONE)
            refresh()
        } else if (summary.state != ProjectEntryState.READY) {
            message(HomeText.openBlockedMessage(summary.state))
            return null
        }
        return summary
    }

    private fun rename(id: String, name: String) {
        if (name.isBlank()) {
            message("The project needs a name.")
            return
        }
        write {
            when (val result = library.rename(id, name)) {
                LibraryResult.Ok -> closeDialog()
                LibraryResult.NotFound -> {
                    closeDialog()
                    message(GONE)
                }
                is LibraryResult.Failed -> message(result.reason)
            }
        }
    }

    private fun duplicate(id: String) {
        if (readyProject(id) == null) return
        write {
            when (val result = library.duplicate(id)) {
                is DuplicateResult.Ok -> message("Project duplicated.")
                DuplicateResult.NotFound -> message(GONE)
                is DuplicateResult.Failed -> message(result.reason)
            }
        }
    }

    private fun delete(id: String) {
        write {
            when (val result = library.delete(id)) {
                LibraryResult.Ok -> {
                    closeDialog()
                    message("Project deleted.")
                    housekeeping()
                }
                LibraryResult.NotFound -> closeDialog()
                is LibraryResult.Failed -> {
                    closeDialog()
                    message(result.reason)
                }
            }
        }
    }

    /** One library write at a time; the list is re-read afterwards whatever the outcome. */
    private fun write(block: suspend () -> Unit) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                closeDialog()
                message("That didn't work. Nothing was changed.")
            } finally {
                _state.update { it.copy(busy = false) }
            }
            refreshJob?.cancel()
            reload()
        }
    }

    private suspend fun housekeeping() {
        try {
            pruneRecordings()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A leftover take is harmless; the editor prunes again on its next restore.
        }
    }

    private fun closeDialog() = _state.update { it.copy(dialog = null) }

    private fun message(text: String) {
        _effects.trySend(HomeEffect.Message(text))
    }

    class Factory(
        private val library: ProjectLibrary,
        private val pruneRecordings: suspend () -> Unit = {},
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            HomeViewModel(library, pruneRecordings = pruneRecordings) as T
    }

    private companion object {
        const val GONE = "That project is no longer on this device."
    }
}
