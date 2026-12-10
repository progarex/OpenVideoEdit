package org.libreframe.app.studio.ui.home

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BrokenImage
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.libreframe.app.studio.R
import org.libreframe.app.studio.data.ThumbnailProvider
import org.libreframe.app.studio.domain.port.ProjectEntryState
import org.libreframe.app.studio.domain.port.ProjectLibrary
import org.libreframe.app.studio.presentation.home.HomeDialog
import org.libreframe.app.studio.presentation.home.HomeIntent
import org.libreframe.app.studio.presentation.home.HomeText
import org.libreframe.app.studio.presentation.home.HomeUiState
import org.libreframe.app.studio.presentation.home.ProjectCardUi
import org.libreframe.app.studio.ui.help.HelpDialog
import org.libreframe.app.studio.ui.theme.CortoCoral
import org.libreframe.app.studio.ui.theme.CortoInk
import org.libreframe.app.studio.ui.theme.CortoInkHigh
import org.libreframe.app.studio.ui.theme.CortoSun
import org.libreframe.app.studio.ui.theme.StudioDimens
import org.libreframe.app.studio.ui.theme.StudioPalette
import org.libreframe.app.studio.ui.theme.minTouchTarget
import kotlin.coroutines.cancellation.CancellationException

private val CARD_MIN_WIDTH = 160.dp
private val MAX_CONTENT_WIDTH = 1040.dp
private val COVER_DECODE_HEIGHT = 180.dp
private val GRID_GAP = 12.dp

object HomeTags {
    const val GRID = "home_grid"
    const val NEW_PROJECT = "home_new_project"
    const val RENAME_FIELD = "home_rename_field"
    const val HELP = "home_help"
    const val RATE = "home_rate"
    fun card(id: String) = "home_card_$id"
    fun menu(id: String) = "home_card_menu_$id"
}

/**
 * The Corto Studio projects home: a "New project" call to action above the device's projects, newest first. Stateless;
 * [org.libreframe.app.studio.StudioHomeActivity] supplies the state and turns intents into navigation.
 */
@Composable
fun HomeScreen(
    state: HomeUiState,
    thumbnails: ThumbnailProvider,
    snackbarHostState: SnackbarHostState,
    onIntent: (HomeIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { inner ->
        val direction = LocalLayoutDirection.current
        val padding = PaddingValues(
            start = inner.calculateStartPadding(direction) + StudioDimens.screenPadding,
            top = inner.calculateTopPadding() + 4.dp,
            end = inner.calculateEndPadding(direction) + StudioDimens.screenPadding,
            bottom = inner.calculateBottomPadding() + 24.dp,
        )
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(CARD_MIN_WIDTH),
                modifier = Modifier
                    .widthIn(max = MAX_CONTENT_WIDTH)
                    .fillMaxSize()
                    .testTag(HomeTags.GRID),
                contentPadding = padding,
                horizontalArrangement = Arrangement.spacedBy(GRID_GAP),
                verticalArrangement = Arrangement.spacedBy(GRID_GAP),
            ) {
                fullWidth("header") { HomeHeader() }
                fullWidth("support") { SupportActions(state.busy, onIntent) }
                fullWidth("new") {
                    NewProjectCard(enabled = !state.busy, onClick = { onIntent(HomeIntent.NewProject) })
                }
                when {
                    state.loading -> fullWidth("loading") { LoadingRow() }
                    state.projects.isEmpty() -> fullWidth("empty") { EmptyLibrary() }
                    else -> {
                        fullWidth("section") { SectionHeader(state.projects.size) }
                        items(state.projects, key = { it.id }) { card ->
                            ProjectCard(card, thumbnails, state.busy, onIntent, Modifier.animateItem())
                        }
                    }
                }
                fullWidth("footer") { Footer() }
            }
            // Edge-to-edge: keeps scrolled cards from drawing under the status-bar icons.
            val scrim = MaterialTheme.colorScheme.background
            Column(Modifier.fillMaxWidth()) {
                Spacer(
                    Modifier
                        .fillMaxWidth()
                        .windowInsetsTopHeight(WindowInsets.safeDrawing)
                        .background(scrim),
                )
                Spacer(
                    Modifier
                        .fillMaxWidth()
                        .height(16.dp)
                        .background(Brush.verticalGradient(listOf(scrim, Color.Transparent))),
                )
            }
        }
    }

    when (val dialog = state.dialog) {
        is HomeDialog.Rename -> RenameDialog(dialog, state.busy, onIntent)
        is HomeDialog.ConfirmDelete -> DeleteDialog(dialog, state.busy, onIntent)
        HomeDialog.Help -> HelpDialog(onDismiss = { onIntent(HomeIntent.DismissDialog) })
        null -> Unit
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SupportActions(busy: Boolean, onIntent: (HomeIntent) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(
            onClick = { onIntent(HomeIntent.OpenHelp) },
            enabled = !busy,
            modifier = Modifier.minTouchTarget().testTag(HomeTags.HELP),
        ) {
            Icon(Icons.AutoMirrored.Rounded.HelpOutline, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Help")
        }
        TextButton(
            onClick = { onIntent(HomeIntent.RateApp) },
            modifier = Modifier.minTouchTarget().testTag(HomeTags.RATE),
        ) {
            Icon(Icons.Rounded.StarOutline, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Rate us")
        }
    }
}

private fun LazyGridScope.fullWidth(key: String, content: @Composable LazyGridItemScope.() -> Unit) =
    item(key = key, span = { GridItemSpan(maxLineSpan) }, content = content)

@Composable
private fun HomeHeader() {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.semantics(mergeDescendants = true) { heading() },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(
                painter = painterResource(R.drawable.studio_logo),
                contentDescription = "Corto",
                modifier = Modifier.height(30.dp),
            )
            Spacer(Modifier.width(10.dp))
            Surface(shape = CircleShape, color = CortoCoral.copy(alpha = 0.18f)) {
                Text(
                    text = "Studio",
                    style = MaterialTheme.typography.labelLarge,
                    color = CortoCoral,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }
        Spacer(Modifier.weight(1f))
    }
}

@Composable
private fun NewProjectCard(enabled: Boolean, onClick: () -> Unit) {
    val shape = MaterialTheme.shapes.large
    Box(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 136.dp)
            .shadow(elevation = 8.dp, shape = shape, ambientColor = CortoCoral, spotColor = CortoCoral)
            .clip(shape)
            .background(Brush.linearGradient(listOf(CortoCoral, CortoSun)))
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = "Start a new project", onClick = onClick)
            .testTag(HomeTags.NEW_PROJECT),
    ) {
        Image(
            painter = painterResource(R.drawable.studio_mascot_hello),
            contentDescription = null,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 4.dp)
                .size(128.dp),
        )
        Column(
            Modifier
                .padding(start = 20.dp, top = 18.dp, bottom = 18.dp, end = 132.dp),
        ) {
            Box(
                Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(CortoInk),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null, tint = CortoSun, modifier = Modifier.size(28.dp))
            }
            Spacer(Modifier.height(12.dp))
            Text(
                text = "New project",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.ExtraBold,
                color = CortoInk,
            )
            Text(
                text = "Pick your clips and start editing",
                style = MaterialTheme.typography.bodyMedium,
                color = CortoInk.copy(alpha = 0.8f),
            )
        }
    }
}

@Composable
private fun SectionHeader(count: Int) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 12.dp)
            .semantics(mergeDescendants = true) { heading() },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Your projects", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(10.dp))
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Text(
                text = count.toString(),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .padding(horizontal = 10.dp, vertical = 2.dp)
                    .semantics { contentDescription = if (count == 1) "1 project" else "$count projects" },
            )
        }
    }
}

@Composable
private fun ProjectCard(
    card: ProjectCardUi,
    thumbnails: ThumbnailProvider,
    busy: Boolean,
    onIntent: (HomeIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(role = Role.Button, onClickLabel = if (card.canOpen) "Open" else null) {
                onIntent(HomeIntent.Open(card.id))
            }
            .semantics { contentDescription = card.description }
            .testTag(HomeTags.card(card.id)),
    ) {
        CardCover(
            card,
            thumbnails,
            Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 10f),
        )
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                Modifier
                    .weight(1f)
                    .clearAndSetSemantics {},
            ) {
                Text(
                    text = card.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = card.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (card.canOpen) MaterialTheme.colorScheme.onSurfaceVariant else CortoSun,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            ProjectMenu(card, busy, onIntent)
        }
    }
}

@Composable
private fun CardCover(card: ProjectCardUi, thumbnails: ThumbnailProvider, modifier: Modifier = Modifier) {
    val cover = card.cover
    val heightPx = with(LocalDensity.current) { COVER_DECODE_HEIGHT.roundToPx() }
    // Provider-owned bitmaps: drawn, never recycled or mutated here.
    val bitmap by produceState<Bitmap?>(null, cover, heightPx, thumbnails) {
        if (cover == null) {
            value = null
            return@produceState
        }
        val cached = thumbnails.peek(cover.uri, cover.sourceTimeUs, heightPx)
        value = cached
        if (cached == null) {
            value = try {
                thumbnails.load(cover.uri, cover.sourceTimeUs, heightPx)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }
    }
    val image = remember(bitmap) { bitmap?.takeIf { !it.isRecycled }?.asImageBitmap() }

    Box(
        modifier
            .background(Brush.linearGradient(listOf(CortoInkHigh, StudioPalette.laneBackground)))
            .clearAndSetSemantics {},
    ) {
        if (image != null) {
            Image(image, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            val icon = when (card.state) {
                ProjectEntryState.READY -> Icons.Rounded.Movie
                ProjectEntryState.DAMAGED -> Icons.Rounded.BrokenImage
                ProjectEntryState.NEWER_VERSION -> Icons.Rounded.SystemUpdate
            }
            Icon(
                icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(36.dp),
            )
        }
        card.aspectLabel?.let { CoverChip(it, Modifier.align(Alignment.TopEnd)) }
        card.lengthLabel?.let { CoverChip(it, Modifier.align(Alignment.BottomStart)) }
    }
}

@Composable
private fun CoverChip(text: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.padding(8.dp),
        shape = RoundedCornerShape(8.dp),
        color = Color.Black.copy(alpha = 0.6f),
        contentColor = Color.White,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun ProjectMenu(card: ProjectCardUi, busy: Boolean, onIntent: (HomeIntent) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(
            onClick = { open = true },
            enabled = !busy,
            modifier = Modifier.testTag(HomeTags.menu(card.id)),
        ) {
            Icon(Icons.Rounded.MoreVert, contentDescription = "More options for ${card.title}")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            fun pick(intent: HomeIntent) {
                open = false
                onIntent(intent)
            }
            if (card.canOpen) {
                MenuItem("Open", Icons.Rounded.FolderOpen) { pick(HomeIntent.Open(card.id)) }
                MenuItem("Rename", Icons.Rounded.Edit) { pick(HomeIntent.RequestRename(card.id)) }
                MenuItem("Duplicate", Icons.Rounded.ContentCopy) { pick(HomeIntent.Duplicate(card.id)) }
            }
            MenuItem("Delete", Icons.Rounded.Delete, destructive = true) { pick(HomeIntent.RequestDelete(card.id)) }
        }
    }
}

@Composable
private fun MenuItem(label: String, icon: ImageVector, destructive: Boolean = false, onClick: () -> Unit) {
    val tint = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    DropdownMenuItem(
        text = { Text(label, color = tint) },
        leadingIcon = { Icon(icon, contentDescription = null, tint = tint) },
        onClick = onClick,
        modifier = Modifier.minTouchTarget(),
    )
}

@Composable
private fun LoadingRow() {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 40.dp),
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(
            color = CortoCoral,
            modifier = Modifier.semantics { contentDescription = "Loading your projects" },
        )
    }
}

@Composable
private fun EmptyLibrary() {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 32.dp)
            .semantics(mergeDescendants = true) {},
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(88.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.VideoLibrary, contentDescription = null, tint = CortoSun, modifier = Modifier.size(40.dp))
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = "Your next story starts here",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "Tap New project to pick your clips. Your projects will show up here.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun Footer() {
    Text(
        text = "Projects are saved only on this device. Corto never changes your original videos.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 16.dp, start = 16.dp, end = 16.dp),
    )
}

@Composable
private fun RenameDialog(dialog: HomeDialog.Rename, busy: Boolean, onIntent: (HomeIntent) -> Unit) {
    var field by rememberSaveable(dialog.projectId, stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(dialog.currentName, TextRange(0, dialog.currentName.length)))
    }
    val focus = remember { FocusRequester() }
    val canSave = !busy && field.text.isNotBlank()
    val save = { if (canSave) onIntent(HomeIntent.Rename(dialog.projectId, field.text)) }
    AlertDialog(
        onDismissRequest = { onIntent(HomeIntent.DismissDialog) },
        title = { Text("Rename project") },
        text = {
            OutlinedTextField(
                value = field,
                onValueChange = { field = it.copy(text = limitName(it.text)) },
                singleLine = true,
                label = { Text("Project name") },
                supportingText = { Text("${field.text.length} / ${ProjectLibrary.MAX_NAME_CHARS}") },
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { save() }),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focus)
                    .testTag(HomeTags.RENAME_FIELD),
            )
            LaunchedEffect(Unit) {
                try {
                    focus.requestFocus()
                } catch (e: IllegalStateException) {
                    // The field was not attached yet; the user can still tap it.
                }
            }
        },
        confirmButton = { TextButton(onClick = { save() }, enabled = canSave) { Text("Rename") } },
        dismissButton = {
            TextButton(onClick = { onIntent(HomeIntent.DismissDialog) }, enabled = !busy) { Text("Cancel") }
        },
    )
}

@Composable
private fun DeleteDialog(dialog: HomeDialog.ConfirmDelete, busy: Boolean, onIntent: (HomeIntent) -> Unit) {
    AlertDialog(
        onDismissRequest = { onIntent(HomeIntent.DismissDialog) },
        icon = { Icon(Icons.Rounded.Delete, contentDescription = null) },
        title = { Text("Delete \u201C${dialog.title}\u201D?") },
        text = { Text(HomeText.DELETE_EXPLANATION) },
        confirmButton = {
            TextButton(
                onClick = { onIntent(HomeIntent.ConfirmDelete(dialog.projectId)) },
                enabled = !busy,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) { Text("Delete") }
        },
        dismissButton = {
            TextButton(onClick = { onIntent(HomeIntent.DismissDialog) }, enabled = !busy) { Text("Cancel") }
        },
    )
}

/** Caps typing at the library's name limit without splitting a surrogate pair. */
internal fun limitName(text: String): String {
    val max = ProjectLibrary.MAX_NAME_CHARS
    if (text.length <= max) return text
    val cut = text.take(max)
    return if (cut.last().isHighSurrogate()) cut.dropLast(1) else cut
}
