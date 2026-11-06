package org.libreframe.app.studio.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlinx.coroutines.delay
import org.libreframe.app.studio.ui.theme.StudioDimens
import org.libreframe.app.studio.ui.theme.minTouchTarget

/** Visual pill shared by every chip. [interaction] carries the selectable/toggleable/clickable modifier and its semantics. */
@Composable
internal fun ChipBody(
    label: String,
    checked: Boolean,
    icon: ImageVector?,
    dimmed: Boolean,
    interaction: Modifier,
    modifier: Modifier = Modifier,
    fontFamily: FontFamily? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val container = if (checked) scheme.primaryContainer else scheme.surfaceContainerHighest
    val content = if (checked) scheme.onPrimaryContainer else scheme.onSurface
    val outline = if (checked) scheme.primary else scheme.outline.copy(alpha = 0.45f)
    Row(
        modifier = modifier
            .minTouchTarget()
            .alpha(if (dimmed) 0.55f else 1f)
            .clip(CircleShape)
            .background(container)
            .border(1.dp, outline, CircleShape)
            .then(interaction)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        // A checked chip swaps its icon for a check mark so the state never relies on colour alone.
        val leading = if (checked) Icons.Filled.Check else icon
        if (leading != null) {
            Icon(leading, contentDescription = null, modifier = Modifier.size(18.dp), tint = content)
        }
        Text(label, style = MaterialTheme.typography.labelLarge, color = content, maxLines = 1, fontFamily = fontFamily)
    }
}

/** One option of a single-choice group (put inside [ChipGroup] so the group is announced as a radio group). */
@Composable
fun ChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    fontFamily: FontFamily? = null,
) {
    ChipBody(
        label = label,
        checked = selected,
        icon = icon,
        dimmed = !enabled,
        interaction = Modifier.selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick),
        modifier = modifier,
        fontFamily = fontFamily,
    )
}

/** On/off option such as Bold or Italic. */
@Composable
fun ToggleChip(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
) {
    ChipBody(
        label = label,
        checked = checked,
        icon = icon,
        dimmed = !enabled,
        interaction = Modifier.toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange),
        modifier = modifier,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChipGroup(
    modifier: Modifier = Modifier,
    content: @Composable FlowRowScope.() -> Unit,
) {
    FlowRow(
        modifier = modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(StudioDimens.chipGap),
        verticalArrangement = Arrangement.spacedBy(StudioDimens.chipGap),
        content = content,
    )
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.semantics { heading() },
    )
}

/** Small explanatory text under a control. */
@Composable
fun SupportingText(text: String, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(text = text, style = MaterialTheme.typography.bodySmall, color = color, modifier = modifier)
}

@Composable
fun StudioSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .minTouchTarget()
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f), overflow = TextOverflow.Ellipsis)
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudioTabs(
    titles: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    PrimaryTabRow(
        selectedTabIndex = selectedIndex,
        modifier = modifier,
        containerColor = Color.Transparent,
        contentColor = scheme.onSurface,
    ) {
        titles.forEachIndexed { index, title ->
            Tab(
                selected = index == selectedIndex,
                onClick = { onSelect(index) },
                selectedContentColor = scheme.onSurface,
                unselectedContentColor = scheme.onSurfaceVariant,
                text = { Text(title, style = MaterialTheme.typography.labelLarge, maxLines = 1) },
            )
        }
    }
}

private class SliderHold {
    /** Value shown while the user interacts and until the host state has caught up with the commit. */
    var held by mutableStateOf<Float?>(null)

    /** Live value that has not been committed yet. */
    var pending by mutableStateOf<Float?>(null)
    var releaseTick by mutableIntStateOf(0)
}

private const val IDLE_COMMIT_MS = 350L
private const val CATCH_UP_MS = 350L

/**
 * Slider following the live/commit protocol: [onLiveChange] for every change (preview only, no undo entry) and exactly
 * one [onCommit] when the gesture ends. TalkBack and keyboard adjustments commit after a short idle period.
 * The thumb keeps the user's value until the host [value] catches up so it never flashes the old value on release.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudioSliderRow(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    valueText: (Float) -> String,
    onLiveChange: (Float) -> Unit,
    onCommit: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val hold = remember { SliderHold() }
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val dragged by interaction.collectIsDraggedAsState()
    val active = pressed || dragged
    val latestLive by rememberUpdatedState(onLiveChange)
    val latestCommit by rememberUpdatedState(onCommit)
    val epsilon = (valueRange.endInclusive - valueRange.start) * 0.002f

    val shown = (hold.held ?: value).coerceIn(valueRange.start, valueRange.endInclusive)
    val readout = valueText(shown)

    LaunchedEffect(hold.pending, active) {
        val p = hold.pending
        if (p != null && !active) {
            delay(IDLE_COMMIT_MS)
            if (hold.pending == p) {
                hold.pending = null
                latestCommit(p)
                hold.releaseTick++
            }
        }
    }
    LaunchedEffect(hold.releaseTick) {
        if (hold.releaseTick > 0) {
            delay(CATCH_UP_MS)
            if (hold.pending == null) hold.held = null
        }
    }
    LaunchedEffect(value) {
        val h = hold.held
        if (h != null && hold.pending == null && !active && abs(value - h) <= epsilon) hold.held = null
    }
    // A panel closed within the idle window must not lose the value the user just set.
    DisposableEffect(hold) {
        onDispose {
            val p = hold.pending
            if (p != null) {
                hold.pending = null
                latestCommit(p)
            }
        }
    }

    Column(modifier = modifier.fillMaxWidth().semantics(mergeDescendants = true) { stateDescription = readout }) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
            Text(
                readout,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.clearAndSetSemantics { },
            )
        }
        Slider(
            value = shown,
            onValueChange = { v ->
                hold.held = v
                hold.pending = v
                latestLive(v)
            },
            onValueChangeFinished = {
                val p = hold.pending
                if (p != null) {
                    hold.pending = null
                    latestCommit(p)
                    hold.releaseTick++
                }
            },
            valueRange = valueRange,
            enabled = enabled,
            interactionSource = interaction,
            track = { state -> StudioSliderTrack(state, enabled) },
        )
    }
}
