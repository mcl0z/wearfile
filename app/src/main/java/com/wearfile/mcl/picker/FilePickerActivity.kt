package com.wearfile.mcl.picker

import android.content.Context
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.itemsIndexed
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import com.wearfile.mcl.R
import com.wearfile.mcl.filemgr.FileApi
import com.wearfile.mcl.filemgr.FileEntry
import com.wearfile.mcl.filemgr.SortMode
import com.wearfile.mcl.filemgr.StorageAccess
import com.wearfile.mcl.filemgr.ui.FileRow
import com.wearfile.mcl.i18n.AppLanguage
import com.wearfile.mcl.ui.theme.WearFileTheme
import com.wearfile.mcl.ui.wear.FileLoadingSkeleton
import com.wearfile.mcl.ui.wear.PermissionScreen
import com.wearfile.mcl.ui.wear.ScrollHaptics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class FilePickerActivity : ComponentActivity() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.apply(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val spec = PickerSpec.fromIntent(intent)

        setContent {
            WearFileTheme {
                var hasAccess by remember { mutableStateOf(StorageAccess.hasAccess(this)) }
                if (!hasAccess) {
                    AppScaffold {
                        PermissionScreen(onGranted = { hasAccess = true })
                    }
                } else {
                    FilePickerScreen(
                        spec = spec,
                        onSubmit = ::deliverSelection,
                        onCancel = {
                            setResult(RESULT_CANCELED)
                            finish()
                        }
                    )
                }
            }
        }
    }

    private fun deliverSelection(entries: List<FileEntry>) {
        if (entries.isEmpty()) return
        try {
            val uris = entries.map { PickerBridge.resolveEntryUri(this, it) }
            val primaryMime = PickerSpec.guessMimeType(entries.first().name)
            val resultIntent = PickerBridge.buildResultIntent(uris, primaryMime)
            setResult(RESULT_OK, resultIntent)
            finish()
        } catch (e: Exception) {
            Toast.makeText(
                this,
                getString(R.string.picker_open_failed, e.message ?: ""),
                Toast.LENGTH_SHORT
            ).show()
        }
    }
}

@Composable
private fun FilePickerScreen(
    spec: PickerSpec,
    onSubmit: (List<FileEntry>) -> Unit,
    onCancel: () -> Unit
) {
    val context = LocalContext.current
    val rootDir = remember { FileApi.defaultRoot() }
    val listState = rememberScalingLazyListState(initialCenterItemIndex = 0)
    ScrollHaptics(listState)

    var galleryMode by remember { mutableStateOf(spec.preferGalleryView) }
    var filterByMime by remember { mutableStateOf(spec.hasTypeFilter) }
    var currentDir by remember { mutableStateOf(rootDir) }
    var entries by remember { mutableStateOf<List<FileEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var selectedMap by remember { mutableStateOf<Map<String, FileEntry>>(emptyMap()) }

    val isAtRoot = remember(currentDir) { FileApi.isRoot(currentDir.absolutePath) }

    BackHandler {
        if (!galleryMode && !isAtRoot) {
            currentDir.parentFile?.let { currentDir = it } ?: onCancel()
        } else {
            onCancel()
        }
    }

    LaunchedEffect(galleryMode, currentDir, filterByMime) {
        loading = true
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                if (galleryMode) {
                    PickerBridge.loadRecentImages(context)
                } else {
                    val all = FileApi.listDirectory(
                        context = context,
                        dir = currentDir,
                        sortMode = if (spec.category == PickerCategory.IMAGE) SortMode.DATE else SortMode.NAME,
                        showHidden = false
                    )
                    if (filterByMime && spec.hasTypeFilter) {
                        all.filter { spec.matches(it) }
                    } else {
                        all
                    }
                }
            }.getOrDefault(emptyList())
        }
        entries = loaded
        loading = false
        runCatching { listState.scrollToItem(0) }
    }

    val titleRes = when (spec.category) {
        PickerCategory.IMAGE -> R.string.picker_title_image
        PickerCategory.VIDEO -> R.string.picker_title_video
        PickerCategory.AUDIO -> R.string.picker_title_audio
        PickerCategory.ANY -> R.string.picker_title_file
    }

    val showConfirmEdge = spec.allowMultiple && selectedMap.isNotEmpty()

    AppScaffold {
        if (showConfirmEdge) {
            ScreenScaffold(
                scrollState = listState,
                edgeButton = {
                    EdgeButton(onClick = { onSubmit(selectedMap.values.toList()) }) {
                        Icon(Icons.Default.Check, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.picker_confirm_count, selectedMap.size))
                    }
                }
            ) { contentPadding ->
                PickerListBody(
                    spec = spec,
                    listState = listState,
                    contentPadding = contentPadding,
                    galleryMode = galleryMode,
                    onGalleryModeChange = { galleryMode = it },
                    filterByMime = filterByMime,
                    onFilterByMimeChange = { filterByMime = it },
                    currentDir = currentDir,
                    onDirChange = { currentDir = it },
                    isAtRoot = isAtRoot,
                    titleRes = titleRes,
                    loading = loading,
                    entries = entries,
                    selectedMap = selectedMap,
                    onSelectedChange = { selectedMap = it },
                    onSubmit = onSubmit
                )
            }
        } else {
            ScreenScaffold(scrollState = listState) { contentPadding ->
                PickerListBody(
                    spec = spec,
                    listState = listState,
                    contentPadding = contentPadding,
                    galleryMode = galleryMode,
                    onGalleryModeChange = { galleryMode = it },
                    filterByMime = filterByMime,
                    onFilterByMimeChange = { filterByMime = it },
                    currentDir = currentDir,
                    onDirChange = { currentDir = it },
                    isAtRoot = isAtRoot,
                    titleRes = titleRes,
                    loading = loading,
                    entries = entries,
                    selectedMap = selectedMap,
                    onSelectedChange = { selectedMap = it },
                    onSubmit = onSubmit
                )
            }
        }
    }
}

@Composable
private fun PickerListBody(
    spec: PickerSpec,
    listState: androidx.wear.compose.foundation.lazy.ScalingLazyListState,
    contentPadding: androidx.compose.foundation.layout.PaddingValues,
    galleryMode: Boolean,
    onGalleryModeChange: (Boolean) -> Unit,
    filterByMime: Boolean,
    onFilterByMimeChange: (Boolean) -> Unit,
    currentDir: File,
    onDirChange: (File) -> Unit,
    isAtRoot: Boolean,
    titleRes: Int,
    loading: Boolean,
    entries: List<FileEntry>,
    selectedMap: Map<String, FileEntry>,
    onSelectedChange: (Map<String, FileEntry>) -> Unit,
    onSubmit: (List<FileEntry>) -> Unit
) {
            ScalingLazyColumn(
                state = listState,
                contentPadding = contentPadding,
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                item(key = "header") {
                    ListHeader {
                        Text(
                            text = if (!galleryMode && !isAtRoot) currentDir.name else stringResource(titleRes),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                if (spec.allowMultiple) {
                    item(key = "multi_hint") {
                        Text(
                            text = stringResource(R.string.picker_hint_multiple, selectedMap.size),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                if (spec.preferGalleryView) {
                    item(key = "mode_switch") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ModeChip(
                                label = stringResource(R.string.picker_tab_gallery),
                                icon = Icons.Default.Image,
                                active = galleryMode,
                                modifier = Modifier.weight(1f),
                                onClick = { onGalleryModeChange(true) }
                            )
                            ModeChip(
                                label = stringResource(R.string.picker_tab_folders),
                                icon = Icons.Default.Folder,
                                active = !galleryMode,
                                modifier = Modifier.weight(1f),
                                onClick = { onGalleryModeChange(false) }
                            )
                        }
                    }
                } else if (spec.hasTypeFilter) {
                    item(key = "filter_switch") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ModeChip(
                                label = stringResource(R.string.picker_filter_matched),
                                icon = null,
                                active = filterByMime,
                                modifier = Modifier.weight(1f),
                                onClick = { onFilterByMimeChange(true) }
                            )
                            ModeChip(
                                label = stringResource(R.string.picker_filter_all),
                                icon = null,
                                active = !filterByMime,
                                modifier = Modifier.weight(1f),
                                onClick = { onFilterByMimeChange(false) }
                            )
                        }
                    }
                }

                if (!galleryMode && !isAtRoot) {
                    item(key = "up_dir") {
                        FilledTonalButton(
                            onClick = { currentDir.parentFile?.let(onDirChange) },
                            modifier = Modifier.fillMaxWidth(),
                            icon = { Icon(Icons.Default.ArrowUpward, null, Modifier.size(18.dp)) },
                            label = { Text(stringResource(R.string.picker_up_dir), maxLines = 1) }
                        )
                    }
                }

                if (loading) {
                    item(key = "loading") {
                        FileLoadingSkeleton(
                            label = stringResource(R.string.common_loading),
                            rowCount = 3
                        )
                    }
                } else if (entries.isEmpty()) {
                    item(key = "empty") {
                        Text(
                            text = stringResource(
                                if (galleryMode) R.string.picker_empty_images else R.string.picker_empty_files
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 16.dp)
                        )
                    }
                } else {
                    itemsIndexed(entries, key = { _, item -> item.key }) { index, entry ->
                        val isSelected = selectedMap.containsKey(entry.key)
                        FileRow(
                            entry = entry,
                            index = index,
                            selected = isSelected,
                            selectionMode = spec.allowMultiple && !entry.isDirectory,
                            onTap = {
                                if (entry.isDirectory) {
                                    onDirChange(File(entry.path))
                                } else if (spec.allowMultiple) {
                                    onSelectedChange(
                                        if (isSelected) selectedMap - entry.key
                                        else selectedMap + (entry.key to entry)
                                    )
                                } else {
                                    onSubmit(listOf(entry))
                                }
                            },
                            onLongPress = {
                                if (!entry.isDirectory) {
                                    if (spec.allowMultiple) {
                                        onSelectedChange(
                                            if (isSelected) selectedMap - entry.key
                                            else selectedMap + (entry.key to entry)
                                        )
                                    } else {
                                        onSubmit(listOf(entry))
                                    }
                                }
                            },
                            thumbnails = true
                        )
                    }
                }

                item(key = "bottom_spacer") { Spacer(Modifier.height(12.dp)) }
            }
}

@Composable
private fun ModeChip(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector?,
    active: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    if (active) {
        Button(
            onClick = onClick,
            modifier = modifier.height(36.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = scheme.primaryContainer,
                contentColor = scheme.onPrimaryContainer
            )
        ) {
            if (icon != null) {
                Icon(icon, null, Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
            }
            Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    } else {
        FilledTonalButton(
            onClick = onClick,
            modifier = modifier.height(36.dp)
        ) {
            if (icon != null) {
                Icon(icon, null, Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
            }
            Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
