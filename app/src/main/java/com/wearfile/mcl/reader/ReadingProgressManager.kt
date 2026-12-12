package com.wearfile.mcl.reader

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject

object ReadingProgressManager {
    private const val PREF_NAME = "reading_progress"
    private const val KEY_BOOKS = "books"
    private const val KEY_LAST_BOOK = "last_book"

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun markChapter(ctx: Context, bookId: String, bookTitle: String, bookAuthor: String,
                    chapterId: String, chapterTitle: String, progress: Float,
                    itemIndex: Int? = null, scrollOffset: Int? = null, source: String = "") {
        synchronized(this) {
            val json = prefs(ctx).getString(KEY_BOOKS, null)
            val root = if (json != null) JSONObject(json) else JSONObject()
            val bookKey = bookId

            val bookObj = root.optJSONObject(bookKey) ?: JSONObject().apply { root.put(bookKey, this) }
            if (bookTitle.isNotBlank()) bookObj.put("title", bookTitle)
            if (bookAuthor.isNotBlank()) bookObj.put("author", bookAuthor)
            if (source.isNotBlank()) bookObj.put("source", source)
            val chapters = bookObj.optJSONObject("chapters") ?: JSONObject().apply { bookObj.put("chapters", this) }
            val previous = readChapterPosition(chapters.opt(chapterId))

            val finalItemIndex = itemIndex ?: previous?.itemIndex?.takeIf { it >= 0 }
            val finalScrollOffset = scrollOffset ?: previous?.scrollOffset?.takeIf { it != 0 }

            if (finalItemIndex != null && finalItemIndex >= 0) {
                chapters.put(chapterId, JSONObject().apply {
                    put("progress", progress.toDouble())
                    put("itemIndex", finalItemIndex)
                    put("scrollOffset", finalScrollOffset ?: 0)
                    put("anchor", "center")
                })
            } else if (progress > 0f || previous?.progress == null) {
                chapters.put(chapterId, progress.toDouble())
            }

            bookObj.put("lastChapterId", chapterId)
            if (chapterTitle.isNotBlank() && chapterTitle != "_") {
                bookObj.put("lastChapterTitle", chapterTitle)
            }
            bookObj.put("lastReadAt", System.currentTimeMillis())

            prefs(ctx).edit()
                .putString(KEY_BOOKS, root.toString())
                .putString(KEY_LAST_BOOK, bookId)
                .commit()
        }
    }

    fun saveLastPosition(ctx: Context, bookId: String, bookTitle: String = "", chapterId: String, chapterTitle: String = "") {
        markChapter(ctx, bookId, bookTitle, "", chapterId, chapterTitle, 0.5f)
    }

    fun saveAudiobookProgress(ctx: Context, bookId: String, chapterIndex: Int, sentenceIndex: Int) {
        val sp = ctx.getSharedPreferences("audiobook_progress", Context.MODE_PRIVATE)
        sp.edit()
            .putInt("${bookId}_chapter", chapterIndex)
            .putInt("${bookId}_sentence", sentenceIndex)
            .apply()
    }

    fun getAudiobookProgress(ctx: Context, bookId: String): Pair<Int, Int>? {
        val sp = ctx.getSharedPreferences("audiobook_progress", Context.MODE_PRIVATE)
        if (!sp.contains("${bookId}_chapter")) return null
        val ch = sp.getInt("${bookId}_chapter", 0)
        val s = sp.getInt("${bookId}_sentence", 0)
        return Pair(ch, s)
    }

    fun getChapterProgress(ctx: Context, bookId: String): Map<String, Float> {
        val json = prefs(ctx).getString(KEY_BOOKS, null) ?: return emptyMap()
        val root = JSONObject(json)
        val bookObj = root.optJSONObject(bookId) ?: return emptyMap()
        val chapters = bookObj.optJSONObject("chapters") ?: return emptyMap()
        val map = mutableMapOf<String, Float>()
        for (key in chapters.keys()) {
            readChapterPosition(chapters.opt(key))?.let { map[key] = it.progress }
        }
        return map
    }

    fun getChapterPosition(ctx: Context, bookId: String, chapterId: String): ChapterPosition? {
        val json = prefs(ctx).getString(KEY_BOOKS, null) ?: return null
        val chapters = JSONObject(json).optJSONObject(bookId)?.optJSONObject("chapters") ?: return null
        return readChapterPosition(chapters.opt(chapterId))
    }

    fun getAllProgress(ctx: Context): Map<String, Map<String, Float>> {
        val json = prefs(ctx).getString(KEY_BOOKS, null) ?: return emptyMap()
        return try {
            val root = JSONObject(json)
            val out = mutableMapOf<String, Map<String, Float>>()
            for (bookId in root.keys()) {
                val bookObj = root.optJSONObject(bookId) ?: continue
                val chapters = bookObj.optJSONObject("chapters") ?: continue
                val m = mutableMapOf<String, Float>()
                for (k in chapters.keys()) {
                    readChapterPosition(chapters.opt(k))?.let { m[k] = it.progress }
                }
                if (m.isNotEmpty()) out[bookId] = m
            }
            out
        } catch (_: Exception) { emptyMap() }
    }

    fun getBookProgress(ctx: Context, bookId: String, totalChapters: Int): Float {
        if (totalChapters <= 0) return -1f
        val progress = getChapterProgress(ctx, bookId)
        if (progress.isEmpty()) return 0f
        val count = progress.count { it.value >= 0.9f }
        return (count.toFloat() / totalChapters).coerceIn(0f, 1f)
    }

    fun getBookLastReadAt(ctx: Context, bookId: String): Long {
        val json = prefs(ctx).getString(KEY_BOOKS, null) ?: return 0L
        val bookObj = try {
            JSONObject(json).optJSONObject(bookId)
        } catch (_: Exception) {
            null
        } ?: return 0L
        return bookObj.optLong("lastReadAt", 0L)
    }

    fun getLastPosition(ctx: Context): LastPosition? {
        val lastBookId = prefs(ctx).getString(KEY_LAST_BOOK, null) ?: return null
        val json = prefs(ctx).getString(KEY_BOOKS, null) ?: return null
        val root = JSONObject(json)
        val bookObj = root.optJSONObject(lastBookId) ?: return null
        val src = bookObj.optString("source", "")
        return LastPosition(
            bookId = lastBookId,
            bookTitle = bookObj.optString("title", ""),
            chapterId = bookObj.optString("lastChapterId", ""),
            chapterTitle = bookObj.optString("lastChapterTitle", ""),
            source = src
        )
    }

    fun getBookLastPosition(ctx: Context, bookId: String): LastPosition? {
        val json = prefs(ctx).getString(KEY_BOOKS, null) ?: return null
        val root = JSONObject(json)
        val bookObj = root.optJSONObject(bookId) ?: return null
        val lastChapterId = bookObj.optString("lastChapterId", "")
        if (lastChapterId.isEmpty()) return null
        val src = bookObj.optString("source", "")
        return LastPosition(
            bookId = bookId,
            bookTitle = bookObj.optString("title", ""),
            chapterId = lastChapterId,
            chapterTitle = bookObj.optString("lastChapterTitle", ""),
            source = src
        )
    }

    fun clearProgress(ctx: Context, bookId: String) {
        synchronized(this) {
            val json = prefs(ctx).getString(KEY_BOOKS, null) ?: return
            val root = JSONObject(json)
            root.remove(bookId)
            prefs(ctx).edit()
                .putString(KEY_BOOKS, root.toString())
                .apply()
            val lastBook = prefs(ctx).getString(KEY_LAST_BOOK, null)
            if (lastBook == bookId) {
                prefs(ctx).edit().remove(KEY_LAST_BOOK).apply()
            }
        }
    }

    private fun readChapterPosition(value: Any?): ChapterPosition? = when (value) {
        is Number -> ChapterPosition(value.toFloat())
        is JSONObject -> ChapterPosition(
            progress = value.optDouble("progress", 0.0).toFloat(),
            itemIndex = if (value.optString("anchor") == "center") value.optInt("itemIndex", -1) else -1,
            scrollOffset = if (value.optString("anchor") == "center") value.optInt("scrollOffset", 0) else 0
        )
        else -> null
    }
}

data class ChapterPosition(
    val progress: Float,
    val itemIndex: Int = -1,
    val scrollOffset: Int = 0
)

data class LastPosition(
    val bookId: String,
    val bookTitle: String,
    val chapterId: String,
    val chapterTitle: String,
    val source: String = ""
)
