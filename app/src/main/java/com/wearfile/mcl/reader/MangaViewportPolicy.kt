package com.wearfile.mcl.reader

internal object MangaViewportPolicy {
    data class VisibleItem(val key: Any, val offset: Int, val size: Int)

    fun currentChapter(
        items: List<MangaFlatItem>, visible: List<VisibleItem>,
        start: Int, end: Int, ready: (String) -> Boolean
    ): Int? {
        val pages = items.filterIsInstance<MangaFlatItem.Page>().associateBy { it.key }
        val center = (start + end) / 2
        return visible.filter { it.size > 0 && it.offset < end && it.offset + it.size > start }
            .mapNotNull { v -> pages[v.key]?.takeIf { ready(it.key) }?.let { page ->
                page.chapterIndex to maxOf(v.offset - center, center - (v.offset + v.size), 0)
            } }
            .minByOrNull { it.second }?.first
    }

    fun nextChapter(
        chapters: Map<Int, LoadedMangaChapter>, chapterCount: Int,
        visible: List<VisibleItem>, start: Int, end: Int, ready: (String) -> Boolean
    ): Int? {
        val last = chapters.maxByOrNull { it.key }?.value ?: return null
        if (last.isLoading || last.error != null || last.pages.isEmpty() || last.index + 1 >= chapterCount) return null
        val key = "ch-${last.index}-p-${last.pages.lastIndex}"
        val page = visible.firstOrNull { it.key == key } ?: return null
        val bottom = page.offset + page.size
        return (last.index + 1).takeIf {
            page.size > 0 && bottom > start && bottom <= end && ready(key)
        }
    }
}
