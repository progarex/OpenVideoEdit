package com.example.corto.ui.mascot

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.corto.R

/** Every Corto pose, as a sticker (white die-cut border) and as a plain illustration. */
enum class CortoMood(@DrawableRes val sticker: Int, @DrawableRes val illustration: Int) {
    Base(R.drawable.sticker_corto_base, R.drawable.mascot_corto_base),           // general use
    Hello(R.drawable.sticker_corto_hello, R.drawable.mascot_corto_hello),        // welcome, onboarding
    Done(R.drawable.sticker_corto_done, R.drawable.mascot_corto_done),           // export finished, saved
    Loading(R.drawable.sticker_corto_loading, R.drawable.mascot_corto_loading),  // rendering, importing
    Oops(R.drawable.sticker_corto_oops, R.drawable.mascot_corto_oops),           // errors
    Empty(R.drawable.sticker_corto_empty, R.drawable.mascot_corto_empty),        // empty timeline, no projects
    Cut(R.drawable.sticker_corto_cut, R.drawable.mascot_corto_cut),              // trim and split tutorials
    Idea(R.drawable.sticker_corto_idea, R.drawable.mascot_corto_idea),           // tips and hints
    Party(R.drawable.sticker_corto_party, R.drawable.mascot_corto_party),        // first export, milestones
    Sleep(R.drawable.sticker_corto_sleep, R.drawable.mascot_corto_sleep),        // paused, offline, idle
    Music(R.drawable.sticker_corto_music, R.drawable.mascot_corto_music),        // audio and music
    Love(R.drawable.sticker_corto_love, R.drawable.mascot_corto_love),           // rate the app, favorites
    Captions(R.drawable.sticker_corto_captions, R.drawable.mascot_corto_captions), // text and captions
    Share(R.drawable.sticker_corto_share, R.drawable.mascot_corto_share),        // share and upload
}

/**
 * Shows Corto in one pose.
 * Pass a contentDescription when the image carries meaning; leave it null when it's decorative
 * (for example when a title next to it already says the same thing).
 */
@Composable
fun CortoMascot(
    mood: CortoMood,
    modifier: Modifier = Modifier,
    size: Dp = 160.dp,
    sticker: Boolean = true,
    contentDescription: String? = null,
) {
    Image(
        painter = painterResource(if (sticker) mood.sticker else mood.illustration),
        contentDescription = contentDescription,
        modifier = modifier.size(size),
    )
}

/**
 * Ready-made empty, success or error state: Corto, a title, a message and an optional button.
 * Example: CortoMessage(CortoMood.Empty, "No clips yet", "Tap + to add your first video.", actionLabel = "Add clips") { ... }
 */
@Composable
fun CortoMessage(
    mood: CortoMood,
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: () -> Unit = {},
) {
    Column(
        modifier = modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CortoMascot(mood = mood, size = 180.dp)
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
        Text(
            text = message,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (actionLabel != null) {
            Button(onClick = onAction) { Text(actionLabel) }
        }
    }
}
