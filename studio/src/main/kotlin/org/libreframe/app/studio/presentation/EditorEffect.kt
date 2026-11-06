package org.libreframe.app.studio.presentation

enum class HapticKind { SPLIT, SNAP, LIMIT_REACHED, CONFIRM }

/** One-shot events from the ViewModel to the Activity/Compose host. Never replayed after recomposition. */
sealed interface EditorEffect {
    data class Snackbar(val message: String, val actionLabel: String? = null, val action: EditorIntent? = null) : EditorEffect
    data class Haptic(val kind: HapticKind) : EditorEffect
    data class LaunchPicker(val kind: PickerKind) : EditorEffect
    data object RequestRecordPermission : EditorEffect
    data class Share(val uri: String) : EditorEffect
    data object NavigateBack : EditorEffect
}
