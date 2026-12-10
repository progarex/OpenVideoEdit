package org.libreframe.app.studio.ui.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import org.libreframe.app.studio.domain.edit.SetClipEffects
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.ColorAdjustments
import org.libreframe.app.studio.domain.model.FilterPreset
import org.libreframe.app.studio.domain.model.FilterPresets
import org.libreframe.app.studio.domain.model.FilterSelection
import org.libreframe.app.studio.domain.model.LiveClipParams
import org.libreframe.app.studio.domain.model.VideoEffectSelection
import org.libreframe.app.studio.domain.model.VideoEffectType
import org.libreframe.app.studio.presentation.EditorIntent
import org.libreframe.app.studio.ui.common.StudioSliderRow
import org.libreframe.app.studio.ui.common.ChipGroup
import org.libreframe.app.studio.ui.common.ChoiceChip
import org.libreframe.app.studio.ui.common.SectionLabel
import org.libreframe.app.studio.ui.common.SupportingText
import org.libreframe.app.studio.ui.common.formatPercent

/** Fixed sample colours (sky, sun, grass, skin) that every filter tile is tinted from. */
private val SampleColors = listOf(
    Color(0xFF6FB1E6),
    Color(0xFFF2C46D),
    Color(0xFF5BA36A),
    Color(0xFFB5835A),
)

/**
 * Cheap on-screen approximation of an adjustment set, for the filter tiles only. The Media3 renderer owns the real
 * maths, so highlights/shadows/sharpness are rough or ignored here and the exported look can differ slightly.
 */
internal fun approximateLook(color: Color, a: ColorAdjustments): Color {
    val luma = 0.213f * color.red + 0.715f * color.green + 0.072f * color.blue
    val sat = 1f + a.saturation
    val contrast = 1f + a.contrast
    fun channel(c: Float, temperatureShift: Float, tintShift: Float): Float {
        var v = luma + (c - luma) * sat
        v = (v - 0.5f) * contrast + 0.5f
        v += a.brightness * 0.25f + temperatureShift + tintShift
        val l = luma.coerceIn(0f, 1f)
        v += a.shadows * 0.15f * (1f - l) + a.highlights * 0.15f * l
        return v.coerceIn(0f, 1f)
    }
    return Color(
        red = channel(color.red, a.temperature * 0.10f, 0f),
        green = channel(color.green, 0f, -a.tint * 0.08f),
        blue = channel(color.blue, -a.temperature * 0.10f, 0f),
        alpha = 1f,
    )
}

@Composable
internal fun FiltersPanel(clip: Clip, onIntent: (EditorIntent) -> Unit, onDone: () -> Unit) {
    val effects = clip.effects
    val appliedId = effects.filter.presetId?.takeIf { it != FilterPresets.NONE.id }
    val applied = FilterPresets.byId(appliedId)

    PanelScaffold(title = "Filters", onDone = onDone) {
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FilterPresets.ALL.forEach { preset ->
                val isOriginal = preset.id == FilterPresets.NONE.id
                FilterTile(
                    preset = preset,
                    selected = if (isOriginal) appliedId == null else appliedId == preset.id,
                    onClick = {
                        val intensity = if (appliedId != preset.id) 1f else effects.filter.intensity
                        val selection = FilterSelection(presetId = if (isOriginal) null else preset.id, intensity = intensity)
                        onIntent(EditorIntent.Edit(SetClipEffects(clip.id, effects.copy(filter = selection))))
                    },
                )
            }
        }
        StudioSliderRow(
            label = applied?.let { "${it.name} intensity" } ?: "Intensity",
            value = effects.filter.intensity,
            valueRange = 0f..1f,
            valueText = { formatPercent(it) },
            onLiveChange = {
                val live = effects.copy(filter = effects.filter.copy(intensity = it))
                onIntent(EditorIntent.LiveUpdate(clip.id, LiveClipParams(effects = live)))
            },
            onCommit = {
                onIntent(EditorIntent.Edit(SetClipEffects(clip.id, effects.copy(filter = effects.filter.copy(intensity = it)))))
            },
            enabled = applied != null,
        )
        SupportingText("Looks blend on top of your Color adjustments. Tiles are approximate previews; the video shows the real result.")
        SectionLabel("Video effects")
        ChipGroup {
            VideoEffectType.entries.forEach { style ->
                ChoiceChip(
                    label = style.label,
                    selected = effects.videoEffect.type == style,
                    onClick = {
                        val selection = VideoEffectSelection(
                            type = style,
                            intensity = if (effects.videoEffect.type == style) effects.videoEffect.intensity else 1f,
                        )
                        onIntent(EditorIntent.Edit(SetClipEffects(clip.id, effects.copy(videoEffect = selection))))
                    },
                    modifier = Modifier.testTag("video-effect.${style.name}"),
                )
            }
        }
        SupportingText(effects.videoEffect.type.description)
        StudioSliderRow(
            label = "Video effect strength",
            value = effects.videoEffect.intensity,
            valueRange = 0f..1f,
            valueText = { formatPercent(it) },
            enabled = effects.videoEffect.type != VideoEffectType.NONE,
            onLiveChange = {
                onIntent(EditorIntent.LiveUpdate(clip.id, LiveClipParams(effects = effects.copy(
                    videoEffect = effects.videoEffect.copy(intensity = it),
                ))))
            },
            onCommit = {
                onIntent(EditorIntent.Edit(SetClipEffects(clip.id, effects.copy(
                    videoEffect = effects.videoEffect.copy(intensity = it),
                ))))
            },
        )
        if (effects.videoEffect.type != VideoEffectType.NONE && effects.videoEffect.intensity == 0f) {
            SupportingText("Strength is 0%, so this video effect is currently invisible.")
        }
        SupportingText("Choosing a different look or effect starts at 100%. Video effects are applied after Color and the look; they affect only this clip.")
    }
}

@Composable
private fun FilterTile(preset: FilterPreset, selected: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(14.dp)
    val sampleColors = remember(preset) { SampleColors.map { approximateLook(it, preset.adjustments) } }
    val vignette = preset.adjustments.vignette
    Column(
        modifier = Modifier
            .width(76.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(68.dp)
                .clip(shape)
                .background(Brush.linearGradient(sampleColors, start = Offset.Zero, end = Offset.Infinite))
                .drawWithContent {
                    drawContent()
                    if (vignette > 0f) {
                        drawRect(
                            Brush.radialGradient(
                                colors = listOf(Color.Transparent, Color.Black.copy(alpha = vignette * 0.6f)),
                                center = center,
                                radius = size.maxDimension * 0.75f,
                            ),
                        )
                    }
                }
                .border(if (selected) 3.dp else 1.dp, if (selected) scheme.primary else scheme.outline.copy(alpha = 0.4f), shape),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Box(
                    modifier = Modifier.size(28.dp).background(scheme.primary, RoundedCornerShape(14.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Check, contentDescription = null, tint = scheme.onPrimary, modifier = Modifier.size(18.dp))
                }
            }
        }
        Text(
            text = preset.name,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) scheme.primary else scheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}
