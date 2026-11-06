package org.libreframe.app

import android.content.Context
import android.text.InputType
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import com.google.android.material.slider.RangeSlider
import com.google.android.material.slider.Slider
import com.google.android.material.textfield.TextInputLayout
import kotlin.math.roundToInt

internal class AudioEditorView(context: Context, private val musicOnly: Boolean = false) : LinearLayout(context) {
    private val sourceOn = context.editorRadio(context.getString(R.string.editor_audio_on),
        context.getString(R.string.editor_audio_source) + ": " + context.getString(R.string.editor_audio_on))
    private val sourceMuted = context.editorRadio(context.getString(R.string.editor_audio_muted),
        context.getString(R.string.editor_audio_source) + ": " + context.getString(R.string.editor_audio_muted))
    private val musicAsset = context.editorText("")
    private val sourceAsset = context.editorText("")
    private val musicBody = LinearLayout(context).apply { orientation = VERTICAL }
    private val lanePrimary = context.editorRadio(context.getString(R.string.editor_audio_lane_primary),
        context.getString(R.string.editor_audio_lane_primary)).apply { id = R.id.editor_audio_lane_primary }
    private val laneSecondary = context.editorRadio(context.getString(R.string.editor_audio_lane_secondary),
        context.getString(R.string.editor_audio_lane_secondary)).apply { id = R.id.editor_audio_lane_secondary }
    private val laneSummary = context.editorText("").apply { id = R.id.editor_audio_lanes }
    private val add = action(R.id.editor_audio_add, R.string.editor_audio_add)
    private val replace = action(R.id.editor_audio_replace, R.string.editor_audio_replace)
    private val relink = action(R.id.editor_audio_relink, R.string.editor_audio_relink)
    private val remove = action(R.id.editor_audio_remove, R.string.editor_audio_remove)
    private val retryAccess = action(R.id.editor_audio_retry_access, R.string.editor_audio_retry_access)
    private val discardSelection = action(R.id.editor_audio_discard_selection, R.string.editor_audio_discard_selection)
    private val range = RangeSlider(androidx.appcompat.view.ContextThemeWrapper(context, R.style.ThemeOverlay_Corto_EditorWidgets))
    private val times = context.editorText("")
    private val sliders = mutableMapOf<AudioNumber, Slider>()
    private val readouts = mutableMapOf<AudioNumber, android.widget.TextView>()
    private val inputs = mutableMapOf<AudioNumber, TitleTextInput>()
    private val inputLayouts = mutableMapOf<AudioNumber, TextInputLayout>()
    private val exactPanel = LinearLayout(context).apply { orientation = VERTICAL }
    private val exact = action(R.id.editor_audio_exact, R.string.editor_audio_exact)
    private val status = context.editorText("")
    private val summary = context.editorText("")
    private val details = action(R.id.editor_audio_details, R.string.editor_audio_details)
    private val receipt = context.editorText("")
    private val review = action(R.id.editor_audio_review, R.string.editor_audio_review)
    private val apply = action(R.id.editor_audio_apply, R.string.editor_audio_apply, primary = true)
    private val cancel = action(R.id.editor_audio_cancel, R.string.editor_audio_cancel)
    private val retry = action(R.id.editor_audio_retry, R.string.editor_audio_retry)
    private val listen = action(R.id.editor_audio_listen, R.string.editor_audio_listen)
    private val stop = action(R.id.editor_audio_stop, R.string.editor_audio_stop)
    private val auditionStatus = context.editorText("")
    private var state: AudioEditorUiState? = null
    private var draft: EditorAudioDraft? = null
    private var binding = false
    private var detailsExpanded = false
    private var gestureRestore: EditorAudioDraft? = null
    private var insertionError: String? = null

    var onDraftChanged: ((EditorAudioDraft) -> Unit)? = null
    var onPickerRequested: ((MusicPickerPurpose) -> Unit)? = null
    var onLaneRequested: ((Int) -> Unit)? = null
    var onRetryAccessRequested: (() -> Unit)? = null
    var onDiscardSelectionRequested: (() -> Unit)? = null
    var onReviewRequested: ((EditorAudioDraft) -> Unit)? = null
    var onApplyRequested: (() -> Unit)? = null
    var onCancelRequested: (() -> Unit)? = null
    var onListenRequested: (() -> Unit)? = null
    var onStopRequested: (() -> Unit)? = null

    init {
        id = R.id.editor_audio
        orientation = VERTICAL
        addView(context.editorText(context.getString(R.string.editor_audio_heading), heading = true))
        addView(laneSummary)
        lanePrimary.setOnClickListener { if (!binding) onLaneRequested?.invoke(0); refresh() }
        laneSecondary.setOnClickListener { if (!binding) onLaneRequested?.invoke(1); refresh() }
        addView(context.editorActionGrid(lanePrimary, laneSecondary).apply { singleSelection = true })
        val source = LinearLayout(context).apply { editorSurface() }
        source.addView(context.editorText(context.getString(R.string.editor_audio_source), heading = true))
        sourceAsset.id = R.id.editor_audio_source_asset
        source.addView(sourceAsset)
        sourceOn.id = R.id.editor_audio_source_on
        sourceMuted.id = R.id.editor_audio_source_muted
        sourceOn.setOnClickListener { edit { it.copy(muted = false) } }
        sourceMuted.setOnClickListener { edit { it.copy(muted = true) } }
        source.addView(context.editorActionGrid(sourceOn, sourceMuted).apply { singleSelection = true })
        addSlider(source, AudioNumber.SOURCE_GAIN)
        source.editorVisible(!musicOnly)
        addView(source)
        val music = LinearLayout(context).apply {
            editorSurface()
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = context.editorDp(12) }
        }
        music.addView(context.editorText(context.getString(R.string.editor_audio_music), heading = true))
        music.addView(context.editorText(context.getString(R.string.editor_audio_policy)))
        musicAsset.id = R.id.editor_audio_music_asset
        music.addView(musicAsset)
        add.setOnClickListener { onPickerRequested?.invoke(MusicPickerPurpose.ADD) }
        replace.setOnClickListener { onPickerRequested?.invoke(MusicPickerPurpose.REPLACE) }
        relink.setOnClickListener { onPickerRequested?.invoke(MusicPickerPurpose.RELINK) }
        remove.setOnClickListener {
            edit { it.copy(removeMusic = true) }
            status.setText(R.string.editor_audio_remove_notice)
        }
        retryAccess.setOnClickListener { onRetryAccessRequested?.invoke() }
        discardSelection.setOnClickListener { onDiscardSelectionRequested?.invoke() }
        music.addView(context.editorActionGrid(add, replace, relink, remove))
        music.addView(context.editorActionGrid(retryAccess, discardSelection))
        times.id = R.id.editor_audio_times
        musicBody.addView(times)
        range.id = R.id.editor_audio_range
        range.layoutDirection = View.LAYOUT_DIRECTION_LTR
        range.valueFrom = 0f
        range.valueTo = 1f
        range.values = listOf(0f, 1f)
        range.minimumHeight = context.editorDp(49)
        range.contentDescription = context.getString(R.string.editor_audio_range)
        range.setLabelFormatter { value ->
            draft?.musicSource?.durationUs?.let { EditorTimeDisplay.tenths(TrimRangeProjection.time(value, it)).toPlainString() }.orEmpty()
        }
        range.addOnChangeListener { _, value, user ->
            if (user && !binding) {
                val raw = draft ?: return@addOnChangeListener
                val duration = raw.musicSource?.durationUs ?: return@addOnChangeListener
                val start = raw.numbers.getValue(AudioNumber.START).toLongOrNull() ?: return@addOnChangeListener
                val end = raw.numbers.getValue(AudioNumber.END).toLongOrNull() ?: return@addOnChangeListener
                if (start >= 0 && start < end && end <= duration) {
                    val endpoint = if ((range.activeThumbIndex.takeIf { it >= 0 } ?: range.focusedThumbIndex) == 1)
                        TrimEndpoint.END else TrimEndpoint.START
                    val next = TrimRangeProjection.candidate(raw.token, duration, start, end, endpoint,
                        TrimRangeProjection.time(value, duration))
                    val field = if (endpoint == TrimEndpoint.START) AudioNumber.START else AudioNumber.END
                    number(field, if (endpoint == TrimEndpoint.START) next.startUs.toString() else next.endUs.toString())
                }
            }
        }
        range.setOnTouchListener { _, event -> trackGesture(event); false }
        musicBody.addView(range)
        for (field in listOf(AudioNumber.PLACEMENT, AudioNumber.MUSIC_GAIN, AudioNumber.FADE_IN, AudioNumber.FADE_OUT))
            addSlider(musicBody, field)
        music.addView(musicBody)
        addView(music)
        exact.setOnClickListener { edit { it.copy(exactExpanded = !it.exactExpanded) } }
        addView(exact)
        for (field in AudioNumber.values()) {
            val input = TitleTextInput(context, EditorAudioDraft.NUMBER_UNITS, inputId(field)).apply {
                minLines = 1
                maxLines = 1
                textDirection = View.TEXT_DIRECTION_LTR
                inputType = InputType.TYPE_CLASS_NUMBER or if (isGain(field))
                    InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED else 0
                // TextView line minima replace its pixel minimum, so apply pixels after line/input configuration.
                minHeight = context.editorDp(49)
                minimumHeight = context.editorDp(49)
                contentDescription = context.getString(label(field))
                onInsertionRejected = { insertionError = context.getString(R.string.editor_audio_number_limit); refreshActions() }
                onRawChanged = { raw ->
                    if (!binding) {
                        insertionError = null
                        edit { it.copy(numbers = it.numbers + (field to raw.text),
                            selections = it.selections + (field to raw.selection), focusedField = field.name) }
                    }
                }
            }
            inputs[field] = input
            val layout = TextInputLayout(context).apply {
                hint = context.getString(label(field))
                boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
                addView(input, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            inputLayouts[field] = layout
            exactPanel.addView(layout)
        }
        addView(exactPanel)
        status.id = R.id.editor_audio_status
        status.accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        summary.id = R.id.editor_audio_summary
        receipt.id = R.id.editor_audio_receipt
        details.isCheckable = true
        details.setOnClickListener { detailsExpanded = !detailsExpanded; refreshActions() }
        addView(status)
        addView(summary)
        addView(details)
        addView(receipt)
        review.setOnClickListener { captureRawDraft()?.let { onReviewRequested?.invoke(it) } }
        retry.setOnClickListener { captureRawDraft()?.let { onReviewRequested?.invoke(it) } }
        apply.setOnClickListener { onApplyRequested?.invoke() }
        cancel.setOnClickListener { onCancelRequested?.invoke() }
        listen.setOnClickListener { onListenRequested?.invoke() }
        stop.setOnClickListener { onStopRequested?.invoke() }
        addView(context.editorActionGrid(review, apply, cancel, retry))
        addView(context.editorText(context.getString(R.string.editor_audio_still)))
        addView(context.editorActionGrid(listen, stop))
        auditionStatus.id = R.id.editor_audio_audition_status
        addView(auditionStatus)
    }

    fun bind(value: AudioEditorUiState) {
        if (state?.receipt != value.receipt || state?.token?.projectId != value.token.projectId) detailsExpanded = false
        state = value
        draft = value.draft ?: EditorAudioDraft.from(value.token, value.project, value.musicSlot)
        refresh()
    }

    fun captureRawDraft(): EditorAudioDraft? = draft?.copy(
        selections = inputs.mapValues { it.value.snapshot().selection },
        focusedField = inputs.entries.firstOrNull { it.value.hasFocus() }?.key?.name ?: draft?.focusedField,
    )

    fun restoreFocus() {
        inputs.entries.firstOrNull { it.key.name == draft?.focusedField }?.value?.requestFocus()
    }

    private fun action(id: Int, text: Int, primary: Boolean = false) =
        context.editorButton(context.getString(text), primary).apply { this.id = id }

    private fun addSlider(parent: LinearLayout, field: AudioNumber) {
        val readout = context.editorText("")
        readouts[field] = readout
        parent.addView(readout)
        val slider = Slider(androidx.appcompat.view.ContextThemeWrapper(context, R.style.ThemeOverlay_Corto_EditorWidgets)).apply {
            id = sliderId(field)
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            valueFrom = if (isGain(field)) -60f else 0f
            valueTo = if (isGain(field)) 12f else 1f
            value = 0f
            minimumHeight = context.editorDp(49)
            contentDescription = context.getString(label(field))
            addOnChangeListener { _, value, user ->
                if (user && !binding) {
                    if (isGain(field)) number(field, EditorAudioDraft.gainText((value * 1_000).roundToInt()))
                    else state?.project?.sequence?.durationUs?.let { duration ->
                        number(field, TrimRangeProjection.time(value, duration).toString())
                    }
                }
            }
            setOnTouchListener { _, event -> trackGesture(event); false }
        }
        sliders[field] = slider
        parent.addView(slider)
    }

    private fun number(field: AudioNumber, value: String) = edit {
        it.copy(numbers = it.numbers + (field to value), selections = it.selections - field)
    }

    private fun edit(action: (EditorAudioDraft) -> EditorAudioDraft) {
        if (binding || state?.enabled != true || state?.saveState == EditorWidgetSaveState.SAVING) return
        val old = draft ?: return
        val next = action(old)
        draft = next.copy(generation = if (old.sameContent(next)) old.generation else old.generation + 1)
        onDraftChanged?.invoke(requireNotNull(draft))
        refresh()
    }

    private fun trackGesture(event: MotionEvent) {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) gestureRestore = draft
        if (event.actionMasked == MotionEvent.ACTION_CANCEL) {
            gestureRestore?.let { draft = it; onDraftChanged?.invoke(it); refresh() }
            gestureRestore = null
        } else if (event.actionMasked == MotionEvent.ACTION_UP) gestureRestore = null
    }

    private fun refresh() {
        val current = state ?: return
        val raw = draft ?: return
        binding = true
        try {
            val editing = current.enabled && current.saveState != EditorWidgetSaveState.SAVING && !current.reconciliationOnly
            lanePrimary.isChecked = raw.musicSlot == 0
            laneSecondary.isChecked = raw.musicSlot == 1
            lanePrimary.isEnabled = editing && !current.pendingMusic
            laneSecondary.isEnabled = editing && !current.pendingMusic
            laneSummary.text = context.getString(R.string.editor_audio_four_lanes,
                if (current.project.sequence.clips.all { it.audio.muted }) context.getString(R.string.editor_audio_muted)
                else context.getString(R.string.editor_audio_on),
                current.project.sequence.videoOverlay?.let {
                    if (it.audio.muted) context.getString(R.string.editor_audio_muted) else context.getString(R.string.editor_audio_on)
                } ?: context.getString(R.string.editor_audio_empty),
                current.project.sequence.musicTrack?.let { node ->
                    current.project.sources.single { it.id == node.sourceId }.displayName
                } ?: context.getString(R.string.editor_audio_empty),
                current.project.sequence.secondMusicTrack?.let { node ->
                    current.project.sources.single { it.id == node.sourceId }.displayName
                } ?: context.getString(R.string.editor_audio_empty))
            sourceOn.isChecked = !raw.muted
            sourceMuted.isChecked = raw.muted
            sourceOn.isEnabled = editing && !musicOnly
            sourceMuted.isEnabled = editing && !musicOnly
            sourceAsset.text = current.sourceDescription ?: if (musicOnly) "" else current.project.sourceDisplayName
            val acceptedMusic = (if (raw.musicSlot == 0) current.project.sequence.musicTrack
                else current.project.sequence.secondMusicTrack) != null
            musicAsset.text = current.pendingMusicMessage ?: raw.musicSource?.displayName ?: context.getString(R.string.editor_audio_empty)
            add.editorVisible(!acceptedMusic && !raw.hasMusic && !current.pendingMusic)
            replace.editorVisible(acceptedMusic || raw.hasMusic)
            relink.editorVisible(acceptedMusic)
            remove.editorVisible((acceptedMusic || raw.hasMusic) && !raw.removeMusic)
            for (button in listOf(add, replace, relink, remove)) button.isEnabled = editing && !current.pendingMusic
            retryAccess.editorVisible(current.pendingMusic)
            discardSelection.editorVisible(current.pendingMusic)
            retryAccess.isEnabled = editing
            discardSelection.isEnabled = editing
            val musicFieldsVisible = raw.hasMusic && current.pendingMusicMessage == null
            musicBody.editorVisible(musicFieldsVisible)
            inputs.forEach { (field, input) ->
                val text = raw.numbers.getValue(field)
                val selection = raw.selections[field]
                if (input.text.toString() != text || (selection != null && input.snapshot().selection != selection))
                    input.restore(selection?.withText(text) ?: TitleTextState(text))
                input.isEnabled = editing && (if (isSource(field)) !musicOnly else raw.hasMusic)
                inputLayouts[field]?.editorVisible(if (isSource(field)) !musicOnly else musicFieldsVisible)
            }
            sliders.forEach { (field, slider) ->
                val text = raw.numbers.getValue(field)
                val number = EditorAudioDraft.gainDecimal(text)
                val time = text.toLongOrNull()?.takeIf { it >= 0 }
                val valid = if (isGain(field)) number != null else time != null
                if (valid) slider.value = if (isGain(field)) requireNotNull(number).toFloat().coerceIn(-60f, 12f)
                    else TrimRangeProjection.position(requireNotNull(time).coerceAtMost(current.project.sequence.durationUs),
                        current.project.sequence.durationUs)
                slider.isEnabled = editing && valid && (!isSource(field) || !musicOnly)
                readouts[field]?.text = if (isGain(field)) context.getString(R.string.editor_audio_gain_value,
                    context.getString(label(field)), number?.let {
                        if (musicOnly) it.setScale(1, java.math.RoundingMode.HALF_UP).toPlainString()
                        else it.stripTrailingZeros().toPlainString()
                    } ?: text)
                else context.getString(R.string.editor_audio_time_value, context.getString(summaryLabel(field)),
                    time?.let { EditorTimeDisplay.tenths(it).toPlainString() } ?: text)
            }
            val start = raw.numbers.getValue(AudioNumber.START).toLongOrNull()
            val end = raw.numbers.getValue(AudioNumber.END).toLongOrNull()
            val placement = raw.numbers.getValue(AudioNumber.PLACEMENT).toLongOrNull()
            val duration = raw.musicSource?.durationUs
            val validRange = duration != null && start != null && end != null && start >= 0 && end > start && end <= duration
            if (validRange) {
                range.values = listOf(TrimRangeProjection.position(requireNotNull(start), requireNotNull(duration)),
                    TrimRangeProjection.position(requireNotNull(end), duration))
            }
            range.isEnabled = editing && validRange
            times.text = if (validRange && placement != null && placement >= 0)
                context.getString(R.string.editor_audio_times, EditorTimeDisplay.tenths(requireNotNull(start)).toPlainString(),
                    EditorTimeDisplay.tenths(requireNotNull(end)).toPlainString(), EditorTimeDisplay.tenths(placement).toPlainString())
                else context.getString(R.string.editor_audio_range)
            exactPanel.editorVisible(raw.exactExpanded)
            exact.setText(if (raw.exactExpanded) R.string.editor_audio_hide_exact else R.string.editor_audio_exact)
            exact.isEnabled = editing
        } finally { binding = false }
        refreshActions()
    }

    private fun refreshActions() {
        val current = state ?: return
        val raw = draft ?: return
        val stale = raw.token != current.token || current.saveState == EditorWidgetSaveState.STALE
        val busy = current.saveState == EditorWidgetSaveState.SAVING
        val valid = runCatching {
            raw.change(musicOnly).also { if (musicOnly) require(it.music != MusicEdit.Keep || it.secondMusic != MusicEdit.Keep) }
        }.isSuccess
        val canReview = current.enabled && !busy && (!stale || musicOnly && current.reconciliationOnly) && !raw.isComposing && valid &&
            current.pendingMusicMessage == null
        review.isEnabled = canReview
        apply.isEnabled = canReview && current.canApply
        cancel.isEnabled = current.enabled && !busy
        retry.editorVisible(current.saveState == EditorWidgetSaveState.FAILED)
        retry.isEnabled = canReview
        listen.isEnabled = canReview && current.canListen
        stop.isEnabled = current.auditionPlaying
        status.text = insertionError ?: when {
            stale -> context.getString(R.string.editor_audio_stale)
            raw.isComposing -> context.getString(R.string.editor_audio_composing)
            else -> current.message ?: context.editorSaveText(current.saveState)
        }
        summary.text = current.analysisSummary ?: context.getString(R.string.editor_audio_unanalyzed)
        receipt.text = current.receipt.orEmpty()
        details.editorVisible(!current.receipt.isNullOrBlank())
        details.isChecked = detailsExpanded
        receipt.editorVisible(detailsExpanded && !current.receipt.isNullOrBlank())
        auditionStatus.text = current.auditionMessage.orEmpty()
        auditionStatus.editorVisible(!current.auditionMessage.isNullOrBlank())
    }

    private fun isGain(field: AudioNumber) = field == AudioNumber.SOURCE_GAIN || field == AudioNumber.MUSIC_GAIN
    private fun isSource(field: AudioNumber) = field == AudioNumber.SOURCE_GAIN
    private fun summaryLabel(field: AudioNumber): Int = when (field) {
        AudioNumber.PLACEMENT -> R.string.editor_audio_placement_summary
        AudioNumber.FADE_IN -> R.string.editor_audio_fade_in_summary
        AudioNumber.FADE_OUT -> R.string.editor_audio_fade_out_summary
        else -> label(field)
    }
    private fun label(field: AudioNumber): Int = when (field) {
        AudioNumber.SOURCE_GAIN -> R.string.editor_audio_source_gain
        AudioNumber.START -> R.string.editor_audio_start
        AudioNumber.END -> R.string.editor_audio_end
        AudioNumber.PLACEMENT -> R.string.editor_audio_placement
        AudioNumber.MUSIC_GAIN -> R.string.editor_audio_music_gain
        AudioNumber.FADE_IN -> R.string.editor_audio_fade_in
        AudioNumber.FADE_OUT -> R.string.editor_audio_fade_out
    }
    private fun sliderId(field: AudioNumber): Int = when (field) {
        AudioNumber.SOURCE_GAIN -> R.id.editor_audio_source_gain
        AudioNumber.PLACEMENT -> R.id.editor_audio_placement
        AudioNumber.MUSIC_GAIN -> R.id.editor_audio_music_gain
        AudioNumber.FADE_IN -> R.id.editor_audio_fade_in
        AudioNumber.FADE_OUT -> R.id.editor_audio_fade_out
        else -> error("The trim uses one range rail.")
    }
    private fun inputId(field: AudioNumber): Int = when (field) {
        AudioNumber.SOURCE_GAIN -> R.id.editor_audio_source_gain_input
        AudioNumber.START -> R.id.editor_audio_start_input
        AudioNumber.END -> R.id.editor_audio_end_input
        AudioNumber.PLACEMENT -> R.id.editor_audio_placement_input
        AudioNumber.MUSIC_GAIN -> R.id.editor_audio_music_gain_input
        AudioNumber.FADE_IN -> R.id.editor_audio_fade_in_input
        AudioNumber.FADE_OUT -> R.id.editor_audio_fade_out_input
    }
}
