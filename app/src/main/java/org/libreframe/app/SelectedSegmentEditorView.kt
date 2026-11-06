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
    val timeline = ProjectTimelineView(context)
    private val timelineSummary = context.editorText("").apply {
        id = R.id.segment_timeline_summary
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val zoomIn = context.editorButton(context.getString(R.string.timeline_zoom_in)).apply {
        id = R.id.segment_timeline_zoom_in
    }
    private val zoomOut = context.editorButton(context.getString(R.string.timeline_zoom_out)).apply {
        id = R.id.segment_timeline_zoom_out
    }
    private val panEarlier = context.editorButton(context.getString(R.string.timeline_pan_earlier)).apply {
        id = R.id.segment_timeline_pan_earlier
    }
    private val panLater = context.editorButton(context.getString(R.string.timeline_pan_later)).apply {
        id = R.id.segment_timeline_pan_later
    }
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
    private val speed = context.editorButton(context.getString(R.string.segment_speed)).apply { id = R.id.segment_speed }
    private val delete = context.editorButton(context.getString(R.string.selected_delete_entry)).apply { id = R.id.segment_delete }
    private val duplicate = context.editorButton(context.getString(R.string.segment_duplicate)).apply { id = R.id.segment_duplicate }
    private val mergeNext = context.editorButton(context.getString(R.string.selected_merge_heading)).apply { id = R.id.segment_merge_next }
    private val transition = context.editorButton(context.getString(R.string.transition_heading)).apply { id = R.id.segment_transition }
    private val videoOverlay = context.editorButton(context.getString(R.string.video_overlay_heading)).apply { id = R.id.sequence_video_overlay }
    private val transitionStatus = context.editorText("").apply {
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val trim = context.editorButton(context.getString(R.string.selected_trim_entry)).apply { id = R.id.segment_trim }
    private val appendVideo = context.editorButton(context.getString(R.string.selected_append_heading)).apply { id = R.id.segment_append_video }
    private val moveEarlier = context.editorButton(context.getString(R.string.segment_move_earlier)).apply {
        id = R.id.segment_move_earlier
    }
    private val moveLater = context.editorButton(context.getString(R.string.segment_move_later)).apply {
        id = R.id.segment_move_later
    }
    private val numericToggle = context.editorButton(context.getString(R.string.segment_numeric)).apply {
        id = R.id.segment_numeric
        isCheckable = true
    }
    private val numeric = LinearLayout(context).apply { orientation = VERTICAL }
    val timelineTimeInput = TextInputEditText(context).apply {
        id = R.id.segment_timeline_time_input
        isSaveEnabled = false
        inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED
        filters = arrayOf(InputFilter.LengthFilter(128))
        minHeight = context.editorDp(56)
        contentDescription = context.getString(R.string.timeline_go_label)
    }
    private val timelineGo = context.editorButton(context.getString(R.string.timeline_go)).apply {
        id = R.id.segment_timeline_go
    }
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
    private val graphics = context.editorButton(context.getString(R.string.graphics_entry)).apply { id = R.id.graphics_entry }
    private val picture = context.editorButton(context.getString(R.string.segment_picture)).apply { id = R.id.segment_picture_entry }
    private val sound = context.editorButton(context.getString(R.string.selected_sound_entry)).apply { id = R.id.segment_sound }
    private val projectTitle = context.editorButton(context.getString(R.string.sequence_title_entry)).apply { id = R.id.sequence_title_entry }
    private val manualCaptions = context.editorButton(context.getString(R.string.caption_entry)).apply { id = R.id.segment_manual_captions }
    private val projectMusic = context.editorButton(context.getString(R.string.sequence_music_entry)).apply { id = R.id.sequence_music_entry }
    private val retryMedia = context.editorButton(context.getString(R.string.segment_retry_media)).apply { id = R.id.segment_retry_media }
    private val returnEditor = context.editorButton(context.getString(R.string.segment_return_editor)).apply { id = R.id.segment_return_editor }
    private val back = context.editorButton(context.getString(R.string.segment_back)).apply { id = R.id.segment_back }
    private var binding = false
    private var rowIds = emptyList<String>()
    private var latestState: SelectedSegmentUiState? = null

    var onSelect: ((String) -> Unit)? = null
    var onTimelineSeek: ((Int) -> Unit)? = null
    var onStep: ((Int) -> Unit)? = null
    var onSplitShown: (() -> Unit)? = null
    var onSpeed: (() -> Unit)? = null
    var onDelete: (() -> Unit)? = null
    var onDuplicate: (() -> Unit)? = null
    var onMergeNext: (() -> Unit)? = null
    var onTransition: (() -> Unit)? = null
    var onVideoOverlay: (() -> Unit)? = null
    var onTrim: (() -> Unit)? = null
    var onAppendVideo: (() -> Unit)? = null
    var onMove: ((Int) -> Unit)? = null
    var onRawChanged: ((String) -> Unit)? = null
    var onReviewNumeric: (() -> Unit)? = null
    var onApply: (() -> Unit)? = null
    var onRetry: (() -> Unit)? = null
    var onDiscard: (() -> Unit)? = null
    var onHistory: ((Boolean) -> Unit)? = null
    var onExport: (() -> Unit)? = null
    var onGraphics: (() -> Unit)? = null
    var onPicture: (() -> Unit)? = null
    var onSound: (() -> Unit)? = null
    var onTitle: (() -> Unit)? = null
    var onManualCaptions: (() -> Unit)? = null
    var onMusic: (() -> Unit)? = null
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
        addView(context.editorText(context.getString(R.string.timeline_heading), heading = true))
        addView(timeline, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(timelineSummary)
        addView(EditorActionGrid(context).apply { addView(zoomIn); addView(zoomOut) })
        addView(EditorActionGrid(context).apply { addView(panEarlier); addView(panLater) })
        addView(context.editorText(context.getString(R.string.timeline_help)))
        addView(EditorActionGrid(context).apply { addView(previous); addView(next) })
        addView(EditorActionGrid(context).apply { addView(split); addView(speed); addView(duplicate); addView(delete) })
        addView(trim)
        addView(mergeNext)
        addView(transition)
        addView(transitionStatus)
        addView(appendVideo)
        addView(EditorActionGrid(context).apply { addView(moveEarlier); addView(moveLater) })
        addView(status)
        addView(numericToggle)
        numeric.addView(TextInputLayout(context).apply {
            hint = context.getString(R.string.timeline_go_label)
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            addView(timelineTimeInput)
        })
        numeric.addView(timelineGo)
        numeric.addView(context.editorText(context.getString(R.string.timeline_go_help)))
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
        addView(EditorActionGrid(context).apply { addView(picture); addView(graphics) })
        addView(sound)
        addView(EditorActionGrid(context).apply { addView(projectTitle); addView(projectMusic) })
        addView(manualCaptions)
        addView(videoOverlay)
        addView(retryMedia)
        addView(context.editorText(context.getString(R.string.segment_scope)))
        addView(returnEditor)
        addView(back)
        timeline.onSeekRequested = { onTimelineSeek?.invoke(it) }
        timeline.onProposedFrameChanged = { timelineSummary.text = timeline.summary() }
        timeline.onViewportChanged = ::bindTimelineControls
        zoomIn.setOnClickListener { timeline.zoom(true) }
        zoomOut.setOnClickListener { timeline.zoom(false) }
        panEarlier.setOnClickListener { timeline.pan(-1) }
        panLater.setOnClickListener { timeline.pan(1) }
        timelineGo.setOnClickListener {
            timelineTimeInput.text.toString().toLongOrNull()?.let { timeline.requestTime(it) }
        }
        previous.setOnClickListener { onStep?.invoke(-1) }
        next.setOnClickListener { onStep?.invoke(1) }
        split.setOnClickListener { onSplitShown?.invoke() }
        speed.setOnClickListener { onSpeed?.invoke() }
        delete.setOnClickListener { onDelete?.invoke() }
        duplicate.setOnClickListener { onDuplicate?.invoke() }
        mergeNext.setOnClickListener { onMergeNext?.invoke() }
        transition.setOnClickListener { onTransition?.invoke() }
        videoOverlay.setOnClickListener { onVideoOverlay?.invoke() }
        trim.setOnClickListener { onTrim?.invoke() }
        appendVideo.setOnClickListener { onAppendVideo?.invoke() }
        moveEarlier.setOnClickListener { onMove?.invoke(-1) }
        moveLater.setOnClickListener { onMove?.invoke(1) }
        numericToggle.setOnClickListener { numeric.editorVisible(numericToggle.isChecked) }
        reviewNumeric.setOnClickListener { onReviewNumeric?.invoke() }
        apply.setOnClickListener { onApply?.invoke() }
        retry.setOnClickListener { onRetry?.invoke() }
        discard.setOnClickListener { onDiscard?.invoke() }
        undo.setOnClickListener { onHistory?.invoke(false) }
        redo.setOnClickListener { onHistory?.invoke(true) }
        export.setOnClickListener { onExport?.invoke() }
        graphics.setOnClickListener { onGraphics?.invoke() }
        picture.setOnClickListener { onPicture?.invoke() }
        sound.setOnClickListener { onSound?.invoke() }
        projectTitle.setOnClickListener { onTitle?.invoke() }
        manualCaptions.setOnClickListener { onManualCaptions?.invoke() }
        projectMusic.setOnClickListener { onMusic?.invoke() }
        retryMedia.setOnClickListener { onRetryMedia?.invoke() }
        returnEditor.setOnClickListener { onReturnEditor?.invoke() }
        back.setOnClickListener { onBack?.invoke() }
        timeInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) { if (!binding) onRawChanged?.invoke(s.toString()) }
        })
        timelineTimeInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) { bindTimelineControls() }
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
                    seconds(clip.sourceStartUs), seconds(clip.sourceEndUs), seconds(clip.durationUs)) +
                    "\n" + context.getString(R.string.segment_speed_current, speedLabel(clip.speed))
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
                    seconds(item.projectStartUs), seconds(item.projectEndUs), frameCountLabel(state, item)) +
                    "\n" + context.getString(R.string.segment_speed_current, speedLabel(item.speed))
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
                state.presented?.let { frame ->
                    state.plan?.transitionFrameDescription(frame.frameIndex) ?:
                        context.getString(R.string.segment_exact_frame, frame.frameIndex + 1,
                            frame.projectTimeUs, frame.sourceTimeUs)
                },
                state.review?.receiptText,
                state.speedReview?.receiptText,
            ).joinToString("\n")
            status.text = listOfNotNull(state.message, state.mediaError,
                context.getString(if (state.pendingSpeed != null) R.string.segment_speed_review_ready
                    else R.string.segment_review_ready).takeIf {
                        state.canApply && state.review?.alreadyAccepted != true && state.speedReview?.alreadyAccepted != true
                    },
                state.review?.diagnostics?.takeIf { it.isNotEmpty() }?.joinToString("\n"),
                state.speedReview?.diagnostics?.takeIf { it.isNotEmpty() }?.joinToString("\n")).joinToString("\n")
            previous.isEnabled = state.canStep && state.frameIndex > 0 &&
                state.frameIndex < (state.plan?.schedule?.frameCount ?: 0) &&
                state.plan?.schedule?.frame(state.frameIndex - 1)?.clipId == state.edit.selectedClipId
            next.isEnabled = state.canStep && state.frameIndex + 1 < (state.plan?.schedule?.frameCount ?: 0) &&
                state.plan?.schedule?.frame(state.frameIndex + 1)?.clipId == state.edit.selectedClipId
            split.isEnabled = state.canSplitShownFrame
            speed.isEnabled = state.canChooseSpeed
            delete.isEnabled = state.canNavigate && !state.hasPendingEdit && state.selectedClip != null &&
                sequence.clips.size > 1
            val selectedIndex = sequence.clips.indexOfFirst { it.id == state.edit.selectedClipId }
            val canMove = state.canNavigate && !state.hasPendingEdit && selectedIndex >= 0
            moveEarlier.isEnabled = canMove && selectedIndex > 0
            duplicate.isEnabled = canMove && selectedIndex >= 0
            trim.isEnabled = canMove
            mergeNext.isEnabled = canMove && selectedIndex < sequence.clips.lastIndex
            transition.isEnabled = state.canOpenTransition
            transitionStatus.text = sequence.crossDissolve?.let { dissolve ->
                context.getString(R.string.transition_status_saved,
                    sequence.clips.indexOfFirst { it.id == dissolve.outgoingClipId } + 1,
                    sequence.clips.indexOfFirst { it.id == dissolve.incomingClipId } + 1)
            } ?: context.getString(R.string.transition_status_none)
            appendVideo.isEnabled = state.canNavigate && !state.hasPendingEdit &&
                state.edit.project.videoSources.size < 2 && sequence.clips.size < 10
            moveLater.isEnabled = canMove && selectedIndex < sequence.clips.lastIndex
            numericToggle.isEnabled = !state.busy
            reviewNumeric.isEnabled = state.canNavigate && state.canEditRaw && state.selectedClip != null
            apply.editorVisible(state.hasPendingEdit)
            apply.text = context.getString(if (state.pendingSpeed != null) {
                if (state.speedReview?.alreadyAccepted == true) R.string.segment_speed_reconcile else R.string.segment_speed_apply
            } else if (state.review?.alreadyAccepted == true) R.string.segment_reconcile else R.string.segment_apply)
            apply.isEnabled = state.canApply
            retry.editorVisible(state.hasPendingEdit)
            retry.text = context.getString(if (state.pendingSpeed != null) R.string.segment_speed_retry else R.string.segment_retry)
            retry.isEnabled = state.canNavigate
            discard.editorVisible(state.hasPendingEdit)
            discard.text = context.getString(if (state.pendingSpeed != null) R.string.segment_speed_discard else R.string.segment_discard)
            discard.isEnabled = state.canNavigate
            undo.isEnabled = state.canNavigate && state.edit.cursor > 0
            redo.isEnabled = state.canNavigate && state.edit.cursor < state.edit.history.size
            export.isEnabled = state.canExport
            graphics.isEnabled = state.canNavigate && !state.hasPendingEdit
            videoOverlay.isEnabled = state.canOpenVideoOverlay
            picture.isEnabled = state.canNavigate && !state.hasPendingEdit && state.selectedClip != null
            sound.isEnabled = state.canNavigate && !state.hasPendingEdit && state.selectedClip != null
            projectTitle.isEnabled = state.canNavigate && !state.hasPendingEdit
            manualCaptions.isEnabled = state.canNavigate && !state.hasPendingEdit
            projectMusic.isEnabled = state.canNavigate && !state.hasPendingEdit
            retryMedia.isEnabled = state.canNavigate && !state.hasPendingEdit
            returnEditor.editorVisible(state.edit.project.supportsSingleClipWorkflow)
            returnEditor.isEnabled = state.canNavigate
            back.isEnabled = state.canNavigate
            preview.bind(EditorPreviewUiState(
                aspectRatio = state.plan?.profile?.let { it.width.toDouble() / it.height },
                description = context.getString(R.string.segment_preview_description),
                precisionText = context.getString(R.string.segment_preview_precision),
                loading = state.busy && !state.hasPendingEdit,
                error = state.mediaError,
                positionText = state.presented?.let {
                    state.plan?.transitionFrameDescription(it.frameIndex) ?:
                        context.getString(R.string.segment_frame_position, it.frameIndex + 1,
                            seconds(it.projectTimeUs), seconds(it.sourceTimeUs))
                },
            ))
            image.setTag(R.id.segment_presentation, state.presented)
            timeline.bind(state)
            bindTimelineControls()
        } finally { binding = false }
    }

    private fun bindTimelineControls() {
        val state = latestState
        val canView = state?.busy != true && timeline.viewport != null
        timelineSummary.text = timeline.summary()
        zoomIn.isEnabled = canView && timeline.canZoom(true)
        zoomOut.isEnabled = canView && timeline.canZoom(false)
        panEarlier.isEnabled = canView && timeline.canPan(-1)
        panLater.isEnabled = canView && timeline.canPan(1)
        timelineTimeInput.isEnabled = state?.canStep == true
        timelineGo.isEnabled = state?.canStep == true &&
            timelineTimeInput.text.toString().toLongOrNull()?.let { it in 0 until state.edit.project.sequence.durationUs } == true
    }

    private fun seconds(timeUs: Long): String = EditorTimeDisplay.tenths(timeUs).toPlainString()

    private fun speedLabel(speed: ClipSpeed): String = when (speed) {
        ClipSpeed.HALF -> context.getString(R.string.segment_speed_half)
        ClipSpeed.NORMAL -> context.getString(R.string.segment_speed_normal)
        ClipSpeed.DOUBLE -> context.getString(R.string.segment_speed_double)
    }

    private fun frameCountLabel(state: SelectedSegmentUiState, clip: SequenceClip): String {
        val plan = state.plan?.takeIf { it.project == state.edit.project && it.projectRevision == state.edit.revision }
            ?: return context.getString(R.string.segment_frames_unavailable)
        val count = (0 until plan.schedule.frameCount).count { plan.schedule.frame(it).clipId == clip.id }
        return if (count > 0) resources.getQuantityString(R.plurals.segment_frame_count, count, count)
            else context.getString(R.string.segment_frames_unavailable)
    }
}
