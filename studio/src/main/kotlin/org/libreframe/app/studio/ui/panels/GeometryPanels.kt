package org.libreframe.app.studio.ui.panels

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.Flip
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.unit.dp
import org.libreframe.app.studio.domain.edit.SetAspectRatio
import org.libreframe.app.studio.domain.edit.SetBackgroundColor
import org.libreframe.app.studio.domain.edit.SetClipTransform
import org.libreframe.app.studio.domain.model.AspectRatio
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.CropRect
import org.libreframe.app.studio.domain.model.LiveClipParams
import org.libreframe.app.studio.domain.model.Project
import org.libreframe.app.studio.presentation.EditorIntent
import org.libreframe.app.studio.ui.common.ChipGroup
import org.libreframe.app.studio.ui.common.ChoiceChip
import org.libreframe.app.studio.ui.common.ColorSwatchRow
import org.libreframe.app.studio.ui.common.SectionLabel
import org.libreframe.app.studio.ui.common.StudioSliderRow
import org.libreframe.app.studio.ui.common.SupportingText
import org.libreframe.app.studio.ui.common.formatPercent
import org.libreframe.app.studio.ui.theme.StudioDimens
import org.libreframe.app.studio.ui.theme.minTouchTarget

internal enum class CropEdge(val label: String) {
    LEFT("Left"),
    TOP("Top"),
    RIGHT("Right"),
    BOTTOM("Bottom"),
}

/** The visible part of the frame can never shrink below this fraction in either direction. */
internal const val MIN_VISIBLE_FRACTION = 0.1f

/** Fraction of the frame cut away at [edge] (the crop rect stores the visible region, not the cut). */
internal fun CropRect.cutAt(edge: CropEdge): Float = when (edge) {
    CropEdge.LEFT -> left
    CropEdge.TOP -> top
    CropEdge.RIGHT -> 1f - right
    CropEdge.BOTTOM -> 1f - bottom
}

internal fun CropRect.opposite(edge: CropEdge): CropEdge = when (edge) {
    CropEdge.LEFT -> CropEdge.RIGHT
    CropEdge.RIGHT -> CropEdge.LEFT
    CropEdge.TOP -> CropEdge.BOTTOM
    CropEdge.BOTTOM -> CropEdge.TOP
}

/** Largest cut [edge] can take while the opposite side keeps its cut and [MIN_VISIBLE_FRACTION] stays visible. */
internal fun CropRect.maxCutAt(edge: CropEdge): Float = (1f - MIN_VISIBLE_FRACTION - cutAt(opposite(edge))).coerceAtLeast(0f)

internal fun CropRect.withCut(edge: CropEdge, cut: Float): CropRect {
    val c = cut.coerceIn(0f, maxCutAt(edge))
    return when (edge) {
        CropEdge.LEFT -> copy(left = c)
        CropEdge.TOP -> copy(top = c)
        CropEdge.RIGHT -> copy(right = 1f - c)
        CropEdge.BOTTOM -> copy(bottom = 1f - c)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CropPanel(clip: Clip, onIntent: (EditorIntent) -> Unit, onDone: () -> Unit) {
    val transform = clip.transform
    val crop = transform.crop
    PanelScaffold(title = "Crop", onDone = onDone) {
        CropEdge.entries.forEach { edge ->
            val maxCut = crop.maxCutAt(edge)
            StudioSliderRow(
                label = "${edge.label} cut",
                value = crop.cutAt(edge),
                valueRange = 0f..maxCut.coerceAtLeast(MIN_VISIBLE_FRACTION / 10f),
                valueText = { formatPercent(it) },
                onLiveChange = {
                    onIntent(EditorIntent.LiveUpdate(clip.id, LiveClipParams(transform = transform.copy(crop = crop.withCut(edge, it)))))
                },
                onCommit = {
                    onIntent(EditorIntent.Edit(SetClipTransform(clip.id, transform.copy(crop = crop.withCut(edge, it)))))
                },
                enabled = maxCut > 0f,
            )
        }
        SupportingText("At least ${formatPercent(MIN_VISIBLE_FRACTION)} of the picture always stays visible.")
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(StudioDimens.chipGap),
            verticalArrangement = Arrangement.spacedBy(StudioDimens.chipGap),
        ) {
            ShortcutButton(
                label = "Reset crop",
                enabled = !crop.isFull,
                icon = { Icon(Icons.Filled.Restore, contentDescription = null, modifier = Modifier.size(18.dp)) },
                onClick = { onIntent(EditorIntent.Edit(SetClipTransform(clip.id, transform.copy(crop = CropRect.FULL)))) },
            )
            ShortcutButton(
                label = "Rotate 90°",
                icon = { Icon(Icons.AutoMirrored.Filled.RotateRight, contentDescription = null, modifier = Modifier.size(18.dp)) },
                onClick = {
                    val rotated = (transform.rotationDegrees + 90f) % 360f
                    onIntent(EditorIntent.Edit(SetClipTransform(clip.id, transform.copy(rotationDegrees = rotated))))
                },
            )
            ShortcutButton(
                label = "Flip horizontal",
                icon = { Icon(Icons.Filled.Flip, contentDescription = null, modifier = Modifier.size(18.dp)) },
                onClick = {
                    onIntent(EditorIntent.Edit(SetClipTransform(clip.id, transform.copy(flipHorizontal = !transform.flipHorizontal))))
                },
            )
            ShortcutButton(
                label = "Flip vertical",
                icon = { Icon(Icons.Filled.Flip, contentDescription = null, modifier = Modifier.size(18.dp).rotate(90f)) },
                onClick = {
                    onIntent(EditorIntent.Edit(SetClipTransform(clip.id, transform.copy(flipVertical = !transform.flipVertical))))
                },
            )
        }
    }
}

@Composable
private fun ShortcutButton(label: String, onClick: () -> Unit, icon: @Composable () -> Unit, enabled: Boolean = true) {
    OutlinedButton(onClick = onClick, enabled = enabled, modifier = Modifier.minTouchTarget()) {
        icon()
        Spacer(Modifier.width(8.dp))
        Text(label)
    }
}

private fun AspectRatio.nickname(): String = when (this) {
    AspectRatio.R16_9 -> "Widescreen"
    AspectRatio.R9_16 -> "Vertical"
    AspectRatio.R1_1 -> "Square"
    AspectRatio.R4_5 -> "Portrait"
    AspectRatio.R4_3 -> "Classic"
    AspectRatio.R3_4 -> "Tall"
    AspectRatio.R21_9 -> "Cinematic"
}

@Composable
internal fun CanvasPanel(project: Project, onIntent: (EditorIntent) -> Unit, onDone: () -> Unit) {
    PanelScaffold(title = "Canvas", onDone = onDone) {
        SectionLabel("Aspect ratio")
        ChipGroup {
            AspectRatio.entries.forEach { ratio ->
                ChoiceChip(
                    label = ratio.label,
                    selected = project.aspectRatio == ratio,
                    onClick = { onIntent(EditorIntent.Edit(SetAspectRatio(ratio))) },
                )
            }
        }
        SupportingText("${project.aspectRatio.nickname()}. Clips stay fitted inside the new canvas.")
        SectionLabel("Background")
        ColorSwatchRow(
            selectedArgb = project.backgroundColorArgb,
            onSelect = { argb -> if (argb != null) onIntent(EditorIntent.Edit(SetBackgroundColor(argb))) },
        )
        SupportingText("Shown wherever the picture does not fill the canvas.")
    }
}
