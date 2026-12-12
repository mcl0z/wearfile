package com.wearfile.mcl.reader

data class ComicReadingPosition(val pageIndex: Int, val scrollOffset: Int) {
    fun progress(pageCount: Int): Float =
        if (pageCount <= 0) 0f else ((pageIndex + 1).toFloat() / pageCount).coerceIn(0f, 1f)

    companion object {
        data class VisiblePage(val index: Int, val offset: Int, val size: Int, val ready: Boolean)

        fun fromViewport(pages: List<VisiblePage>, start: Int, end: Int): ComicReadingPosition? {
            val center = (start + end) / 2
            return pages.filter { it.ready && it.size > 0 && it.offset < end && it.offset + it.size > start }
                .minByOrNull { maxOf(it.offset - center, center - (it.offset + it.size), 0) }
                ?.let { ComicReadingPosition(it.index, -it.offset) }
        }
    }
}
