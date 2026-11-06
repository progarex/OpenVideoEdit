package org.libreframe.app

import android.os.Bundle
import java.util.UUID

internal data class TitleTextState(
    val text: String,
    val selectionStart: Int = text.length,
    val selectionEnd: Int = selectionStart,
    val composingStart: Int = -1,
    val composingEnd: Int = -1,
) {
    val isComposing: Boolean get() = composingStart >= 0 && composingEnd >= composingStart
    val selection: TitleSelectionState get() = TitleSelectionState(selectionStart, selectionEnd, composingStart, composingEnd)

    fun valid(): TitleTextState = copy(
        selectionStart = selectionStart.coerceIn(0, text.length),
        selectionEnd = selectionEnd.coerceIn(0, text.length),
        composingStart = if (composingStart in 0..text.length && composingEnd in composingStart..text.length) composingStart else -1,
        composingEnd = if (composingStart in 0..text.length && composingEnd in composingStart..text.length) composingEnd else -1,
    )
}

internal data class TitleSelectionState(
    val start: Int,
    val end: Int,
    val composingStart: Int = -1,
    val composingEnd: Int = -1,
) {
    val isComposing: Boolean get() = composingStart >= 0 && composingEnd >= composingStart
    fun withText(text: String): TitleTextState =
        TitleTextState(text, start, end, composingStart, composingEnd).valid()
}

internal object TitleRawLimit {
    const val UTF16_UNITS = 16_384
    const val PARCEL_BYTES = 64 * 1024

    fun accepts(length: Int, start: Int, end: Int, inserted: Int, maximum: Int = UTF16_UNITS): Boolean =
        start in 0..length && end in start..length && inserted >= 0 &&
            length.toLong() - (end - start) + inserted <= maximum
}

internal enum class TitleNumber { START, END, SIZE, LEFT, TOP, WIDTH, HEIGHT }

/** Unaccepted input, not a second persisted title model. Text occurs once in its recovery Bundle. */
internal data class EditorTitleDraft(
    val token: EditorWidgetToken,
    val titleId: String,
    val text: TitleTextState,
    val numbers: Map<TitleNumber, String>,
    val bold: Boolean = false,
    val rgb: Int = 0xffffff,
    val alignment: TitleAlignment = TitleAlignment.CENTER,
    val generation: Long = 0,
    val exactExpanded: Boolean = false,
    val focusedField: String? = null,
    val numberSelections: Map<TitleNumber, TitleSelectionState> = emptyMap(),
) {
    val isComposing: Boolean get() = text.isComposing || numberSelections.values.any { it.isComposing }
    fun title(): StaticTitle {
        fun number(field: TitleNumber): Double = numbers.getValue(field).toDoubleOrNull()
            ?.takeIf { it.isFinite() } ?: error("Enter a finite ${field.name.lowercase()} value.")
        return StaticTitle(
            id = titleId, text = text.text,
            startUs = numbers.getValue(TitleNumber.START).toLongOrNull() ?: error("Enter exact project Start in microseconds."),
            endUs = numbers.getValue(TitleNumber.END).toLongOrNull() ?: error("Enter exact project End in microseconds."),
            fontSize = number(TitleNumber.SIZE), bold = bold, rgb = rgb, alignment = alignment,
            box = TitleBox(number(TitleNumber.LEFT), number(TitleNumber.TOP), number(TitleNumber.WIDTH), number(TitleNumber.HEIGHT)),
        )
    }

    fun hasChangesFrom(accepted: StaticTitle?): Boolean =
        accepted == null || isComposing || runCatching { title() != accepted }.getOrDefault(true)

    fun sameContent(other: EditorTitleDraft): Boolean =
        token == other.token && titleId == other.titleId && text.text == other.text.text &&
            numbers == other.numbers && bold == other.bold && rgb == other.rgb && alignment == other.alignment

    fun toBundle(): Bundle = Bundle().apply {
        putString("project", token.projectId)
        putLong("revision", token.revision)
        putString("clip", token.selectedClipId)
        putString("titleId", titleId)
        putString("text", text.text)
        putInt("selectionStart", text.selectionStart)
        putInt("selectionEnd", text.selectionEnd)
        putInt("composingStart", text.composingStart)
        putInt("composingEnd", text.composingEnd)
        for ((key, value) in numbers) putString(key.name, value)
        for ((key, value) in numberSelections) putIntArray("selection_${key.name}",
            intArrayOf(value.start, value.end, value.composingStart, value.composingEnd))
        putBoolean("bold", bold)
        putInt("rgb", rgb)
        putString("alignment", alignment.name)
        putLong("generation", generation)
        putBoolean("exact", exactExpanded)
        putString("focus", focusedField)
    }

    companion object {
        fun from(token: EditorWidgetToken, title: StaticTitle?, durationUs: Long): EditorTitleDraft {
            val box = title?.box ?: TitleBox()
            return EditorTitleDraft(token, title?.id ?: UUID.randomUUID().toString(),
                TitleTextState(title?.text.orEmpty()), mapOf(
                    TitleNumber.START to (title?.startUs ?: 0L).toString(),
                    TitleNumber.END to (title?.endUs ?: durationUs).toString(),
                    TitleNumber.SIZE to (title?.fontSize ?: .06).toString(),
                    TitleNumber.LEFT to box.left.toString(), TitleNumber.TOP to box.top.toString(),
                    TitleNumber.WIDTH to box.width.toString(), TitleNumber.HEIGHT to box.height.toString(),
                ), title?.bold ?: false, title?.rgb ?: 0xffffff, title?.alignment ?: TitleAlignment.CENTER)
        }

        fun restore(bundle: Bundle, current: EditorWidgetToken): EditorTitleDraft {
            val text = requireNotNull(bundle.getString("text"))
            require(text.length <= TitleRawLimit.UTF16_UNITS) { "Recovered title exceeds the raw input limit." }
            val numbers = TitleNumber.values().associateWith { field ->
                requireNotNull(bundle.getString(field.name)).also {
                    require(it.length <= 64) { "Recovered title number exceeds the input limit." }
                }
            }
            return EditorTitleDraft(
                current.copy(projectId = requireNotNull(bundle.getString("project")), revision = bundle.getLong("revision"),
                    selectedClipId = bundle.getString("clip")),
                requireNotNull(bundle.getString("titleId")),
                TitleTextState(text, bundle.getInt("selectionStart"), bundle.getInt("selectionEnd"),
                    bundle.getInt("composingStart", -1), bundle.getInt("composingEnd", -1)).valid(),
                numbers, bundle.getBoolean("bold"), bundle.getInt("rgb"),
                TitleAlignment.valueOf(requireNotNull(bundle.getString("alignment"))), bundle.getLong("generation"),
                bundle.getBoolean("exact"), bundle.getString("focus"),
                TitleNumber.values().mapNotNull { field ->
                    bundle.getIntArray("selection_${field.name}")?.takeIf { it.size == 4 }?.let {
                        field to TitleSelectionState(it[0], it[1], it[2], it[3]).withText(numbers.getValue(field)).selection
                    }
                }.toMap(),
            )
        }
    }
}

internal data class TitleEditorUiState(
    val token: EditorWidgetToken,
    val title: StaticTitle?,
    val durationUs: Long,
    val draft: EditorTitleDraft? = null,
    val saveState: EditorWidgetSaveState = EditorWidgetSaveState.SAVED,
    val message: String? = null,
    val receipt: String? = null,
    val canApplyReview: Boolean = false,
    val enabled: Boolean = true,
    val readOnly: Boolean = false,
)

internal data class TitleFramePresentation(
    val baseline: EditorWidgetToken,
    val draftGeneration: Long,
    val operationId: String,
    val projectTimeUs: Long,
)
