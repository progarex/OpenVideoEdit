package org.libreframe.app.studio.ui.panels

import android.graphics.Typeface
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatAlignLeft
import androidx.compose.material.icons.automirrored.filled.FormatAlignRight
import androidx.compose.material.icons.filled.FormatAlignCenter
import androidx.compose.material.icons.filled.FormatBold
import androidx.compose.material.icons.filled.FormatItalic
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import org.libreframe.app.studio.domain.edit.SetTextContent
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.LiveClipParams
import org.libreframe.app.studio.domain.model.StudioLimits
import org.libreframe.app.studio.domain.model.TextAlignment
import org.libreframe.app.studio.domain.model.TextAnimation
import org.libreframe.app.studio.domain.model.TextContent
import org.libreframe.app.studio.domain.model.TextFont
import org.libreframe.app.studio.presentation.EditorIntent
import org.libreframe.app.studio.ui.common.ChipGroup
import org.libreframe.app.studio.ui.common.ChoiceChip
import org.libreframe.app.studio.ui.common.ColorSwatchRow
import org.libreframe.app.studio.ui.common.SectionLabel
import org.libreframe.app.studio.ui.common.StudioSliderRow
import org.libreframe.app.studio.ui.common.StudioSwitchRow
import org.libreframe.app.studio.ui.common.StudioTabs
import org.libreframe.app.studio.ui.common.SupportingText
import org.libreframe.app.studio.ui.common.ToggleChip
import org.libreframe.app.studio.ui.common.formatPercent
import org.libreframe.app.studio.ui.common.formatSeconds

internal const val MAX_TEXT_CHARS = 200
private const val TEXT_COMMIT_DEBOUNCE_MS = 500L
private const val DEFAULT_BACKGROUND_ALPHA = 0xB3
internal const val MAX_ANIMATION_US = 2L * StudioLimits.US_PER_SECOND
internal const val MIN_ANIMATION_US = 100_000L

internal fun withAlpha(argb: Int, alpha: Int): Int = (alpha.coerceIn(0, 255) shl 24) or (argb and 0x00FFFFFF)

internal fun alphaOf(argb: Int): Int = (argb ushr 24) and 0xFF

/** A brand-new title still holds the placeholder, which is pre-selected so the first keystroke replaces it. */
internal fun initialTextSelection(text: String): TextRange =
    if (text == TextContent().text) TextRange(0, text.length) else TextRange(text.length)

private fun outlineReadout(fraction: Float): String =
    if (fraction < 0.0005f) "Off" else String.format(Locale.getDefault(), "%.1f%%", fraction * 100f)

@Composable
internal fun TextEditorPanel(clip: Clip, onIntent: (EditorIntent) -> Unit, onDone: () -> Unit) {
    val committed = clip.text ?: return
    val clipId = clip.id
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    var tab by rememberSaveable { mutableIntStateOf(0) }
    // The field keeps its own state (cursor, IME composition) across recompositions and rotation.
    var field by rememberSaveable(clipId, stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(committed.text, initialTextSelection(committed.text)))
    }
    // Style edits must carry the text the user already typed, even if its debounced commit has not landed yet.
    val current = committed.copy(text = field.text)
    val latestCurrent by rememberUpdatedState(current)
    val latestCommitted by rememberUpdatedState(committed)
    val latestIntent by rememberUpdatedState(onIntent)
    val lastSentText = remember(clipId) { arrayOf(committed.text) }

    fun flushTypedText() {
        val content = latestCurrent
        if (content.text != latestCommitted.text) {
            lastSentText[0] = content.text
            latestIntent(EditorIntent.Edit(SetTextContent(clipId, content, mergeKey = "text:$clipId")))
        }
    }

    val commit: (TextContent) -> Unit = { content ->
        lastSentText[0] = content.text
        onIntent(EditorIntent.Edit(SetTextContent(clipId, content)))
    }
    val live: (TextContent) -> Unit = { content ->
        onIntent(EditorIntent.LiveUpdate(clipId, LiveClipParams(text = content)))
    }

    LaunchedEffect(clipId) { focusRequester.requestFocus() }
    LaunchedEffect(field.text) {
        if (field.text != latestCommitted.text) {
            delay(TEXT_COMMIT_DEBOUNCE_MS)
            flushTypedText()
        }
    }
    // Undo/redo while the panel is open changes the text from outside; follow it instead of overwriting it later.
    LaunchedEffect(committed.text) {
        if (committed.text != lastSentText[0]) {
            lastSentText[0] = committed.text
            if (field.text != committed.text) field = TextFieldValue(committed.text, TextRange(committed.text.length))
        }
    }
    DisposableEffect(clipId) { onDispose { flushTypedText() } }

    PanelScaffold(
        title = "Edit text",
        onDone = {
            flushTypedText()
            keyboard?.hide()
            focusManager.clearFocus()
            onDone()
        },
    ) {
        OutlinedTextField(
            value = field,
            onValueChange = { value ->
                if (value.text.length <= MAX_TEXT_CHARS) {
                    val textChanged = value.text != field.text
                    field = value
                    if (textChanged) live(latestCurrent.copy(text = value.text))
                }
            },
            modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
            label = { Text("Text") },
            maxLines = 4,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            supportingText = if (field.text.length >= MAX_TEXT_CHARS * 4 / 5) {
                { Text("${field.text.length}/$MAX_TEXT_CHARS") }
            } else {
                null
            },
        )
        StudioTabs(titles = listOf("Style", "Color", "Background"), selectedIndex = tab, onSelect = { tab = it })
        when (tab) {
            0 -> StyleTab(current, commit, live)
            1 -> ColorTab(current, commit, live)
            else -> BackgroundTab(current, commit, live)
        }
    }
}

private fun TextAlignment.uiLabel(): String = when (this) {
    TextAlignment.START -> "Start"
    TextAlignment.CENTER -> "Center"
    TextAlignment.END -> "End"
}

private fun TextAlignment.icon(): ImageVector = when (this) {
    TextAlignment.START -> Icons.AutoMirrored.Filled.FormatAlignLeft
    TextAlignment.CENTER -> Icons.Filled.FormatAlignCenter
    TextAlignment.END -> Icons.AutoMirrored.Filled.FormatAlignRight
}

@Composable
private fun StyleTab(current: TextContent, commit: (TextContent) -> Unit, live: (TextContent) -> Unit) {
    SectionLabel("Font")
    ChipGroup {
        TextFont.entries.forEach { font ->
            val family = remember(font) { FontFamily(Typeface.create(font.family, Typeface.NORMAL)) }
            ChoiceChip(
                label = font.label,
                selected = current.font == font,
                onClick = { commit(current.copy(font = font)) },
                fontFamily = family,
            )
        }
    }
    StudioSliderRow(
        label = "Size",
        value = current.sizeFraction,
        valueRange = 0.03f..0.25f,
        valueText = { formatPercent(it) },
        onLiveChange = { live(current.copy(sizeFraction = it)) },
        onCommit = { commit(current.copy(sizeFraction = it)) },
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ToggleChip(
            label = "Bold",
            checked = current.bold,
            onCheckedChange = { commit(current.copy(bold = it)) },
            icon = Icons.Filled.FormatBold,
        )
        ToggleChip(
            label = "Italic",
            checked = current.italic,
            onCheckedChange = { commit(current.copy(italic = it)) },
            icon = Icons.Filled.FormatItalic,
        )
    }
    SectionLabel("Alignment")
    ChipGroup {
        TextAlignment.entries.forEach { alignment ->
            ChoiceChip(
                label = alignment.uiLabel(),
                selected = current.alignment == alignment,
                onClick = { commit(current.copy(alignment = alignment)) },
                icon = alignment.icon(),
            )
        }
    }
}

@Composable
private fun ColorTab(current: TextContent, commit: (TextContent) -> Unit, live: (TextContent) -> Unit) {
    SectionLabel("Text color")
    ColorSwatchRow(
        selectedArgb = current.colorArgb,
        onSelect = { argb -> if (argb != null) commit(current.copy(colorArgb = argb)) },
    )
    StudioSliderRow(
        label = "Outline width",
        value = current.strokeWidthFraction,
        valueRange = 0f..0.03f,
        valueText = { outlineReadout(it) },
        onLiveChange = { live(current.copy(strokeWidthFraction = it)) },
        onCommit = { commit(current.copy(strokeWidthFraction = it)) },
    )
    if (current.strokeWidthFraction > 0f) {
        SectionLabel("Outline color")
        ColorSwatchRow(
            selectedArgb = current.strokeColorArgb,
            onSelect = { argb -> if (argb != null) commit(current.copy(strokeColorArgb = argb)) },
        )
    }
    StudioSwitchRow(label = "Shadow", checked = current.shadow, onCheckedChange = { commit(current.copy(shadow = it)) })
}

@Composable
private fun BackgroundTab(current: TextContent, commit: (TextContent) -> Unit, live: (TextContent) -> Unit) {
    val alpha = alphaOf(current.backgroundColorArgb)
    val hasBackground = alpha > 0
    SectionLabel("Background color")
    ColorSwatchRow(
        selectedArgb = if (hasBackground) current.backgroundColorArgb else null,
        noneLabel = "None",
        onSelect = { argb ->
            val updated = if (argb == null) 0 else withAlpha(argb, if (hasBackground) alpha else DEFAULT_BACKGROUND_ALPHA)
            commit(current.copy(backgroundColorArgb = updated))
        },
    )
    StudioSliderRow(
        label = "Background opacity",
        value = alpha / 255f,
        valueRange = 0f..1f,
        valueText = { formatPercent(it) },
        onLiveChange = { live(current.copy(backgroundColorArgb = withAlpha(current.backgroundColorArgb, (it * 255f).roundToInt()))) },
        onCommit = { commit(current.copy(backgroundColorArgb = withAlpha(current.backgroundColorArgb, (it * 255f).roundToInt()))) },
        enabled = hasBackground,
    )
}

@Composable
internal fun TextAnimationPanel(clip: Clip, onIntent: (EditorIntent) -> Unit, onDone: () -> Unit) {
    val content = clip.text ?: return
    val maxUs = minOf(MAX_ANIMATION_US, clip.durationUs / 2)
    val animated = content.animationIn != TextAnimation.NONE || content.animationOut != TextAnimation.NONE
    val canSetDuration = animated && maxUs > MIN_ANIMATION_US
    val commit: (TextContent) -> Unit = { onIntent(EditorIntent.Edit(SetTextContent(clip.id, it))) }

    PanelScaffold(title = "Text animation", onDone = onDone) {
        SectionLabel("Animate in")
        ChipGroup {
            TextAnimation.entries.forEach { animation ->
                ChoiceChip(
                    label = animation.label,
                    selected = content.animationIn == animation,
                    onClick = { commit(content.copy(animationIn = animation)) },
                )
            }
        }
        SectionLabel("Animate out")
        ChipGroup {
            TextAnimation.entries.forEach { animation ->
                ChoiceChip(
                    label = animation.label,
                    selected = content.animationOut == animation,
                    onClick = { commit(content.copy(animationOut = animation)) },
                )
            }
        }
        StudioSliderRow(
            label = "Duration",
            value = content.animationDurationUs / StudioLimits.US_PER_SECOND.toFloat(),
            valueRange = (MIN_ANIMATION_US / StudioLimits.US_PER_SECOND.toFloat())..
                (if (maxUs > MIN_ANIMATION_US) maxUs / StudioLimits.US_PER_SECOND.toFloat() else 1f),
            valueText = { formatSeconds((it * StudioLimits.US_PER_SECOND).toLong()) },
            onLiveChange = {},
            onCommit = {
                val us = (it * 10f).roundToInt() * MIN_ANIMATION_US
                commit(content.copy(animationDurationUs = us.coerceIn(MIN_ANIMATION_US, maxOf(MIN_ANIMATION_US, maxUs))))
            },
            enabled = canSetDuration,
        )
        SupportingText(
            if (animated) {
                "Each animation lasts at most half of the title's length."
            } else {
                "Pick an animation to set how long it lasts."
            },
        )
    }
}
