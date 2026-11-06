package org.libreframe.app

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView

internal class SequenceMusicEditorView(context: Context) : ScrollView(context) {
    val audioEditor = AudioEditorView(context, musicOnly = true)
    val image = ImageView(context).apply {
        id = R.id.sequence_music_image
        scaleType = ImageView.ScaleType.FIT_CENTER
        contentDescription = context.getString(R.string.sequence_music_still)
    }
    private val status = context.editorText("").apply {
        id = R.id.sequence_music_status
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val frame = context.editorText("").apply { id = R.id.sequence_music_frame }
    private val undo = context.editorButton(context.getString(R.string.editor_ui_undo)).apply { id = R.id.sequence_music_undo }
    private val redo = context.editorButton(context.getString(R.string.editor_ui_redo)).apply { id = R.id.sequence_music_redo }
    private val back = context.editorButton(context.getString(R.string.sequence_music_back)).apply { id = R.id.sequence_music_back }
    private val discard = context.editorButton(context.getString(R.string.editor_audio_cancel)).apply { id = R.id.sequence_music_discard }
    var onHistory: ((Boolean) -> Unit)? = null
    var onBack: (() -> Unit)? = null
    var onDiscard: (() -> Unit)? = null

    init {
        id = R.id.sequence_music_editor
        isFillViewport = true
        isSaveEnabled = false
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.editorDp(16), context.editorDp(8), context.editorDp(16), context.editorDp(24))
            addView(context.editorText(context.getString(R.string.sequence_music_help)))
            addView(EditorPreviewFrame(context).apply {
                setPreviewContent(image)
                previewStage.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    context.editorDp(if (resources.configuration.fontScale >= 1.5f) 96 else 160))
            })
            addView(frame)
            addView(status)
            addView(audioEditor)
            addView(discard)
            addView(context.editorActionGrid(undo, redo))
            addView(back)
        })
        undo.setOnClickListener { onHistory?.invoke(false) }
        redo.setOnClickListener { onHistory?.invoke(true) }
        back.setOnClickListener { onBack?.invoke() }
        discard.setOnClickListener { onDiscard?.invoke() }
    }

    fun bind(value: AudioEditorUiState, edit: ProjectEditState, hasDraft: Boolean,
             busy: Boolean, blocked: Boolean, message: String?, frameReceipt: String?, recoveryFailure: Boolean = false) {
        audioEditor.bind(value)
        status.text = message.orEmpty()
        frame.text = frameReceipt.orEmpty()
        val idle = !busy && !blocked
        undo.isEnabled = idle && !hasDraft && edit.cursor > 0
        redo.isEnabled = idle && !hasDraft && edit.cursor < edit.history.size
        back.isEnabled = idle
        discard.editorVisible(recoveryFailure)
        discard.isEnabled = idle && hasDraft
    }

    fun invalidateReview() {
        image.setTag(R.id.sequence_music_presentation, null)
        frame.text = ""
    }
}
