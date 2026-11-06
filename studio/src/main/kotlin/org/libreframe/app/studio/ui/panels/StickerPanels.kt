package org.libreframe.app.studio.ui.panels

import android.content.Context
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.libreframe.app.studio.domain.edit.SetGraphicContent
import org.libreframe.app.studio.domain.model.Clip
import org.libreframe.app.studio.domain.model.CortoSticker
import org.libreframe.app.studio.domain.model.CortoStickers
import org.libreframe.app.studio.domain.model.GraphicContent
import org.libreframe.app.studio.domain.model.GraphicKind
import org.libreframe.app.studio.domain.model.StudioLimits
import org.libreframe.app.studio.domain.model.TextAnimation
import org.libreframe.app.studio.media.CortoStickerAssets
import org.libreframe.app.studio.presentation.EditorIntent
import org.libreframe.app.studio.ui.common.ChipGroup
import org.libreframe.app.studio.ui.common.ChoiceChip
import org.libreframe.app.studio.ui.common.SectionLabel
import org.libreframe.app.studio.ui.common.StudioSliderRow
import org.libreframe.app.studio.ui.common.SupportingText
import org.libreframe.app.studio.ui.common.formatSeconds
import org.libreframe.app.studio.ui.theme.StudioDimens

internal const val STICKER_TILE_TAG_PREFIX = "sticker-tile-"

/** The bundled Corto sticker grid. Each tap adds one sticker at the playhead; the panel stays open for the next. */
@Composable
internal fun StickerLibraryPanel(onIntent: (EditorIntent) -> Unit, onDone: () -> Unit) {
    PanelScaffold(title = "Stickers", onDone = onDone) {
        SupportingText("Tap a sticker to add it at the playhead, then drag, pinch or twist it in the preview.")
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val gap = StudioDimens.chipGap
            val columns = ((maxWidth + gap) / (TILE_MIN_WIDTH + gap)).toInt().coerceAtLeast(1)
            // Weighted rows rather than computed widths, so pixel rounding can never push a tile onto the next row.
            Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                CortoStickers.all.chunked(columns).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                        row.forEach { sticker ->
                            StickerTile(
                                sticker = sticker,
                                modifier = Modifier.weight(1f),
                                onClick = { onIntent(EditorIntent.AddSticker(sticker.id)) },
                            )
                        }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        SupportingText("Use Import for your own PNG or WebP stickers, or Picture for a photo from your gallery.")
    }
}

@Composable
private fun StickerTile(sticker: CortoSticker, modifier: Modifier, onClick: () -> Unit) {
    val bitmap = rememberStickerThumbnail(sticker.id)
    Surface(
        onClick = onClick,
        modifier = modifier
            .testTag(STICKER_TILE_TAG_PREFIX + sticker.id)
            .semantics { contentDescription = "Add ${sticker.label} sticker" },
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier.padding(vertical = 6.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.size(THUMB_SIZE), contentAlignment = Alignment.Center) {
                bitmap?.let { Image(bitmap = it, contentDescription = null, modifier = Modifier.size(THUMB_SIZE)) }
            }
            Text(
                text = sticker.label,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clearAndSetSemantics {},
            )
        }
    }
}

private val TILE_MIN_WIDTH = 72.dp
private val THUMB_SIZE = 52.dp

@Composable
private fun rememberStickerThumbnail(stickerId: String): ImageBitmap? {
    val context = LocalContext.current.applicationContext
    val bitmap by produceState(initialValue = StickerThumbnails.cached(stickerId), stickerId) {
        if (value == null) value = withContext(Dispatchers.IO) { StickerThumbnails.load(context, stickerId) }
    }
    return bitmap
}

/** Half-size thumbnails of the 14 bundled stickers (about 3.5 MB in total), decoded off the main thread once. */
private object StickerThumbnails {
    private const val SAMPLE_SIZE = 2
    private val cache = LruCache<String, ImageBitmap>(CortoStickers.all.size)

    fun cached(stickerId: String): ImageBitmap? = cache.get(stickerId)

    fun load(context: Context, stickerId: String): ImageBitmap? = cache.get(stickerId) ?: runCatching {
        context.assets.open(CortoStickerAssets.path(stickerId)).use { stream ->
            BitmapFactory.decodeStream(stream, null, BitmapFactory.Options().apply { inSampleSize = SAMPLE_SIZE })
        }?.asImageBitmap()
    }.getOrNull()?.also { cache.put(stickerId, it) }
}

@Composable
internal fun GraphicAnimationPanel(clip: Clip, onIntent: (EditorIntent) -> Unit, onDone: () -> Unit) {
    val content = clip.graphic ?: return
    val noun = if (content.kind == GraphicKind.PICTURE) "picture" else "sticker"
    val maxUs = minOf(MAX_ANIMATION_US, clip.durationUs / 2)
    val animated = content.animationIn != TextAnimation.NONE || content.animationOut != TextAnimation.NONE
    val canSetDuration = animated && maxUs > MIN_ANIMATION_US
    val commit: (GraphicContent) -> Unit = { onIntent(EditorIntent.Edit(SetGraphicContent(clip.id, it))) }

    PanelScaffold(title = "${content.kind.label} animation", onDone = onDone) {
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
                "Each animation lasts at most half of the $noun's length."
            } else {
                "Pick an animation to set how long it lasts."
            },
        )
    }
}
