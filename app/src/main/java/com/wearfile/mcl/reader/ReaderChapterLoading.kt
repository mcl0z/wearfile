package com.wearfile.mcl.reader

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

internal data class ReaderChapterWindow<T>(
    val chapters: Map<Int, T>,
    val failures: Map<Int, Exception>
)

internal suspend fun <T : Any> loadReaderChapterWindow(
    centerIndex: Int,
    lastIndex: Int,
    cached: Map<Int, T>,
    skip: Set<Int> = emptySet(),
    load: suspend (Int) -> T
): ReaderChapterWindow<T> {
    if (centerIndex !in 0..lastIndex) return ReaderChapterWindow(cached, emptyMap())
    val chapters = cached.toMutableMap()
    val failures = mutableMapOf<Int, Exception>()
    val wanted = listOf(centerIndex, centerIndex + 1, centerIndex + 2, centerIndex - 1)
        .filter { it in 0..lastIndex }
    for (index in wanted) {
        coroutineContext.ensureActive()
        if (index in chapters) continue
        if (index in skip) {
            if (index >= centerIndex) break
            continue
        }
        try {
            chapters[index] = load(index)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failures[index] = e
            if (index >= centerIndex) break
        }
    }
    coroutineContext.ensureActive()
    return ReaderChapterWindow(chapters.toMap(), failures.toMap())
}
