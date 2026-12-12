package com.wearfile.mcl.filemgr.search

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

internal class IndexScanner(
    private val maxEntries: Int = 600_000,
    private val maxDepth: Int = 32,
    private val workers: Int = 4,
    private val publishMillis: Long = 1200,
    private val snapshotGrowth: Int = 4096
) {
    private class Task(val id: Int, val dir: File, val hidden: Boolean, val depth: Int)
    private class Builder(root: String, val limit: Int) {
        val lock = Any()
        private var chars = CharArray(4096)
        private var charLen = 0
        private var starts = IntArray(256)
        private var parents = IntArray(256)
        private var flags = ByteArray(256)
        private val paths = arrayListOf(root)
        @Volatile var count = 0
            private set
        var truncated = false
        fun addDirectory(path: String): Int { paths += path; return paths.lastIndex }
        fun add(parent: Int, name: String, flag: Int): Boolean {
            if (count >= limit) { truncated = true; return false }
            if (count + 1 >= starts.size) {
                val capacity = starts.size * 2
                starts = starts.copyOf(capacity); parents = parents.copyOf(capacity); flags = flags.copyOf(capacity)
            }
            if (charLen + name.length > chars.size) chars = chars.copyOf(maxOf(chars.size * 2, charLen + name.length))
            name.toCharArray(chars, charLen)
            starts[count] = charLen; parents[count] = parent; flags[count] = flag.toByte()
            charLen += name.length; count++
            return true
        }
        fun snapshot(): IndexSnapshot = synchronized(lock) {
            val offsets = starts.copyOf(count + 1); offsets[count] = charLen
            IndexSnapshot(chars.copyOf(charLen), offsets, parents.copyOf(count), flags.copyOf(count),
                count, paths.toTypedArray(), truncated)
        }
    }

    suspend fun scan(root: File, onProgress: (Int) -> Unit = {},
        onPartial: ((IndexSnapshot) -> Unit)? = null): IndexSnapshot = coroutineScope {
        require(maxEntries > 0 && workers > 0 && maxDepth >= 0)
        val builder = Builder(root.absolutePath, maxEntries)
        val queue = Channel<Task>(Channel.UNLIMITED)
        val pending = AtomicInteger(1)
        queue.trySend(Task(0, root, false, 0))
        val jobs = List(workers) {
            launch {
                for (task in queue) {
                    try {
                        currentCoroutineContext().ensureActive()
                        if (builder.count < maxEntries) walk(task, builder, queue, pending)
                        else synchronized(builder.lock) { builder.truncated = true }
                    } finally {
                        if (pending.decrementAndGet() == 0) queue.close()
                    }
                }
            }
        }
        val ticker = launch {
            var published = 0
            var lastCount = -1
            while (isActive) {
                delay(publishMillis)
                val count = builder.count
                if (count != lastCount) { onProgress(count); lastCount = count }
                if (onPartial != null && count > published && (published == 0 || count - published >= maxOf(snapshotGrowth, published / 8))) {
                    val snapshot = builder.snapshot()
                    onPartial(snapshot); published = snapshot.count
                }
            }
        }
        try {
            jobs.joinAll()
            currentCoroutineContext().ensureActive()
            builder.snapshot()
        } finally {
            ticker.cancel(); queue.cancel()
        }
    }

    private class Entry(val file: File, val directory: Boolean, val hidden: Boolean, val descend: Boolean)

    private suspend fun walk(task: Task, builder: Builder, queue: Channel<Task>, pending: AtomicInteger) {
        val context = currentCoroutineContext()
        val batch = ArrayList<Entry>(64)
        fun flush() {
            if (batch.isEmpty()) return
            val children = ArrayList<Task>()
            synchronized(builder.lock) {
                for (entry in batch) {
                    val flag = (if (entry.directory) IndexSnapshot.FLAG_DIR else 0) or
                        (if (entry.hidden) IndexSnapshot.FLAG_HIDDEN else 0)
                    if (!builder.add(task.id, entry.file.name, flag)) break
                    if (entry.descend) {
                        if (task.depth < maxDepth && builder.count < maxEntries) {
                            children += Task(builder.addDirectory(entry.file.absolutePath), entry.file, entry.hidden, task.depth + 1)
                        } else builder.truncated = true
                    }
                }
            }
            batch.clear()
            for (child in children) {
                pending.incrementAndGet()
                if (!queue.trySend(child).isSuccess) pending.decrementAndGet()
            }
        }
        try {
            Files.newDirectoryStream(task.dir.toPath()).use { stream ->
                for (path in stream) {
                    context.ensureActive()
                    if (builder.count >= maxEntries) {
                        synchronized(builder.lock) { builder.truncated = true }; break
                    }
                    val file = path.toFile()
                    val directory = file.isDirectory
                    batch += Entry(file, directory, task.hidden || file.name.startsWith('.'),
                        directory && !Files.isSymbolicLink(path))
                    if (batch.size == 64 || builder.count + batch.size >= maxEntries) flush()
                }
                context.ensureActive()
                flush()
            }
        } catch (e: CancellationException) { throw e }
        catch (_: IOException) { flush() }
        catch (_: java.nio.file.DirectoryIteratorException) { flush() }
        catch (_: SecurityException) { flush() }
    }
}
