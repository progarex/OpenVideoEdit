package org.libreframe.app.studio.ui.actionbar

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import org.libreframe.app.studio.presentation.EditorIntent
import org.libreframe.app.studio.presentation.PrimaryTool
import org.libreframe.app.studio.ui.theme.StudioDimens

/**
 * The nine primary tools. Tapping one expands/collapses its sub-action strip (the ViewModel owns `expandedTool`).
 * Scrolls horizontally on narrow screens and spreads evenly when everything fits.
 */
@Composable
fun BottomActionBar(
    expandedTool: PrimaryTool?,
    onIntent: (EditorIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 3.dp,
        shadowElevation = 6.dp,
    ) {
        BoxWithConstraints(Modifier.windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))) {
            Row(
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .widthIn(min = maxWidth)
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PrimaryTool.entries.forEach { tool ->
                    ToolButton(
                        tool = tool,
                        expanded = tool == expandedTool,
                        onClick = { onIntent(EditorIntent.ToggleTool(tool)) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ToolButton(tool: PrimaryTool, expanded: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .widthIn(min = StudioDimens.barItemMinWidth)
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(
                role = Role.Button,
                onClickLabel = if (expanded) "Collapse ${tool.label}" else "Show ${tool.label} options",
                onClick = onClick,
            )
            .semantics {
                selected = expanded
                stateDescription = if (expanded) "Expanded" else "Collapsed"
            }
            .padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        // The pill makes the selected tool recognisable by shape as well as colour.
        Box(
            modifier = Modifier
                .size(width = 56.dp, height = 30.dp)
                .clip(CircleShape)
                .background(if (expanded) scheme.primaryContainer else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = tool.icon(),
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = if (expanded) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
            )
        }
        Text(
            text = tool.label,
            style = MaterialTheme.typography.labelMedium,
            color = if (expanded) scheme.onSurface else scheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
        )
    }
}
