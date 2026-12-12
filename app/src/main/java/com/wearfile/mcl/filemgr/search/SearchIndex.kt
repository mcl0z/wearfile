package com.wearfile.mcl.filemgr.search

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

class IndexSnapshot(
    val chars: CharArray,
    val starts: IntArray,
    val parents: IntArray,
    val flags: ByteArray,
    val count: Int,
    val dirPaths: Array<String>,
    val truncated: Boolean
) {
    fun isDir(i: Int) = flags[i].toInt() and FLAG_DIR != 0
    fun isHidden(i: Int) = flags[i].toInt() and FLAG_HIDDEN != 0
    fun nameLength(i: Int) = starts[i + 1] - starts[i]
    fun name(i: Int) = String(chars, starts[i], starts[i + 1] - starts[i])
    fun parentPath(i: Int) = dirPaths[parents[i]]
    fun path(i: Int) = parentPath(i).trimEnd('/') + "/" + name(i)

    companion object {
        const val FLAG_DIR = 1
        const val FLAG_HIDDEN = 2
        val EMPTY = IndexSnapshot(CharArray(0), intArrayOf(0), IntArray(0), ByteArray(0), 0, arrayOf(""), false)
    }
}

data class IndexStatus(val building: Boolean = false, val count: Int = 0, val truncated: Boolean = false)

object SearchIndex {
    private const val WORKERS = 4
    private const val MAX_ENTRIES = 600_000
    private const val MAX_DEPTH = 32

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _snapshot = MutableStateFlow(IndexSnapshot.EMPTY)
    val snapshot: StateFlow<IndexSnapshot> = _snapshot.asStateFlow()

    private val _status = MutableStateFlow(IndexStatus())
    val status: StateFlow<IndexStatus> = _status.asStateFlow()

    private var job: Job? = null
    private var requestedRoot: String? = null
    private var builtRoot: String? = null
    private var revision = 0L
    private var builtRevision = -1L

    @Synchronized fun invalidate() { revision++ }

    @Synchronized
    fun ensure(root: File) {
        val path = root.absolutePath
        if (job?.isActive == true && requestedRoot == path) return
        if (job?.isActive != true && builtRoot == path && builtRevision == revision) return
        if (requestedRoot != path) {
            job?.cancel()
            _snapshot.value = IndexSnapshot.EMPTY
        }
        requestedRoot = path
        job = scope.launch { build(root) }
    }

    private suspend fun build(root: File) {
        val owner = kotlinx.coroutines.currentCoroutineContext()[Job]
        try {
            while (true) {
                val version = synchronized(this) {
                    if (job !== owner) return
                    _status.value = IndexStatus(building = true)
                    revision
                }
                val first = _snapshot.value.count == 0
                val done = IndexScanner(MAX_ENTRIES, MAX_DEPTH, WORKERS).scan(root,
                    onProgress = { count -> synchronized(this) {
                        if (job === owner) _status.value = IndexStatus(building = true, count = count)
                    } },
                    onPartial = if (first) { partial -> synchronized(this) {
                        if (job === owner) _snapshot.value = partial
                    } } else null)
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                val again = synchronized(this) {
                    if (job !== owner) return
                    _snapshot.value = done
                    builtRoot = root.absolutePath
                    builtRevision = version
                    if (version == revision) {
                        _status.value = IndexStatus(false, done.count, done.truncated)
                        job = null
                        false
                    } else true
                }
                if (!again) return
            }
        } finally {
            synchronized(this) {
                if (job === owner) {
                    job = null
                    _status.value = _status.value.copy(building = false)
                }
            }
        }
    }
}
