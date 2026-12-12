package com.wearfile.mcl.filemgr

object DirectoryCache {
    private const val MAX_DIRS = 24

    data class Snapshot(
        val entries: List<FileEntry>,
        val sortMode: SortMode,
        val showHidden: Boolean,
        val dirLastModified: Long,
        val cachedAtMs: Long
    )

    private val cache = object : LinkedHashMap<String, Snapshot>(MAX_DIRS, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Snapshot>?): Boolean =
            size > MAX_DIRS
    }

    @Synchronized
    fun peek(path: String, sortMode: SortMode, showHidden: Boolean): Snapshot? {
        val snap = cache[path] ?: return null
        if (snap.showHidden != showHidden) return null
        if (snap.sortMode == sortMode) return snap
        val resorted = DirectoryListing.sort(snap.entries, sortMode)
        return snap.copy(entries = resorted, sortMode = sortMode)
    }

    @Synchronized
    fun put(
        path: String,
        entries: List<FileEntry>,
        sortMode: SortMode,
        showHidden: Boolean,
        dirLastModified: Long
    ) {
        cache[path] = Snapshot(
            entries = entries,
            sortMode = sortMode,
            showHidden = showHidden,
            dirLastModified = dirLastModified,
            cachedAtMs = System.currentTimeMillis()
        )
    }

    @Synchronized
    fun invalidate(path: String) {
        cache.remove(path)
    }

    @Synchronized
    fun invalidateAll() {
        cache.clear()
    }
}
