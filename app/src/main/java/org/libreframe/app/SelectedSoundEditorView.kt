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
import android.widget.ScrollView
import com.google.android.material.slider.Slider
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.roundToInt

internal data class SelectedSoundEditorUiState(
    val edit: ProjectEditState,
    val audio: ClipAudio,
    val rawGain: String? = null,
    val hasDraft: Boolean = false,
    val canEdit: Boolean = true,
    val busy: Boolean = false,
    val blocked: Boolean = false,
    val canReview: Boolean = false,
    val canApply: Boolean = false,
    val canListen: Boolean = false,
    val submitted: Boolean = false,
    val message: String? = null,
    val frameReceipt: String? = null,
    val audition: AudioAuditionState = AudioAuditionState(AudioAuditionPhase.CLOSED, 0),
)

internal fun selectedSoundGain(raw: String): Int? = try {
    EditorAudioDraft.gainDecimal(raw.trim())?.movePointRight(3)?.intValueExact()?.takeIf { it in -60_000..12_000 }
} catch (_: IllegalArgumentException) { null } catch (_: ArithmeticException) { null }

internal fun selectedSoundDb(gain: Int): String =
    BigDecimal.valueOf(gain.toLong(), 3).setScale(1, RoundingMode.HALF_UP).toPlainString()

internal class SelectedSoundEditorView(context: Context) : ScrollView(context) {
    val image = ImageView(context).apply {
        id = R.id.selected_sound_image
        scaleType = ImageView.ScaleType.FIT_CENTER
        contentDescription = context.getString(R.string.selected_sound_still_description)
    }
    private val selected = context.editorText("").apply { id = R.id.selected_sound_selected }
    private val status = context.editorText("").apply {
        id = R.id.selected_sound_status
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val frame = context.editorText("").apply { id = R.id.selected_sound_frame }
    private val sourceOn = context.editorRadio(context.getString(R.string.editor_audio_on),
        context.getString(R.string.selected_sound_source_on)).apply { id = R.id.selected_sound_on }
    private val sourceMuted = context.editorRadio(context.getString(R.string.editor_audio_muted),
        context.getString(R.string.selected_sound_source_muted)).apply { id = R.id.selected_sound_muted }
    private val gainValue = context.editorText("").apply { id = R.id.selected_sound_gain_value }
    private val gain = Slider(androidx.appcompat.view.ContextThemeWrapper(context,
        R.style.ThemeOverlay_Corto_EditorWidgets)).apply {
        id = R.id.selected_sound_gain_slider
        valueFrom = -60f
        valueTo = 12f
        minimumHeight = context.editorDp(49)
        contentDescription = context.getString(R.string.selected_sound_gain)
        setLabelFormatter { context.getString(R.string.selected_sound_db, selectedSoundDb((it * 1000).roundToInt())) }
    }
    private val exact = TextInputEditText(context).apply {
        id = R.id.selected_sound_gain_input
        isSaveEnabled = false
        inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
        filters = arrayOf(InputFilter.LengthFilter(128))
        minHeight = context.editorDp(56)
        contentDescription = context.getString(R.string.selected_sound_exact_gain)
    }
    private val exactLayout = TextInputLayout(context).apply {
        hint = context.getString(R.string.selected_sound_exact_gain)
        boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
        addView(exact)
    }
    private val reset = action(R.id.selected_sound_reset, R.string.selected_sound_reset)
    private val exactToggle = action(R.id.selected_sound_exact, R.string.selected_sound_exact).apply { isCheckable = true }
    val exactExpanded: Boolean get() = exactLayout.visibility == View.VISIBLE
    private val review = action(R.id.selected_sound_review, R.string.selected_sound_review)
    private val apply = action(R.id.selected_sound_apply, R.string.selected_sound_apply, primary = true)
    private val discard = action(R.id.selected_sound_discard, R.string.selected_sound_discard)
    private val undo = action(R.id.selected_sound_undo, R.string.editor_ui_undo)
    private val redo = action(R.id.selected_sound_redo, R.string.editor_ui_redo)
    private val listen = action(R.id.selected_sound_listen, R.string.selected_sound_listen)
    private val stop = action(R.id.selected_sound_stop, R.string.editor_audio_stop)
    private val back = action(R.id.selected_sound_back, R.string.selected_sound_back)
    private val auditionStatus = context.editorText("").apply { id = R.id.selected_sound_audition_status }
    private var binding = false
    private var state: SelectedSoundEditorUiState? = null

    var onAudioChanged: ((ClipAudio) -> Unit)? = null
    var onReset: (() -> Unit)? = null
    var onRawGainChanged: ((String) -> Unit)? = null
    var onReview: (() -> Unit)? = null
    var onApply: (() -> Unit)? = null
    var onDiscard: (() -> Unit)? = null
    var onHistory: ((Boolean) -> Unit)? = null
    var onListen: (() -> Unit)? = null
    var onStop: (() -> Unit)? = null
    var onBack: (() -> Unit)? = null

    init {
        id = R.id.selected_sound_editor
        isFillViewport = true
        isSaveEnabled = false
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.editorDp(16), context.editorDp(8), context.editorDp(16), context.editorDp(24))
            addView(context.editorText(context.getString(R.string.selected_sound_heading), heading = true))
            addView(selected)
            addView(EditorPreviewFrame(context).apply {
                setPreviewContent(image)
                previewStage.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    context.editorDp(if (resources.configuration.fontScale >= 1.5f) 96 else 160))
            })
            addView(frame)
            addView(status)
            addView(LinearLayout(context).apply {
                editorSurface()
                addView(context.editorText(context.getString(R.string.selected_sound_source), heading = true))
                addView(context.editorText(context.getString(R.string.selected_sound_help)))
                addView(context.editorActionGrid(sourceOn, sourceMuted).apply { singleSelection = true })
                addView(gainValue)
                addView(gain)
                addView(context.editorActionGrid(reset, exactToggle))
                addView(exactLayout)
                exactLayout.editorVisible(false)
            })
            addView(context.editorActionGrid(review, apply))
            addView(discard)
            addView(context.editorActionGrid(listen, stop))
            addView(auditionStatus)
            addView(context.editorText(context.getString(R.string.selected_sound_audition_help)))
            addView(context.editorActionGrid(undo, redo))
            addView(back)
        })
        sourceOn.setOnClickListener { change { it.copy(muted = false) } }
        sourceMuted.setOnClickListener { change { it.copy(muted = true) } }
        gain.addOnChangeListener { _, value, user ->
            if (user && !binding) change { it.copy(gainMilliDb = ((value * 10).roundToInt() * 100).coerceIn(-60_000, 12_000)) }
        }
        reset.setOnClickListener { if (state?.canEdit == true) onReset?.invoke() }
        exactToggle.setOnClickListener { setExactExpanded(!exactExpanded) }
        exact.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (!binding && state?.canEdit == true) onRawGainChanged?.invoke(s.toString())
            }
        })
        review.setOnClickListener { onReview?.invoke() }
        apply.setOnClickListener { onApply?.invoke() }
        discard.setOnClickListener { onDiscard?.invoke() }
        undo.setOnClickListener { onHistory?.invoke(false) }
        redo.setOnClickListener { onHistory?.invoke(true) }
        listen.setOnClickListener { onListen?.invoke() }
        stop.setOnClickListener { onStop?.invoke() }
        back.setOnClickListener { onBack?.invoke() }
    }

    fun setExactExpanded(expanded: Boolean) {
        exactToggle.isChecked = expanded
        exactLayout.editorVisible(expanded)
    }

    private fun action(id: Int, text: Int, primary: Boolean = false) =
        context.editorButton(context.getString(text), primary).apply { this.id = id }

    private fun change(update: (ClipAudio) -> ClipAudio) {
        val current = state ?: return
        if (!binding && current.canEdit) onAudioChanged?.invoke(update(current.audio))
    }

    fun invalidateReview() {
        apply.isEnabled = false
        listen.isEnabled = false
        frame.setText(R.string.selected_sound_no_frame)
    }

    fun bind(value: SelectedSoundEditorUiState) {
        state = value
        binding = true
        try {
            val clips = value.edit.project.sequence.clips
            val index = clips.indexOfFirst { it.id == value.edit.selectedClipId }
            val clip = clips.getOrNull(index)
            selected.text = if (clip == null) context.getString(R.string.editor_ui_select_clip)
                else context.getString(R.string.selected_sound_selected, index + 1, clips.size,
                    EditorTimeDisplay.tenths(clip.projectStartUs).toPlainString(),
                    EditorTimeDisplay.tenths(clip.projectEndUs).toPlainString())
            sourceOn.isChecked = !value.audio.muted
            sourceMuted.isChecked = value.audio.muted
            sourceOn.isEnabled = value.canEdit
            sourceMuted.isEnabled = value.canEdit
            gain.value = value.audio.gainMilliDb / 1000f
            gain.isEnabled = value.canEdit
            gainValue.text = context.getString(R.string.selected_sound_gain_summary, selectedSoundDb(value.audio.gainMilliDb),
                context.getString(if (value.audio.muted) R.string.editor_audio_muted else R.string.editor_audio_on))
            val raw = value.rawGain ?: BigDecimal.valueOf(value.audio.gainMilliDb.toLong(), 3).stripTrailingZeros().toPlainString()
            if (exact.text.toString() != raw) {
                val cursor = exact.selectionStart.coerceAtLeast(0)
                exact.setText(raw)
                exact.setSelection(cursor.coerceAtMost(raw.length))
            }
            exact.isEnabled = value.canEdit
            exactLayout.error = if (selectedSoundGain(raw) == null) context.getString(R.string.selected_sound_gain_error) else null
            reset.isEnabled = value.canEdit
            status.text = value.message ?: context.getString(if (value.hasDraft) R.string.selected_sound_draft else R.string.selected_sound_saved)
            frame.text = value.frameReceipt ?: context.getString(R.string.selected_sound_no_frame)
            review.setText(if (value.submitted) R.string.selected_sound_retry else R.string.selected_sound_review)
            val valid = selectedSoundGain(raw) == value.audio.gainMilliDb
            review.isEnabled = value.canReview && valid
            apply.isEnabled = value.canApply && valid
            listen.isEnabled = value.canListen && valid
            stop.isEnabled = value.busy || value.audition.phase != AudioAuditionPhase.CLOSED
            discard.isEnabled = value.hasDraft && !value.busy && !value.blocked
            undo.isEnabled = !value.busy && !value.blocked && value.edit.cursor > 0
            redo.isEnabled = !value.busy && !value.blocked && value.edit.cursor < value.edit.history.size
            back.isEnabled = !value.busy && !value.blocked
            auditionStatus.text = context.getString(R.string.selected_sound_audition_status,
                value.audition.phase.name.lowercase().replaceFirstChar { it.uppercase() },
                EditorTimeDisplay.tenths(value.audition.projectPositionUs.coerceAtLeast(0)).toPlainString()) +
                value.audition.message?.let { "\n$it" }.orEmpty()
        } finally { binding = false }
    }
}
