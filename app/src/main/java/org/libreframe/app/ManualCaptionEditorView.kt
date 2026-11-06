package org.libreframe.app

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputLayout

internal class ManualCaptionEditorView(context: Context) : ScrollView(context) {
    val titleEditor = TitleEditorView(context, projectClock = true, manualCaptions = true)
    val image = ImageView(context).apply {
        id = R.id.caption_image
        scaleType = ImageView.ScaleType.FIT_CENTER
        contentDescription = context.getString(R.string.caption_preview)
    }
    val projectTime = TitleTextInput(context, maximumUnits = 64, viewId = R.id.caption_time_input).apply {
        minLines = 1
        maxLines = 1
        minHeight = context.editorDp(56)
        inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_SIGNED
    }
    private val status = context.editorText("").apply {
        id = R.id.caption_status
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val frame = context.editorText("").apply { id = R.id.caption_frame }
    private val ledger = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; id = R.id.caption_cue_list }
    private val add = context.editorButton(context.getString(R.string.caption_add)).apply { id = R.id.caption_add }
    private val delete = context.editorButton(context.getString(R.string.caption_delete)).apply { id = R.id.caption_delete }
    private val review = context.editorButton(context.getString(R.string.caption_review)).apply { id = R.id.caption_review }
    private val apply = context.editorButton(context.getString(R.string.caption_apply), primary = true).apply { id = R.id.caption_apply }
    private val undo = context.editorButton(context.getString(R.string.editor_ui_undo)).apply { id = R.id.caption_undo }
    private val redo = context.editorButton(context.getString(R.string.editor_ui_redo)).apply { id = R.id.caption_redo }
    private val back = context.editorButton(context.getString(R.string.caption_back)).apply { id = R.id.caption_back }
    private val discard = context.editorButton(context.getString(R.string.caption_discard)).apply { id = R.id.caption_discard }
    private val retry = context.editorButton(context.getString(R.string.caption_retry)).apply { id = R.id.caption_retry }
    private val setStart = context.editorButton(context.getString(R.string.caption_set_start)).apply { id = R.id.caption_set_start }
    private val setEnd = context.editorButton(context.getString(R.string.caption_set_end)).apply { id = R.id.caption_set_end }
    private val split = context.editorButton(context.getString(R.string.caption_split_at_time)).apply { id = R.id.caption_split_at_time }
    private val merge = context.editorButton(context.getString(R.string.caption_merge_next)).apply { id = R.id.caption_merge_next }
    private val importSrt = context.editorButton(context.getString(R.string.caption_import_srt)).apply { id = R.id.caption_import_srt }
    private val importVtt = context.editorButton(context.getString(R.string.caption_import_vtt)).apply { id = R.id.caption_import_vtt }
    private val exportSrt = context.editorButton(context.getString(R.string.caption_export_srt)).apply { id = R.id.caption_export_srt }
    private val exportVtt = context.editorButton(context.getString(R.string.caption_export_vtt)).apply { id = R.id.caption_export_vtt }
    private val importReceipt = context.editorText("").apply { id = R.id.caption_import_receipt; setTextIsSelectable(true) }
    private val reviewImport = context.editorButton(context.getString(R.string.caption_import_replace_review)).apply { id = R.id.caption_import_review }
    private val retryImport = context.editorButton(context.getString(R.string.caption_import_retry)).apply { id = R.id.caption_import_retry }
    private val discardImport = context.editorButton(context.getString(R.string.caption_import_discard)).apply { id = R.id.caption_import_discard }
    private val resumeSidecar = context.editorButton(context.getString(R.string.caption_sidecar_review)).apply { id = R.id.caption_sidecar_review }
    private val discardSidecar = context.editorButton(context.getString(R.string.caption_sidecar_cancel)).apply { id = R.id.caption_sidecar_cancel }
    private var binding = false
    private var rowIds = emptyList<String>()
    private val timeControls = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    var onSelect: ((String) -> Unit)? = null
    var onAdd: (() -> Unit)? = null
    var onDelete: (() -> Unit)? = null
    var onReview: (() -> Unit)? = null
    var onApply: (() -> Unit)? = null
    var onRetry: (() -> Unit)? = null
    var onHistory: ((Boolean) -> Unit)? = null
    var onBack: (() -> Unit)? = null
    var onDiscard: (() -> Unit)? = null
    var onProjectTime: ((TitleTextState) -> Unit)? = null
    var onBoundary: ((TitleNumber) -> Unit)? = null
    var onSplit: (() -> Unit)? = null
    var onMerge: (() -> Unit)? = null
    var onImport: ((SubtitleFormat) -> Unit)? = null
    var onExport: ((SubtitleFormat) -> Unit)? = null
    var onReviewImport: (() -> Unit)? = null
    var onRetryImport: (() -> Unit)? = null
    var onDiscardImport: (() -> Unit)? = null
    var onResumeSidecar: (() -> Unit)? = null
    var onDiscardSidecar: (() -> Unit)? = null

    init {
        id = R.id.caption_editor
        isFillViewport = true
        isSaveEnabled = false
        titleEditor.textInput.id = R.id.caption_text
        titleEditor.findViewById<View>(R.id.editor_title_start_input).id = R.id.caption_start_input
        titleEditor.findViewById<View>(R.id.editor_title_end_input).id = R.id.caption_end_input
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.editorDp(16), context.editorDp(8), context.editorDp(16), context.editorDp(24))
            addView(context.editorText(context.getString(R.string.caption_entry), heading = true))
            addView(context.editorText(context.getString(R.string.caption_help)))
            addView(EditorPreviewFrame(context).apply {
                setPreviewContent(image)
                previewStage.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    context.editorDp(if (resources.configuration.fontScale >= 1.5f) 96 else 160))
            })
            addView(frame)
            addView(status)
            addView(context.editorText(context.getString(R.string.caption_exchange_help)))
            addView(context.editorActionGrid(importSrt, importVtt))
            addView(context.editorActionGrid(exportSrt, exportVtt))
            addView(resumeSidecar)
            addView(discardSidecar)
            addView(importReceipt)
            addView(reviewImport)
            addView(context.editorActionGrid(retryImport, discardImport))
            addView(ledger)
            addView(context.editorActionGrid(add, delete))
            addView(titleEditor)
            timeControls.addView(TextInputLayout(context).apply {
                hint = context.getString(R.string.caption_time_label)
                boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
                addView(projectTime)
            })
            timeControls.addView(context.editorActionGrid(setStart, setEnd))
            timeControls.addView(context.editorText(context.getString(R.string.caption_operations_help)))
            timeControls.addView(context.editorActionGrid(split, merge))
            addView(timeControls)
            addView(context.editorActionGrid(review, apply))
            addView(retry)
            addView(discard)
            addView(context.editorActionGrid(undo, redo))
            addView(back)
        })
        add.setOnClickListener { onAdd?.invoke() }
        delete.setOnClickListener { onDelete?.invoke() }
        review.setOnClickListener { onReview?.invoke() }
        apply.setOnClickListener { onApply?.invoke() }
        retry.setOnClickListener { onRetry?.invoke() }
        undo.setOnClickListener { onHistory?.invoke(false) }
        redo.setOnClickListener { onHistory?.invoke(true) }
        back.setOnClickListener { onBack?.invoke() }
        discard.setOnClickListener { onDiscard?.invoke() }
        projectTime.onRawChanged = { if (!binding) onProjectTime?.invoke(it) }
        setStart.setOnClickListener { onBoundary?.invoke(TitleNumber.START) }
        setEnd.setOnClickListener { onBoundary?.invoke(TitleNumber.END) }
        split.setOnClickListener { onSplit?.invoke() }
        merge.setOnClickListener { onMerge?.invoke() }
        importSrt.setOnClickListener { onImport?.invoke(SubtitleFormat.SRT) }
        importVtt.setOnClickListener { onImport?.invoke(SubtitleFormat.WEBVTT) }
        exportSrt.setOnClickListener { onExport?.invoke(SubtitleFormat.SRT) }
        exportVtt.setOnClickListener { onExport?.invoke(SubtitleFormat.WEBVTT) }
        reviewImport.setOnClickListener { onReviewImport?.invoke() }
        retryImport.setOnClickListener { onRetryImport?.invoke() }
        discardImport.setOnClickListener { onDiscardImport?.invoke() }
        resumeSidecar.setOnClickListener { onResumeSidecar?.invoke() }
        discardSidecar.setOnClickListener { onDiscardSidecar?.invoke() }
    }

    fun bindExchange(pending: PendingSubtitleImport?, picker: Boolean, busy: Boolean, blocked: Boolean,
                     savedTrack: Boolean, sidecarReview: Boolean = false, sidecarPicker: Boolean = false) {
        importSrt.isEnabled = !busy && !blocked && pending == null
        importVtt.isEnabled = importSrt.isEnabled
        exportSrt.isEnabled = !busy && !blocked && pending == null && savedTrack
        exportVtt.isEnabled = exportSrt.isEnabled
        importReceipt.editorVisible(pending != null || picker)
        importReceipt.text = pending?.receipt() ?: if (picker) context.getString(R.string.caption_import_picker_pending) else ""
        reviewImport.editorVisible(pending != null && !pending.reviewConfirmed)
        reviewImport.isEnabled = !busy && pending?.result?.canImport == true && pending.error == null
        retryImport.editorVisible(pending != null && !pending.reviewConfirmed)
        retryImport.isEnabled = !busy
        discardImport.editorVisible(pending != null || picker)
        discardImport.isEnabled = !busy
        resumeSidecar.editorVisible(sidecarReview)
        resumeSidecar.isEnabled = !busy && !sidecarPicker
        discardSidecar.editorVisible(sidecarReview)
        discardSidecar.isEnabled = !busy
        if (pending != null && !pending.reviewConfirmed || picker) {
            listOf(add, delete, split, merge, review, apply, undo, redo, back, discard, retry).forEach { it.isEnabled = false }
            projectTime.isEnabled = false
            titleEditor.isEnabled = false
        } else titleEditor.isEnabled = true
        if (pending != null) {
            split.isEnabled = false
            merge.isEnabled = false
            undo.isEnabled = false
            redo.isEnabled = false
            back.isEnabled = false
        }
    }

    fun bind(raw: ManualCaptionDraft, edit: ProjectEditState, hasDraft: Boolean, busy: Boolean,
             blocked: Boolean, message: String?, frameReceipt: String?, canApply: Boolean,
             failed: Boolean, recoveryFailure: Boolean, imported: Boolean = false) {
        binding = true
        try {
            val stale = raw.isStale(edit)
            val valid = runCatching {
                raw.change().also { it.track?.let { track -> requireCaptionIntervals(track, edit.project.outputDurationUs) } }
            }.isSuccess
            val editable = !busy && !blocked && !raw.submitted && !stale && !recoveryFailure && !imported
            val idle = !busy && !blocked
            val rows = raw.cues.sortedBy { it.numbers[TitleNumber.START]?.toLongOrNull() ?: Long.MAX_VALUE }
            if (rows.map { it.titleId } != rowIds) {
                ledger.removeAllViews()
                if (rows.isEmpty()) ledger.addView(context.editorText(context.getString(R.string.caption_empty)))
                rows.forEach { cue ->
                    ledger.addView(context.editorButton("").apply {
                        tag = cue.titleId
                        isCheckable = true
                        setOnClickListener { onSelect?.invoke(cue.titleId) }
                    })
                }
                rowIds = rows.map { it.titleId }
            } else if (rows.isEmpty() && ledger.childCount == 0) {
                ledger.addView(context.editorText(context.getString(R.string.caption_empty)))
            }
            rows.forEachIndexed { index, cue ->
                val button = ledger.getChildAt(index) as MaterialButton
                val start = cue.numbers.getValue(TitleNumber.START)
                val end = cue.numbers.getValue(TitleNumber.END)
                val startUs = start.toLongOrNull()
                val endUs = end.toLongOrNull()
                val label = if (startUs != null && endUs != null) context.getString(R.string.caption_row,
                    index + 1, EditorTimeDisplay.tenths(startUs).toPlainString(),
                    EditorTimeDisplay.tenths(endUs).toPlainString(), cue.text.text)
                else context.getString(R.string.caption_row_invalid, index + 1, start, end, cue.text.text)
                button.text = label
                button.contentDescription = context.getString(R.string.caption_edit, index + 1) + "\n" + label
                button.isChecked = cue.titleId == raw.selectedCueId
                button.isEnabled = idle && !recoveryFailure
            }
            val selected = raw.selected
            titleEditor.editorVisible(selected != null)
            timeControls.editorVisible(selected != null)
            if (selected != null) titleEditor.bind(TitleEditorUiState(
                token = EditorWidgetToken(edit.project.id, edit.revision, edit.selectedClipId, raw.token.generation),
                title = null, durationUs = edit.project.outputDurationUs, draft = selected,
                saveState = if (busy) EditorWidgetSaveState.SAVING else if (stale) EditorWidgetSaveState.STALE
                    else if (failed) EditorWidgetSaveState.FAILED else if (hasDraft) EditorWidgetSaveState.DRAFT else EditorWidgetSaveState.SAVED,
                enabled = idle && !recoveryFailure, readOnly = !editable,
            ))
            if (projectTime.snapshot() != raw.projectTime) projectTime.restore(raw.projectTime)
            projectTime.isEnabled = editable
            setStart.isEnabled = editable
            setEnd.isEnabled = editable
            split.isEnabled = editable && selected != null
            merge.isEnabled = editable && selected != null
            add.isEnabled = editable && raw.cues.size < 32
            delete.isEnabled = editable && selected != null
            review.isEnabled = editable && hasDraft && !raw.isComposing
            apply.isEnabled = idle && !raw.submitted && !stale && !recoveryFailure && valid && !raw.isComposing && canApply
            retry.editorVisible(failed || raw.submitted)
            retry.isEnabled = idle && !raw.isComposing && !recoveryFailure
            discard.editorVisible(hasDraft || recoveryFailure)
            discard.isEnabled = idle
            undo.isEnabled = idle && edit.cursor > 0
            redo.isEnabled = idle && edit.cursor < edit.history.size
            back.isEnabled = idle
            status.text = message.orEmpty()
            frame.text = frameReceipt.orEmpty()
        } finally { binding = false }
    }

    fun capture(raw: ManualCaptionDraft): ManualCaptionDraft {
        val selected = titleEditor.captureRawDraft()
        val captured = if (selected != null && raw.selectedCueId == selected.titleId) raw.withCue(selected) else raw
        return captured.copy(projectTime = projectTime.snapshot(), projectTimeFocused = projectTime.hasFocus())
    }

    fun invalidateReview() {
        image.setTag(R.id.caption_presentation, null)
        frame.text = ""
    }
}
