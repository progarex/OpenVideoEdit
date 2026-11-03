package org.libreframe.app

import android.content.Context
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout

internal class SelectedSegmentEditorView(context: Context) : LinearLayout(context) {
    val preview = EditorPreviewFrame(context)
    val image = ImageView(context).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
    private val heading = context.editorText("", heading = true)
    private val selected = context.editorText("")
    private val clips = LinearLayout(context).apply { orientation = VERTICAL; id = R.id.segment_clip_list }
    private val status = context.editorText("").apply {
        id = R.id.segment_status
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val previous = context.editorButton(context.getString(R.string.segment_previous)).apply { id = R.id.segment_previous }
    private val next = context.editorButton(context.getString(R.string.segment_next)).apply { id = R.id.segment_next }
    private val split = context.editorButton(context.getString(R.string.segment_split_shown), primary = true).apply {
        id = R.id.segment_split_shown
    }
    private val numericToggle = context.editorButton(context.getString(R.string.segment_numeric)).apply {
        id = R.id.segment_numeric
        isCheckable = true
    }
    private val numeric = LinearLayout(context).apply { orientation = VERTICAL }
    private val exactSummary = context.editorText("").apply { id = R.id.segment_exact_summary }
    val timeInput = TextInputEditText(context).apply {
        id = R.id.segment_time_input
        isSaveEnabled = false
        inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED
        filters = arrayOf(InputFilter.LengthFilter(128))
        minHeight = context.editorDp(56)
        contentDescription = context.getString(R.string.segment_project_us)
    }
    private val reviewNumeric = context.editorButton(context.getString(R.string.segment_review_numeric)).apply {
        id = R.id.segment_review_numeric
    }
    private val apply = context.editorButton(context.getString(R.string.segment_apply), primary = true).apply { id = R.id.segment_apply }
    private val retry = context.editorButton(context.getString(R.string.segment_retry)).apply { id = R.id.segment_retry }
    private val discard = context.editorButton(context.getString(R.string.segment_discard)).apply { id = R.id.segment_discard }
    private val undo = context.editorButton(context.getString(R.string.editor_ui_undo)).apply { id = R.id.segment_undo }
    private val redo = context.editorButton(context.getString(R.string.editor_ui_redo)).apply { id = R.id.segment_redo }
    private val export = context.editorButton(context.getString(R.string.segment_export)).apply { id = R.id.segment_export }
    private val retryMedia = context.editorButton(context.getString(R.string.segment_retry_media)).apply { id = R.id.segment_retry_media }
    private val returnEditor = context.editorButton(context.getString(R.string.segment_return_editor)).apply { id = R.id.segment_return_editor }
    private val back = context.editorButton(context.getString(R.string.segment_back)).apply { id = R.id.segment_back }
    private var binding = false
    private var rowIds = emptyList<String>()
    private var latestState: SelectedSegmentUiState? = null

    var onSelect: ((String) -> Unit)? = null
    var onStep: ((Int) -> Unit)? = null
    var onSplitShown: (() -> Unit)? = null
    var onRawChanged: ((String) -> Unit)? = null
    var onReviewNumeric: (() -> Unit)? = null
    var onApply: (() -> Unit)? = null
    var onRetry: (() -> Unit)? = null
    var onDiscard: (() -> Unit)? = null
    var onHistory: ((Boolean) -> Unit)? = null
    var onExport: (() -> Unit)? = null
    var onRetryMedia: (() -> Unit)? = null
    var onReturnEditor: (() -> Unit)? = null
    var onBack: (() -> Unit)? = null
    val numericExpanded: Boolean get() = numericToggle.isChecked

    init {
        id = R.id.segment_editor
        orientation = VERTICAL
        setPadding(context.editorDp(16), context.editorDp(8), context.editorDp(16), context.editorDp(24))
        selected.id = R.id.segment_selected
        preview.setPreviewContent(image)
        preview.previewStage.layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
            context.editorDp(if (resources.configuration.fontScale >= 1.5f) 128 else 240))
        addView(heading)
        addView(selected)
        addView(clips)
        addView(preview)
        addView(EditorActionGrid(context).apply { addView(previous); addView(next) })
        addView(split)
        addView(status)
        addView(numericToggle)
        numeric.addView(exactSummary)
        numeric.addView(TextInputLayout(context).apply {
            hint = context.getString(R.string.segment_project_us)
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            addView(timeInput)
        })
        numeric.addView(context.editorText(context.getString(R.string.segment_numeric_notice)))
        numeric.addView(reviewNumeric)
        addView(numeric)
        numeric.editorVisible(false)
        addView(apply)
        addView(retry)
        addView(discard)
        addView(EditorActionGrid(context).apply { addView(undo); addView(redo) })
        addView(export)
        addView(retryMedia)
        addView(context.editorText(context.getString(R.string.segment_scope)))
        addView(returnEditor)
        addView(back)
        previous.setOnClickListener { onStep?.invoke(-1) }
        next.setOnClickListener { onStep?.invoke(1) }
        split.setOnClickListener { onSplitShown?.invoke() }
        numericToggle.setOnClickListener { numeric.editorVisible(numericToggle.isChecked) }
        reviewNumeric.setOnClickListener { onReviewNumeric?.invoke() }
        apply.setOnClickListener { onApply?.invoke() }
        retry.setOnClickListener { onRetry?.invoke() }
        discard.setOnClickListener { onDiscard?.invoke() }
        undo.setOnClickListener { onHistory?.invoke(false) }
        redo.setOnClickListener { onHistory?.invoke(true) }
        export.setOnClickListener { onExport?.invoke() }
        retryMedia.setOnClickListener { onRetryMedia?.invoke() }
        returnEditor.setOnClickListener { onReturnEditor?.invoke() }
        back.setOnClickListener { onBack?.invoke() }
        timeInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) { if (!binding) onRawChanged?.invoke(s.toString()) }
        })
    }

    fun setNumericExpanded(value: Boolean) {
        numericToggle.isChecked = value
        numeric.editorVisible(value)
    }

    fun bind(state: SelectedSegmentUiState) {
        latestState = state
        binding = true
        try {
            heading.text = state.edit.project.name
            val sequence = state.edit.project.sequence
            val clip = state.selectedClip
            val index = sequence.clips.indexOfFirst { it.id == clip?.id }
            selected.text = if (clip == null) context.getString(R.string.segment_select_prompt) else
                context.getString(R.string.segment_selected_summary, index + 1, sequence.clips.size,
                    frameCountLabel(state, clip), seconds(clip.projectStartUs), seconds(clip.projectEndUs),
                    seconds(clip.sourceStartUs), seconds(clip.sourceEndUs), seconds(clip.durationUs))
            val ids = sequence.clips.map { it.id }
            if (ids != rowIds) {
                clips.removeAllViews()
                ids.forEach { id ->
                    clips.addView(context.editorButton("").apply {
                        isCheckable = true
                        tag = id
                        setOnClickListener {
                            onSelect?.invoke(id)
                            latestState?.let { this@SelectedSegmentEditorView.bind(it) }
                        }
                    })
                }
                rowIds = ids
            }
            sequence.clips.forEachIndexed { position, item ->
                val row = clips.getChildAt(position) as com.google.android.material.button.MaterialButton
                val source = sequence.sources.first { it.id == item.sourceId }
                row.text = context.getString(R.string.segment_clip_label, position + 1, source.displayName,
                    seconds(item.projectStartUs), seconds(item.projectEndUs), frameCountLabel(state, item))
                row.isChecked = item.id == state.edit.selectedClipId
                row.contentDescription = row.text.toString() +
                    if (row.isChecked) context.getString(R.string.segment_selected_suffix) else ""
                row.isEnabled = state.canNavigate
            }
            if (timeInput.text.toString() != state.rawTime) {
                val cursor = timeInput.selectionStart.coerceAtLeast(0)
                timeInput.setText(state.rawTime)
                timeInput.setSelection(cursor.coerceAtMost(state.rawTime.length))
            }
            timeInput.isEnabled = state.canEditRaw
            exactSummary.text = listOfNotNull(
                clip?.let { context.getString(R.string.segment_exact_range, it.projectStartUs, it.projectEndUs,
                    it.sourceStartUs, it.sourceEndUs, it.durationUs) },
                state.presented?.let { context.getString(R.string.segment_exact_frame, it.frameIndex + 1,
                    it.projectTimeUs, it.sourceTimeUs) },
                state.review?.receiptText,
            ).joinToString("\n")
            status.text = listOfNotNull(state.message, state.mediaError,
                context.getString(R.string.segment_review_ready).takeIf { state.canApply && state.review?.alreadyAccepted != true },
                state.review?.diagnostics?.takeIf { it.isNotEmpty() }?.joinToString("\n")).joinToString("\n")
            previous.isEnabled = state.canStep && state.frameIndex > 0 &&
                state.frameIndex < (state.plan?.schedule?.frameCount ?: 0) &&
                state.plan?.schedule?.frame(state.frameIndex - 1)?.clipId == state.edit.selectedClipId
            next.isEnabled = state.canStep && state.frameIndex + 1 < (state.plan?.schedule?.frameCount ?: 0) &&
                state.plan?.schedule?.frame(state.frameIndex + 1)?.clipId == state.edit.selectedClipId
            split.isEnabled = state.canSplitShownFrame
            numericToggle.isEnabled = !state.busy
            reviewNumeric.isEnabled = state.canNavigate && state.canEditRaw && state.selectedClip != null
            apply.editorVisible(state.pending != null)
            apply.text = context.getString(if (state.review?.alreadyAccepted == true) R.string.segment_reconcile else R.string.segment_apply)
            apply.isEnabled = state.canApply
            retry.editorVisible(state.pending != null)
            retry.isEnabled = state.canNavigate
            discard.editorVisible(state.pending != null)
            discard.isEnabled = state.canNavigate
            undo.isEnabled = state.canNavigate && state.edit.cursor > 0
            redo.isEnabled = state.canNavigate && state.edit.cursor < state.edit.history.size
            export.isEnabled = state.canExport
            retryMedia.isEnabled = state.canNavigate && state.pending == null
            returnEditor.editorVisible(state.edit.project.supportsSingleClipWorkflow)
            returnEditor.isEnabled = state.canNavigate
            back.isEnabled = state.canNavigate
            preview.bind(EditorPreviewUiState(
                aspectRatio = state.plan?.profile?.let { it.width.toDouble() / it.height },
                description = context.getString(R.string.segment_preview_description),
                precisionText = context.getString(R.string.segment_preview_precision),
                loading = state.busy && state.pending == null,
                error = state.mediaError,
                positionText = state.presented?.let {
                    context.getString(R.string.segment_frame_position, it.frameIndex + 1,
                        seconds(it.projectTimeUs), seconds(it.sourceTimeUs))
                },
            ))
            image.setTag(R.id.segment_presentation, state.presented)
        } finally { binding = false }
    }

    private fun seconds(timeUs: Long): String = EditorTimeDisplay.tenths(timeUs).toPlainString()

    private fun frameCountLabel(state: SelectedSegmentUiState, clip: SequenceClip): String {
        val plan = state.plan?.takeIf { it.project == state.edit.project && it.projectRevision == state.edit.revision }
            ?: return context.getString(R.string.segment_frames_unavailable)
        val count = (0 until plan.schedule.frameCount).count { plan.schedule.frame(it).clipId == clip.id }
        return if (count > 0) resources.getQuantityString(R.plurals.segment_frame_count, count, count)
            else context.getString(R.string.segment_frames_unavailable)
    }
}
