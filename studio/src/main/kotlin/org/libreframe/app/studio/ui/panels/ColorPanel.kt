package org.libreframe.app.studio.ui.panels

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Compare
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt
import org.libreframe.app.studio.domain.edit.SetClipEffects
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.ClipEffects
import org.libreframe.app.studio.domain.model.ColorAdjustments
import org.libreframe.app.studio.domain.model.LiveClipParams
import org.libreframe.app.studio.presentation.EditorIntent
import org.libreframe.app.studio.ui.common.ChipBody
import org.libreframe.app.studio.ui.common.StudioSliderRow
import org.libreframe.app.studio.ui.common.StudioTabs
import org.libreframe.app.studio.ui.common.SupportingText
import org.libreframe.app.studio.ui.common.formatSigned
import org.libreframe.app.studio.ui.theme.minTouchTarget

private enum class AdjustmentGroup(val title: String) {
    LIGHT("Light"),
    COLOR("Color"),
    DETAIL("Detail"),
}

private class AdjustmentSpec(
    val label: String,
    val group: AdjustmentGroup,
    val signed: Boolean,
    val read: (ColorAdjustments) -> Float,
    val write: (ColorAdjustments, Float) -> ColorAdjustments,
)

private val AdjustmentSpecs = listOf(
    AdjustmentSpec("Brightness", AdjustmentGroup.LIGHT, true, { it.brightness }, { a, v -> a.copy(brightness = v) }),
    AdjustmentSpec("Contrast", AdjustmentGroup.LIGHT, true, { it.contrast }, { a, v -> a.copy(contrast = v) }),
    AdjustmentSpec("Highlights", AdjustmentGroup.LIGHT, true, { it.highlights }, { a, v -> a.copy(highlights = v) }),
    AdjustmentSpec("Shadows", AdjustmentGroup.LIGHT, true, { it.shadows }, { a, v -> a.copy(shadows = v) }),
    AdjustmentSpec("Saturation", AdjustmentGroup.COLOR, true, { it.saturation }, { a, v -> a.copy(saturation = v) }),
    AdjustmentSpec("Temperature", AdjustmentGroup.COLOR, true, { it.temperature }, { a, v -> a.copy(temperature = v) }),
    AdjustmentSpec("Tint", AdjustmentGroup.COLOR, true, { it.tint }, { a, v -> a.copy(tint = v) }),
    AdjustmentSpec("Sharpness", AdjustmentGroup.DETAIL, false, { it.sharpness }, { a, v -> a.copy(sharpness = v) }),
    AdjustmentSpec("Vignette", AdjustmentGroup.DETAIL, false, { it.vignette }, { a, v -> a.copy(vignette = v) }),
)

private const val PEEK_HOLD_MS = 300L
private const val ZERO_DETENT = 0.02f

/** Whole points (0.01 steps) with a small detent at neutral for the signed adjustments. */
internal fun snapAdjustment(raw: Float, signed: Boolean): Float {
    val rounded = (raw * 100f).roundToInt() / 100f
    return if (signed && abs(rounded) <= ZERO_DETENT) 0f else rounded
}

private fun adjustmentReadout(value: Float, signed: Boolean): String =
    if (signed) formatSigned(value) else (value * 100f).roundToInt().toString()

/** Hold = peek at the original while pressed; a quick tap latches it until the next tap. */
@Stable
private class CompareState {
    var holding by mutableStateOf(false)
    var latched by mutableStateOf(false)
    val showingOriginal: Boolean get() = holding || latched
}

@Composable
private fun CompareEffects(clipId: String, compare: CompareState, onIntent: (EditorIntent) -> Unit) {
    val latestIntent by rememberUpdatedState(onIntent)
    val overrideSent = remember(clipId) { booleanArrayOf(false) }
    val showing = compare.showingOriginal
    LaunchedEffect(showing, clipId) {
        if (showing) {
            overrideSent[0] = true
            latestIntent(EditorIntent.LiveUpdate(clipId, LiveClipParams(effects = ClipEffects())))
        } else if (overrideSent[0]) {
            overrideSent[0] = false
            latestIntent(EditorIntent.LiveUpdate(clipId, null))
        }
    }
    DisposableEffect(clipId) {
        onDispose { if (overrideSent[0]) latestIntent(EditorIntent.LiveUpdate(clipId, null)) }
    }
}

@Composable
private fun CompareChip(compare: CompareState, modifier: Modifier = Modifier) {
    val showing = compare.showingOriginal
    ChipBody(
        label = if (showing) "Original" else "Compare",
        checked = showing,
        icon = Icons.Filled.Compare,
        dimmed = false,
        interaction = Modifier
            .pointerInput(compare) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val wasLatched = compare.latched
                    compare.holding = true
                    val up = waitForUpOrCancellation()
                    compare.holding = false
                    val quickTap = up != null && up.uptimeMillis - down.uptimeMillis < PEEK_HOLD_MS
                    compare.latched = !wasLatched && quickTap
                }
            }
            .clearAndSetSemantics {
                role = Role.Button
                contentDescription = "Compare with original"
                stateDescription = if (showing) "Showing original" else "Showing edited"
                onClick(label = if (compare.latched) "Show edited version" else "Show original") {
                    compare.latched = !compare.latched
                    true
                }
            },
        modifier = modifier,
    )
}

@Composable
internal fun ColorPanel(clip: Clip, onIntent: (EditorIntent) -> Unit, onDone: () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val compare = remember(clip.id) { CompareState() }
    CompareEffects(clip.id, compare, onIntent)
    val effects = clip.effects
    val adjustments = effects.adjustments

    PanelScaffold(title = "Color", onDone = onDone) {
        StudioTabs(
            titles = AdjustmentGroup.entries.map { it.title },
            selectedIndex = tab,
            onSelect = { tab = it },
        )
        AdjustmentSpecs.filter { it.group.ordinal == tab }.forEach { spec ->
            key(spec.label) {
                StudioSliderRow(
                    label = spec.label,
                    value = spec.read(adjustments),
                    valueRange = if (spec.signed) -1f..1f else 0f..1f,
                    valueText = { adjustmentReadout(snapAdjustment(it, spec.signed), spec.signed) },
                    onLiveChange = {
                        compare.latched = false
                        val updated = spec.write(adjustments, snapAdjustment(it, spec.signed))
                        onIntent(EditorIntent.LiveUpdate(clip.id, LiveClipParams(effects = effects.copy(adjustments = updated))))
                    },
                    onCommit = {
                        val updated = spec.write(adjustments, snapAdjustment(it, spec.signed))
                        onIntent(EditorIntent.Edit(SetClipEffects(clip.id, effects.copy(adjustments = updated))))
                    },
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CompareChip(compare)
            Spacer(Modifier.weight(1f))
            TextButton(
                onClick = {
                    compare.latched = false
                    onIntent(EditorIntent.Edit(SetClipEffects(clip.id, effects.copy(adjustments = ColorAdjustments.NONE))))
                },
                enabled = !adjustments.isIdentity,
                modifier = Modifier.minTouchTarget(),
            ) { Text("Reset") }
        }
        SupportingText("Hold Compare to peek at the original, or tap it to switch. Reset clears these adjustments but keeps the filter.")
    }
}
