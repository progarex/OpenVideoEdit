package org.libreframe.app.studio.ui.preview

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.collectLatest
import org.libreframe.app.studio.data.ThumbnailProvider
import org.libreframe.app.studio.presentation.TrimPreview
import org.libreframe.app.studio.ui.theme.StudioPalette
import kotlin.math.roundToInt

private const val CHIP_ALPHA = 0.8f
private const val TRIM_DESCRIPTION = "Trimming: live frame from the source video"

/**
 * The source frame under the trim handle, drawn over the player while a trim is being dragged. It shows the nearest
 * frame the provider already has at once, then the exact one; a newer position cancels a load that is still waiting
 * (a decode already running finishes into the provider's cache, where the next peek can use it).
 */
@Composable
internal fun TrimFrameOverlay(
    trim: TrimPreview,
    thumbnails: ThumbnailProvider,
    heightPx: Int,
    modifier: Modifier = Modifier,
) {
    val uri = trim.uri
    // A frame from another source would be wrong, so the picture restarts empty when the source changes.
    var frame by remember(uri) { mutableStateOf<Bitmap?>(null) }
    val latest by rememberUpdatedState(trim)

    LaunchedEffect(uri, heightPx, thumbnails) {
        snapshotFlow { latest.sourceTimeUs }.collectLatest { timeUs ->
            thumbnails.peek(uri, timeUs, heightPx)?.let { frame = it }
            thumbnails.load(uri, timeUs, heightPx, exact = true)?.let { frame = it }
        }
    }

    // Provider-owned bitmap: drawn, never recycled or mutated here.
    val bitmap = frame
    val image = remember(bitmap) { bitmap?.takeIf { !it.isRecycled }?.asImageBitmap() }

    Box(
        modifier
            .background(Color.Black)
            .semantics { contentDescription = TRIM_DESCRIPTION },
    ) {
        if (image != null) {
            Canvas(Modifier.fillMaxSize()) {
                if (bitmap == null || bitmap.isRecycled) return@Canvas
                val fit = TransformGeometry.fitCanvas(size.width, size.height, image.width.toFloat() / image.height, 0f)
                drawImage(
                    image = image,
                    dstOffset = IntOffset(fit.left.roundToInt(), fit.top.roundToInt()),
                    dstSize = IntSize(fit.width.roundToInt(), fit.height.roundToInt()),
                    filterQuality = FilterQuality.Medium,
                )
            }
        }
        Text(
            text = "Trimming",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(8.dp)
                .background(StudioPalette.selectionEdge.copy(alpha = CHIP_ALPHA), CircleShape)
                .padding(horizontal = 10.dp, vertical = 4.dp)
                .clearAndSetSemantics { },
        )
    }
}
