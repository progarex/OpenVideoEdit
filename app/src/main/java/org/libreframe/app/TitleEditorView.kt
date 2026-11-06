package org.libreframe.app

import android.content.ClipboardManager
import android.content.Context
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.NoCopySpan
import android.text.Spannable
import android.text.SpanWatcher
import android.text.TextWatcher
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.widget.LinearLayout
import com.google.android.material.radiobutton.MaterialRadioButton
import com.google.android.material.slider.RangeSlider
import com.google.android.material.slider.Slider
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import java.util.Locale

/** Opt-in test diagnostics: lengths/ranges only, never authored text or media identifiers. */
internal object TitleImeTrace {
    @Volatile var enabled = false
        private set
    private val events = ArrayDeque<String>()
    private var sequence = 0

    @Synchronized fun start() {
        events.clear()
        sequence = 0
        enabled = true
    }

    @Synchronized fun stop() { enabled = false }

    @Synchronized fun record(event: String, state: TitleTextState?, stack: Boolean = false) {
        if (!enabled) return
        val ranges = state?.let {
            " len=${it.text.length} selection=${it.selectionStart}..${it.selectionEnd} composing=${it.composingStart}..${it.composingEnd}"
        }.orEmpty()
        val origin = if (stack) Throwable().stackTrace.drop(2).take(11).joinToString(" <- ") {
            "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}"
        } else ""
        val entry = "${++sequence} $event$ranges $origin".take(800)
        if (events.size == 96) events.removeFirst()
        events.addLast(entry)
        Log.i("CortoTitleIme", entry)
    }

    @Synchronized fun dump(): String = events.joinToString("\n")

    fun viewName(view: View?): String {
        if (view == null) return "none"
        val name = if (view.id == View.NO_ID) "no-id" else runCatching {
            view.resources.getResourceEntryName(view.id)
        }.getOrDefault(view.id.toString())
        return "${view.javaClass.simpleName}#$name/root${System.identityHashCode(view.rootView)}"
    }
}

/** Keeps IME pre-edit and UTF-16 selection distinct from a project transaction. */
internal class TitleTextInput(
    context: Context,
    private val maximumUnits: Int = TitleRawLimit.UTF16_UNITS,
    viewId: Int = R.id.editor_title_text,
) : TextInputEditText(context) {
    var onRawChanged: ((TitleTextState) -> Unit)? = null
    var onInsertionRejected: (() -> Unit)? = null
    private var restoring = false
    private var rejected: TitleTextState? = null
    private var observedComposingStart = -1
    private var observedComposingEnd = -1
    private val composingObserver = object : SpanWatcher, NoCopySpan {
        override fun onSpanAdded(text: Spannable?, what: Any?, start: Int, end: Int) {
            if (what !== this) observeComposing("span.add")
        }
        override fun onSpanRemoved(text: Spannable?, what: Any?, start: Int, end: Int) {
            if (what !== this) observeComposing("span.remove", stack = true)
        }
        override fun onSpanChanged(text: Spannable?, what: Any?, ostart: Int, oend: Int, nstart: Int, nend: Int) {
            if (what !== this) observeComposing("span.change")
        }
    }

    private fun observeComposing(event: String, stack: Boolean = false) {
        if (!TitleImeTrace.enabled || id != R.id.editor_title_text) return
        val actual = snapshot()
        if (actual.composingStart != observedComposingStart || actual.composingEnd != observedComposingEnd) {
            observedComposingStart = actual.composingStart
            observedComposingEnd = actual.composingEnd
            trace(event, stack)
        }
    }

    private fun trace(event: String, stack: Boolean = false) {
        if (!TitleImeTrace.enabled || id != R.id.editor_title_text) return
        text?.let {
            if (it.getSpanStart(composingObserver) < 0) it.setSpan(composingObserver, 0, it.length, Spannable.SPAN_INCLUSIVE_INCLUSIVE)
        }
        TitleImeTrace.record("input#${System.identityHashCode(this)} $event attached=$isAttachedToWindow focus=${hasFocus()} window=${hasWindowFocus()} rootFocus=${TitleImeTrace.viewName(rootView.findFocus())} restoring=$restoring",
            snapshot(), stack)
    }

    init {
        id = viewId
        isSaveEnabled = false
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        textDirection = View.TEXT_DIRECTION_FIRST_STRONG_LTR
        imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_ACTION_NONE
        minHeight = context.editorDp(80)
        minLines = 3
        maxLines = 6
        setTextAppearance(R.style.TextAppearance_Corto_BodyLarge)
        setTextColor(context.getColor(R.color.corto_on_surface))
        setHorizontallyScrolling(false)
        filters = arrayOf(InputFilter { source, start, end, dest, dstart, dend ->
            if (TitleRawLimit.accepts(dest.length, dstart, dend, end - start, maximumUnits)) null
            else {
                rejected = snapshot()
                onInsertionRejected?.invoke()
                post { restoreRejected() }
                dest.subSequence(dstart, dend)
            }
        })
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = changed()
        })
    }

    fun snapshot(): TitleTextState {
        val editable = text
        return TitleTextState(editable?.toString().orEmpty(), selectionStart.coerceAtLeast(0),
            selectionEnd.coerceAtLeast(0), editable?.let(BaseInputConnection::getComposingSpanStart) ?: -1,
            editable?.let(BaseInputConnection::getComposingSpanEnd) ?: -1).valid()
    }

    fun restore(value: TitleTextState) {
        trace("restore.before")
        if (TitleImeTrace.enabled && id == R.id.editor_title_text) TitleImeTrace.record("restore.request", value)
        require(value.text.length <= maximumUnits)
        val valid = value.valid()
        restoring = true
        try {
            if (text.toString() != valid.text) setText(valid.text)
            text?.let(BaseInputConnection::removeComposingSpans)
            if (valid.isComposing) {
                val connection = object : BaseInputConnection(this, true) {
                    override fun getEditable(): Editable = checkNotNull(this@TitleTextInput.text)
                }
                connection.setComposingRegion(valid.composingStart, valid.composingEnd)
            }
            setSelection(valid.selectionStart, valid.selectionEnd)
        } finally {
            restoring = false
            trace("restore.after")
        }
    }

    override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        super.onSelectionChanged(selStart, selEnd)
        changed()
    }

    private fun changed() {
        trace("changed")
        if (!restoring && rejected == null) onRawChanged?.invoke(snapshot())
    }

    override fun clearComposingText() {
        trace("clearComposing.before", stack = true)
        super.clearComposingText()
        trace("clearComposing.after")
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        trace("windowFocus.before:$hasWindowFocus")
        super.onWindowFocusChanged(hasWindowFocus)
        trace("windowFocus.after:$hasWindowFocus")
    }

    override fun onFocusChanged(focused: Boolean, direction: Int, previouslyFocusedRect: android.graphics.Rect?) {
        trace("focus.before:$focused")
        super.onFocusChanged(focused, direction, previouslyFocusedRect)
        trace("focus.after:$focused")
    }

    override fun onDetachedFromWindow() {
        trace("detach.before")
        super.onDetachedFromWindow()
        trace("detach.after")
    }

    private fun restoreRejected() {
        val old = rejected ?: return
        rejected = null
        restore(old)
    }

    private fun accepts(text: CharSequence): Boolean {
        val old = snapshot()
        val start = if (old.isComposing) old.composingStart else minOf(old.selectionStart, old.selectionEnd)
        val end = if (old.isComposing) old.composingEnd else maxOf(old.selectionStart, old.selectionEnd)
        if (TitleRawLimit.accepts(old.text.length, start, end, text.length, maximumUnits)) return true
        onInsertionRejected?.invoke()
        return false
    }

    override fun onTextContextMenuItem(id: Int): Boolean {
        if (id == android.R.id.paste || id == android.R.id.pasteAsPlainText) {
            val clip = (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip
            if (clip != null && clip.itemCount > 0) {
                val pieces = (0 until clip.itemCount).map { clip.getItemAt(it).coerceToText(context) }
                val replacement = pieces.joinToString("\n")
                val old = snapshot()
                if (!TitleRawLimit.accepts(old.text.length, minOf(old.selectionStart, old.selectionEnd),
                        maxOf(old.selectionStart, old.selectionEnd), replacement.length, maximumUnits)) {
                    onInsertionRejected?.invoke()
                    return true
                }
            }
        }
        val result = super.onTextContextMenuItem(id)
        restoreRejected()
        changed()
        return result
    }

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        trace("connection.create.before")
        val connection = super.onCreateInputConnection(outAttrs) ?: return null
        trace("connection.create.after")
        return object : InputConnectionWrapper(connection, false) {
            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                if (text != null && !accepts(text)) return false
                return super.commitText(text, newCursorPosition).also { restoreRejected(); changed() }
            }
            override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
                if (text != null && !accepts(text)) return false
                return super.setComposingText(text, newCursorPosition).also { restoreRejected(); changed() }
            }
            override fun setComposingRegion(start: Int, end: Int): Boolean =
                super.setComposingRegion(start, end).also { changed() }
            override fun finishComposingText(): Boolean {
                trace("connection.finish.before", stack = true)
                return super.finishComposingText().also { changed(); trace("connection.finish.after") }
            }
            override fun setSelection(start: Int, end: Int): Boolean = super.setSelection(start, end).also { changed() }
            override fun endBatchEdit(): Boolean = super.endBatchEdit().also { restoreRejected(); changed() }
            override fun performEditorAction(editorAction: Int): Boolean {
                // Done/Enter never invokes Review or Apply.
                return super.performEditorAction(editorAction).also { changed() }
            }
        }
    }
}

internal class TitleEditorView(context: Context, private val projectClock: Boolean = false,
                               private val manualCaptions: Boolean = false) : LinearLayout(context) {
    private val add = context.editorButton(context.getString(R.string.editor_title_add))
    private val body = LinearLayout(context).apply { orientation = VERTICAL }
    val textInput = TitleTextInput(context, maximumUnits = if (manualCaptions) 4096 else TitleRawLimit.UTF16_UNITS)
    private val textField = TextInputLayout(context).apply {
        hint = context.getString(if (manualCaptions) R.string.caption_text_label else R.string.editor_title_text)
        boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
        val radius = context.editorDp(12).toFloat()
        setBoxCornerRadii(radius, radius, radius, radius)
        addView(textInput, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }
    private val range = RangeSlider(androidx.appcompat.view.ContextThemeWrapper(context, R.style.ThemeOverlay_Corto_EditorWidgets))
    private val times = context.editorText("")
    private val readouts = mutableMapOf<TitleNumber, android.widget.TextView>()
    private val sliders = mutableMapOf<TitleNumber, Slider>()
    private val inputs = mutableMapOf<TitleNumber, TitleTextInput>()
    private val numericPanel = LinearLayout(context).apply { orientation = VERTICAL }
    private val exact = context.editorButton(context.getString(R.string.editor_title_exact))
    private val alignmentButtons = mutableMapOf<TitleAlignment, MaterialRadioButton>()
    private val style = EditorChoiceField(context, R.id.editor_title_style, context.getString(R.string.editor_title_style),
        listOf(context.getString(R.string.editor_title_normal), context.getString(R.string.editor_title_bold))) { index ->
        edit { it.copy(bold = index == 1) }
    }
    private val colors = listOf(0xffffff to R.string.editor_ui_white, 0x000000 to R.string.editor_ui_black,
        0x1f1a33 to R.string.editor_ui_ink, 0xfff4e6 to R.string.editor_ui_cream,
        0xff5b3a to R.string.editor_ui_coral, 0xffc93c to R.string.editor_ui_sun)
    private val color = EditorChoiceField(context, R.id.editor_title_color, context.getString(
        if (manualCaptions) R.string.caption_color else R.string.editor_title_color),
        colors.map { (rgb, name) -> context.getString(R.string.editor_ui_swatch_label, context.getString(name), rgb) }) { index ->
        edit { it.copy(rgb = colors[index].first) }
    }
    private val status = context.editorText("")
    private val receiptSummary = context.editorText("")
    private val safeAreaWarning = context.editorText("")
    private val details = context.editorButton(context.getString(R.string.editor_title_details))
    private val receipt = context.editorText("")
    private val review = context.editorButton(context.getString(R.string.editor_title_review))
    private val apply = context.editorButton(context.getString(R.string.editor_title_apply), primary = true)
    private val cancel = context.editorButton(context.getString(R.string.editor_title_cancel))
    private val delete = context.editorButton(context.getString(R.string.editor_title_delete))
    private val retry = context.editorButton(context.getString(R.string.editor_title_retry))
    private var state: TitleEditorUiState? = null
    private var draft: EditorTitleDraft? = null
    private var binding = false
    private var gestureRestore: EditorTitleDraft? = null
    private var insertionError: String? = null
    private var detailsExpanded = false

    var onDraftChanged: ((EditorTitleDraft) -> Unit)? = null
    var onReviewRequested: ((EditorTitleDraft) -> Unit)? = null
    var onApplyRequested: (() -> Unit)? = null
    var onCancelRequested: (() -> Unit)? = null
    var onDeleteRequested: (() -> Unit)? = null
    var onRetryRequested: (() -> Unit)? = null

    init {
        id = R.id.editor_title
        editorSurface()
        addView(context.editorText(context.getString(if (manualCaptions) R.string.caption_selected
            else if (projectClock) R.string.sequence_title_heading
            else R.string.editor_title_heading), heading = true))
        add.id = R.id.editor_title_add
        add.setOnClickListener {
            val current = state ?: return@setOnClickListener
            draft = EditorTitleDraft.from(current.token, null, current.durationUs)
            onDraftChanged?.invoke(requireNotNull(draft))
            refresh()
            textInput.requestFocus()
        }
        addView(add)
        addView(body)
        body.addView(context.editorText(context.getString(if (manualCaptions) R.string.caption_text_help else R.string.editor_title_help)))
        body.addView(textField)
        body.addView(context.editorText(context.getString(R.string.editor_title_font)))
        textInput.onInsertionRejected = {
            insertionError = context.getString(if (manualCaptions) R.string.caption_raw_limit else R.string.editor_title_raw_limit)
            textField.error = insertionError
            status.text = insertionError
        }
        textInput.onRawChanged = { raw ->
            if (!binding) {
                insertionError = null
                val previous = draft
                edit { it.copy(text = raw, focusedField = "text") }
                if (previous?.text?.text == raw.text) refreshActions()
            }
        }
        times.id = R.id.editor_title_times
        body.addView(times)
        range.id = R.id.editor_title_range
        range.layoutDirection = View.LAYOUT_DIRECTION_LTR
        range.valueFrom = 0f
        range.valueTo = 1f
        range.values = listOf(0f, 1f)
        range.minimumHeight = context.editorDp(49)
        range.contentDescription = context.getString(if (manualCaptions) R.string.caption_range else R.string.editor_title_range)
        range.setLabelFormatter { value ->
            val duration = state?.durationUs ?: 1L
            context.getString(R.string.editor_ui_time_us, EditorTimeDisplay.tenths(TrimRangeProjection.time(value, duration)).toPlainString())
        }
        range.addOnChangeListener { _, value, user ->
            if (user && !binding) {
                val raw = draft ?: return@addOnChangeListener
                val duration = state?.durationUs ?: return@addOnChangeListener
                val start = raw.numbers[TitleNumber.START]?.toLongOrNull() ?: return@addOnChangeListener
                val end = raw.numbers[TitleNumber.END]?.toLongOrNull() ?: return@addOnChangeListener
                val endpoint = if (range.activeThumbIndex == 1) TrimEndpoint.END else TrimEndpoint.START
                if (start >= 0 && start < end && end <= duration) {
                    val next = TrimRangeProjection.candidate(raw.token, duration, start, end, endpoint,
                        TrimRangeProjection.time(value, duration))
                    val field = if (endpoint == TrimEndpoint.START) TitleNumber.START else TitleNumber.END
                    edit { it.copy(numbers = it.numbers + (field to
                        (if (endpoint == TrimEndpoint.START) next.startUs else next.endUs).toString())) }
                }
            }
        }
        range.setOnTouchListener { _, event -> trackGesture(event); false }
        body.addView(range, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        if (manualCaptions) body.addView(context.editorText(context.getString(R.string.caption_shared_style), heading = true))
        body.addView(style)
        body.addView(color)
        val alignment = EditorActionGrid(context, maximumColumns = 3, minimumCellDp = 88).apply { singleSelection = true }
        for ((choice, label, description) in listOf(
            Triple(TitleAlignment.START, R.string.editor_title_start_alignment, R.string.editor_title_start_alignment_description),
            Triple(TitleAlignment.CENTER, R.string.editor_title_center_alignment, R.string.editor_title_center_alignment_description),
            Triple(TitleAlignment.END, R.string.editor_title_end_alignment, R.string.editor_title_end_alignment_description),
        )) {
            val button = context.editorRadio(context.getString(label), context.getString(description)).apply {
                id = when (choice) {
                    TitleAlignment.START -> R.id.editor_title_align_start
                    TitleAlignment.CENTER -> R.id.editor_title_align_center
                    TitleAlignment.END -> R.id.editor_title_align_end
                }
                setOnClickListener { edit { it.copy(alignment = choice) } }
            }
            alignmentButtons[choice] = button
            alignment.addView(button)
        }
        body.addView(alignment)
        for (field in listOf(TitleNumber.SIZE, TitleNumber.LEFT, TitleNumber.TOP, TitleNumber.WIDTH, TitleNumber.HEIGHT)) {
            val readout = context.editorText("")
            readouts[field] = readout
            body.addView(readout)
            val slider = Slider(androidx.appcompat.view.ContextThemeWrapper(context, R.style.ThemeOverlay_Corto_EditorWidgets)).apply {
                id = sliderId(field)
                layoutDirection = View.LAYOUT_DIRECTION_LTR
                valueFrom = if (field == TitleNumber.SIZE) .02f else if (field == TitleNumber.WIDTH || field == TitleNumber.HEIGHT) .01f else 0f
                valueTo = if (field == TitleNumber.SIZE) .12f else 1f
                value = valueFrom
                minimumHeight = context.editorDp(49)
                contentDescription = context.getString(label(field))
                addOnChangeListener { _, value, user ->
                    if (user && !binding) edit { it.copy(numbers = it.numbers + (field to value.toDouble().toString())) }
                }
                setOnTouchListener { _, event -> trackGesture(event); false }
            }
            sliders[field] = slider
            body.addView(slider, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        exact.id = R.id.editor_title_exact
        exact.setOnClickListener { edit { it.copy(exactExpanded = !it.exactExpanded) } }
        body.addView(exact)
        for (field in TitleNumber.values()) {
            val input = TitleTextInput(context, 64, inputId(field)).apply {
                isSaveEnabled = false
                minHeight = context.editorDp(49)
                minLines = 1
                maxLines = 1
                inputType = InputType.TYPE_CLASS_NUMBER or
                    if (field == TitleNumber.START || field == TitleNumber.END) 0 else InputType.TYPE_NUMBER_FLAG_DECIMAL
                textDirection = View.TEXT_DIRECTION_LTR
                setTextAppearance(R.style.TextAppearance_Corto_BodyLarge)
                setTextColor(context.getColor(R.color.corto_on_surface))
                contentDescription = context.getString(label(field))
                onInsertionRejected = {
                    insertionError = context.getString(R.string.editor_title_number_limit)
                    status.text = insertionError
                }
                onRawChanged = { raw ->
                    if (!binding) edit { it.copy(numbers = it.numbers + (field to raw.text),
                        numberSelections = it.numberSelections + (field to raw.selection), focusedField = field.name) }
                }
            }
            inputs[field] = input
            numericPanel.addView(TextInputLayout(context).apply {
                hint = context.getString(label(field))
                boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
                addView(input, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            })
        }
        body.addView(numericPanel)
        body.addView(context.editorText(context.getString(if (manualCaptions) R.string.caption_safe_area else R.string.editor_title_safe_area)))
        status.id = R.id.editor_title_status
        status.accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        receiptSummary.id = R.id.editor_title_summary
        safeAreaWarning.id = R.id.editor_title_box_warning
        details.id = R.id.editor_title_details
        details.isCheckable = true
        details.setOnClickListener {
            detailsExpanded = !detailsExpanded
            refreshReceipt()
        }
        receipt.id = R.id.editor_title_receipt
        body.addView(status)
        body.addView(receiptSummary)
        body.addView(safeAreaWarning)
        body.addView(details)
        body.addView(receipt)
        review.id = R.id.editor_title_review
        apply.id = R.id.editor_title_apply
        cancel.id = R.id.editor_title_cancel
        delete.id = R.id.editor_title_delete
        retry.id = R.id.editor_title_retry
        review.setOnClickListener { captureRawDraft()?.let { onReviewRequested?.invoke(it) } }
        apply.setOnClickListener { onApplyRequested?.invoke() }
        cancel.setOnClickListener { onCancelRequested?.invoke() }
        delete.setOnClickListener { onDeleteRequested?.invoke() }
        retry.setOnClickListener { onRetryRequested?.invoke() }
        body.addView(context.editorActionGrid(review, apply))
        body.addView(context.editorActionGrid(cancel, delete))
        body.addView(retry)
    }

    fun bind(value: TitleEditorUiState) {
        TitleImeTrace.record("widget.bind.incoming", value.draft?.text)
        val previous = draft
        if (state?.receipt != value.receipt || state?.token?.projectId != value.token.projectId) detailsExpanded = false
        state = value
        draft = value.draft ?: value.title?.let { EditorTitleDraft.from(value.token, it, value.durationUs) }
        binding = true
        try {
            val raw = draft
            if (raw != null && (previous?.text != raw.text || textInput.text.toString() != raw.text.text)) textInput.restore(raw.text)
        } finally {
            binding = false
        }
        refresh()
        TitleImeTrace.record("widget.bind.actual", textInput.snapshot())
    }

    fun captureRawDraft(): EditorTitleDraft? = draft?.copy(text = textInput.snapshot(),
        numberSelections = inputs.mapValues { it.value.snapshot().selection },
        focusedField = when {
            textInput.hasFocus() -> "text"
            else -> inputs.entries.firstOrNull { it.value.hasFocus() }?.key?.name ?: draft?.focusedField
        })

    fun restoreFocus() {
        val raw = draft ?: return
        val target = if (raw.focusedField == "text") textInput
        else inputs.entries.firstOrNull { it.key.name == raw.focusedField }?.value
        target?.requestFocus()
    }

    private fun edit(action: (EditorTitleDraft) -> EditorTitleDraft) {
        if (binding || state?.enabled != true || state?.readOnly == true ||
            state?.saveState == EditorWidgetSaveState.SAVING) return
        val old = draft ?: return
        val next = action(old)
        draft = next.copy(generation = if (old.sameContent(next)) old.generation else old.generation + 1)
        onDraftChanged?.invoke(requireNotNull(draft))
        refresh()
    }

    private fun trackGesture(event: MotionEvent) {
        if (binding) return
        if (event.actionMasked == MotionEvent.ACTION_DOWN) gestureRestore = draft
        if (event.actionMasked == MotionEvent.ACTION_CANCEL) {
            gestureRestore?.let { draft = it; onDraftChanged?.invoke(it); refresh() }
            gestureRestore = null
        } else if (event.actionMasked == MotionEvent.ACTION_UP) gestureRestore = null
    }

    private fun refresh() {
        val current = state ?: return
        val raw = draft
        add.editorVisible(raw == null)
        add.isEnabled = current.enabled
        body.editorVisible(raw != null)
        if (raw == null) return
        binding = true
        try {
            inputs.forEach { (field, input) ->
                val text = raw.numbers.getValue(field)
                val selection = raw.numberSelections[field]
                if (input.text.toString() != text || (selection != null && input.snapshot().selection != selection))
                    input.restore(selection?.withText(text) ?: TitleTextState(text))
            }
            sliders.forEach { (field, slider) ->
                val value = raw.numbers.getValue(field).toDoubleOrNull()
                if (value != null && value.isFinite()) slider.value = value.toFloat().coerceIn(slider.valueFrom, slider.valueTo)
                readouts[field]?.text = context.getString(R.string.editor_title_value, context.getString(label(field)),
                    value?.let { String.format(Locale.ROOT, if (projectClock) "%.1f" else "%.3f", it) } ?: raw.numbers.getValue(field))
            }
            val start = raw.numbers.getValue(TitleNumber.START).toLongOrNull()
            val end = raw.numbers.getValue(TitleNumber.END).toLongOrNull()
            val validRange = start != null && end != null && start >= 0 && end > start && end <= current.durationUs
            if (validRange) {
                range.values = listOf(TrimRangeProjection.position(requireNotNull(start), current.durationUs),
                    TrimRangeProjection.position(requireNotNull(end), current.durationUs))
                times.text = context.getString(R.string.editor_title_times, EditorTimeDisplay.tenths(start).toPlainString(),
                    EditorTimeDisplay.tenths(end).toPlainString())
            } else times.text = context.getString(if (manualCaptions) R.string.caption_range else R.string.editor_title_range)
            numericPanel.editorVisible(raw.exactExpanded)
            exact.setText(if (manualCaptions) {
                if (raw.exactExpanded) R.string.caption_hide_exact else R.string.caption_exact
            } else if (raw.exactExpanded) R.string.editor_title_hide_exact else R.string.editor_title_exact)
            style.bindText(style.optionLabels[if (raw.bold) 1 else 0])
            val colorIndex = colors.indexOfFirst { it.first == raw.rgb }
            color.bindText(if (colorIndex >= 0) color.optionLabels[colorIndex]
                else context.getString(R.string.editor_ui_custom_solid, raw.rgb))
            alignmentButtons.forEach { (choice, button) -> button.isChecked = raw.alignment == choice }
            val editing = current.enabled && !current.readOnly && current.saveState != EditorWidgetSaveState.SAVING
            textInput.isEnabled = editing
            inputs.values.forEach { it.isEnabled = editing }
            sliders.forEach { (field, slider) ->
                slider.isEnabled = editing && raw.numbers.getValue(field).toDoubleOrNull()?.isFinite() == true
            }
            range.isEnabled = editing && validRange
            alignmentButtons.values.forEach { it.isEnabled = editing }
            style.choice.isEnabled = editing
            color.choice.isEnabled = editing
            exact.isEnabled = editing
        } finally {
            binding = false
        }
        refreshActions()
    }

    private fun refreshActions() {
        val current = state ?: return
        val raw = draft ?: return
        if (manualCaptions) {
            listOf(add, review, apply, cancel, delete, retry, status, receiptSummary, details, receipt, safeAreaWarning)
                .forEach { it.editorVisible(false) }
            textField.error = insertionError ?: if (raw.text.text.length > 256)
                "This manual cue exceeds 256 UTF-16 units. Exact text is kept." else null
            return
        }
        val busy = current.saveState == EditorWidgetSaveState.SAVING
        val stale = raw.token.revision != current.token.revision || current.saveState == EditorWidgetSaveState.STALE
        val validated = runCatching { raw.title() }
        val valid = validated.isSuccess
        val canReview = current.enabled && !busy && !stale && !raw.isComposing && valid
        review.isEnabled = canReview
        apply.isEnabled = canReview && current.canApplyReview
        cancel.isEnabled = !busy && current.enabled
        delete.editorVisible(current.title != null)
        delete.isEnabled = current.title != null && current.enabled && !current.readOnly && !busy && !stale
        retry.editorVisible(current.saveState == EditorWidgetSaveState.FAILED)
        retry.isEnabled = current.enabled && !busy && !stale && !raw.isComposing
        textField.error = insertionError ?: if (raw.text.text.length > StaticTitle.MAX_TEXT_UNITS)
            context.getString(R.string.editor_title_accepted_limit) else null
        status.text = when {
            insertionError != null -> insertionError
            stale -> context.getString(R.string.editor_title_stale)
            busy -> current.message ?: context.editorSaveText(current.saveState)
            raw.isComposing -> context.getString(R.string.editor_title_composing)
            !valid -> context.getString(R.string.editor_title_not_saved,
                validated.exceptionOrNull()?.message ?: context.getString(R.string.editor_title_review_needed))
            current.saveState == EditorWidgetSaveState.FAILED -> current.message ?: context.editorSaveText(current.saveState)
            raw.hasChangesFrom(current.title) -> current.message ?: context.getString(R.string.editor_title_review_needed)
            else -> current.message ?: context.getString(R.string.editor_title_saved)
        }
        refreshReceipt()
    }

    private fun refreshReceipt() {
        val current = state ?: return
        val raw = draft ?: return
        val layoutState = when {
            current.canApplyReview -> R.string.editor_title_layout_reviewed
            !raw.hasChangesFrom(current.title) -> R.string.editor_title_layout_saved
            !current.receipt.isNullOrBlank() -> R.string.editor_title_layout_not_applied
            else -> R.string.editor_title_layout_needs_review
        }
        receiptSummary.text = context.getString(R.string.editor_title_font_summary,
            context.getString(if (raw.bold) R.string.editor_title_bold else R.string.editor_title_normal)) +
            "\n" + context.getString(layoutState)
        val box = runCatching { raw.title().box }.getOrNull()
        val outsideGuide = box != null &&
            (box.left < .05 || box.top < .05 || box.left + box.width > .95 || box.top + box.height > .95)
        safeAreaWarning.setText(R.string.editor_title_box_safe_warning)
        safeAreaWarning.editorVisible(outsideGuide)
        val hasReceipt = !current.receipt.isNullOrBlank()
        details.editorVisible(hasReceipt)
        details.isChecked = detailsExpanded
        details.setText(if (detailsExpanded) R.string.editor_title_hide_details else R.string.editor_title_details)
        receipt.text = current.receipt.orEmpty()
        receipt.editorVisible(hasReceipt && detailsExpanded)
    }

    private fun label(field: TitleNumber): Int = when (field) {
        TitleNumber.START -> R.string.editor_title_start
        TitleNumber.END -> R.string.editor_title_end
        TitleNumber.SIZE -> R.string.editor_title_size
        TitleNumber.LEFT -> R.string.editor_title_left
        TitleNumber.TOP -> R.string.editor_title_top
        TitleNumber.WIDTH -> R.string.editor_title_width
        TitleNumber.HEIGHT -> R.string.editor_title_height
    }

    private fun inputId(field: TitleNumber): Int = when (field) {
        TitleNumber.START -> R.id.editor_title_start_input
        TitleNumber.END -> R.id.editor_title_end_input
        TitleNumber.SIZE -> R.id.editor_title_size_input
        TitleNumber.LEFT -> R.id.editor_title_left_input
        TitleNumber.TOP -> R.id.editor_title_top_input
        TitleNumber.WIDTH -> R.id.editor_title_width_input
        TitleNumber.HEIGHT -> R.id.editor_title_height_input
    }

    private fun sliderId(field: TitleNumber): Int = when (field) {
        TitleNumber.SIZE -> R.id.editor_title_size
        TitleNumber.LEFT -> R.id.editor_title_left
        TitleNumber.TOP -> R.id.editor_title_top
        TitleNumber.WIDTH -> R.id.editor_title_width
        TitleNumber.HEIGHT -> R.id.editor_title_height
        else -> error("Timing uses the project interval rail.")
    }
}
