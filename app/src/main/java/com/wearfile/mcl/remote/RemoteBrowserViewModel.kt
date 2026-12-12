package com.wearfile.mcl.remote

import android.app.Application
import android.os.Environment
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.wearfile.mcl.R
import com.wearfile.mcl.filemgr.ClipboardOp
import com.wearfile.mcl.filemgr.ClipboardStore
import com.wearfile.mcl.filemgr.FileEntry
import com.wearfile.mcl.filemgr.SortMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

object RemoteClipboard {
    data class Clip(val op: ClipboardOp, val hostId: String, val files: List<RemoteFile>)
    private val _state = MutableStateFlow<Clip?>(null)
    val state = _state.asStateFlow()
    fun set(c: Clip?) { _state.value = c }
}

data class RemoteState(
    val hostTitle: String = "",
    val path: String = "",
    val connecting: Boolean = true,
    val loading: Boolean = false,
    val error: String? = null,
    val hostKeyChanged: Boolean = false,
    val entries: List<RemoteFile> = emptyList(),
    val busyResId: Int? = null,
    val progress: Float = -1f,
    val sort: SortMode = SortMode.NAME
)

sealed interface RemoteEvent {
    data class Toast(val resId: Int, val arg: String? = null) : RemoteEvent
    data class OpenCached(val local: FileEntry) : RemoteEvent
    data class EditText(val localPath: String, val name: String) : RemoteEvent
}

class RemoteBrowserViewModel(app: Application, handle: SavedStateHandle) : AndroidViewModel(app) {
    private val hostId: String = handle.get<String>("host").orEmpty()
    private val argPath: String = handle.get<String>("path").orEmpty()

    private val _state = MutableStateFlow(RemoteState(path = argPath))
    val state = _state.asStateFlow()
    private val _events = MutableSharedFlow<RemoteEvent>(extraBufferCapacity = 8)
    val events = _events.asSharedFlow()

    init { connectAndLoad() }

    private fun ctx() = getApplication<Application>()
    private fun toast(res: Int, arg: String? = null) { _events.tryEmit(RemoteEvent.Toast(res, arg)) }

    private fun session(): RemoteSession? = RemoteSessions.active?.takeIf { it.host.id == hostId && it.sftp.isConnected }

    fun connectAndLoad() {
        viewModelScope.launch {
            _state.update { it.copy(connecting = true, error = null, hostKeyChanged = false) }
            val result = withContext(Dispatchers.IO) {
                session()?.let { Result.success(it) } ?: run {
                    val host = HostStore.get(ctx(), hostId) ?: return@run Result.failure(IllegalStateException("Host not found"))
                    RemoteSessions.open(ctx(), host)
                }
            }
            result.onSuccess { s ->
                _state.update {
                    it.copy(hostTitle = s.host.title, path = argPath.ifBlank { s.home }, connecting = false)
                }
                load()
            }.onFailure { e ->
                _state.update {
                    it.copy(
                        connecting = false, error = e.message ?: e.javaClass.simpleName,
                        hostKeyChanged = e is HostKeyMismatchException || e.cause is HostKeyMismatchException
                    )
                }
            }
        }
    }

    fun refresh() = load()

    private fun load() {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            val path = _state.value.path
            var r = withContext(Dispatchers.IO) { session()?.sftp?.listFiles(path) ?: Result.failure(java.io.IOException("Not connected")) }
            if (r.isFailure) {
                val re = withContext(Dispatchers.IO) { RemoteSessions.reconnect(ctx()) }
                if (re.isSuccess) r = withContext(Dispatchers.IO) { re.getOrThrow().sftp.listFiles(path) }
            }
            r.onSuccess { files ->
                _state.update { it.copy(loading = false, entries = files) }
            }.onFailure { e ->
                _state.update { it.copy(loading = false, entries = emptyList(), error = e.message ?: e.javaClass.simpleName) }
            }
        }
    }

    fun setSort(mode: SortMode) = _state.update { it.copy(sort = mode) }

    fun sorted(entries: List<RemoteFile>, mode: SortMode): List<RemoteFile> = when (mode) {
        SortMode.NAME -> entries.sortedWith(compareByDescending<RemoteFile> { it.isDirectory }.thenBy { it.name.lowercase() })
        SortMode.SIZE -> entries.sortedWith(compareByDescending<RemoteFile> { it.isDirectory }.thenByDescending { it.size })
        SortMode.DATE -> entries.sortedWith(compareByDescending<RemoteFile> { it.isDirectory }.thenByDescending { it.lastModified })
    }

    private fun run(busy: Int, onOk: (() -> Unit)? = null, failRes: Int = R.string.ssh_op_failed, block: (RemoteSftp) -> Result<*>) {
        viewModelScope.launch {
            _state.update { it.copy(busyResId = busy, progress = -1f) }
            val r = withContext(Dispatchers.IO) {
                val s = session()?.sftp ?: return@withContext Result.failure<Any>(java.io.IOException("Not connected"))
                block(s)
            }
            _state.update { it.copy(busyResId = null, progress = -1f) }
            r.onSuccess { onOk?.invoke() }.onFailure { toast(failRes, it.message ?: "") }
            load()
        }
    }

    fun mkdir(name: String) = run(R.string.op_working) { s ->
        runCatching { com.wearfile.mcl.filemgr.FileApi.validateName(name) }.fold(
            onSuccess = { s.mkdir(join(_state.value.path, it)) }, onFailure = { Result.failure<Unit>(it) }
        )
    }

    fun rename(f: RemoteFile, newName: String) = run(R.string.op_working) { it.rename(f.path, newName) }

    fun delete(f: RemoteFile) = run(R.string.op_deleting, onOk = { toast(R.string.op_delete_success) }) {
        it.delete(f.path, f.isDirectory)
    }

    fun copy(files: List<RemoteFile>, move: Boolean) =
        RemoteClipboard.set(RemoteClipboard.Clip(if (move) ClipboardOp.MOVE else ClipboardOp.COPY, hostId, files))

    fun pasteRemote() {
        val clip = RemoteClipboard.state.value ?: return
        if (clip.hostId != hostId) return
        val dest = _state.value.path
        val move = clip.op == ClipboardOp.MOVE
        run(if (move) R.string.op_moving else R.string.op_copying, onOk = {
            if (move) RemoteClipboard.set(null)
            toast(R.string.ssh_pasted)
        }) { s ->
            var failure: Throwable? = null
            clip.files.forEach { f ->
                val r = if (move) s.remoteMove(f.path, dest) else s.remoteCopy(f.path, dest)
                r.exceptionOrNull()?.let { failure = it }
            }
            failure?.let { Result.failure<Unit>(it) } ?: Result.success(Unit)
        }
    }

    fun download(f: RemoteFile) {
        RemoteDownloads.enqueue(ctx(), hostId, f)
    }

    fun uploadLocalClipboard() {
        val clip = ClipboardStore.state.value ?: return
        val dest = _state.value.path
        viewModelScope.launch {
            _state.update { it.copy(busyResId = R.string.ssh_uploading, progress = -1f) }
            var failed = 0
            var last = ""
            withContext(Dispatchers.IO) {
                val s = session()?.sftp
                clip.entries.forEach { e ->
                    val file = File(e.path)
                    val r = when {
                        s == null -> Result.failure(java.io.IOException("Not connected"))
                        file.isDirectory -> s.uploadDirectory(file, dest)
                        else -> s.uploadFile(file, dest) { done, total ->
                            if (total > 0) _state.update { it.copy(progress = (done.toFloat() / total).coerceIn(0f, 1f)) }
                        }
                    }
                    r.onSuccess { last = it }.onFailure { failed++ }
                }
            }
            _state.update { it.copy(busyResId = null, progress = -1f) }
            if (failed == 0) toast(R.string.ssh_uploaded, last) else toast(R.string.ssh_upload_failed)
            load()
        }
    }

    fun openFile(f: RemoteFile, kind: OpenKind) {
        if (kind == OpenKind.NONE) { toast(R.string.ssh_open_failed); return }
        viewModelScope.launch {
            _state.update { it.copy(busyResId = R.string.ssh_downloading, progress = -1f) }
            val dir = File(RemoteEdits.cacheDir(ctx()), UUID.randomUUID().toString())
            val r = withContext(Dispatchers.IO) {
                val s = session()?.sftp ?: return@withContext Result.failure<File>(java.io.IOException("Not connected"))
                val safeName = runCatching { com.wearfile.mcl.filemgr.FileApi.validateName(f.name) }
                    .getOrElse { return@withContext Result.failure(it) }
                val local = File(dir, safeName)
                s.downloadTo(f.path, local, if (kind == OpenKind.TEXT) 2L * 1024 * 1024 else 300L * 1024 * 1024)
            }
            _state.update { it.copy(busyResId = null, progress = -1f) }
            r.onSuccess { local ->
                if (kind == OpenKind.TEXT) {
                    RemoteEdits.register(local.absolutePath, f.path)
                    _events.tryEmit(RemoteEvent.EditText(local.absolutePath, f.name))
                } else {
                    _events.tryEmit(
                        RemoteEvent.OpenCached(
                            FileEntry(f.name, local.absolutePath, false, local.length(), f.lastModified, readable = true, writable = false)
                        )
                    )
                }
            }.onFailure { toast(R.string.ssh_op_failed, it.message ?: "") }
        }
    }

    enum class OpenKind { TEXT, OTHER, NONE }

    private fun join(dir: String, name: String) = if (dir.endsWith("/")) dir + name else "$dir/$name"
}
