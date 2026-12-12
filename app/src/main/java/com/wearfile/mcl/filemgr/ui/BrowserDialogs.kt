package com.wearfile.mcl.filemgr.ui

import android.content.Context
import android.content.Intent
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Unarchive
import com.wearfile.mcl.filemgr.ArchiveApi.isArchive
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.automirrored.filled.NoteAdd
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SortByAlpha
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Storage
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.wear.compose.material3.AlertDialog
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import com.wearfile.mcl.R
import com.wearfile.mcl.filemgr.FileApi
import com.wearfile.mcl.filemgr.FileEntry
import com.wearfile.mcl.filemgr.isImageFile
import com.wearfile.mcl.filemgr.isTextFile
import com.wearfile.mcl.filemgr.SortMode
import com.wearfile.mcl.filemgr.viewmodel.BrowserState
import com.wearfile.mcl.ui.theme.LocalAppColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import com.wearfile.mcl.reader.BookFileFormats
import com.wearfile.mcl.reader.ComicDetector
import com.wearfile.mcl.reader.BookReaderActivity
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext

@Composable
fun BrowserDialogs(
    dialog: BrowserDialog?,
    state: BrowserState,
    onDismiss: () -> Unit,
    show: (BrowserDialog) -> Unit,
    onSort: (SortMode) -> Unit,
    onNewFolder: (String) -> Unit,
    onNewFile: (String) -> Unit,
    onRename: (FileEntry, String) -> Unit,
    onDelete: (FileEntry) -> Unit,
    onCopy: (FileEntry) -> Unit,
    onMove: (FileEntry) -> Unit,
    onOpen: (FileEntry) -> Unit,
    onShare: (FileEntry) -> Unit,
    onSendViaLocalSend: (FileEntry) -> Unit = {},
    onSendViaMta: (FileEntry) -> Unit = {},
    onOpenAsText: (FileEntry) -> Unit,
    onExtract: (FileEntry) -> Unit,
    onCompress: (FileEntry) -> Unit,
    onToggleHidden: () -> Unit,
    onRefresh: () -> Unit,
    bookmarks: List<String>,
    bookmarked: Boolean,
    onToggleBookmark: () -> Unit,
    onOpenBookmark: (String) -> Unit,
    onRemoveBookmark: (String) -> Unit,
    onShowBookmarks: () -> Unit,
    onSelect: (FileEntry) -> Unit,
    onToggleOne: (FileEntry) -> Unit,
    onSelectAll: () -> Unit,
    onInvertSelection: () -> Unit,
    onSelectRange: (FileEntry) -> Unit,
    onClearSelection: () -> Unit,
    onCopySelected: () -> Unit,
    onMoveSelected: () -> Unit,
    onDeleteSelected: () -> Unit,
    onShareSelected: () -> Unit,
    onSendSelectedViaLocalSend: () -> Unit = {},
    onSendSelectedViaMta: () -> Unit = {},
    onCompressSelected: () -> Unit,
    onConfirmBatchDelete: () -> Unit
) {
    when (dialog) {
        is BrowserDialog.Actions -> ActionsDialog(
            entry = dialog.entry,
            onDismiss = onDismiss,
            onOpen = onOpen,
            onRename = { show(BrowserDialog.Rename(dialog.entry)) },
            onCopy = onCopy,
            onMove = onMove,
            onShare = onShare,
            onSendViaLocalSend = onSendViaLocalSend,
            onSendViaMta = onSendViaMta,
            onOpenAsText = onOpenAsText,
            onExtract = { show(BrowserDialog.ExtractConfirm(it)) },
            onCompress = onCompress,
            onDelete = { show(BrowserDialog.Delete(it)) },
            onDetails = { show(BrowserDialog.Details(dialog.entry)) },
            onSelect = { onSelect(dialog.entry) }
        )
        is BrowserDialog.SelectionMenu -> SelectionMenuDialog(
            entry = dialog.entry,
            selectedHere = state.selected.contains(dialog.entry.key),
            onToggleHere = { onToggleOne(dialog.entry) },
            onSelectAll = onSelectAll,
            onInvert = onInvertSelection,
            onSelectRange = { onSelectRange(dialog.entry) },
            onClear = onClearSelection,
            onDismiss = onDismiss
        )
        is BrowserDialog.Rename -> RenameDialog(dialog.entry, onRename, onDismiss)
        is BrowserDialog.Delete -> DeleteDialog(dialog.entry, onDelete, onDismiss)
        is BrowserDialog.Details -> DetailsDialog(dialog.entry, onDismiss)
        BrowserDialog.NewFolder -> NameInputDialog(
            title = stringResource(R.string.common_new_folder),
            initial = "",
            onConfirm = onNewFolder,
            onDismiss = onDismiss
        )
        BrowserDialog.NewFile -> NameInputDialog(
            title = stringResource(R.string.common_new_file),
            initial = "",
            onConfirm = onNewFile,
            onDismiss = onDismiss
        )
        BrowserDialog.SortPicker -> SortPickerDialog(state.sortMode, onSort, onDismiss)
        BrowserDialog.MainMenu -> MainMenuDialog(
            showHidden = state.showHidden,
            onNewFolder = { show(BrowserDialog.NewFolder) },
            onNewFile = { show(BrowserDialog.NewFile) },
            onToggleHidden = onToggleHidden,
            onRefresh = { onRefresh(); onDismiss() },
            bookmarked = bookmarked,
            onToggleBookmark = onToggleBookmark,
            onShowBookmarks = { onShowBookmarks() },
            selectionCount = state.selected.size,
            onSelectAll = onSelectAll,
            onCopySelected = onCopySelected,
            onMoveSelected = onMoveSelected,
            onDeleteSelected = onDeleteSelected,
            onShareSelected = onShareSelected,
            onSendSelectedViaLocalSend = onSendSelectedViaLocalSend,
            onSendSelectedViaMta = onSendSelectedViaMta,
            onCompressSelected = onCompressSelected,
            onDismiss = onDismiss
        )
        is BrowserDialog.ExtractConfirm -> com.wearfile.mcl.ui.wear.WearConfirmDialog(
            title = stringResource(R.string.extract_confirm, dialog.entry.name),
            confirmText = stringResource(R.string.common_extract),
            onConfirm = { onExtract(dialog.entry) },
            onDismiss = onDismiss
        )
        BrowserDialog.Bookmarks -> BookmarksDialog(
            bookmarks = bookmarks,
            onOpen = onOpenBookmark,
            onRemove = onRemoveBookmark,
            onDismiss = onDismiss
        )
        BrowserDialog.BatchDelete -> com.wearfile.mcl.ui.wear.WearConfirmDialog(
            title = stringResource(R.string.select_count, state.selected.size),
            confirmText = stringResource(R.string.common_delete),
            onConfirm = onConfirmBatchDelete,
            onDismiss = onDismiss
        )
        null -> {}
    }
}

@Composable
private fun ActionsDialog(
    entry: FileEntry,
    onDismiss: () -> Unit,
    onOpen: (FileEntry) -> Unit,
    onRename: () -> Unit,
    onCopy: (FileEntry) -> Unit,
    onMove: (FileEntry) -> Unit,
    onShare: (FileEntry) -> Unit,
    onSendViaLocalSend: (FileEntry) -> Unit,
    onSendViaMta: (FileEntry) -> Unit,
    onOpenAsText: (FileEntry) -> Unit,
    onExtract: (FileEntry) -> Unit,
    onCompress: (FileEntry) -> Unit,
    onDelete: (FileEntry) -> Unit,
    onDetails: () -> Unit,
    onSelect: () -> Unit
) {
    val context = LocalContext.current
    val extension = BookFileFormats.extension(entry.name)
    val comicCandidate by produceState(false, entry.key, entry.size, entry.lastModified) {
        if (!entry.isDirectory && extension == "zip") {
            value = withContext(Dispatchers.IO) {
                val job = currentCoroutineContext()
                try { ComicDetector.isComicZip(File(entry.path)) { job.ensureActive() } }
                catch (e: java.util.concurrent.CancellationException) { throw e }
                catch (_: Exception) { false }
            }
        }
    }
    AlertDialog(
        visible = true,
        onDismissRequest = onDismiss,
        title = {
            Text(entry.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
        },
        content = {
            item { MenuButton(stringResource(R.string.common_open), Icons.AutoMirrored.Filled.OpenInNew) { onOpen(entry) } }
            if (!entry.isDirectory && (comicCandidate || extension in setOf("cbz", "cbr"))) {
                item { MenuButton(stringResource(R.string.reader_comic), Icons.Default.Description) {
                    onDismiss()
                    BookReaderActivity.open(context, entry, comic = true)
                } }
            }
            if (!entry.isDirectory && (entry.isTextFile() || extension == "epub")) {
                item { MenuButton(stringResource(R.string.reader_read), Icons.Default.Description) {
                    onDismiss()
                    BookReaderActivity.open(context, entry)
                } }
            }
            if (!entry.isDirectory) {
                item { MenuButton(stringResource(R.string.reader_system), Icons.AutoMirrored.Filled.OpenInNew) {
                    onDismiss()
                    openWithSystem(context, entry)
                } }
            }
            item { MenuButton(stringResource(R.string.select_this), Icons.Default.CheckBox) { onSelect() } }
            item { MenuButton(stringResource(R.string.common_rename), Icons.Default.DriveFileRenameOutline) { onRename() } }
            item { MenuButton(stringResource(R.string.common_copy), Icons.Default.ContentCopy) { onCopy(entry) } }
            item { MenuButton(stringResource(R.string.common_move), Icons.Default.ContentCut) { onMove(entry) } }
            if (!entry.isDirectory && !entry.isTextFile()) {
                item { MenuButton(stringResource(R.string.common_open_as_text), Icons.Default.Description) { onOpenAsText(entry) } }
            }
            if (entry.isArchive()) {
                item { MenuButton(stringResource(R.string.common_extract), Icons.Default.Unarchive) { onExtract(entry) } }
            }
            item { MenuButton(stringResource(R.string.common_compress), Icons.Default.Archive) { onCompress(entry) } }
            if (!entry.isDirectory) {
                item { MenuButton(stringResource(R.string.common_share), Icons.Default.Share) { onShare(entry) } }
            }
            item { MenuButton(stringResource(R.string.ls_send_via), Icons.Default.Devices) { onSendViaLocalSend(entry) } }
            item { MenuButton(stringResource(R.string.mta_send_via), Icons.Default.WifiTethering) { onSendViaMta(entry) } }
            item { MenuButton(stringResource(R.string.common_details), Icons.Default.Info) { onDetails() } }
            item {
                MenuButton(stringResource(R.string.common_delete), Icons.Default.Delete, destructive = true) {
                    onDelete(entry)
                }
            }
            item { MenuButton(stringResource(R.string.common_close), Icons.Default.Close) { onDismiss() } }
        }
    )
}

@Composable
internal fun MenuButton(
    label: String,
    icon: ImageVector,
    destructive: Boolean = false,
    selected: Boolean = false,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val colors = when {
        destructive -> ButtonDefaults.filledTonalButtonColors(
            containerColor = scheme.errorContainer,
            contentColor = scheme.onErrorContainer
        )
        selected -> ButtonDefaults.buttonColors()
        else -> ButtonDefaults.filledTonalButtonColors()
    }
    FilledTonalButton(onClick = onClick, modifier = Modifier.fillMaxWidth(), colors = colors) {
        Icon(icon, null, Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(
            label,
            modifier = Modifier.weight(1f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        if (selected) {
            Spacer(Modifier.width(4.dp))
            Icon(Icons.Default.Check, null, Modifier.size(16.dp))
        }
    }
}

@Composable
private fun BookmarksDialog(
    bookmarks: List<String>,
    onOpen: (String) -> Unit,
    onRemove: (String) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        visible = true,
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.bookmarks), maxLines = 1) },
        content = {
            if (bookmarks.isEmpty()) {
                item { Text(stringResource(R.string.bookmarks_empty)) }
            }
            bookmarks.forEach { path ->
                item(key = path) {
                    MenuButton(path.substringAfterLast('/').ifBlank { path }, Icons.Default.Folder) { onOpen(path) }
                }
                item(key = "rm:$path") {
                    MenuButton(stringResource(R.string.bookmark_remove), Icons.Default.Delete, destructive = true) {
                        onRemove(path)
                    }
                }
            }
            item { MenuButton(stringResource(R.string.common_close), Icons.Default.Close) { onDismiss() } }
        }
    )
}

@Composable
private fun RenameDialog(entry: FileEntry, onRename: (FileEntry, String) -> Unit, onDismiss: () -> Unit) {
    com.wearfile.mcl.ui.wear.WearInputDialog(
        title = stringResource(R.string.common_rename),
        initialValue = entry.name,
        onConfirm = { onRename(entry, it) },
        onDismiss = onDismiss
    )
}

@Composable
private fun DeleteDialog(entry: FileEntry, onDelete: (FileEntry) -> Unit, onDismiss: () -> Unit) {
    com.wearfile.mcl.ui.wear.WearConfirmDialog(
        title = stringResource(R.string.op_delete_confirm, entry.name),
        confirmText = stringResource(R.string.common_delete),
        onConfirm = { onDelete(entry) },
        onDismiss = onDismiss
    )
}

@Composable
private fun NameInputDialog(
    title: String,
    initial: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    com.wearfile.mcl.ui.wear.WearInputDialog(
        title = title,
        initialValue = initial,
        placeholder = stringResource(R.string.op_name_placeholder),
        onConfirm = onConfirm,
        onDismiss = onDismiss
    )
}

@Composable
internal fun SortPickerDialog(current: SortMode, onSort: (SortMode) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        visible = true,
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.browser_sort)) },
        content = {
            item { SortOption(stringResource(R.string.browser_sort_name), Icons.Default.SortByAlpha, current == SortMode.NAME) { onSort(SortMode.NAME) } }
            item { SortOption(stringResource(R.string.browser_sort_size), Icons.Default.Storage, current == SortMode.SIZE) { onSort(SortMode.SIZE) } }
            item { SortOption(stringResource(R.string.browser_sort_date), Icons.Default.Schedule, current == SortMode.DATE) { onSort(SortMode.DATE) } }
            item { MenuButton(stringResource(R.string.common_close), Icons.Default.Close) { onDismiss() } }
        }
    )
}

@Composable
private fun SortOption(label: String, icon: ImageVector, selected: Boolean, onClick: () -> Unit) {
    MenuButton(label, icon, selected = selected, onClick = onClick)
}

@Composable
private fun MainMenuDialog(
    showHidden: Boolean,
    onNewFolder: () -> Unit,
    onNewFile: () -> Unit,
    onToggleHidden: () -> Unit,
    onRefresh: () -> Unit,
    bookmarked: Boolean,
    onToggleBookmark: () -> Unit,
    onShowBookmarks: () -> Unit,
    selectionCount: Int,
    onSelectAll: () -> Unit,
    onCopySelected: () -> Unit,
    onMoveSelected: () -> Unit,
    onDeleteSelected: () -> Unit,
    onShareSelected: () -> Unit,
    onSendSelectedViaLocalSend: () -> Unit,
    onSendSelectedViaMta: () -> Unit,
    onCompressSelected: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        visible = true,
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.common_menu)) },
        content = {
            item { MenuButton(stringResource(R.string.common_new_folder), Icons.Default.CreateNewFolder) { onNewFolder() } }
            item { MenuButton(stringResource(R.string.common_new_file), Icons.AutoMirrored.Filled.NoteAdd) { onNewFile() } }
            item {
                MenuButton(
                    stringResource(R.string.browser_show_hidden),
                    if (showHidden) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                    selected = showHidden
                ) { onToggleHidden() }
            }
            item { MenuButton(stringResource(R.string.browser_refresh), Icons.Default.Refresh) { onRefresh() } }
            item {
                MenuButton(
                    stringResource(if (bookmarked) R.string.bookmark_remove else R.string.bookmark_add),
                    if (bookmarked) Icons.Default.Star else Icons.Default.StarBorder
                ) { onToggleBookmark() }
            }
            item { MenuButton(stringResource(R.string.bookmarks), Icons.Default.Folder) { onShowBookmarks() } }
            if (selectionCount > 0) {
                item { MenuButton(stringResource(R.string.select_all), Icons.Default.CheckBox) { onSelectAll() } }
                item { MenuButton(stringResource(R.string.common_copy), Icons.Default.ContentCopy) { onCopySelected() } }
                item { MenuButton(stringResource(R.string.common_move), Icons.Default.ContentCut) { onMoveSelected() } }
                item { MenuButton(stringResource(R.string.common_share), Icons.Default.Share) { onShareSelected() } }
                item { MenuButton(stringResource(R.string.ls_send_via), Icons.Default.Devices) { onSendSelectedViaLocalSend() } }
                item { MenuButton(stringResource(R.string.mta_send_via), Icons.Default.WifiTethering) { onSendSelectedViaMta() } }
                item { MenuButton(stringResource(R.string.common_compress), Icons.Default.Archive) { onCompressSelected() } }
                item { MenuButton(stringResource(R.string.common_delete), Icons.Default.Delete, destructive = true) { onDeleteSelected() } }
            }
            item { MenuButton(stringResource(R.string.common_close), Icons.Default.Close) { onDismiss() } }
        }
    )
}

@Composable
private fun DetailsDialog(entry: FileEntry, onDismiss: () -> Unit) {
    val context = LocalContext.current

    val stats by produceState(initialValue = Pair(-1, -1L), key1 = entry.path) {
        if (entry.isDirectory) {
            value = withContext(Dispatchers.IO) {
                val ctx = kotlinx.coroutines.currentCoroutineContext()
                Pair(
                    FileApi.childCount(java.io.File(entry.path)),
                    FileApi.dirSize(java.io.File(entry.path)) { ctx[kotlinx.coroutines.Job]?.isActive != false }
                )
            }
        }
    }

    val typeLabel = when {
        entry.isDirectory -> stringResource(R.string.type_folder)
        entry.isImageFile() -> stringResource(R.string.type_image)
        entry.isTextFile() -> stringResource(R.string.type_text)
        else -> stringResource(R.string.type_file)
    }

    AlertDialog(
        visible = true,
        onDismissRequest = onDismiss,
        title = {
            Text(stringResource(R.string.common_details), maxLines = 1)
        },
        content = {
            item { DetailRow(stringResource(R.string.detail_name), entry.name) }
            item { DetailRow(stringResource(R.string.detail_path), entry.path) }
            item {
                DetailRow(
                    stringResource(R.string.detail_size),
                    if (entry.isDirectory) {
                        if (stats.first >= 0) com.wearfile.mcl.filemgr.formatFileSize(stats.second)
                        else stringResource(R.string.common_loading)
                    } else com.wearfile.mcl.filemgr.formatFileSize(entry.size)
                )
            }
            if (entry.isDirectory && stats.first >= 0) {
                item { DetailRow(stringResource(R.string.detail_items), stats.first.toString()) }
            }
            item { DetailRow(stringResource(R.string.detail_type), typeLabel) }
            item { DetailRow(stringResource(R.string.detail_modified), formatDateFull(entry.lastModified)) }
            item { MenuButton(stringResource(R.string.common_close), Icons.Default.Close) { onDismiss() } }
        }
    )
}

@Composable
internal fun DetailRow(label: String, value: String) {
    val appColors = LocalAppColors.current
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(label, fontSize = 10.sp, color = appColors.subText)
        Text(
            value, fontSize = 12.sp, color = appColors.darkText,
            maxLines = 3, overflow = TextOverflow.Ellipsis
        )
    }
}

fun openWithSystem(context: Context, entry: FileEntry) {
    try {
        val uri = entry.contentUri?.let { android.net.Uri.parse(it) } ?: FileProvider.getUriForFile(
            context, "${context.packageName}.fileprovider", java.io.File(entry.path)
        )
        val ext = entry.name.substringAfterLast('.', "").lowercase()
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    } catch (e: Exception) {
        Toast.makeText(context, context.getString(R.string.open_failed), Toast.LENGTH_SHORT).show()
    }
}

fun shareFile(context: Context, entry: FileEntry) {
    try {
        val uri = entry.contentUri?.let { android.net.Uri.parse(it) } ?: FileProvider.getUriForFile(
            context, "${context.packageName}.fileprovider", java.io.File(entry.path)
        )
        val ext = entry.name.substringAfterLast('.', "").lowercase()
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = android.content.ClipData.newUri(context.contentResolver, entry.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(
            Intent.createChooser(intent, entry.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    } catch (e: Exception) {
        Toast.makeText(context, context.getString(R.string.open_failed), Toast.LENGTH_SHORT).show()
    }
}

fun shareFiles(context: Context, entries: List<FileEntry>) {
    val files = entries.filter { !it.isDirectory }
    if (files.isEmpty()) {
        Toast.makeText(context, context.getString(R.string.share_none), Toast.LENGTH_SHORT).show()
        return
    }
    if (files.size == 1) return shareFile(context, files[0])
    try {
        val uris = ArrayList<android.net.Uri>(files.map { e ->
            e.contentUri?.let { android.net.Uri.parse(it) } ?: FileProvider.getUriForFile(
                context, "${context.packageName}.fileprovider", java.io.File(e.path)
            )
        })
        val mimes = files.map { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it.name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream" }
        val major = mimes.map { it.substringBefore('/') }.distinct()
        val shareType = if (major.size == 1) major[0] + "/*" else "*/*"
        val clip = android.content.ClipData(
            android.content.ClipDescription("shared_files", arrayOf(shareType)),
            android.content.ClipData.Item(uris.first())
        ).apply {
            for (i in 1 until uris.size) addItem(android.content.ClipData.Item(uris[i]))
        }
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = shareType
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            clipData = clip
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: Exception) {
        Toast.makeText(context, context.getString(R.string.open_failed), Toast.LENGTH_SHORT).show()
    }
}

@Composable
private fun SelectionMenuDialog(
    entry: FileEntry,
    selectedHere: Boolean,
    onToggleHere: () -> Unit,
    onSelectAll: () -> Unit,
    onInvert: () -> Unit,
    onSelectRange: () -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        visible = true,
        onDismissRequest = onDismiss,
        title = { Text(entry.name, maxLines = 2) },
        content = {
            item { MenuButton(stringResource(R.string.select_range), Icons.Default.UnfoldMore) { onSelectRange() } }
            item { MenuButton(stringResource(R.string.select_all), Icons.Default.SelectAll) { onSelectAll() } }
            item { MenuButton(stringResource(R.string.select_invert), Icons.Default.SwapVert) { onInvert() } }
            item {
                MenuButton(
                    stringResource(if (selectedHere) R.string.select_deselect_this else R.string.select_pick_this),
                    if (selectedHere) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank
                ) { onToggleHere() }
            }
            item { MenuButton(stringResource(R.string.select_clear), Icons.Default.Close) { onClear() } }
        }
    )
}
