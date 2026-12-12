package com.wearfile.mcl.filemgr.viewmodel

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.wearfile.mcl.R
import com.wearfile.mcl.filemgr.ArchiveApi
import com.wearfile.mcl.filemgr.ArchiveException
import com.wearfile.mcl.filemgr.Clipboard
import com.wearfile.mcl.filemgr.ClipboardOp
import com.wearfile.mcl.filemgr.ClipboardStore
import com.wearfile.mcl.filemgr.DirectoryCache
import com.wearfile.mcl.filemgr.DirectoryListing
import com.wearfile.mcl.filemgr.FileApi
import com.wearfile.mcl.filemgr.FileEntry
import com.wearfile.mcl.filemgr.SortMode
import com.wearfile.mcl.filemgr.StorageAccess
import com.wearfile.mcl.filemgr.search.SearchIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class Message(val resId: Int, val arg: String? = null)

data class BrowserState(
    val permissionGranted: Boolean = true,
    val currentPath: String = "",
    val isRoot: Boolean = false,
    val entries: List<FileEntry> = emptyList(),
    val loading: Boolean = false,
    val error: Boolean = false,
    val busyResId: Int? = null,
    val clipboard: Clipboard? = null,
    val sortMode: SortMode = SortMode.NAME,
    val showHidden: Boolean = false,
    val selectionMode: Boolean = false,
    val selected: Set<String> = emptySet()
)

class FileBrowserViewModel(app: Application, handle: SavedStateHandle) : AndroidViewModel(app) {

    private val prefs: SharedPreferences =
        app.getSharedPreferences("wearfile_prefs", Context.MODE_PRIVATE)

    private val rootPath = StorageAccess.root(app).absolutePath
    private val dirPath: String = handle.get<String>("path")?.takeIf { it.isNotBlank() } ?: rootPath

    private var loadJob: Job? = null

    private val _state = MutableStateFlow(
        run {
            val initSort = readSort()
            val initHidden = prefs.getBoolean(KEY_HIDDEN, false)
            val hasAccess = StorageAccess.hasAccess(app)
            val cached = if (hasAccess) DirectoryCache.peek(dirPath, initSort, initHidden) else null
            BrowserState(
                permissionGranted = hasAccess,
                currentPath = dirPath,
                isRoot = dirPath == rootPath,
                entries = cached?.entries ?: emptyList(),
                loading = hasAccess && cached == null,
                sortMode = initSort,
                showHidden = initHidden,
                clipboard = ClipboardStore.state.value
            )
        }
    )
    val state = _state.asStateFlow()

    private val _messages = MutableSharedFlow<Message>(extraBufferCapacity = 8)
    val messages = _messages.asSharedFlow()

    init {
        viewModelScope.launch {
            ClipboardStore.state.collect { clip -> _state.update { it.copy(clipboard = clip) } }
        }
    }

    private fun readSort(): SortMode =
        prefs.getString(KEY_SORT, null)?.let { mode -> SortMode.entries.firstOrNull { it.name == mode } }
            ?: SortMode.NAME

    fun onResume() {
        if (!StorageAccess.hasAccess(getApplication())) {
            loadJob?.cancel()
            _state.update { it.copy(permissionGranted = false, loading = false) }
            return
        }
        val nextSort = readSort()
        val nextHidden = prefs.getBoolean(KEY_HIDDEN, false)
        val cached = DirectoryCache.peek(dirPath, nextSort, nextHidden)
        _state.update {
            it.copy(
                permissionGranted = true,
                sortMode = nextSort,
                showHidden = nextHidden,
                entries = if (it.entries.isEmpty() && cached != null) cached.entries else it.entries
            )
        }
        load(force = false)
    }

    private fun load(force: Boolean = true) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            val sortMode = _state.value.sortMode
            val showHidden = _state.value.showHidden
            val cached = if (!force) DirectoryCache.peek(dirPath, sortMode, showHidden) else null
            if (cached != null) {
                val now = System.currentTimeMillis()
                val dirMod = withContext(Dispatchers.IO) { File(dirPath).lastModified() }
                if (dirMod == cached.dirLastModified && now - cached.cachedAtMs < 2500L) {
                    _state.update { s ->
                        s.copy(entries = cached.entries, loading = false, error = false)
                    }
                    return@launch
                }
            }
            _state.update { it.copy(loading = true, error = false) }
            val result = withContext(Dispatchers.IO) {
                val scanContext = currentCoroutineContext()
                try {
                    val dir = File(dirPath)
                    val dirMod = dir.lastModified()
                    val entries = FileApi.listDirectory(getApplication(), dir, sortMode, showHidden) {
                        scanContext.ensureActive()
                    }
                    DirectoryCache.put(dirPath, entries, sortMode, showHidden, dirMod)
                    val keys = entries.mapTo(HashSet()) { it.key }
                    Result.success(entries to keys)
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { Result.failure(e) }
            }
            result.onSuccess { (entries, keys) ->
                _state.update { s ->
                    val kept = s.selected.filterTo(HashSet()) { it in keys }
                    s.copy(
                        entries = entries,
                        loading = false,
                        error = false,
                        selected = kept,
                        selectionMode = s.selectionMode && kept.isNotEmpty()
                    )
                }
            }.onFailure {
                _state.update { s -> s.copy(loading = false, error = s.entries.isEmpty()) }
                _messages.tryEmit(Message(R.string.browser_read_failed))
            }
        }
    }

    fun refresh() {
        DirectoryCache.invalidate(dirPath)
        load(force = true)
    }

    fun setSortMode(mode: SortMode) {
        if (_state.value.sortMode == mode) return
        prefs.edit().putString(KEY_SORT, mode.name).apply()
        val current = _state.value.entries
        val wasLoading = _state.value.loading
        _state.update { it.copy(sortMode = mode) }
        if (current.isEmpty() || wasLoading) {
            load(force = wasLoading)
            return
        }
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            val sorted = withContext(Dispatchers.Default) {
                val ctx = currentCoroutineContext()
                DirectoryListing.sort(current, mode) { ctx.ensureActive() }
            }
            _state.update { it.copy(entries = sorted, loading = false) }
        }
    }

    fun toggleShowHidden() {
        val next = !_state.value.showHidden
        prefs.edit().putBoolean(KEY_HIDDEN, next).apply()
        _state.update { it.copy(showHidden = next) }
        load()
    }

    private fun ioAction(errorRes: Int, block: () -> Unit) {
        if (_state.value.busyResId != null) return
        viewModelScope.launch {
            val ok = withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                try {
                    runCatching(block).isSuccess
                } finally {
                    SearchIndex.invalidate()
                    DirectoryCache.invalidateAll()
                }
            }
            if (!ok) _messages.tryEmit(Message(errorRes))
            refresh()
        }
    }

    fun createFolder(name: String) {
        val dir = File(dirPath)
        ioAction(R.string.op_new_folder_failed) { FileApi.createFolder(dir, name) }
    }

    fun createFile(name: String) {
        val dir = File(dirPath)
        ioAction(R.string.op_new_file_failed) { FileApi.createFile(dir, name) }
    }

    fun rename(entry: FileEntry, newName: String) {
        ioAction(R.string.op_rename_failed) { FileApi.rename(File(entry.path), newName) }
    }

    fun delete(entries: List<FileEntry>) {
        if (entries.isEmpty() || _state.value.busyResId != null) return
        viewModelScope.launch {
            _state.update { it.copy(busyResId = R.string.op_deleting) }
            val failed = try {
                withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                    try {
                        entries.count { !FileApi.deleteRecursively(File(it.path)) }
                    } finally {
                        SearchIndex.invalidate()
                        DirectoryCache.invalidateAll()
                    }
                }
            } finally {
                _state.update { it.copy(busyResId = null) }
            }
            _messages.tryEmit(
                if (failed == 0) Message(R.string.op_delete_success)
                else Message(R.string.op_delete_failed)
            )
            refresh()
        }
    }

    fun extract(entry: FileEntry) {
        if (_state.value.busyResId != null) return
        viewModelScope.launch {
            _state.update { it.copy(busyResId = R.string.op_extracting) }
            val result = try {
                withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                    try {
                        runCatching { ArchiveApi.extract(File(entry.path)) }
                    } finally {
                        SearchIndex.invalidate()
                        DirectoryCache.invalidateAll()
                    }
                }
            } finally {
                _state.update { it.copy(busyResId = null) }
            }
            result.onSuccess { _messages.tryEmit(Message(R.string.op_extract_done, it.name)) }
                .onFailure { _messages.tryEmit(Message(archiveErrorRes(it, R.string.op_extract_failed))) }
            refresh()
        }
    }

    fun compress(entries: List<FileEntry>) {
        if (entries.isEmpty() || _state.value.busyResId != null) return
        viewModelScope.launch {
            _state.update { it.copy(busyResId = R.string.op_compressing) }
            val dest = File(dirPath)
            val result = try {
                withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                    try {
                        runCatching { ArchiveApi.zip(entries.map { File(it.path) }, dest) }
                    } finally {
                        SearchIndex.invalidate()
                        DirectoryCache.invalidateAll()
                    }
                }
            } finally {
                _state.update { it.copy(busyResId = null) }
            }
            result.onSuccess { _messages.tryEmit(Message(R.string.op_compress_done, it.name)) }
                .onFailure { _messages.tryEmit(Message(archiveErrorRes(it, R.string.op_compress_failed))) }
            refresh()
        }
    }

    private fun archiveErrorRes(e: Throwable, fallback: Int): Int =
        if (e is ArchiveException) when (e.reason) {
            ArchiveException.Reason.ENCRYPTED -> R.string.op_archive_encrypted
            ArchiveException.Reason.NO_SPACE -> R.string.op_archive_no_space
            ArchiveException.Reason.UNSUPPORTED -> R.string.op_archive_unsupported
            ArchiveException.Reason.TOO_MANY_ENTRIES -> R.string.op_archive_too_many
            ArchiveException.Reason.CORRUPT -> R.string.op_archive_corrupt
        } else fallback

    fun enterSelection(entry: FileEntry) {
        _state.update { it.copy(selectionMode = true, selected = setOf(entry.key)) }
    }

    fun toggleSelection(entry: FileEntry) {
        _state.update { state ->
            val next = state.selected.toMutableSet()
            if (!next.add(entry.key)) next.remove(entry.key)
            if (next.isEmpty()) state.copy(selectionMode = false, selected = emptySet())
            else state.copy(selectionMode = true, selected = next)
        }
    }

    fun selectAll() {
        _state.update { it.copy(selected = it.entries.map { e -> e.key }.toSet(), selectionMode = true) }
    }

    private fun displayOrder(): List<FileEntry> {
        val all = _state.value.entries
        return all.filter { it.isDirectory } + all.filter { !it.isDirectory }
    }

    fun invertSelection() {
        _state.update { st ->
            val all = st.entries.map { it.key }
            val next = all.filterTo(HashSet()) { it !in st.selected }
            if (next.isEmpty()) st.copy(selectionMode = false, selected = emptySet())
            else st.copy(selectionMode = true, selected = next)
        }
    }

    fun selectRange(target: FileEntry) {
        val order = displayOrder()
        val keys = order.map { it.key }
        val to = keys.indexOf(target.key)
        if (to < 0) return
        _state.update { st ->
            val picked = keys.indices.filter { keys[it] in st.selected }
            if (picked.isEmpty()) return@update st
            val range = if (to >= picked.first()) picked.first()..to else to..picked.last()
            st.copy(selectionMode = true, selected = st.selected + range.map { keys[it] })
        }
    }

    fun clearSelection() {
        _state.update { it.copy(selectionMode = false, selected = emptySet()) }
    }

    fun selectedEntries(): List<FileEntry> {
        val sel = _state.value.selected
        return _state.value.entries.filter { it.key in sel }
    }

    fun setClipboard(op: ClipboardOp, entries: List<FileEntry>) {
        ClipboardStore.set(Clipboard(op, entries))
    }

    fun clearClipboard() = ClipboardStore.set(null)

    fun paste() {
        if (_state.value.busyResId != null) return
        val clip = _state.value.clipboard ?: run {
            _messages.tryEmit(Message(R.string.op_clipboard_empty)); return
        }
        if (clip.entries.isEmpty()) return
        viewModelScope.launch {
            _state.update {
                it.copy(
                    busyResId = if (clip.op == ClipboardOp.COPY) R.string.op_copying
                    else R.string.op_moving
                )
            }
            val dest = File(dirPath)
            val failedCount = try {
                withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                    try {
                        clip.entries.count { e ->
                            runCatching {
                                when (clip.op) {
                                    ClipboardOp.COPY -> FileApi.copyRecursively(File(e.path), dest)
                                    ClipboardOp.MOVE -> FileApi.move(File(e.path), dest)
                                }
                            }.isFailure
                        }
                    } finally {
                        if (clip.op == ClipboardOp.MOVE) ClipboardStore.set(null)
                        SearchIndex.invalidate()
                        DirectoryCache.invalidateAll()
                    }
                }
            } finally {
                _state.update { it.copy(busyResId = null) }
            }
            val msgRes = when {
                failedCount == 0 -> R.string.common_done
                clip.op == ClipboardOp.COPY -> R.string.op_copy_failed
                else -> R.string.op_move_failed
            }
            _messages.tryEmit(Message(msgRes))
            refresh()
        }
    }

    companion object {
        private const val KEY_SORT = "sort_mode"
        private const val KEY_HIDDEN = "show_hidden"
    }
}
