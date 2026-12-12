package com.wearfile.mcl.filemgr

import java.io.File
import java.io.IOException
import java.nio.file.Files

internal object DirectoryListing {
    fun read(dir: File, showHidden: Boolean, checkCancelled: () -> Unit = {}): List<FileEntry> {
        val entries = ArrayList<FileEntry>()
        try {
            Files.newDirectoryStream(dir.toPath()).use { stream ->
                for (path in stream) {
                    checkCancelled()
                    val name = path.fileName?.toString() ?: continue
                    if (showHidden || !name.startsWith('.')) {
                        entries += FileEntry.fromPath(path)
                    }
                }
            }
        } catch (e: java.nio.file.DirectoryIteratorException) { throw IOException("Cannot read directory", e) }
        checkCancelled()
        return entries
    }

    fun sort(entries: List<FileEntry>, mode: SortMode, checkCancelled: () -> Unit = {}): List<FileEntry> {
        if (entries.size < 2) { checkCancelled(); return entries }
        class Key(val entry: FileEntry, val folded: String)
        val keys = ArrayList<Key>(entries.size)
        entries.forEach { checkCancelled(); keys += Key(it, if (mode == SortMode.DATE) "" else it.name.lowercase()) }
        var comparisons = 0
        keys.sortWith { a, b ->
            if (++comparisons and 255 == 0) checkCancelled()
            when {
                a.entry.isDirectory != b.entry.isDirectory -> if (a.entry.isDirectory) -1 else 1
                mode == SortMode.DATE -> b.entry.lastModified.compareTo(a.entry.lastModified)
                mode == SortMode.SIZE && a.entry.size != b.entry.size -> b.entry.size.compareTo(a.entry.size)
                else -> a.folded.compareTo(b.folded)
            }
        }
        checkCancelled()
        return keys.map { it.entry }
    }
}
