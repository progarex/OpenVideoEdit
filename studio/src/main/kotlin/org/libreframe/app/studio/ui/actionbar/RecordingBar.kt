package org.libreframe.app.studio.ui.actionbar

import android.provider.Settings
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.libreframe.app.studio.domain.model.Timecode
import org.libreframe.app.studio.presentation.EditorIntent
import org.libreframe.app.studio.presentation.RecordingUiState
import org.libreframe.app.studio.ui.theme.minTouchTarget

/** Replaces the sub-action chips while a voice recording is running. */
@Composable
fun RecordingBar(
    recording: RecordingUiState,
    onIntent: (EditorIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val elapsed = Timecode.clockWithTenths(recording.elapsedMs * 1_000L)
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .minTouchTarget()
                .semantics(mergeDescendants = true) { contentDescription = "Recording voice, $elapsed" },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RecordingDot()
            Text("REC", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.error)
            Text(elapsed, style = MaterialTheme.typography.titleMedium, maxLines = 1)
        }
        FilledTonalButton(onClick = { onIntent(EditorIntent.StopRecording) }, modifier = Modifier.minTouchTarget()) {
            Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Stop")
        }
        TextButton(onClick = { onIntent(EditorIntent.CancelRecording) }, modifier = Modifier.minTouchTarget()) {
            Text("Cancel")
        }
    }
}

@Composable
private fun RecordingDot() {
    val animationsEnabled = rememberAnimationsEnabled()
    val alpha = if (animationsEnabled) {
        val transition = rememberInfiniteTransition(label = "rec-dot")
        val pulse by transition.animateFloat(
            initialValue = 1f,
            targetValue = 0.3f,
            animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse),
            label = "rec-dot-alpha",
        )
        pulse
    } else {
        1f
    }
    Box(
        modifier = Modifier
            .size(12.dp)
            .alpha(alpha)
            .background(MaterialTheme.colorScheme.error, CircleShape),
    )
}

/** Honours the system "remove animations" setting for the one looping animation in the shell. */
@Composable
private fun rememberAnimationsEnabled(): Boolean {
    val resolver = LocalContext.current.contentResolver
    return remember(resolver) {
        Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f
    }
}
