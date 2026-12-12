package com.wearfile.mcl.filemgr.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Upload
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.itemsIndexed
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.AlertDialog
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import com.wearfile.mcl.R
import com.wearfile.mcl.filemgr.ClipboardOp
import com.wearfile.mcl.filemgr.ClipboardStore
import com.wearfile.mcl.filemgr.FileEntry
import com.wearfile.mcl.filemgr.formatFileSize
import com.wearfile.mcl.filemgr.isAudioFile
import com.wearfile.mcl.filemgr.isImageFile
import com.wearfile.mcl.filemgr.isTextFile
import com.wearfile.mcl.filemgr.isVideoFile
import com.wearfile.mcl.remote.RemoteBrowserViewModel
import com.wearfile.mcl.remote.RemoteBrowserViewModel.OpenKind
import com.wearfile.mcl.remote.RemoteClipboard
import com.wearfile.mcl.remote.RemoteEvent
import com.wearfile.mcl.remote.RemoteFile
import com.wearfile.mcl.ui.wear.ScrollHaptics
import com.wearfile.mcl.ui.wear.WearConfirmDialog
import com.wearfile.mcl.ui.wear.WearInputDialog
import com.wearfile.mcl.ui.wear.WearListButton

private sealed interface RemoteDialog {
    data class Actions(val file: RemoteFile) : RemoteDialog
    data class Rename(val file: RemoteFile) : RemoteDialog
    data class Delete(val file: RemoteFile) : RemoteDialog
    data class Details(val file: RemoteFile) : RemoteDialog
    data object NewFolder : RemoteDialog
    data object Menu : RemoteDialog
    data object Sort : RemoteDialog
}

private fun RemoteFile.asEntry() = FileEntry(
    name = name, path = path, isDirectory = isDirectory, size = size,
    lastModified = lastModified, readable = true, writable = true
)

@Composable
fun RemoteBrowserScreen(
    onOpenFolder: (String) -> Unit,
    onNavigateUp: () -> Unit,
    onBackToHosts: () -> Unit,
    onOpenText: (path: String, name: String) -> Unit,
    onOpenImage: (path: String, name: String) -> Unit,
    onOpenMedia: (path: String, name: String, audioOnly: Boolean) -> Unit,
    viewModel: RemoteBrowserViewModel = viewModel()
) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsState()
    val remoteClip by RemoteClipboard.state.collectAsState()
    val localClip by ClipboardStore.state.collectAsState()
    val listState = rememberScalingLazyListState(initialCenterItemIndex = 0)
    ScrollHaptics(listState)
    var dialog by remember { mutableStateOf<RemoteDialog?>(null) }

    val openCached = rememberEntryOpener(
        onOpenFolder = {}, onOpenText = onOpenText, onOpenImage = onOpenImage,
        onOpenMedia = onOpenMedia, onOpenArchive = { openWithSystem(context, it) }
    )
    val currentOpenCached by androidx.compose.runtime.rememberUpdatedState(openCached)
    LaunchedEffect(Unit) {
        viewModel.events.collect { ev ->
            when (ev) {
                is RemoteEvent.Toast -> Toast.makeText(
                    context,
                    if (ev.arg != null) context.getString(ev.resId, ev.arg) else context.getString(ev.resId),
                    Toast.LENGTH_SHORT
                ).show()
                is RemoteEvent.EditText -> currentOpenCached(FileEntry.from(java.io.File(ev.localPath)))
                is RemoteEvent.OpenCached -> currentOpenCached(ev.local)
            }
        }
    }

    val sorted = remember(state.entries, state.sort) { viewModel.sorted(state.entries, state.sort) }
    val dirs = sorted.filter { it.isDirectory }
    val files = sorted.filter { !it.isDirectory }
    val atRoot = state.path == "/" || state.path.isBlank()
    val title = if (atRoot) state.hostTitle.ifBlank { "/" } else state.path.trimEnd('/').substringAfterLast('/')

    fun openKind(f: RemoteFile): OpenKind {
        val e = f.asEntry()
        return when {
            e.isTextFile() -> OpenKind.TEXT
            e.isImageFile() || e.isVideoFile() || e.isAudioFile() ||
                com.wearfile.mcl.reader.BookFileFormats.extension(e.name) in setOf("epub", "cbz", "cbr") -> OpenKind.OTHER
            else -> OpenKind.NONE
        }
    }

    AppScaffold {
        ScreenScaffold(
            scrollState = listState,
            edgeButton = {
                EdgeButton(onClick = { if (atRoot) onBackToHosts() else onNavigateUp() }) {
                    Icon(
                        if (atRoot) Icons.Default.LinkOff else Icons.Default.ArrowUpward,
                        stringResource(if (atRoot) R.string.ssh_disconnect else R.string.edge_up),
                        Modifier.size(20.dp)
                    )
                }
            }
        ) { contentPadding ->
            ScalingLazyColumn(
                state = listState,
                autoCentering = null,
                contentPadding = contentPadding,
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                item(key = "__header__") {
                    HeaderRow(
                        title = title,
                        onSortClick = { dialog = RemoteDialog.Sort },
                        onSearchClick = null,
                        onMenuClick = { dialog = RemoteDialog.Menu }
                    )
                }

                if (state.connecting || (state.loading && state.entries.isEmpty() && state.error == null)) {
                    item(key = "__loading__") {
                        Column(
                            Modifier.fillMaxWidth().padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            CircularProgressIndicator()
                            Spacer(Modifier.height(8.dp))
                            Text(
                                stringResource(if (state.connecting) R.string.ssh_connecting else R.string.common_loading),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                state.error?.let { err ->
                    item(key = "__error__") {
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                stringResource(R.string.ssh_connect_failed),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center
                            )
                            Text(
                                if (state.hostKeyChanged) stringResource(R.string.ssh_hostkey_changed) else err,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center, maxLines = 6, overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    item(key = "__retry__") {
                        WearListButton(Icons.Default.Refresh, stringResource(R.string.ssh_retry), { viewModel.connectAndLoad() }, filled = true)
                    }
                }

                if (!state.connecting && state.error == null && !state.loading && state.entries.isEmpty()) {
                    item(key = "__empty__") {
                        Text(
                            stringResource(R.string.browser_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(20.dp)
                        )
                    }
                }

                if (dirs.isNotEmpty()) {
                    item(key = "__dir_header__") { SectionHeader(Icons.Default.Folder, dirs.size, stringResource(R.string.cd_folders)) }
                    itemsIndexed(dirs, key = { _, f -> f.path }) { i, f ->
                        FileRow(
                            f.asEntry(), i, selected = false, selectionMode = false,
                            onTap = { onOpenFolder(f.path) },
                            onLongPress = { dialog = RemoteDialog.Actions(f) },
                            thumbnails = false
                        )
                    }
                }
                if (files.isNotEmpty()) {
                    item(key = "__file_header__") {
                        SectionHeader(Icons.AutoMirrored.Filled.InsertDriveFile, files.size, stringResource(R.string.cd_files))
                    }
                    itemsIndexed(files, key = { _, f -> f.path }) { i, f ->
                        FileRow(
                            f.asEntry(), i, selected = false, selectionMode = false,
                            onTap = { viewModel.openFile(f, openKind(f)) },
                            onLongPress = { dialog = RemoteDialog.Actions(f) },
                            thumbnails = false
                        )
                    }
                }
            }
        }
    }

    com.wearfile.mcl.ui.motion.FadingOverlay(visible = state.busyResId != null) {
        val res = state.busyResId
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.7f)),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                if (state.progress in 0f..1f) {
                    CircularProgressIndicator(progress = { state.progress })
                } else CircularProgressIndicator()
                Spacer(Modifier.height(8.dp))
                Text(
                    (res?.let { stringResource(it) } ?: "") + if (state.progress in 0f..1f) "  ${(state.progress * 100).toInt()}%" else "",
                    color = Color.White, fontSize = 12.sp
                )
            }
        }
    }

    when (val d = dialog) {
        is RemoteDialog.Actions -> AlertDialog(
            visible = true,
            onDismissRequest = { dialog = null },
            title = { Text(d.file.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            content = {
                if (!d.file.isDirectory) item {
                    MenuButton(stringResource(R.string.common_open), Icons.AutoMirrored.Filled.OpenInNew) {
                        viewModel.openFile(d.file, openKind(d.file)); dialog = null
                    }
                }
                item { MenuButton(stringResource(R.string.ssh_download), Icons.Default.Download) { viewModel.download(d.file); dialog = null } }
                item { MenuButton(stringResource(R.string.common_rename), Icons.Default.DriveFileRenameOutline) { dialog = RemoteDialog.Rename(d.file) } }
                item { MenuButton(stringResource(R.string.common_copy), Icons.Default.ContentCopy) { viewModel.copy(listOf(d.file), move = false); dialog = null } }
                item { MenuButton(stringResource(R.string.common_move), Icons.Default.ContentCut) { viewModel.copy(listOf(d.file), move = true); dialog = null } }
                item { MenuButton(stringResource(R.string.common_details), Icons.Default.Info) { dialog = RemoteDialog.Details(d.file) } }
                item { MenuButton(stringResource(R.string.common_delete), Icons.Default.Delete, destructive = true) { dialog = RemoteDialog.Delete(d.file) } }
                item { MenuButton(stringResource(R.string.common_close), Icons.Default.Close) { dialog = null } }
            }
        )
        is RemoteDialog.Rename -> WearInputDialog(
            title = stringResource(R.string.common_rename), initialValue = d.file.name,
            onConfirm = { viewModel.rename(d.file, it) }, onDismiss = { dialog = null }
        )
        is RemoteDialog.Delete -> WearConfirmDialog(
            title = stringResource(R.string.op_delete_confirm, d.file.name),
            confirmText = stringResource(R.string.common_delete),
            onConfirm = { viewModel.delete(d.file) }, onDismiss = { dialog = null }
        )
        is RemoteDialog.Details -> AlertDialog(
            visible = true,
            onDismissRequest = { dialog = null },
            title = { Text(stringResource(R.string.common_details), maxLines = 1) },
            content = {
                item { DetailRow(stringResource(R.string.detail_name), d.file.name) }
                item { DetailRow(stringResource(R.string.detail_path), d.file.path) }
                if (!d.file.isDirectory) item { DetailRow(stringResource(R.string.detail_size), formatFileSize(d.file.size)) }
                if (d.file.permissions.isNotEmpty()) item { DetailRow(stringResource(R.string.ssh_details_perms), d.file.permissions) }
                item { DetailRow(stringResource(R.string.detail_modified), formatDateFull(d.file.lastModified)) }
                item { MenuButton(stringResource(R.string.common_close), Icons.Default.Close) { dialog = null } }
            }
        )
        RemoteDialog.NewFolder -> WearInputDialog(
            title = stringResource(R.string.common_new_folder), initialValue = "",
            onConfirm = { viewModel.mkdir(it) }, onDismiss = { dialog = null }
        )
        RemoteDialog.Sort -> SortPickerDialog(state.sort, { viewModel.setSort(it); dialog = null }, { dialog = null })
        RemoteDialog.Menu -> AlertDialog(
            visible = true,
            onDismissRequest = { dialog = null },
            title = { Text(stringResource(R.string.common_menu)) },
            content = {
                item { MenuButton(stringResource(R.string.common_new_folder), Icons.Default.CreateNewFolder) { dialog = RemoteDialog.NewFolder } }
                if (remoteClip != null) item {
                    MenuButton(stringResource(R.string.common_paste), Icons.Default.ContentPaste) { viewModel.pasteRemote(); dialog = null }
                }
                if (localClip != null && localClip?.op == ClipboardOp.COPY) item {
                    MenuButton(stringResource(R.string.ssh_upload_clip), Icons.Default.Upload) { viewModel.uploadLocalClipboard(); dialog = null }
                }
                item { MenuButton(stringResource(R.string.browser_refresh), Icons.Default.Refresh) { viewModel.refresh(); dialog = null } }
                item { MenuButton(stringResource(R.string.ssh_disconnect), Icons.Default.LinkOff) { dialog = null; onBackToHosts() } }
                item { MenuButton(stringResource(R.string.common_close), Icons.Default.Close) { dialog = null } }
            }
        )
        null -> {}
    }
}
