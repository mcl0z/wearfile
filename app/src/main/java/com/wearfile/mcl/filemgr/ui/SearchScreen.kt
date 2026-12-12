package com.wearfile.mcl.filemgr.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.itemsIndexed
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.FilledTonalIconButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.IconButton
import androidx.wear.compose.material3.IconButtonDefaults
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import com.wearfile.mcl.R
import com.wearfile.mcl.filemgr.FileEntry
import com.wearfile.mcl.filemgr.formatFileSize
import com.wearfile.mcl.filemgr.viewmodel.SearchHitUi
import com.wearfile.mcl.filemgr.viewmodel.SearchViewModel
import com.wearfile.mcl.ui.motion.appear
import com.wearfile.mcl.ui.wear.ScrollHaptics
import kotlinx.coroutines.delay

@Composable
fun SearchScreen(
    onOpenEntry: (FileEntry) -> Unit,
    onOpenFolder: (String) -> Unit,
    onBack: () -> Unit,
    viewModel: SearchViewModel = viewModel()
) {
    val state by viewModel.state.collectAsState()
    val listState = rememberScalingLazyListState(initialCenterItemIndex = 0)
    ScrollHaptics(listState)
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current

    LaunchedEffect(Unit) {
        if (viewModel.state.value.query.isEmpty()) {
            delay(250)
            runCatching { focus.requestFocus() }
        }
    }

    AppScaffold {
        ScreenScaffold(
            scrollState = listState,
            edgeButton = {
                EdgeButton(onClick = { keyboard?.hide(); onBack() }) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        stringResource(R.string.common_back),
                        Modifier.size(20.dp)
                    )
                }
            }
        ) { contentPadding ->
            ScalingLazyColumn(
                state = listState,
                contentPadding = contentPadding,
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                item(key = "__back__") {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        FilledTonalIconButton(
                            onClick = { keyboard?.hide(); onBack() },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                stringResource(R.string.common_back),
                                Modifier.size(20.dp)
                            )
                        }
                    }
                }

                item(key = "__field__") {
                    SearchField(
                        value = state.query,
                        placeholder = stringResource(R.string.search_placeholder),
                        focusRequester = focus,
                        onValueChange = viewModel::setQuery,
                        onDone = { keyboard?.hide(); focusManager.clearFocus() }
                    )
                }

                item(key = "__status__") {
                    StatusLine(
                        scope = state.scopeName.ifBlank { stringResource(R.string.browser_internal_storage) },
                        searching = state.searching,
                        indexing = state.indexing,
                        indexed = state.indexed,
                        truncated = state.truncated
                    )
                }

                if (state.query.isBlank()) {
                    item(key = "__hint__") { CenteredNote(stringResource(R.string.search_hint)) }
                } else if (state.hits.isEmpty() && !state.searching && !state.indexing) {
                    item(key = "__empty__") { CenteredNote(stringResource(R.string.search_empty)) }
                }

                itemsIndexed(state.hits, key = { _, h -> h.path }) { index, hit ->
                    SearchRow(
                        hit = hit,
                        index = index,
                        onOpen = {
                            keyboard?.hide()
                            onOpenEntry(
                                FileEntry(
                                    name = hit.name, path = hit.path, isDirectory = hit.isDirectory,
                                    size = hit.size, lastModified = hit.lastModified,
                                    readable = true, writable = true
                                )
                            )
                        },
                        onReveal = { keyboard?.hide(); onOpenFolder(hit.parentPath) }
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchField(
    value: String,
    placeholder: String,
    focusRequester: FocusRequester,
    onValueChange: (String) -> Unit,
    onDone: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val keyboard = LocalSoftwareKeyboardController.current
    val textStyle = MaterialTheme.typography.bodyMedium.copy(color = scheme.onSurface)

    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .background(scheme.surfaceContainerHigh, CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                runCatching { focusRequester.requestFocus() }
                keyboard?.show()
            }
            .padding(start = 14.dp, end = if (value.isNotEmpty()) 4.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Default.Search, null, Modifier.size(20.dp), tint = scheme.primary)
        Spacer(Modifier.width(8.dp))
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = textStyle,
            cursorBrush = SolidColor(scheme.primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onDone() }, onDone = { onDone() }),
            modifier = Modifier.weight(1f).focusRequester(focusRequester),
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) {
                        Text(
                            placeholder,
                            style = textStyle,
                            color = scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Clip
                        )
                    }
                    inner()
                }
            }
        )
        if (value.isNotEmpty()) {
            IconButton(
                onClick = { onValueChange("") },
                modifier = Modifier.size(IconButtonDefaults.ExtraSmallButtonSize)
            ) {
                Icon(
                    Icons.Default.Close, stringResource(R.string.cd_clear),
                    Modifier.size(18.dp), tint = scheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun StatusLine(
    scope: String,
    searching: Boolean,
    indexing: Boolean,
    indexed: Int,
    truncated: Boolean
) {
    val counts = when {
        indexing -> stringResource(R.string.search_indexing, indexed)
        indexed > 0 -> stringResource(R.string.search_indexed, indexed) +
            if (truncated) " " + stringResource(R.string.search_truncated) else ""
        else -> ""
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (indexing || searching) {
            CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(6.dp))
        }
        Text(
            if (counts.isEmpty()) scope else "$scope · $counts",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun CenteredNote(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)
    )
}

@Composable
private fun SearchRow(hit: SearchHitUi, index: Int, onOpen: () -> Unit, onReveal: () -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    val info = remember(hit.path) {
        fileTypeInfo(
            FileEntry(hit.name, hit.path, hit.isDirectory, 0, 0, readable = true, writable = true)
        )
    }
    val iconColor = if (hit.isDirectory) primary else info.color
    val thumbEntry = remember(hit.path, hit.lastModified) {
        FileEntry(hit.name, hit.path, hit.isDirectory, hit.size, hit.lastModified, readable = true, writable = true)
    }

    val title: AnnotatedString = remember(hit.name, hit.positions, primary) {
        buildAnnotatedString {
            val marks = hit.positions.toHashSet()
            hit.name.forEachIndexed { i, c ->
                if (i in marks) {
                    pushStyle(SpanStyle(color = primary, fontWeight = FontWeight.ExtraBold))
                    append(c)
                    pop()
                } else append(c)
            }
        }
    }

    FilledTonalButton(
        onClick = onOpen,
        onLongClick = onReveal,
        onLongClickLabel = stringResource(R.string.cd_reveal),
        modifier = Modifier.fillMaxWidth(),
        icon = { FileIcon(thumbEntry, info.icon, iconColor) },
        secondaryLabel = {
            Text(
                (if (hit.isDirectory) "" else formatFileSize(hit.size) + " · ") +
                    hit.parentRel.ifEmpty { "/" },
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        },
        label = { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) }
    )
}
