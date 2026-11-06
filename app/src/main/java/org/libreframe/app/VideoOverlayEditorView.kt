package org.libreframe.app

import android.content.Context
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import com.google.android.material.slider.LabelFormatter
import com.google.android.material.slider.Slider
import java.util.Locale

internal data class VideoOverlayEditorUiState(
    val summary: String,
    val draft: VideoOverlayDraft?,
    val range: TrimRangeUiState?,
    val projectDurationUs: Long,
    val busy: Boolean = false,
    val blocked: Boolean = false,
    val canAdd: Boolean = false,
    val canReview: Boolean = false,
    val canApply: Boolean = false,
    val canRemove: Boolean = false,
    val message: String? = null,
    val frameReceipt: String? = null,
    val canEdit: Boolean = true,
    val sourceAudioSupported: Boolean? = null,
    val mixSummary: String? = null,
)

internal class VideoOverlayEditorView(context: Context) : ScrollView(context) {
    val image = ImageView(context).apply {
        id = R.id.video_overlay_image
        scaleType = ImageView.ScaleType.FIT_CENTER
        contentDescription = context.getString(R.string.video_overlay_preview)
    }
    val range = TrimRangeView(context).apply {
        id = R.id.video_overlay_source_controls
        useProposalMode()
        useSourceSecondsScale()
        rangeSlider.id = R.id.video_overlay_interval
        rangeSlider.isEnabled = false
    }
    val placement = slider(R.id.video_overlay_placement, R.string.video_overlay_placement, 0f, 1f)
    val x = slider(R.id.video_overlay_x, R.string.video_overlay_x, 0f, 1f)
    val y = slider(R.id.video_overlay_y, R.string.video_overlay_y, 0f, 1f)
    val size = slider(R.id.video_overlay_size, R.string.video_overlay_size, .1f, .75f)
    val opacity = slider(R.id.video_overlay_opacity, R.string.video_overlay_opacity, 0f, 1f)
    val audioGain = slider(R.id.video_overlay_audio_gain, R.string.video_overlay_audio_gain, -60f, 12f)
    private val audioMuted = context.editorRadio(context.getString(R.string.editor_audio_muted),
        context.getString(R.string.video_overlay_audio_muted)).apply { id = R.id.video_overlay_audio_muted }
    private val audioUnmuted = context.editorRadio(context.getString(R.string.video_overlay_audio_unmuted),
        context.getString(R.string.video_overlay_audio_heading) + ": " +
            context.getString(R.string.video_overlay_audio_unmuted)).apply { id = R.id.video_overlay_audio_unmuted }
    private val audioStatus = context.editorText("").apply {
        id = R.id.video_overlay_audio_status
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val audioReadout = context.editorText("")
    private val audioExact = context.editorButton(context.getString(R.string.editor_audio_exact)).apply {
        id = R.id.video_overlay_audio_exact
    }
    private val audioGainInput = TitleTextInput(context, EditorAudioDraft.NUMBER_UNITS, R.id.video_overlay_audio_gain_exact).apply {
        minLines = 1
        maxLines = 1
        inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
        minHeight = context.editorDp(49)
        minimumHeight = context.editorDp(49)
        contentDescription = context.getString(R.string.video_overlay_audio_gain)
    }
    private val summary = context.editorText("").apply { id = R.id.video_overlay_summary }
    private val layerLabel = context.editorText("", heading = true)
    val layerCard = LinearLayout(context).apply {
        id = R.id.video_overlay_layer
        editorSurface()
        addView(layerLabel)
        minimumHeight = context.editorDp(48)
        isFocusable = true
        isSaveEnabled = false
    }
    private val status = context.editorText("").apply {
        id = R.id.video_overlay_status
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val frame = context.editorText("").apply { id = R.id.video_overlay_frame }
    private val add = context.editorButton(context.getString(R.string.video_overlay_add)).apply { id = R.id.video_overlay_add }
    private val review = context.editorButton(context.getString(R.string.video_overlay_review)).apply { id = R.id.video_overlay_review }
    private val apply = context.editorButton(context.getString(R.string.video_overlay_apply), primary = true).apply { id = R.id.video_overlay_apply }
    private val remove = context.editorButton(context.getString(R.string.video_overlay_remove)).apply { id = R.id.video_overlay_remove }
    private val back = context.editorButton(context.getString(R.string.video_overlay_back)).apply { id = R.id.video_overlay_back }
    private val visible = context.editorButton(context.getString(R.string.video_overlay_visible)).apply {
        id = R.id.video_overlay_visible; isCheckable = true
    }
    private val positions = mutableListOf<View>()
    private val values = mutableMapOf<Slider, android.widget.TextView>()
    private var binding = false
    private var latestState: VideoOverlayEditorUiState? = null
    private var projectDurationUs = 0L
    var onAdd: (() -> Unit)? = null
    var onReview: (() -> Unit)? = null
    var onApply: (() -> Unit)? = null
    var onRemove: (() -> Unit)? = null
    var onBack: (() -> Unit)? = null
    var onGeometry: ((Double, Double, Double, Double) -> Unit)? = null
    var onPlacement: ((Long) -> Unit)? = null
    var onVisible: ((Boolean) -> Unit)? = null
    var onPosition: ((Int, Int) -> Unit)? = null
    var onAudioMuted: ((Boolean) -> Unit)? = null
    var onAudioGain: ((Int) -> Unit)? = null
    var onAudioRaw: ((TitleTextState) -> Unit)? = null
    var onAudioExact: (() -> Unit)? = null

    init {
        id = R.id.video_overlay_editor
        isFillViewport = true
        isSaveEnabled = false
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.editorDp(16), context.editorDp(8), context.editorDp(16), context.editorDp(24))
        }
        content.addView(context.editorText(context.getString(R.string.video_overlay_heading), heading = true))
        content.addView(context.editorText(context.getString(R.string.video_overlay_policy)))
        content.addView(summary)
        content.addView(layerCard)
        content.addView(add)
        content.addView(range)
        content.addView(EditorPreviewFrame(context).apply {
            setPreviewContent(image)
            previewStage.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                context.editorDp(if (resources.configuration.fontScale >= 1.5f) 128 else 240))
        })
        listOf(placement to R.string.video_overlay_placement, x to R.string.video_overlay_x, y to R.string.video_overlay_y,
            size to R.string.video_overlay_size, opacity to R.string.video_overlay_opacity).forEach { (control, title) ->
            content.addView(context.editorText(context.getString(title), heading = true))
            content.addView(control)
            context.editorText("").also { values[control] = it; content.addView(it) }
        }
        content.addView(context.editorText(context.getString(R.string.video_overlay_position), heading = true))
        val rowLabels = listOf("Top", "Center", "Bottom")
        val columnLabels = listOf("left", "center", "right")
        repeat(3) { row ->
            content.addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                repeat(3) { column ->
                    addView(context.editorButton("${rowLabels[row]} ${columnLabels[column]}").apply {
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        setOnClickListener { onPosition?.invoke(column, row) }
                        positions += this
                    })
                }
            })
        }
        content.addView(visible)
        content.addView(LinearLayout(context).apply {
            editorSurface()
            addView(context.editorText(context.getString(R.string.video_overlay_audio_heading), heading = true))
            addView(context.editorActionGrid(audioMuted, audioUnmuted).apply { singleSelection = true })
            addView(audioStatus)
            addView(audioReadout)
            addView(audioGain)
            addView(audioExact)
            addView(audioGainInput)
        })
        content.addView(frame)
        content.addView(status)
        content.addView(context.editorActionGrid(review, apply))
        content.addView(remove)
        content.addView(back)
        addView(content)
        add.setOnClickListener { onAdd?.invoke() }
        review.setOnClickListener { onReview?.invoke() }
        apply.setOnClickListener { onApply?.invoke() }
        remove.setOnClickListener { onRemove?.invoke() }
        back.setOnClickListener { onBack?.invoke() }
        visible.setOnClickListener { if (!binding) onVisible?.invoke(visible.isChecked) }
        audioMuted.setOnClickListener { if (!binding) onAudioMuted?.invoke(true) }
        audioUnmuted.setOnClickListener { if (!binding) onAudioMuted?.invoke(false) }
        audioGain.addOnChangeListener { _, value, user ->
            if (!binding && user) onAudioGain?.invoke(kotlin.math.round(value * 1_000).toInt())
        }
        audioGainInput.onRawChanged = { if (!binding) onAudioRaw?.invoke(it) }
        audioExact.setOnClickListener { if (!binding) onAudioExact?.invoke() }
        placement.addOnChangeListener { _, value, fromUser ->
            if (!binding && fromUser) onPlacement?.invoke((value.toDouble() * 1_000_000).toLong())
        }
        listOf(x, y, size, opacity).forEach { control ->
            control.addOnChangeListener { _, _, fromUser ->
                if (!binding && fromUser) onGeometry?.invoke(x.value.toString().toDouble(), y.value.toString().toDouble(),
                    size.value.toString().toDouble(), opacity.value.toString().toDouble())
            }
        }
    }

    fun sourceTimeValue(timeUs: Long): Float = timeUs / 1_000_000f
    fun projectTimeValue(timeUs: Long): Float = timeUs / 1_000_000f
    fun snapshot(): VideoOverlayDraft? = latestState?.draft
    fun invalidateReview() { apply.isEnabled = false; frame.setText(R.string.video_overlay_no_frame) }

    fun bind(value: VideoOverlayEditorUiState) {
        binding = true
        try {
            latestState = value
            summary.text = value.summary
            status.text = value.message ?: context.getString(R.string.video_overlay_draft)
            frame.text = value.frameReceipt ?: context.getString(R.string.video_overlay_no_frame)
            layerCard.editorVisible(value.draft != null)
            layerCard.tag = value.draft?.nodeId
            layerCard.isSelected = value.draft != null
            layerLabel.text = value.draft?.let {
                "Selected video layer · ${if (it.visible) "visible" else "hidden"} · " +
                    "PiP sound ${if (it.audio.muted) "MUTED" else "on"}\n${it.nodeId}"
            }.orEmpty()
            layerCard.contentDescription = layerLabel.text
            projectDurationUs = value.projectDurationUs
            placement.valueTo = projectDurationUs / 1_000_000f
            val editable = value.canEdit && !value.busy && !value.blocked && value.draft?.submitted != true && value.draft?.removal != true
            audioGain.isEnabled = false
            audioGainInput.isEnabled = false
            range.editorVisible(value.range != null)
            if (value.range != null) {
                range.bind(value.range.copy(enabled = editable && value.range.enabled,
                    gesturesEnabled = editable && value.range.gesturesEnabled))
            } else {
                range.rangeSlider.isEnabled = false
                range.startInput.isEnabled = false
                range.endInput.isEnabled = false
            }
            value.draft?.let {
                placement.value = projectTimeValue(it.projectStartUs)
                x.value = it.centerX.toFloat()
                y.value = it.centerY.toFloat()
                size.value = it.sizeFraction.toFloat()
                opacity.value = it.opacity.toFloat()
                visible.isChecked = it.visible
                audioMuted.isChecked = it.audio.muted
                audioUnmuted.isChecked = !it.audio.muted
                val gain = EditorAudioDraft.gainDecimal(it.rawAudioGainText)
                gain?.toFloat()?.takeIf { number -> number.isFinite() }?.let { number ->
                    audioGain.value = number.coerceIn(-60f, 12f)
                }
                audioGain.isEnabled = editable && value.sourceAudioSupported == true && gain != null
                audioReadout.text = context.getString(R.string.editor_audio_gain_value,
                    context.getString(R.string.video_overlay_audio_gain),
                    gain?.setScale(1, java.math.RoundingMode.HALF_UP)?.toPlainString() ?: it.rawAudioGainText)
                val raw = it.audioGainSelection.withText(it.rawAudioGainText)
                if (audioGainInput.snapshot() != raw) audioGainInput.restore(raw)
                audioGainInput.editorVisible(it.audioExactExpanded)
                audioGainInput.isEnabled = editable && value.sourceAudioSupported == true
                audioExact.setText(if (it.audioExactExpanded) R.string.editor_audio_hide_exact else R.string.editor_audio_exact)
                values[placement]?.text = "${EditorTimeDisplay.tenths(it.projectStartUs).toPlainString()} s · project clock"
                values[x]?.text = String.format(Locale.ROOT, "%.2f", it.centerX)
                values[y]?.text = String.format(Locale.ROOT, "%.2f", it.centerY)
                values[size]?.text = String.format(Locale.ROOT, "%.2f · width and height fraction", it.sizeFraction)
                values[opacity]?.text = String.format(Locale.ROOT, "%.2f", it.opacity)
            }
            (listOf(placement, x, y, size, opacity, visible) + positions).forEach { it.isEnabled = editable && value.draft != null }
            audioMuted.isEnabled = editable && value.draft != null
            audioUnmuted.isEnabled = editable && value.sourceAudioSupported == true
            audioExact.isEnabled = editable && value.draft != null
            audioStatus.text = listOfNotNull(when (value.sourceAudioSupported) {
                null -> context.getString(R.string.video_overlay_audio_checking)
                false -> context.getString(R.string.video_overlay_audio_unsupported)
                true -> context.getString(R.string.video_overlay_audio_policy)
            }, value.mixSummary).joinToString("\n")
            add.isEnabled = value.canAdd && !value.busy && !value.blocked
            review.text = context.getString(if (value.draft?.submitted == true) R.string.video_overlay_retry else R.string.video_overlay_review)
            review.isEnabled = value.canReview && !value.busy && !value.blocked
            apply.isEnabled = value.canApply && !value.busy && !value.blocked && value.frameReceipt != null
            apply.setText(if (value.draft?.removal == true) R.string.video_overlay_apply_removal else R.string.video_overlay_apply)
            remove.isEnabled = value.canRemove && !value.busy && !value.blocked
            back.isEnabled = !value.busy && !value.blocked
        } finally { binding = false }
    }

    private fun slider(idValue: Int, label: Int, minimum: Float, maximum: Float) = Slider(context).apply {
        id = idValue
        contentDescription = context.getString(label)
        valueFrom = minimum
        valueTo = maximum
        value = minimum
        minimumHeight = context.editorDp(48)
        labelBehavior = LabelFormatter.LABEL_GONE
        isSaveEnabled = false
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }
}
