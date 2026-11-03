package org.libreframe.app

import android.content.Context
import android.content.res.ColorStateList
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.textview.MaterialTextView
import com.google.android.material.radiobutton.MaterialRadioButton
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.textfield.TextInputLayout
import android.widget.ArrayAdapter
import android.text.InputType
import kotlin.math.roundToInt

internal fun Context.editorDp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

internal fun Context.editorText(value: String, heading: Boolean = false) = MaterialTextView(this).apply {
    text = value
    setSingleLine(false)
    setTextAppearance(if (heading) R.style.TextAppearance_Corto_TitleLarge else R.style.TextAppearance_Corto_BodyMedium)
    setTextColor(ContextCompat.getColor(context, R.color.corto_on_surface))
    isAccessibilityHeading = heading
    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        .apply { setMargins(0, editorDp(4), 0, editorDp(4)) }
}

internal fun Context.editorButton(value: String, primary: Boolean = false) = MaterialButton(
    this, null,
    if (primary) com.google.android.material.R.attr.materialButtonStyle
    else com.google.android.material.R.attr.materialButtonOutlinedStyle,
).apply {
    text = value
    setSingleLine(false)
    minHeight = editorDp(56)
    minimumWidth = editorDp(48)
    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        .apply { setMargins(0, editorDp(4), 0, editorDp(4)) }
}

internal fun Context.editorRadio(value: String, description: String) = MaterialRadioButton(this).apply {
    text = value
    contentDescription = description
    minHeight = editorDp(49)
    minimumWidth = editorDp(49)
    isSaveEnabled = false
    setTextAppearance(R.style.TextAppearance_Corto_BodyLarge)
    setTextColor(ContextCompat.getColor(context, R.color.corto_on_surface))
    buttonTintList = ColorStateList(
        arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
        intArrayOf(ContextCompat.getColor(context, R.color.corto_link),
            ContextCompat.getColor(context, R.color.corto_on_surface_variant)),
    )
}

internal class EditorChoiceField(
    context: Context,
    viewId: Int,
    label: String,
    val optionLabels: List<String>,
    onSelected: (Int) -> Unit,
) : TextInputLayout(androidx.appcompat.view.ContextThemeWrapper(context, R.style.ThemeOverlay_Corto_EditorDropdown)) {
    private val choiceLabel = label
    val choice = MaterialAutoCompleteTextView(context).apply {
        id = viewId
        isSaveEnabled = false
        inputType = InputType.TYPE_NULL
        minHeight = context.editorDp(56)
        setSingleLine(false)
        setTextAppearance(R.style.TextAppearance_Corto_BodyLarge)
        setTextColor(ContextCompat.getColor(context, R.color.corto_on_surface))
        contentDescription = label
        setAdapter(object : ArrayAdapter<String>(context, android.R.layout.simple_list_item_1, optionLabels) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                super.getView(position, convertView, parent).apply {
                    if (this is android.widget.TextView) {
                        setSingleLine(false)
                        minHeight = context.editorDp(49)
                        setTextAppearance(R.style.TextAppearance_Corto_BodyLarge)
                        setTextColor(ContextCompat.getColor(context, R.color.corto_on_surface))
                        setBackgroundColor(ContextCompat.getColor(context, R.color.corto_surface))
                        setPadding(context.editorDp(16), context.editorDp(8), context.editorDp(16), context.editorDp(8))
                    }
                }
        })
        setOnItemClickListener { _, _, position, _ -> onSelected(position) }
    }

    init {
        hint = label
        boxBackgroundMode = BOX_BACKGROUND_OUTLINE
        endIconMode = END_ICON_DROPDOWN_MENU
        val radius = context.editorDp(12).toFloat()
        setBoxCornerRadii(radius, radius, radius, radius)
        addView(choice, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { setMargins(0, context.editorDp(8), 0, context.editorDp(8)) }
    }

    fun bindText(text: String) {
        if (choice.text.toString() != text) choice.setText(text, false)
        choice.contentDescription = context.getString(R.string.editor_ui_selected_choice, choiceLabel, text)
    }
}

internal fun LinearLayout.editorSurface() {
    orientation = LinearLayout.VERTICAL
    setPadding(context.editorDp(16), context.editorDp(12), context.editorDp(16), context.editorDp(16))
    background = com.google.android.material.shape.MaterialShapeDrawable().apply {
        shapeAppearanceModel = com.google.android.material.shape.ShapeAppearanceModel.builder()
            .setAllCornerSizes(context.editorDp(20).toFloat()).build()
        fillColor = ColorStateList.valueOf(ContextCompat.getColor(context, R.color.corto_surface_container))
        setStroke(context.editorDp(1).toFloat(), ContextCompat.getColor(context, R.color.corto_outline_variant))
    }
}

internal fun View.editorVisible(visible: Boolean) {
    visibility = if (visible) View.VISIBLE else View.GONE
}

internal fun Context.editorSaveText(state: EditorWidgetSaveState): String = getString(when (state) {
    EditorWidgetSaveState.SAVED -> R.string.editor_ui_saved
    EditorWidgetSaveState.DRAFT -> R.string.editor_ui_unapplied
    EditorWidgetSaveState.SAVING -> R.string.editor_ui_saving
    EditorWidgetSaveState.FAILED -> R.string.editor_ui_not_saved
    EditorWidgetSaveState.STALE -> R.string.editor_ui_stale
})
