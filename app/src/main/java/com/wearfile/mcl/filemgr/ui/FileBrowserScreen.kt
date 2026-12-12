package com.wearfile.mcl.filemgr.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.wear.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.ScalingLazyListState
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.ListSubHeader
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.FilledTonalIconButton
import androidx.wear.compose.material3.IconButtonDefaults
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import com.wearfile.mcl.R
import com.wearfile.mcl.filemgr.BookmarkStore
import com.wearfile.mcl.filemgr.FileEntry
import com.wearfile.mcl.filemgr.Thumbnails
import com.wearfile.mcl.filemgr.FileApi
import com.wearfile.mcl.filemgr.formatFileSize
import com.wearfile.mcl.filemgr.isImageFile
import com.wearfile.mcl.filemgr.isTextFile
import com.wearfile.mcl.filemgr.viewmodel.BrowserState
import com.wearfile.mcl.filemgr.viewmodel.FileBrowserViewModel
import com.wearfile.mcl.ui.motion.DelayedFade
import com.wearfile.mcl.ui.wear.FileLoadingSkeleton
import com.wearfile.mcl.ui.wear.InlineRefreshIndicator
import com.wearfile.mcl.ui.wear.ScrollHaptics
import com.wearfile.mcl.ui.motion.FadingOverlay
import com.wearfile.mcl.ui.motion.appear
import com.wearfile.mcl.ui.theme.LocalAppColors
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

sealed interface BrowserDialog {
    data class Actions(val entry: FileEntry) : BrowserDialog
    data class Rename(val entry: FileEntry) : BrowserDialog
    data class Delete(val entry: FileEntry) : BrowserDialog
    data class Details(val entry: FileEntry) : BrowserDialog
    data object NewFolder : BrowserDialog
    data object NewFile : BrowserDialog
    data object SortPicker : BrowserDialog
    data object MainMenu : BrowserDialog
    data object Bookmarks : BrowserDialog
    data object BatchDelete : BrowserDialog
    data class SelectionMenu(val entry: FileEntry) : BrowserDialog
    data class ExtractConfirm(val entry: FileEntry) : BrowserDialog
}

@Composable
fun FileBrowserScreen(
    onOpenFolder: (String) -> Unit,
    onNavigateUp: () -> Unit,
    onOpenSearch: (String) -> Unit,
    onOpenText: (path: String, name: String) -> Unit,
    onOpenImage: (path: String, name: String) -> Unit,
    onOpenMedia: (path: String, name: String, audioOnly: Boolean) -> Unit,
    onSendViaLocalSend: (List<File>) -> Unit = {},
    onSendViaMta: (List<File>) -> Unit = {},
    viewModel: FileBrowserViewModel = viewModel()
) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsState()
    val listState = rememberScalingLazyListState(initialCenterItemIndex = 0)
    ScrollHaptics(listState)

    var dialog by remember { mutableStateOf<BrowserDialog?>(null) }
    var bookmarks by remember { mutableStateOf(BookmarkStore.load(context)) }
    fun saveBookmarks(list: List<String>) {
        bookmarks = list
        BookmarkStore.save(context, list)
    }

    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
        bookmarks = BookmarkStore.load(context)
        viewModel.onResume()
    }

    LaunchedEffect(Unit) {
        viewModel.messages.collect { msg ->
            val text = if (msg.arg != null) context.getString(msg.resId, msg.arg)
            else context.getString(msg.resId)
            Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
        }
    }

    if (!state.permissionGranted) {
        com.wearfile.mcl.ui.wear.PermissionScreen(onGranted = { viewModel.onResume() })
        return
    }

    BackHandler(enabled = state.busyResId != null) {  }
    BackHandler(enabled = state.busyResId == null && state.selectionMode) { viewModel.clearSelection() }

    val openEntry = rememberEntryOpener(
        onOpenFolder, onOpenText, onOpenImage, onOpenMedia,
        onOpenArchive = { dialog = BrowserDialog.ExtractConfirm(it) }
    )

    AppScaffold {
        ScreenScaffold(
            scrollState = listState,
            edgeButton = {
                EdgeButton(onClick = {
                    when {
                        state.selectionMode -> viewModel.clearSelection()
                        else -> onNavigateUp()
                    }
                }) {
                    Icon(
                        when {
                            state.selectionMode -> Icons.Default.Close
                            state.isRoot -> Icons.Default.Home
                            else -> Icons.Default.ArrowUpward
                        },
                        null, Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        when {
                            state.selectionMode -> context.getString(R.string.edge_exit_select)
                            state.isRoot -> context.getString(R.string.edge_home)
                            else -> context.getString(R.string.edge_up)
                        },
                        maxLines = 1
                    )
                }
            }
        ) { contentPadding ->
            FileListContent(
                state = state,
                listState = listState,
                contentPadding = contentPadding,
                onEntryTap = { entry ->
                    if (state.selectionMode) viewModel.toggleSelection(entry) else openEntry(entry)
                },
                onEntryLongPress = { entry ->
                    if (state.selectionMode) dialog = BrowserDialog.SelectionMenu(entry) else dialog = BrowserDialog.Actions(entry)
                },
                onSortClick = { dialog = BrowserDialog.SortPicker },
                onSearchClick = { onOpenSearch(state.currentPath) },
                onMenuClick = { dialog = BrowserDialog.MainMenu },
                onPaste = { viewModel.paste() },
                onClearClipboard = { viewModel.clearClipboard() }
            )
        }
    }

    FadingOverlay(visible = state.busyResId != null) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.6f)),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator()
                Spacer(Modifier.height(8.dp))
                Text(
                    state.busyResId?.let { stringResource(it) }.orEmpty(),
                    color = Color.White,
                    fontSize = 12.sp
                )
            }
        }
    }

    BrowserDialogs(
        dialog = dialog,
        state = state,
        onDismiss = { dialog = null },
        show = { dialog = it },
        onSort = { viewModel.setSortMode(it); dialog = null },
        onNewFolder = { viewModel.createFolder(it); dialog = null },
        onNewFile = { viewModel.createFile(it); dialog = null },
        onRename = { e, n -> viewModel.rename(e, n); dialog = null },
        onDelete = { viewModel.delete(listOf(it)); dialog = null },
        onCopy = {
            viewModel.setClipboard(com.wearfile.mcl.filemgr.ClipboardOp.COPY, listOf(it)); dialog = null
        },
        onMove = {
            viewModel.setClipboard(com.wearfile.mcl.filemgr.ClipboardOp.MOVE, listOf(it)); dialog = null
        },
        onOpen = { openEntry(it); dialog = null },
        onShare = { shareFile(context, it); dialog = null },
        onSendViaLocalSend = {
            onSendViaLocalSend(listOf(File(it.path)))
            dialog = null
        },
        onSendViaMta = {
            onSendViaMta(listOf(File(it.path)))
            dialog = null
        },
        onOpenAsText = { onOpenText(it.path, it.name); dialog = null },
        onExtract = { viewModel.extract(it); dialog = null },
        onCompress = { viewModel.compress(listOf(it)); dialog = null },
        onToggleHidden = { viewModel.toggleShowHidden() },
        onRefresh = { viewModel.refresh() },
        bookmarks = bookmarks,
        bookmarked = bookmarks.contains(state.currentPath),
        onToggleBookmark = {
            val path = state.currentPath
            if (path.isBlank()) return@BrowserDialogs
            val added = !bookmarks.contains(path)
            val next = if (added) bookmarks + path else bookmarks - path
            saveBookmarks(next)
            Toast.makeText(
                context,
                context.getString(if (added) R.string.bookmarked else R.string.unbookmarked),
                Toast.LENGTH_SHORT
            ).show()
        },
        onOpenBookmark = { path ->
            if (File(path).isDirectory) onOpenFolder(path)
            dialog = null
        },
        onRemoveBookmark = { path -> saveBookmarks(bookmarks - path) },
        onShowBookmarks = { dialog = BrowserDialog.Bookmarks },
        onSelect = { viewModel.enterSelection(it); dialog = null },
        onToggleOne = { viewModel.toggleSelection(it); dialog = null },
        onSelectAll = { viewModel.selectAll(); dialog = null },
        onInvertSelection = { viewModel.invertSelection(); dialog = null },
        onSelectRange = { viewModel.selectRange(it); dialog = null },
        onClearSelection = { viewModel.clearSelection(); dialog = null },
        onCopySelected = {
            viewModel.setClipboard(com.wearfile.mcl.filemgr.ClipboardOp.COPY, viewModel.selectedEntries())
            viewModel.clearSelection()
            dialog = null
        },
        onMoveSelected = {
            viewModel.setClipboard(com.wearfile.mcl.filemgr.ClipboardOp.MOVE, viewModel.selectedEntries())
            viewModel.clearSelection()
            dialog = null
        },
        onDeleteSelected = { dialog = BrowserDialog.BatchDelete },
        onShareSelected = {
            shareFiles(context, viewModel.selectedEntries())
            viewModel.clearSelection()
            dialog = null
        },
        onSendSelectedViaLocalSend = {
            val files = viewModel.selectedEntries().map { File(it.path) }.filter { it.exists() }
            viewModel.clearSelection()
            dialog = null
            if (files.isNotEmpty()) onSendViaLocalSend(files)
        },
        onSendSelectedViaMta = {
            val files = viewModel.selectedEntries().map { File(it.path) }.filter { it.exists() }
            viewModel.clearSelection()
            dialog = null
            if (files.isNotEmpty()) onSendViaMta(files)
        },
        onCompressSelected = {
            viewModel.compress(viewModel.selectedEntries())
            viewModel.clearSelection()
            dialog = null
        },
        onConfirmBatchDelete = {
            viewModel.delete(viewModel.selectedEntries())
            viewModel.clearSelection()
            dialog = null
        }
    )
}

@Composable
private fun FileListContent(
    state: BrowserState,
    listState: ScalingLazyListState,
    contentPadding: PaddingValues,
    onEntryTap: (FileEntry) -> Unit,
    onEntryLongPress: (FileEntry) -> Unit,
    onSortClick: () -> Unit,
    onSearchClick: () -> Unit,
    onMenuClick: () -> Unit,
    onPaste: () -> Unit,
    onClearClipboard: () -> Unit
) {
    val appColors = LocalAppColors.current
    val (dirs, files) = remember(state.entries) {
        val d = ArrayList<FileEntry>()
        val f = ArrayList<FileEntry>()
        for (e in state.entries) {
            if (e.isDirectory) d.add(e) else f.add(e)
        }
        d to f
    }

    ScalingLazyColumn(
        state = listState,
        autoCentering = null,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        contentPadding = contentPadding
    ) {
        item(key = "__header__") {
            HeaderRow(
                title = if (state.isRoot) androidx.compose.ui.res.stringResource(R.string.browser_internal_storage)
                else File(state.currentPath).name,
                onSortClick = onSortClick,
                onSearchClick = onSearchClick,
                onMenuClick = onMenuClick
            )
        }

        state.clipboard?.let { clip ->
            item(key = "__clipboard__") {
                ClipboardBar(
                    names = clip.entries.joinToString { it.name },
                    onPaste = onPaste,
                    onCancel = onClearClipboard
                )
            }
        }

        if (state.loading && state.entries.isEmpty()) {
            item(key = "__loading__") {
                FileLoadingSkeleton(
                    label = stringResource(R.string.common_loading),
                    rowCount = 3
                )
            }
        } else if (state.loading && state.entries.isNotEmpty()) {
            item(key = "__refreshing__") {
                InlineRefreshIndicator(label = stringResource(R.string.common_loading))
            }
        }
        if (state.entries.isEmpty() && !state.loading) {
            item(key = "__empty__") {
                Box(
                    Modifier.fillMaxWidth().padding(24.dp).appear(0),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            Icons.Default.FolderOpen, null,
                            Modifier.size(36.dp),
                            tint = appColors.subText.copy(alpha = 0.45f)
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            if (state.error) stringResource(R.string.browser_read_failed)
                            else stringResource(R.string.browser_empty),
                            color = appColors.subText, fontSize = 12.sp
                        )
                    }
                }
            }
        }

        if (dirs.isNotEmpty()) {
            item(key = "__dir_header__") {
                SectionHeader(Icons.Default.Folder, dirs.size, stringResource(R.string.cd_folders))
            }
            itemsIndexed(items = dirs, key = { _, e -> e.key }) { index, dir ->
                FileRow(
                    dir,
                    index = index,
                    selected = state.selected.contains(dir.key),
                    selectionMode = state.selectionMode,
                    onTap = { onEntryTap(dir) },
                    onLongPress = { onEntryLongPress(dir) }
                )
            }
        }
        if (files.isNotEmpty()) {
            item(key = "__file_header__") {
                SectionHeader(
                    Icons.AutoMirrored.Filled.InsertDriveFile, files.size, stringResource(R.string.cd_files)
                )
            }
            itemsIndexed(items = files, key = { _, e -> e.key }) { index, file ->
                FileRow(
                    file,
                    index = index + dirs.size,
                    selected = state.selected.contains(file.key),
                    selectionMode = state.selectionMode,
                    onTap = { onEntryTap(file) },
                    onLongPress = { onEntryLongPress(file) }
                )
            }
        }
    }
}

@Composable
internal fun HeaderRow(
    title: String,
    onSortClick: () -> Unit,
    onSearchClick: (() -> Unit)?,
    onMenuClick: () -> Unit
) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        ListHeader(contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 0.dp, bottom = 4.dp)) {
            Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ToolbarButton(Icons.AutoMirrored.Filled.Sort, stringResource(R.string.cd_sort), onSortClick)
            if (onSearchClick != null) ToolbarButton(Icons.Default.Search, stringResource(R.string.cd_search), onSearchClick)
            ToolbarButton(Icons.Default.MoreVert, stringResource(R.string.cd_menu), onMenuClick)
        }
    }
}

@Composable
internal fun ToolbarButton(icon: ImageVector, description: String, onClick: () -> Unit) {
    FilledTonalIconButton(onClick = onClick, modifier = Modifier.size(36.dp)) {
        Icon(icon, description, Modifier.size(20.dp))
    }
}

@Composable
private fun ClipboardBar(
    names: String,
    onPaste: () -> Unit,
    onCancel: () -> Unit
) {
    val appColors = LocalAppColors.current
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(appColors.brandBlue.copy(alpha = 0.12f))
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Text(
            names,
            style = MaterialTheme.typography.labelSmall,
            color = appColors.brandBlue,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = onPaste, modifier = Modifier.weight(1f)) {
                Icon(Icons.Default.ContentPaste, null, Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(
                    stringResource(R.string.common_paste),
                    maxLines = 1, fontSize = 12.sp
                )
            }
            Spacer(Modifier.width(6.dp))
            FilledTonalIconButton(
                onClick = onCancel,
                modifier = Modifier.size(IconButtonDefaults.SmallButtonSize)
            ) {
                Icon(Icons.Default.Close, stringResource(R.string.common_close), Modifier.size(18.dp))
            }
        }
    }
}

@Composable
internal fun SectionHeader(icon: ImageVector, count: Int, label: String) {
    ListSubHeader(icon = { Icon(icon, null, Modifier.size(14.dp)) }) {
        Text("$label · $count", maxLines = 1)
    }
}

@Composable
internal fun FileRow(
    entry: FileEntry,
    index: Int,
    selected: Boolean,
    selectionMode: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    thumbnails: Boolean = true
) {
    val scheme = MaterialTheme.colorScheme
    val info = remember(entry.name, entry.isDirectory) { fileTypeInfo(entry) }
    val container by animateColorAsState(
        targetValue = if (selected) scheme.primaryContainer else scheme.surfaceContainer,
        animationSpec = tween(160),
        label = "rowContainer"
    )
    val iconColor = if (entry.isDirectory) scheme.primary else info.color

    FilledTonalButton(
        onClick = onTap,
        onLongClick = onLongPress,
        modifier = Modifier.fillMaxWidth(),
        colors = ButtonDefaults.filledTonalButtonColors(containerColor = container),
        icon = {
            if (selectionMode) {
                Icon(
                    if (selected) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                    if (selected) stringResource(R.string.cd_selected) else null,
                    Modifier.size(20.dp),
                    tint = if (selected) scheme.primary else scheme.onSurfaceVariant
                )
            } else {
                FileIcon(entry, info.icon, iconColor, thumbnails)
            }
        },
        secondaryLabel = {
            val subtitle = remember(entry.isDirectory, entry.size, entry.lastModified) {
                if (entry.isDirectory) formatDateShort(entry.lastModified)
                else formatFileSize(entry.size) + " · " + formatDateShort(entry.lastModified, withTime = false)
            }
            Text(subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        label = { Text(entry.name, maxLines = 2, overflow = TextOverflow.Ellipsis) }
    )
}

data class FileTypeInfo(val icon: ImageVector, val color: Color)

private val TYPE_DIR = FileTypeInfo(Icons.Default.Folder, Color(0xFF00796B))
private val TYPE_IMAGE = FileTypeInfo(Icons.Filled.Image, Color(0xFF5C6BC0))
private val TYPE_VIDEO = FileTypeInfo(Icons.Filled.Movie, Color(0xFFE64A19))
private val TYPE_AUDIO = FileTypeInfo(Icons.Filled.MusicNote, Color(0xFFE64A19))
private val TYPE_PDF = FileTypeInfo(Icons.Filled.PictureAsPdf, Color(0xFFC62828))
private val TYPE_ARCHIVE = FileTypeInfo(Icons.Filled.Archive, Color(0xFF795548))
private val TYPE_PKG = FileTypeInfo(Icons.Filled.Archive, Color(0xFFC62828))
private val TYPE_TEXT = FileTypeInfo(Icons.Filled.Description, Color(0xFF546E7A))
private val TYPE_CONFIG = FileTypeInfo(Icons.Filled.Code, Color(0xFF5C6BC0))
private val TYPE_CODE = FileTypeInfo(Icons.Filled.Terminal, Color(0xFF00796B))
private val TYPE_SHEET = FileTypeInfo(Icons.Filled.TableChart, Color(0xFF43A047))
private val TYPE_WEB = FileTypeInfo(Icons.Filled.Code, Color(0xFFE64A19))
private val TYPE_DEFAULT = FileTypeInfo(Icons.AutoMirrored.Filled.InsertDriveFile, Color(0xFF78909C))

private val FILE_TYPE_BY_EXT: Map<String, FileTypeInfo> = buildMap {
    listOf("jpg", "jpeg", "png", "gif", "bmp", "svg", "webp", "heic").forEach { put(it, TYPE_IMAGE) }
    listOf("mp4", "mkv", "avi", "mov", "webm", "flv", "wmv").forEach { put(it, TYPE_VIDEO) }
    listOf("mp3", "wav", "flac", "aac", "ogg", "wma", "m4a").forEach { put(it, TYPE_AUDIO) }
    put("pdf", TYPE_PDF)
    listOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz").forEach { put(it, TYPE_ARCHIVE) }
    listOf("apk", "exe", "deb", "rpm", "dmg").forEach { put(it, TYPE_PKG) }
    listOf("txt", "md", "log", "cfg", "conf", "ini").forEach { put(it, TYPE_TEXT) }
    listOf("json", "xml", "yaml", "yml", "toml").forEach { put(it, TYPE_CONFIG) }
    listOf("kt", "java", "py", "js", "ts", "rs", "go", "cpp", "c", "h", "swift", "rb", "php", "sh", "sql")
        .forEach { put(it, TYPE_CODE) }
    listOf("csv", "xls", "xlsx", "tsv").forEach { put(it, TYPE_SHEET) }
    listOf("html", "htm", "css", "scss", "less").forEach { put(it, TYPE_WEB) }
}

fun fileTypeInfo(entry: FileEntry): FileTypeInfo {
    if (entry.isDirectory) return TYPE_DIR
    val dot = entry.name.lastIndexOf('.')
    if (dot < 0 || dot == entry.name.lastIndex) return TYPE_DEFAULT
    val ext = entry.name.substring(dot + 1).lowercase(Locale.ROOT)
    return FILE_TYPE_BY_EXT[ext] ?: TYPE_DEFAULT
}

private class CachedDateFormatter(private val pattern: String) {
    private var locale: Locale? = null
    private var fmt: SimpleDateFormat? = null
    fun format(ts: Long): String {
        val cur = Locale.getDefault()
        val f = if (fmt != null && locale == cur) fmt!! else {
            SimpleDateFormat(pattern, cur).also { fmt = it; locale = cur }
        }
        return f.format(Date(ts))
    }
}

private val DATE_FMT_SHORT_TIME = ThreadLocal.withInitial { CachedDateFormatter("MM-dd HH:mm") }
private val DATE_FMT_SHORT_DAY = ThreadLocal.withInitial { CachedDateFormatter("MM-dd") }
private val DATE_FMT_FULL = ThreadLocal.withInitial { CachedDateFormatter("yyyy-MM-dd HH:mm") }

fun formatDateShort(ts: Long, withTime: Boolean = true): String {
    if (ts <= 0) return "—"
    return try {
        (if (withTime) DATE_FMT_SHORT_TIME else DATE_FMT_SHORT_DAY).get()!!.format(ts)
    } catch (_: Exception) { "—" }
}

fun formatDateFull(ts: Long): String {
    if (ts <= 0) return "—"
    return try {
        DATE_FMT_FULL.get()!!.format(ts)
    } catch (_: Exception) { "—" }
}

@Composable
fun FileIcon(entry: FileEntry, icon: ImageVector, tint: Color, allowThumbnail: Boolean = true) {
    if (!allowThumbnail || !Thumbnails.supports(entry)) {
        Icon(icon, null, Modifier.size(20.dp), tint = tint)
        return
    }
    var thumb by remember(entry.key, entry.lastModified, entry.size) { mutableStateOf(Thumbnails.peek(entry)) }
    LaunchedEffect(entry.key, entry.lastModified, entry.size) {
        if (thumb == null) thumb = Thumbnails.load(entry)
    }
    val bmp = thumb
    if (bmp == null) {
        Icon(icon, null, Modifier.size(20.dp), tint = tint)
    } else {
        androidx.compose.foundation.Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = null,
            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            modifier = Modifier.size(28.dp).clip(RoundedCornerShape(8.dp))
        )
    }
}
