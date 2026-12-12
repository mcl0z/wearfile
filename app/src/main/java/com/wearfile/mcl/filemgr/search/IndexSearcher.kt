package com.wearfile.mcl.filemgr.search

import java.util.PriorityQueue

class Hit(
    val index: Int,
    val score: Float,
    val nameLength: Int
) {
    var positions: IntArray = IntArray(0)
}

object IndexSearcher {

    fun search(
        snap: IndexSnapshot,
        query: String,
        scopePath: String,
        showHidden: Boolean,
        limit: Int,
        isCancelled: () -> Boolean = { false }
    ): List<Hit>? {
        val needles = Fuzzy.parse(query)
        if (needles.isEmpty() || snap.count == 0) return emptyList()

        val scope = scopePath.trimEnd('/')
        val inScope = BooleanArray(snap.dirPaths.size) { id ->
            val p = snap.dirPaths[id]
            p == scope || p.startsWith("$scope/")
        }

        val scratch = Fuzzy.Scratch()
        val heap = PriorityQueue<Hit>(limit + 1) { a, b ->
            when {
                a.score != b.score -> a.score.compareTo(b.score)
                else -> b.nameLength.compareTo(a.nameLength)
            }
        }
        val chars = snap.chars
        for (i in 0 until snap.count) {
            if (i and 0xFFF == 0 && isCancelled()) return null
            if (!inScope[snap.parents[i]]) continue
            if (!showHidden && snap.isHidden(i)) continue
            val off = snap.starts[i]
            val len = snap.starts[i + 1] - off

            var ok = true
            for (n in needles) if (!Fuzzy.matches(n, chars, off, len)) { ok = false; break }
            if (!ok) continue

            var total = 0f
            for (n in needles) {
                val s = Fuzzy.score(n, chars, off, len, scratch)
                if (s == Float.NEGATIVE_INFINITY) { ok = false; break }
                total += s
            }
            if (!ok) continue

            if (heap.size < limit) {
                heap.add(Hit(i, total, len))
            } else {
                val worst = heap.peek()!!
                if (total > worst.score || (total == worst.score && len < worst.nameLength)) {
                    heap.poll()
                    heap.add(Hit(i, total, len))
                }
            }
        }

        val result = heap.toMutableList()
        result.sortWith(compareByDescending<Hit> { it.score }.thenBy { it.nameLength })
        for (h in result) {
            val off = snap.starts[h.index]
            val len = snap.starts[h.index + 1] - off
            val acc = HashSet<Int>()
            for (n in needles) Fuzzy.positions(n, chars, off, len)?.forEach { acc += it }
            h.positions = acc.sorted().toIntArray()
        }
        return result
    }
}
