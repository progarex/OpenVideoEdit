package org.libreframe.app.studio.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.libreframe.app.studio.ui.theme.StudioDimens

@Immutable
data class NamedColor(val name: String, val argb: Int)

/** Named so TalkBack users can tell swatches apart; no meaning is carried by colour alone. */
object SwatchPalette {
    val colors: List<NamedColor> = listOf(
        NamedColor("White", 0xFFFFFFFF.toInt()),
        NamedColor("Cream", 0xFFFFF4E6.toInt()),
        NamedColor("Yellow", 0xFFFFD54F.toInt()),
        NamedColor("Orange", 0xFFFF9800.toInt()),
        NamedColor("Coral", 0xFFFF5B3A.toInt()),
        NamedColor("Red", 0xFFE53935.toInt()),
        NamedColor("Pink", 0xFFF06292.toInt()),
        NamedColor("Purple", 0xFF9C6BFF.toInt()),
        NamedColor("Blue", 0xFF2979FF.toInt()),
        NamedColor("Sky", 0xFF4FC3F7.toInt()),
        NamedColor("Green", 0xFF43A047.toInt()),
        NamedColor("Black", 0xFF000000.toInt()),
    )

    /** True when both colours have the same RGB; alpha is edited separately where it matters. */
    fun sameRgb(a: Int, b: Int): Boolean = (a xor b) and 0x00FFFFFF == 0
}

/**
 * Colour choices as a radio group of 48 dp targets. [selectedArgb] = null selects the "None" swatch (only shown when
 * [noneLabel] is given). [onSelect] gets null for "None".
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ColorSwatchRow(
    selectedArgb: Int?,
    onSelect: (Int?) -> Unit,
    modifier: Modifier = Modifier,
    noneLabel: String? = null,
    colors: List<NamedColor> = SwatchPalette.colors,
) {
    FlowRow(modifier = modifier.fillMaxWidth().selectableGroup()) {
        if (noneLabel != null) {
            Swatch(name = noneLabel, color = null, selected = selectedArgb == null, onClick = { onSelect(null) })
        }
        colors.forEach { swatch ->
            val selected = selectedArgb != null && SwatchPalette.sameRgb(selectedArgb, swatch.argb)
            Swatch(name = swatch.name, color = Color(swatch.argb), selected = selected, onClick = { onSelect(swatch.argb) })
        }
    }
}

@Composable
private fun Swatch(name: String, color: Color?, selected: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .size(StudioDimens.minTarget)
            .clip(CircleShape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(color ?: Color.Transparent)
                .border(if (selected) 3.dp else 1.dp, if (selected) scheme.primary else scheme.outline, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            when {
                selected -> Icon(
                    Icons.Filled.Check,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = if (color != null && color.luminance() > 0.5f) Color.Black else Color.White,
                )
                color == null -> Icon(
                    Icons.Filled.Block,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = scheme.onSurfaceVariant,
                )
            }
        }
    }
}
