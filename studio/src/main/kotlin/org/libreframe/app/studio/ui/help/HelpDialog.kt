package org.libreframe.app.studio.ui.help

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.libreframe.app.studio.ui.common.ChipGroup
import org.libreframe.app.studio.ui.common.ChoiceChip
import org.libreframe.app.studio.ui.theme.minTouchTarget

@Composable
internal fun HelpDialog(onDismiss: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var categoryName by rememberSaveable { mutableStateOf(HelpCategory.GUIDES.name) }
    val category = HelpCategory.valueOf(categoryName)
    var expandedId by rememberSaveable { mutableStateOf<String?>(null) }
    val results = remember(category, query) { HelpContent.search(category, query) }
    val listState = rememberLazyListState()
    LaunchedEffect(category, query) { listState.scrollToItem(0) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize().testTag("help.dialog").semantics { paneTitle = "Corto Studio Help" },
            color = MaterialTheme.colorScheme.background,
        ) {
            Column(
                modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Corto Studio Help",
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.weight(1f).semantics { heading() },
                    )
                    TextButton(onClick = onDismiss, modifier = Modifier.minTouchTarget().testTag("help.close")) {
                        Text("Close")
                    }
                }
                Text("Guides and answers are available offline. Opening Help does not change your projects.")
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Search help") },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    modifier = Modifier.fillMaxWidth().testTag("help.search"),
                )
                ChipGroup {
                    HelpCategory.entries.forEach { option ->
                        ChoiceChip(option.label, category == option, {
                            categoryName = option.name
                            expandedId = null
                        })
                    }
                }
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).fillMaxWidth().testTag("help.articles"),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (results.isEmpty()) {
                        item {
                            Text(
                                "No matching articles. Try fewer words, a tool name, or switch between Guides and Common questions.",
                                modifier = Modifier.testTag("help.empty"),
                            )
                        }
                    }
                    items(results, key = { it.id }) { article ->
                        val expanded = expandedId == article.id
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .minTouchTarget()
                                        .testTag("help.article.${article.id}")
                                        .clickable(
                                            role = Role.Button,
                                            onClickLabel = if (expanded) "Collapse article" else "Read article",
                                        ) { expandedId = if (expanded) null else article.id }
                                        .semantics {
                                            heading()
                                            stateDescription = if (expanded) "Expanded" else "Collapsed"
                                        }
                                        .padding(16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(article.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                                    Spacer(Modifier.width(8.dp))
                                    Icon(
                                        if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                        contentDescription = null,
                                        modifier = Modifier.size(24.dp),
                                    )
                                }
                                if (expanded) {
                                    Column(
                                        modifier = Modifier
                                            .testTag("help.body.${article.id}")
                                            .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                                        verticalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        article.paragraphs.forEach { Text(it, style = MaterialTheme.typography.bodyLarge) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
