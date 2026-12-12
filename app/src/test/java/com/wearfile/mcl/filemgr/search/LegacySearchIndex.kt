package com.wearfile.mcl.filemgr.search

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

internal object LegacySearchIndex {
    private const val WORKERS = 4
    var entryLimit = 600_000
    private val MAX_ENTRIES get() = entryLimit
    private const val MAX_DEPTH = 32
    private const val MAX_NAME = 255

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _snapshot = MutableStateFlow(IndexSnapshot.EMPTY)
    val snapshot: StateFlow<IndexSnapshot> = _snapshot.asStateFlow()

    private val _status = MutableStateFlow(IndexStatus())
    val status: StateFlow<IndexStatus> = _status.asStateFlow()

    private var job: Job? = null
    private var builtRoot: String? = null
    @Volatile private var stale = true

    fun invalidate() { stale = true }

    suspend fun awaitIdle() { job?.join() }

    @Synchronized
    fun ensure(root: File) {
        if (job?.isActive == true) return
        if (!stale && builtRoot == root.absolutePath) return
        stale = false
        builtRoot = root.absolutePath
        job = scope.launch { build(root) }
    }

    private class DirTask(val id: Int, val dir: File, val hidden: Boolean, val depth: Int)

    private class Builder(rootPath: String) {
        val lock = Any()
        var chars = CharArray(1 shl 18)
        var charLen = 0
        var starts = IntArray(1 shl 14)
        var parents = IntArray(1 shl 14)
        var flags = ByteArray(1 shl 14)
        var count = 0
        val dirPaths = ArrayList<String>().apply { add(rootPath) }
        var truncated = false

        fun addDir(path: String): Int { dirPaths.add(path); return dirPaths.size - 1 }

        fun add(parent: Int, name: String, flag: Int) {
            if (count >= MAX_ENTRIES) { truncated = true; return }
            val len = minOf(name.length, MAX_NAME)
            if (count + 2 > starts.size) {
                val cap = starts.size * 2
                starts = starts.copyOf(cap); parents = parents.copyOf(cap); flags = flags.copyOf(cap)
            }
            if (charLen + len > chars.size) chars = chars.copyOf(maxOf(chars.size * 2, charLen + len))
            name.toCharArray(chars, charLen, 0, len)
            starts[count] = charLen
            parents[count] = parent
            flags[count] = flag.toByte()
            charLen += len
            count++
        }

        fun snapshot(): IndexSnapshot = synchronized(lock) {
            val st = starts.copyOf(count + 1)
            st[count] = charLen
            IndexSnapshot(
                chars.copyOf(charLen), st, parents.copyOf(count), flags.copyOf(count),
                count, dirPaths.toTypedArray(), truncated
            )
        }
    }

    private suspend fun build(root: File) {
        val builder = Builder(root.absolutePath)
        val firstBuild = _snapshot.value.count == 0
        _status.value = IndexStatus(building = true)

        val queue = Channel<DirTask>(Channel.UNLIMITED)
        val pending = AtomicInteger(1)
        queue.trySend(DirTask(0, root, hidden = false, depth = 0))

        val workers = List(WORKERS) {
            scope.launch {
                for (task in queue) {
                    try {
                        if (isActive) walk(task, builder, queue, pending)
                    } finally {
                        if (pending.decrementAndGet() == 0) queue.close()
                    }
                }
            }
        }
        val ticker = scope.launch {
            while (isActive) {
                delay(600)
                val n = synchronized(builder.lock) { builder.count }
                _status.value = IndexStatus(building = true, count = n)
                if (firstBuild) _snapshot.value = builder.snapshot()
            }
        }
        workers.joinAll()
        ticker.cancel()
        val done = builder.snapshot()
        _snapshot.value = done
        _status.value = IndexStatus(building = false, count = done.count, truncated = done.truncated)
    }

    private fun walk(task: DirTask, b: Builder, queue: Channel<DirTask>, pending: AtomicInteger) {
        val children = task.dir.listFiles() ?: return
        val n = children.size
        val isDir = BooleanArray(n) { children[it].isDirectory }
        val hidden = BooleanArray(n) { task.hidden || children[it].name.startsWith(".") }
        val descend = BooleanArray(n) { isDir[it] && task.depth < MAX_DEPTH && !isSymlink(children[it]) }

        val subdirs = ArrayList<DirTask>()
        synchronized(b.lock) {
            for (k in 0 until n) {
                val f = children[k]
                var flag = if (isDir[k]) IndexSnapshot.FLAG_DIR else 0
                if (hidden[k]) flag = flag or IndexSnapshot.FLAG_HIDDEN
                b.add(task.id, f.name, flag)
                if (descend[k]) subdirs += DirTask(b.addDir(f.absolutePath), f, hidden[k], task.depth + 1)
            }
        }
        for (t in subdirs) {
            pending.incrementAndGet()
            queue.trySend(t)
        }
    }

    private fun isSymlink(f: File): Boolean = runCatching {
        java.nio.file.Files.isSymbolicLink(f.toPath())
    }.getOrDefault(false)
}
