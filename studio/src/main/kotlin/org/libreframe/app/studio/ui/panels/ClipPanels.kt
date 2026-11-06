package org.libreframe.app.studio.ui.panels

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import org.libreframe.app.studio.domain.edit.SetClipBlendMode
import org.libreframe.app.studio.domain.edit.SetClipFades
import org.libreframe.app.studio.domain.edit.SetClipMuted
import org.libreframe.app.studio.domain.edit.SetClipSpeed
import org.libreframe.app.studio.domain.edit.SetClipTransform
import org.libreframe.app.studio.domain.edit.SetClipVolume
import org.libreframe.app.studio.domain.model.BlendMode
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.LiveClipParams
import org.libreframe.app.studio.domain.model.StudioLimits
import org.libreframe.app.studio.presentation.EditorIntent
import org.libreframe.app.studio.ui.common.ChipGroup
import org.libreframe.app.studio.ui.common.ChoiceChip
import org.libreframe.app.studio.ui.common.SpeedScale
import org.libreframe.app.studio.ui.common.StudioSliderRow
import org.libreframe.app.studio.ui.common.StudioSwitchRow
import org.libreframe.app.studio.ui.common.SupportingText
import org.libreframe.app.studio.ui.common.formatPercent
import org.libreframe.app.studio.ui.common.formatSeconds
import org.libreframe.app.studio.ui.common.formatSpeed

private const val FADE_STEP_US = 100_000L
private const val MAX_FADE_US = 10L * StudioLimits.US_PER_SECOND
private const val VOLUME_DETENT = 0.03f
private const val SPEED_MATCH_EPSILON = 0.001f

/** Volume in whole percent, with a small detent at 100 % so "unchanged" is easy to hit. */
internal fun snapVolume(raw: Float): Float {
    val rounded = ((raw * 100f).roundToInt() / 100f).coerceIn(0f, StudioLimits.MAX_VOLUME)
    return if (abs(rounded - 1f) <= VOLUME_DETENT) 1f else rounded
}

/** Longest fade that still fits next to [otherFadeUs] in a clip of [clipDurationUs], capped at 10 s, in 0.1 s steps. */
internal fun maxFadeUs(clipDurationUs: Long, otherFadeUs: Long): Long {
    val room = (clipDurationUs - otherFadeUs).coerceIn(0L, MAX_FADE_US)
    return room / FADE_STEP_US * FADE_STEP_US
}

internal fun fadeSecondsToUs(seconds: Float): Long = (seconds * 10f).roundToLong() * FADE_STEP_US

@Composable
internal fun SpeedPanel(clip: Clip, onIntent: (EditorIntent) -> Unit, onDone: () -> Unit) {
    // The label under the slider follows the thumb; the clip itself only changes on release (no live speed path).
    var previewSpeed by remember(clip.id) { mutableFloatStateOf(clip.speed) }
    LaunchedEffect(clip.speed) { previewSpeed = clip.speed }
    val resultingUs = (clip.sourceDurationUs / previewSpeed.coerceAtLeast(StudioLimits.MIN_SPEED)).toLong()

    PanelScaffold(title = "Speed", onDone = onDone) {
        StudioSliderRow(
            label = "Speed",
            value = SpeedScale.toPosition(clip.speed),
            valueRange = 0f..1f,
            valueText = { formatSpeed(SpeedScale.toSpeed(it)) },
            onLiveChange = { previewSpeed = SpeedScale.toSpeed(it) },
            onCommit = { onIntent(EditorIntent.Edit(SetClipSpeed(clip.id, SpeedScale.toSpeed(it)))) },
        )
        ChipGroup {
            SpeedScale.presets.forEach { preset ->
                ChoiceChip(
                    label = formatSpeed(preset),
                    selected = abs(clip.speed - preset) < SPEED_MATCH_EPSILON,
                    onClick = { onIntent(EditorIntent.Edit(SetClipSpeed(clip.id, preset))) },
                )
            }
        }
        SupportingText("Clip length ${formatSeconds(resultingUs)} (originally ${formatSeconds(clip.sourceDurationUs)}). Audio follows the speed.")
    }
}

@Composable
internal fun VolumePanel(clip: Clip, onIntent: (EditorIntent) -> Unit, onDone: () -> Unit) {
    PanelScaffold(title = "Volume", onDone = onDone) {
        StudioSliderRow(
            label = "Volume",
            value = clip.volume,
            valueRange = 0f..StudioLimits.MAX_VOLUME,
            valueText = { formatPercent(snapVolume(it)) },
            onLiveChange = { onIntent(EditorIntent.LiveUpdate(clip.id, LiveClipParams(volume = snapVolume(it)))) },
            onCommit = { onIntent(EditorIntent.Edit(SetClipVolume(clip.id, snapVolume(it)))) },
            enabled = !clip.muted,
        )
        when {
            clip.muted -> SupportingText("This clip is muted.")
            clip.volume > 1f -> SupportingText("Above 100% boosts the sound and can distort loud parts.")
        }
        StudioSwitchRow(
            label = "Mute clip",
            checked = clip.muted,
            onCheckedChange = { onIntent(EditorIntent.Edit(SetClipMuted(clip.id, it))) },
        )
    }
}

@Composable
internal fun FadePanel(clip: Clip, onIntent: (EditorIntent) -> Unit, onDone: () -> Unit) {
    val duration = clip.durationUs
    PanelScaffold(title = "Fade", onDone = onDone) {
        FadeSlider(
            label = "Fade in",
            valueUs = clip.fadeInUs,
            maxUs = maxFadeUs(duration, clip.fadeOutUs),
            onCommit = { us -> onIntent(EditorIntent.Edit(SetClipFades(clip.id, fadeInUs = us, fadeOutUs = clip.fadeOutUs))) },
        )
        FadeSlider(
            label = "Fade out",
            valueUs = clip.fadeOutUs,
            maxUs = maxFadeUs(duration, clip.fadeInUs),
            onCommit = { us -> onIntent(EditorIntent.Edit(SetClipFades(clip.id, fadeInUs = clip.fadeInUs, fadeOutUs = us))) },
        )
        SupportingText("Fades ramp the clip's sound up at the start and down at the end. You hear the result after you release the slider.")
    }
}

@Composable
private fun FadeSlider(label: String, valueUs: Long, maxUs: Long, onCommit: (Long) -> Unit) {
    val hasRoom = maxUs >= FADE_STEP_US
    StudioSliderRow(
        label = label,
        value = valueUs / StudioLimits.US_PER_SECOND.toFloat(),
        valueRange = 0f..(if (hasRoom) maxUs / StudioLimits.US_PER_SECOND.toFloat() else 1f),
        valueText = { if (fadeSecondsToUs(it) == 0L) "Off" else formatSeconds(fadeSecondsToUs(it)) },
        onLiveChange = {},
        onCommit = { onCommit(fadeSecondsToUs(it)) },
        enabled = hasRoom,
    )
}

@Composable
internal fun OpacityPanel(clip: Clip, onIntent: (EditorIntent) -> Unit, onDone: () -> Unit) {
    PanelScaffold(title = "Opacity", onDone = onDone) {
        StudioSliderRow(
            label = "Opacity",
            value = clip.transform.opacity,
            valueRange = 0f..1f,
            valueText = { formatPercent(it) },
            onLiveChange = {
                onIntent(EditorIntent.LiveUpdate(clip.id, LiveClipParams(transform = clip.transform.copy(opacity = it))))
            },
            onCommit = { onIntent(EditorIntent.Edit(SetClipTransform(clip.id, clip.transform.copy(opacity = it)))) },
        )
        SupportingText("Lower the opacity to let the layers underneath show through.")
    }
}

@Composable
internal fun BlendPanel(clip: Clip, onIntent: (EditorIntent) -> Unit, onDone: () -> Unit) {
    PanelScaffold(title = "Blend mode", onDone = onDone) {
        ChipGroup {
            BlendMode.entries.forEach { mode ->
                val available = mode == BlendMode.NORMAL
                ChoiceChip(
                    label = mode.label,
                    selected = clip.blendMode == mode,
                    enabled = available,
                    onClick = { if (available) onIntent(EditorIntent.Edit(SetClipBlendMode(clip.id, mode))) },
                )
            }
        }
        SupportingText("Not available: the Media3 compositor only does normal blending")
    }
}
