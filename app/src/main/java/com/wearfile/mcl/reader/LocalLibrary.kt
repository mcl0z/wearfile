package com.wearfile.mcl.reader

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipFile

data class LocalBook(
    val bookId: String,
    val title: String,
    val author: String,
    val chapterCount: Int,
    val source: String = "qimao",
    val downloadedAt: Long = System.currentTimeMillis(),
    val pinnedAt: Long = 0L,
    val coverUrl: String? = null,
    val imgUrl: String = coverUrl.orEmpty()
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is LocalBook) return false
        return bookId == other.bookId
    }

    override fun hashCode(): Int = bookId.hashCode()
}

data class LocalChapter(
    val title: String,
    val content: String
)

object LocalLibrary {
    private const val BOOKS_DIR = "books"

    fun getBooksDir(context: Context): File = File(context.filesDir, BOOKS_DIR)

    private fun getBookDir(context: Context, bookId: String): File =
        File(context.filesDir, "$BOOKS_DIR/$bookId").also { it.mkdirs() }

    private fun getMetaFile(context: Context, bookId: String): File =
        File(getBookDir(context, bookId), "meta.json")

    private fun getChapterFile(context: Context, bookId: String, index: Int): File {
        val dir = File(getBookDir(context, bookId), "chapters").also { it.mkdirs() }
        return File(dir, index.toString().padStart(5, '0') + ".txt")
    }

    private fun getMangaChapterDir(context: Context, bookId: String, index: Int): File {
        val dir = File(getBookDir(context, bookId), "chapters").also { it.mkdirs() }
        return File(dir, index.toString().padStart(5, '0'))
    }

    fun getCoverFile(context: Context, bookId: String): File =
        File(getBookDir(context, bookId), "cover.jpg")

    private val coverDownloads = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private val coverUrlCache = java.util.concurrent.ConcurrentHashMap<String, String>()

    private val coverHttpClient by lazy {
        okhttp3.OkHttpClient.Builder()
            .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    fun cacheCoverUrl(bookId: String, url: String?) {
        if (!url.isNullOrBlank()) {
            coverUrlCache[bookId] = url
        }
    }

    fun getCoverUrl(context: Context, bookId: String): String? {
        coverUrlCache[bookId]?.let { return it }
        val meta = getMetaFile(context, bookId)
        if (meta.exists()) {
            try {
                val json = JSONObject(meta.readText())
                val url = json.optString("coverUrl", "").ifBlank { null }
                if (!url.isNullOrBlank()) {
                    coverUrlCache[bookId] = url
                    return url
                }
            } catch (_: Throwable) {}
        }
        return null
    }

    fun downloadCoverAsync(context: Context, bookId: String, coverUrl: String, source: String = "") {
        if (coverUrl.isBlank()) return
        cacheCoverUrl(bookId, coverUrl)
        val coverDest = getCoverFile(context, bookId)
        if (coverDest.exists() && coverDest.length() > 0L) return
        if (!coverDownloads.add(bookId)) return

        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (coverDest.exists() && coverDest.length() > 0L) return@launch
                val reqBuilder = okhttp3.Request.Builder()
                    .url(coverUrl)
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 10; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/119.0.0.0 Mobile Safari/537.36")

                if (source == "lizimanha" || coverUrl.contains("lizimanha") || coverUrl.contains("imgio.club")) {
                    reqBuilder.header("Referer", "https://m.lizimanha.com/")
                } else if (source == "eighty" || coverUrl.contains("txt80") || coverUrl.contains("8080txt")) {
                    reqBuilder.header("Referer", if (coverUrl.contains("8080txt")) "https://www.txt808.cc/" else "https://www.txt80.cc/")
                }

                coverHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val bytes = resp.body?.bytes()
                        if (bytes != null && bytes.isNotEmpty()) {
                            val tmpFile = File(coverDest.parentFile, "cover.jpg.tmp_${System.currentTimeMillis()}")
                            tmpFile.writeBytes(bytes)
                            if (!tmpFile.renameTo(coverDest)) {
                                tmpFile.copyTo(coverDest, overwrite = true)
                                tmpFile.delete()
                            }
                        }
                    }
                }
            } catch (_: Exception) {
            } finally {
                coverDownloads.remove(bookId)
            }
        }
    }

    fun buildCoverModel(
        context: Context,
        bookId: String,
        coverUrl: String? = null,
        source: String = ""
    ): Any? {
        val file = getCoverFile(context, bookId)
        if (file.exists() && file.length() > 0L) {
            return file
        }
        val url = coverUrl?.ifBlank { null } ?: getCoverUrl(context, bookId)
        if (!url.isNullOrBlank()) {
            downloadCoverAsync(context, bookId, url, source)
            val builder = coil.request.ImageRequest.Builder(context).data(url).crossfade(true)
            if (source == "eighty" || url.contains("txt80") || url.contains("8080txt")) {
                builder.addHeader("Referer", if (url.contains("8080txt")) "https://www.txt808.cc/" else "https://www.txt80.cc/")
                builder.addHeader("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
            } else if (source == "wenku8" || url.contains("wenku8")) {
                builder.addHeader("Referer", "https://www.wenku8.net/")
                builder.addHeader("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
            } else if (source == "lizimanha" || url.contains("lizimanha") || url.contains("imgio.club")) {
                builder.addHeader("Referer", "https://m.lizimanha.com/")
                builder.addHeader("User-Agent", "Mozilla/5.0 (Linux; Android 10; Mobile) AppleWebKit/537.36")
            }
            return builder.build()
        }
        return null
    }

    fun saveEpub(context: Context, bookId: String, title: String, author: String,
                 data: ByteArray, coverData: ByteArray? = null, source: String = "qimao") {
        val tmpFile = File(context.cacheDir, "save_epub_$bookId.epub")
        val tmpCover = if (coverData != null) {
            File(context.cacheDir, "save_cover_$bookId.jpg").also { it.writeBytes(coverData) }
        } else null
        try {
            tmpFile.parentFile?.mkdirs()
            tmpFile.writeBytes(data)
            saveEpubFromFile(context, bookId, title, author, tmpFile, tmpCover, source)
        } finally {
            tmpFile.delete()
            tmpCover?.delete()
        }
    }

    fun saveEpubFromFile(
        context: Context, bookId: String, title: String, author: String,
        epubFile: File, coverFile: File? = null, source: String = "qimao",
        onExtractProgress: ((Float, String?) -> Unit)? = null
    ) {
        val booksDir = File(context.filesDir, BOOKS_DIR).also { it.mkdirs() }
        val finalDir = File(booksDir, bookId)
        val tmpDir = File(booksDir, ".tmp_extract_$bookId")
        try {
            tmpDir.deleteRecursively()
            tmpDir.mkdirs()

            val epubDest = File(tmpDir, "book.epub")
            if (epubFile.absolutePath != epubDest.absolutePath) {
                if (!epubFile.renameTo(epubDest)) {
                    epubFile.copyTo(epubDest, overwrite = true)
                    epubFile.delete()
                }
            }

            val chDir = File(tmpDir, "chapters").also { it.mkdirs() }
            val imageDir = File(tmpDir, "images")
            val chapterTitles = if (source == "qimao") {
                streamExtractChaptersSimple(epubDest, chDir, imageDir, onExtractProgress?.let { callback -> { p -> callback(p, null) } })
            } else {
                streamExtractChaptersFromFile(epubDest, chDir, imageDir, onExtractProgress)
            }
            if (chapterTitles.isEmpty()) {
                throw Exception("EPUB 未解析到章节")
            }

            if (coverFile != null && coverFile.exists()) {
                val dest = File(tmpDir, "cover.jpg")
                if (!coverFile.renameTo(dest)) {
                    coverFile.copyTo(dest, overwrite = true)
                    coverFile.delete()
                }
            }

            val meta = JSONObject().apply {
                put("bookId", bookId)
                put("title", title)
                put("author", author)
                put("source", source)
                put("chapterCount", chapterTitles.size)
                put("chapterTitles", JSONArray(chapterTitles))
                put("downloadedAt", System.currentTimeMillis())
            }
            File(tmpDir, "meta.json").writeText(meta.toString())

            val backupDir = File(booksDir, ".bak_$bookId")
            backupDir.deleteRecursively()
            val hadOld = finalDir.exists()
            if (hadOld) {
                finalDir.renameTo(backupDir)
            }
            if (!tmpDir.renameTo(finalDir)) {
                if (tmpDir.copyRecursively(finalDir, overwrite = true)) {
                    tmpDir.deleteRecursively()
                    backupDir.deleteRecursively()
                } else {
                    finalDir.deleteRecursively()
                    if (hadOld) backupDir.renameTo(finalDir)
                    throw Exception("无法完成解压保存")
                }
            } else {
                backupDir.deleteRecursively()
            }

            val index = loadIndex(context).toMutableList()
            val existingPinnedAt = index.firstOrNull { it.bookId == bookId }?.pinnedAt ?: 0L
            index.removeAll { it.bookId == bookId }
            index.add(LocalBook(
                bookId = bookId, title = title, author = author,
                chapterCount = chapterTitles.size, source = source,
                pinnedAt = existingPinnedAt))
            saveIndex(context, index)
        } catch (e: Throwable) {
            throw e
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    fun isDownloaded(context: Context, bookId: String): Boolean {
        val meta = getMetaFile(context, bookId)
        if (!meta.exists()) return false
        return try {
            val json = JSONObject(meta.readText())
            if (json.optBoolean("isOnline", false)) {
                val chDir = File(getBookDir(context, bookId), "chapters")
                chDir.exists() && (chDir.listFiles()?.isNotEmpty() == true)
            } else {
                val chDir = File(getBookDir(context, bookId), "chapters")
                val epub = File(getBookDir(context, bookId), "book.epub")
                (chDir.exists() && (chDir.listFiles()?.isNotEmpty() == true)) || epub.exists()
            }
        } catch (_: Exception) {
            true
        }
    }

    fun isInLibrary(context: Context, bookId: String): Boolean =
        getMetaFile(context, bookId).exists() || loadIndex(context).any { it.bookId == bookId }

    fun getBooks(context: Context): List<LocalBook> = loadIndex(context)

    fun getChapterTitles(context: Context, bookId: String): List<String> {
        val meta = getMetaFile(context, bookId)
        if (!meta.exists()) return emptyList()
        val json = JSONObject(meta.readText())
        val arr = json.optJSONArray("chapterTitles") ?: return emptyList()
        return (0 until arr.length()).map { arr.optString(it, "第${it + 1}章") }
    }

    fun getChapterCount(context: Context, bookId: String): Int {
        val meta = getMetaFile(context, bookId)
        if (!meta.exists()) return 0
        return JSONObject(meta.readText()).optInt("chapterCount", 0)
    }

    fun isAuxiliaryChapterTitle(raw: String): Boolean {
        val t = raw.trim()
        if (t == "简介" || t == "目录" || t == "封面") return true
        if (Regex("^第[0-9零一二三四五六七八九十百千万两]{1,8}卷([：:·.、\\s].*)?$").matches(t)) return true
        return false
    }

    fun getEffectiveChapterCount(context: Context, bookId: String): Int =
        getChapterTitles(context, bookId).count { !isAuxiliaryChapterTitle(it) }

    fun getFanqieChapterIds(context: Context, bookId: String): List<String> {
        val meta = getMetaFile(context, bookId)
        if (!meta.exists()) return emptyList()
        return try {
            val arr = JSONObject(meta.readText()).optJSONArray("fanqieChapterIds") ?: return emptyList()
            (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun saveFanqieChapterIds(context: Context, bookId: String, ids: List<String>) {
        val meta = getMetaFile(context, bookId)
        if (!meta.exists() || ids.isEmpty()) return
        val json = JSONObject(meta.readText())
        json.put("fanqieChapterIds", JSONArray(ids))
        meta.writeText(json.toString())
    }

    fun appendFanqieChapters(
        context: Context,
        bookId: String,
        chapters: List<Triple<String, String, String>>
    ): Int {
        if (chapters.isEmpty()) return getEffectiveChapterCount(context, bookId)
        val metaFile = getMetaFile(context, bookId)
        if (!metaFile.exists()) throw IllegalStateException("本地书不存在")
        val meta = JSONObject(metaFile.readText())
        val titles = mutableListOf<String>()
        val titleArr = meta.optJSONArray("chapterTitles")
        if (titleArr != null) {
            for (i in 0 until titleArr.length()) titles.add(titleArr.optString(i))
        }
        val ids = getFanqieChapterIds(context, bookId).toMutableList()
        val known = ids.toSet()
        var next = titles.size
        for ((itemId, title, content) in chapters) {
            if (itemId.isBlank() || content.isBlank() || itemId in known) continue
            val file = getChapterFile(context, bookId, next)
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(content, Charsets.UTF_8)
            if (file.exists()) file.delete()
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
            titles.add(title.ifBlank { "第${next + 1}章" })
            ids.add(itemId)
            next += 1
        }
        meta.put("chapterTitles", JSONArray(titles))
        meta.put("chapterCount", titles.size)
        meta.put("fanqieChapterIds", JSONArray(ids))
        meta.put("downloadedAt", System.currentTimeMillis())
        val tmpMeta = File(metaFile.parentFile, "meta.json.tmp")
        tmpMeta.writeText(meta.toString())
        if (!tmpMeta.renameTo(metaFile)) {
            metaFile.writeText(meta.toString())
            tmpMeta.delete()
        }
        val book = getBookMeta(context, bookId)
        if (book != null) {
            addToIndex(context, bookId, book.title, book.author, titles.size, book.source)
        }
        return titles.size
    }

    fun isMangaSource(source: String): Boolean =
        source == ComicArchiveReader.SOURCE || source == "mangadex" || source == "lizimanha" || source == "copyriman" || source.startsWith("venera:")

    fun isMangaBook(context: Context, bookId: String): Boolean {
        val meta = getMetaFile(context, bookId)
        if (!meta.exists()) return false
        val json = JSONObject(meta.readText())
        return json.optString("contentType") == "manga" || isMangaSource(json.optString("source"))
    }

    fun getMangaChapterPages(context: Context, bookId: String, chapterIndex: Int): List<File> {
        val dir = getMangaChapterDir(context, bookId, chapterIndex)
        if (!dir.exists() || !dir.isDirectory) return emptyList()
        return dir.listFiles { f ->
            f.isFile && BookFileFormats.extension(f.name) in ComicArchiveReader.imageExtensions
        }?.sortedBy { it.name }.orEmpty()
    }

    fun mangaChapterIds(context: Context, bookId: String): List<String> {
        val meta = getMetaFile(context, bookId)
        if (!meta.exists()) return emptyList()
        val arr = JSONObject(meta.readText()).optJSONArray("chapterIds") ?: return emptyList()
        return (0 until arr.length()).map { arr.optString(it) }
    }
    fun getMangaCachedPageCount(context: Context, bookId: String, chapterIndex: Int): Int =
        getMangaChapterPages(context, bookId, chapterIndex).size

    fun getMangaCachedChapterCount(context: Context, bookId: String): Int {
        val root = File(getBookDir(context, bookId), "chapters")
        return root.listFiles()?.count { it.isDirectory && getMangaChapterPages(context, bookId, it.name.toIntOrNull() ?: -1).isNotEmpty() } ?: 0
    }

    fun getBookMeta(context: Context, bookId: String): LocalBook? {
        val meta = getMetaFile(context, bookId)
        if (!meta.exists()) return null
        return try {
            val json = JSONObject(meta.readText())
            val cover = json.optString("coverUrl", "").ifBlank { null }
            if (!cover.isNullOrBlank()) {
                cacheCoverUrl(bookId, cover)
            }
            LocalBook(
                bookId = json.optString("bookId", bookId),
                title = json.optString("title", json.optString("bookName", "未知书名")),
                author = json.optString("author", ""),
                chapterCount = json.optInt("chapterCount", 0),
                source = json.optString("source", "qimao"),
                downloadedAt = json.optLong("downloadedAt", 0),
                pinnedAt = json.optLong("pinnedAt", 0),
                coverUrl = cover
            )
        } catch (_: Throwable) {
            null
        }
    }

    fun getChapters(context: Context, bookId: String): List<LocalChapter> {
        val titles = getChapterTitles(context, bookId)
        return titles.map { LocalChapter(title = it, content = "") }
    }

    fun resolveEpubImage(context: Context, bookId: String, relativePath: String): File? {
        if (!Regex("[0-9]{5}/img_[0-9]{3}\\.(?:jpg|jpeg|png|gif|webp)", RegexOption.IGNORE_CASE).matches(relativePath)) return null
        val root = File(getBookDir(context, bookId), "images").canonicalFile
        val image = File(root, relativePath).canonicalFile
        if (!image.path.startsWith(root.path + File.separator) || !image.isFile || image.length() <= 0L) return null
        return image
    }

    fun getChapterTextForSpeech(context: Context, bookId: String, chapterIndex: Int): String? =
        getChapterContent(context, bookId, chapterIndex)?.let { EpubImageExtractor.markerRegex.replace(it, "") }

    fun getChapterContent(context: Context, bookId: String, chapterIndex: Int): String? {
        val file = getChapterFile(context, bookId, chapterIndex)
        if (!file.exists()) return null
        return file.readText()
    }

    fun saveSingleChapter(context: Context, bookId: String, chapterIndex: Int, content: String) {
        try {
            val file = getChapterFile(context, bookId, chapterIndex)
            file.writeText(content, Charsets.UTF_8)
        } catch (_: Exception) {}
    }

    fun getEpubFile(context: Context, bookId: String): File {
        return File(getBookDir(context, bookId), "book.epub")
    }

    fun importEpub(context: Context, uri: android.net.Uri, title: String, author: String): LocalBook? {
        return try {
            val bookId = "import_${System.currentTimeMillis()}"
            val tmpFile = File(context.cacheDir, "import_$bookId.epub")
            context.contentResolver.openInputStream(uri)?.use { input ->
                tmpFile.outputStream().use { output ->
                    input.copyTo(output, 8192)
                }
            } ?: return null
            saveEpubFromFile(context, bookId, title, author, tmpFile, source = "epub_import")
            tmpFile.delete()
            getBookMeta(context, bookId)
        } catch (_: Throwable) {
            null
        }
    }

    fun saveFromTxtFile(
        context: Context,
        bookId: String,
        title: String,
        author: String,
        txtFile: File,
        coverFile: File? = null,
        source: String = "txt_import",
        onProgress: ((Float, String) -> Unit)? = null
    ): Int {
        val dir = getBookDir(context, bookId)
        val staging = File(dir.parentFile, ".tmp_extract_$bookId")
        staging.deleteRecursively()
        File(staging, "chapters").mkdirs()
        val chapterTitles = mutableListOf<String>()

        try {
            TextEncodingHelper.parseTxtChaptersStreaming(txtFile, title) { idx, chTitle, content ->
                val chFile = File(File(staging, "chapters"), idx.toString().padStart(5, '0') + ".txt")
                chFile.writeText(content, Charsets.UTF_8)
                chapterTitles.add(chTitle)
                if (idx % 25 == 0) {
                    System.gc()
                    onProgress?.invoke(0.05f + (idx.toFloat() / (idx + 50).coerceAtLeast(100)) * 0.85f, "已解析 $idx 章...")
                }
            }

            if (coverFile != null && coverFile.exists()) {
                coverFile.copyTo(File(staging, "cover.jpg"), overwrite = true)
            } else {
                val destCover = File(staging, "cover.jpg")
                if (!destCover.exists() || destCover.length() == 0L) {
                    TextCoverGenerator.generateCover(title, author, destCover)
                }
            }

            val meta = org.json.JSONObject().apply {
                put("bookId", bookId)
                put("title", title)
                put("author", author)
                put("source", source)
                put("chapterCount", chapterTitles.size)
                put("chapterTitles", org.json.JSONArray(chapterTitles))
                put("downloadedAt", System.currentTimeMillis())
            }
            File(staging, "meta.json").writeText(meta.toString())
            val backup = File(dir.parentFile, ".bak_$bookId")
            backup.deleteRecursively()
            val hadOld = dir.exists()
            if (hadOld) dir.renameTo(backup)
            if (!staging.renameTo(dir)) {
                staging.copyRecursively(dir, overwrite = true)
                staging.deleteRecursively()
            }
            backup.deleteRecursively()

            val index = loadIndex(context).toMutableList()
            val existingPinnedAt = index.firstOrNull { it.bookId == bookId }?.pinnedAt ?: 0L
            index.removeAll { it.bookId == bookId }
            index.add(LocalBook(bookId = bookId, title = title, author = author,
                chapterCount = chapterTitles.size, source = source, pinnedAt = existingPinnedAt))
            saveIndex(context, index)

            return chapterTitles.size
        } finally {
            staging.deleteRecursively()
        }
    }

    fun saveComicArchiveFromFile(
        context: Context, bookId: String, title: String, author: String,
        archive: File, coverFile: File? = null, checkActive: () -> Unit = {},
        onProgress: (Int, Int) -> Unit = { _, _ -> }
    ): Int {
        require(bookId.matches(Regex("[A-Za-z0-9_-]+"))) { "无效的书籍 ID" }
        val root = getBooksDir(context).also { check(it.exists() || it.mkdirs()) }
        val destination = File(root, bookId)
        require(!destination.exists()) { "书籍已存在，请重新导入" }
        val staging = java.nio.file.Files.createTempDirectory(root.toPath(), ".tmp_comic_").toFile()
        var published = false
        try {
            val pages = ComicArchiveReader.extract(
                archive, File(staging, "chapters/00000"),
                isReadableImage = { page ->
                    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    android.graphics.BitmapFactory.decodeFile(page.absolutePath, bounds)
                    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) false else {
                        val ratio = maxOf(bounds.outWidth, bounds.outHeight) / 128
                        while (bounds.inSampleSize.coerceAtLeast(1) <= ratio / 2) {
                            bounds.inSampleSize = bounds.inSampleSize.coerceAtLeast(1) * 2
                        }
                        bounds.inJustDecodeBounds = false
                        val preview = android.graphics.BitmapFactory.decodeFile(page.absolutePath, bounds)
                        val readable = preview != null
                        preview?.recycle()
                        readable
                    }
                },
                checkActive = checkActive, onProgress = onProgress
            )
            checkActive()
            (coverFile?.takeIf { it.isFile } ?: pages.first()).copyTo(File(staging, "cover.jpg"))
            val now = System.currentTimeMillis()
            File(staging, "meta.json").writeText(JSONObject().apply {
                put("bookId", bookId)
                put("title", title)
                put("author", author)
                put("source", ComicArchiveReader.SOURCE)
                put("contentType", "manga")
                put("archiveFormat", BookFileFormats.extension(archive.name))
                put("chapterCount", 1)
                put("chapterTitles", JSONArray(listOf("全本")))
                put("pageCount", pages.size)
                put("downloadedAt", now)
            }.toString())
            check(staging.renameTo(destination)) { "无法保存漫画，请检查存储空间" }
            published = true
            synchronized(this) {
                val index = loadIndex(context).filterNot { it.bookId == bookId } + LocalBook(
                    bookId = bookId, title = title, author = author, chapterCount = 1,
                    source = ComicArchiveReader.SOURCE, downloadedAt = now
                )
                saveIndex(context, index)
            }
            return pages.size
        } catch (e: Exception) {
            if (published) destination.deleteRecursively()
            throw e
        } finally {
            staging.deleteRecursively()
        }
    }

    fun saveFromChapters(
        context: Context, bookId: String, title: String, author: String,
        chapters: List<LocalChapter>, coverFile: File? = null,
        source: String = "txt_import",
        coverUrl: String = ""
    ) {
        val dir = getBookDir(context, bookId)
        File(dir, "chapters").mkdirs()
        chapters.forEachIndexed { idx, ch ->
            getChapterFile(context, bookId, idx).writeText(ch.content, Charsets.UTF_8)
        }
        if (coverFile != null && coverFile.exists()) {
            coverFile.copyTo(getCoverFile(context, bookId), overwrite = true)
        } else {
            val destCover = getCoverFile(context, bookId)
            if (!destCover.exists() || destCover.length() == 0L) {
                TextCoverGenerator.generateCover(title, author, destCover)
            }
        }
        val titles = chapters.map { it.title }
        val meta = org.json.JSONObject().apply {
            put("bookId", bookId)
            put("title", title)
            put("author", author)
            put("source", source)
            if (coverUrl.isNotBlank()) put("coverUrl", coverUrl)
            put("chapterCount", chapters.size)
            put("chapterTitles", org.json.JSONArray(titles))
            put("downloadedAt", System.currentTimeMillis())
        }
        File(dir, "meta.json").writeText(meta.toString())
        if (coverUrl.isNotBlank()) {
            cacheCoverUrl(bookId, coverUrl)
        }
        val index = loadIndex(context).toMutableList()
        val existingPinnedAt = index.firstOrNull { it.bookId == bookId }?.pinnedAt ?: 0L
        index.removeAll { it.bookId == bookId }
        index.add(LocalBook(bookId = bookId, title = title, author = author,
            chapterCount = chapters.size, source = source, pinnedAt = existingPinnedAt,
            coverUrl = coverUrl.ifBlank { null }))
        saveIndex(context, index)
    }

    fun addToIndex(context: Context, bookId: String, title: String, author: String,
                   chapterCount: Int, source: String = "qimao") {
        val index = loadIndex(context).toMutableList()
        val existingPinnedAt = index.firstOrNull { it.bookId == bookId }?.pinnedAt ?: 0L
        index.removeAll { it.bookId == bookId }
        index.add(LocalBook(bookId = bookId, title = title, author = author,
            chapterCount = chapterCount, source = source, pinnedAt = existingPinnedAt))
        saveIndex(context, index)
    }

    fun setPinned(context: Context, bookId: String, pinned: Boolean) {
        val index = loadIndex(context).toMutableList()
        val idx = index.indexOfFirst { it.bookId == bookId }
        if (idx < 0) return
        val pinnedAt = if (pinned) System.currentTimeMillis() else 0L
        index[idx] = index[idx].copy(pinnedAt = pinnedAt)
        saveIndex(context, index)

        val meta = getMetaFile(context, bookId)
        if (meta.exists()) {
            val json = JSONObject(meta.readText())
            json.put("pinnedAt", pinnedAt)
            meta.writeText(json.toString())
        }
    }

    fun deleteBook(context: Context, bookId: String, clearProgress: Boolean = true) {
        getBookDir(context, bookId).deleteRecursively()
        val index = loadIndex(context).toMutableList()
        index.removeAll { it.bookId == bookId }
        saveIndex(context, index)
        if (clearProgress) {
            ReadingProgressManager.clearProgress(context, bookId)
        }
    }

    fun removeFromLibrary(context: Context, bookId: String) {
        deleteBook(context, bookId)
    }

    private fun streamExtractChaptersFromFile(
        epubFile: File, chDir: File, imageDir: File,
        onProgress: ((Float, String?) -> Unit)? = null
    ): List<String> {
        val chapterTitles = mutableListOf<String>()

        try {
            ZipFile(epubFile).use { zip ->
                val spineEntries = runCatching { EpubPackageParser.readSpine(zip) }.getOrNull().orEmpty()
                val entriesToProcess: List<Pair<String, String>> = if (spineEntries.isNotEmpty()) {
                    spineEntries.map { it.path to it.id }
                } else {
                    val list = mutableListOf<Pair<String, String>>()
                    val e = zip.entries()
                    while (e.hasMoreElements()) {
                        val name = e.nextElement().name
                        val lower = name.lowercase()
                        if ((lower.endsWith(".xhtml") || lower.endsWith(".html") || lower.endsWith(".htm")) &&
                            !lower.contains("cover") && !lower.contains("nav") && !lower.contains("toc")) {
                            list.add(name to name.substringAfterLast('/'))
                        }
                    }
                    list.sortBy { (path, _) ->
                        Regex("""\d+""").find(path.substringAfterLast('/'))?.value?.toIntOrNull() ?: 0
                    }
                    list
                }
                if (entriesToProcess.isEmpty()) return@use emptyList<String>()

                val totalChapters = entriesToProcess.size
                onProgress?.invoke(0.03f, "准备解压 $totalChapters 章节...")

                var index = 0
                var lastReportedPct = 0
                val imageExtractor = EpubImageExtractor(zip, imageDir)

                for ((entryPath, entryId) in entriesToProcess) {
                    try {
                        val zipEntry = zip.getEntry(entryPath) ?: continue
                        val chFile = File(chDir, index.toString().padStart(5, '0') + ".txt")

                        val result = zip.getInputStream(zipEntry).use { stream ->
                            streamParseHtmlChapter(
                                stream, chFile, entryId, 384 * 1024,
                                onImage = { src -> imageExtractor.extract(src, index, entryPath) }
                            )
                        }
                        if (result != null) {
                            if (!isAuxiliaryChapterTitle(result)) {
                                chapterTitles.add(result)
                                index++
                            } else {
                                chFile.delete()
                            }
                        }
                    } catch (_: Throwable) {
                    }

                    if (onProgress != null && totalChapters > 0) {
                        val currentPct = ((0.05f + index.toFloat() / totalChapters * 0.95f) * 100).toInt()
                        if (currentPct >= lastReportedPct + 2 || index == totalChapters) {
                            lastReportedPct = currentPct
                            val msg = "解压入库 $currentPct% ($index/${totalChapters}章)"
                            onProgress(currentPct / 100f, msg)
                        }
                    }
                }
            }
        } catch (_: Throwable) {
        }

        return chapterTitles
    }

    private fun streamParseHtmlChapter(
        input: java.io.InputStream,
        chFile: File,
        fallbackTitle: String,
        maxBytes: Int = 1024 * 1024,
        onImage: ((String) -> String?)? = null
    ): String? {
        val titleBuf = StringBuilder(64)
        val firstLineBuf = StringBuilder(64)
        var writtenCount = 0
        var totalRead = 0
        var consecutiveNewlines = 0

        var inTag = false
        val currentTagName = StringBuilder(16)
        var readingTagName = false
        var isClosingTag = false
        var skipTagContent = false
        var inTitleTag = false
        var inHeadingTag = false
        var titleCaptured = false
        val imageTagBuffer = StringBuilder(128)

        fun decodeEntity(entity: String): Char {
            if (entity.length > 1 && entity[0] == '#') {
                val code = if (entity.length > 2 && (entity[1] == 'x' || entity[1] == 'X')) {
                    entity.substring(2).toIntOrNull(16)
                } else {
                    entity.substring(1).toIntOrNull(10)
                }
                if (code != null && code in 0..0x10FFFF) {
                    return code.toChar()
                }
                return '?'
            }
            return when (entity.lowercase()) {
                "amp" -> '&'
                "lt" -> '<'
                "gt" -> '>'
                "quot" -> '"'
                "apos" -> '\''
                "nbsp" -> '\u00A0'
                "ldquo" -> '\u201C'
                "rdquo" -> '\u201D'
                "lsquo" -> '\u2018'
                "rsquo" -> '\u2019'
                "hellip" -> '\u2026'
                "mdash" -> '\u2014'
                "ndash" -> '\u2013'
                "middot" -> '\u00B7'
                "bull" -> '\u2022'
                "copy" -> '\u00A9'
                "reg" -> '\u00AE'
                "trade" -> '\u2122'
                "deg" -> '\u00B0'
                "times" -> '\u00D7'
                "divide" -> '\u00F7'
                "not" -> '\u00AC'
                "laquo" -> '\u00AB'
                "raquo" -> '\u00BB'
                "prime" -> '\u2032'
                "prime" -> '\u2033'
                "ensp" -> '\u2002'
                "emsp" -> '\u2003'
                "thinsp" -> '\u2009'
                "zwnj" -> '\u200C'
                "zwj" -> '\u200D'
                else -> '?'
            }
        }

        try {
            input.bufferedReader(Charsets.UTF_8).use { reader ->
                chFile.outputStream().bufferedWriter(Charsets.UTF_8).use { writer ->
                    while (true) {
                        val c = reader.read()
                        if (c == -1 || totalRead >= maxBytes) break
                        totalRead++
                        val ch = c.toChar()

                        if (inTag) {
                            if (imageTagBuffer.length < 512) imageTagBuffer.append(ch)
                            if (ch == '>') {
                                inTag = false
                                readingTagName = false
                                val tag = currentTagName.toString().trim().lowercase().removeSuffix("/")
                                if (!isClosingTag && tag == "img") {
                                    val src = Regex("""(?i)\bsrc\s*=\s*(['\"])(.*?)\1""")
                                        .find(imageTagBuffer.toString())?.groupValues?.get(2)
                                    val marker = src?.let { onImage?.invoke(it) }
                                    if (!marker.isNullOrBlank()) {
                                        writer.write('\n'.code)
                                        writer.write(marker)
                                        writer.write('\n'.code)
                                        writtenCount += marker.length + 2
                                        consecutiveNewlines = 1
                                    }
                                }
                                imageTagBuffer.clear()

                                if (isClosingTag) {
                                    if (tag == "style" || tag == "script" || tag == "head") {
                                        skipTagContent = false
                                    } else if (tag == "title") {
                                        inTitleTag = false
                                        if (titleBuf.isNotBlank() && titleBuf.toString() != fallbackTitle) {
                                            titleCaptured = true
                                        }
                                    } else if (tag.length == 2 && tag[0] == 'h' && tag[1] in '1'..'6') {
                                        inHeadingTag = false
                                        if (!titleCaptured && titleBuf.isNotBlank()) {
                                            titleCaptured = true
                                        }
                                        writer.write('\n'.code)
                                        consecutiveNewlines = 1
                                    } else if (tag in setOf("p", "div", "br", "li", "tr", "section", "article")) {
                                        if (consecutiveNewlines < 2 && writtenCount > 0) {
                                            writer.write('\n'.code)
                                            consecutiveNewlines++
                                            writtenCount++
                                        }
                                    }
                                } else {
                                    imageTagBuffer.clear()
                                    if (tag == "style" || tag == "script" || tag == "head") {
                                        skipTagContent = true
                                    } else if (tag == "title" && !titleCaptured) {
                                        inTitleTag = true
                                        titleBuf.clear()
                                    } else if (tag.length == 2 && tag[0] == 'h' && tag[1] in '1'..'6') {
                                        if (!titleCaptured) {
                                            inHeadingTag = true
                                            titleBuf.clear()
                                        }
                                        if (consecutiveNewlines < 2 && writtenCount > 0) {
                                            writer.write('\n'.code)
                                            consecutiveNewlines++
                                            writtenCount++
                                        }
                                    } else if (tag in setOf("p", "div", "br", "li", "tr", "section", "article")) {
                                        if (consecutiveNewlines < 2 && writtenCount > 0) {
                                            writer.write('\n'.code)
                                            consecutiveNewlines++
                                            writtenCount++
                                        }
                                    }
                                }
                                currentTagName.clear()
                            } else if (readingTagName) {
                                when {
                                    currentTagName.isEmpty() && ch == '/' -> {
                                        isClosingTag = true
                                    }
                                    ch.isWhitespace() || ch == '/' -> readingTagName = false
                                    currentTagName.length < 16 -> currentTagName.append(ch)
                                }
                            }
                            continue
                        }

                        if (ch == '<') {
                            inTag = true
                            readingTagName = true
                            isClosingTag = false
                            currentTagName.clear()
                            imageTagBuffer.clear()
                            continue
                        }

                        if (skipTagContent) {
                            continue
                        }

                        val charToWrite: Char = if (ch == '&') {
                            val eb = StringBuilder(8)
                            var ec = reader.read()
                            totalRead++
                            while (ec != -1 && ec.toChar() != ';' && eb.length < 8 && !ec.toChar().isWhitespace() && ec.toChar() != '<') {
                                eb.append(ec.toChar())
                                ec = reader.read()
                                totalRead++
                            }
                            if (ec != -1 && ec.toChar() == '<') {
                                inTag = true
                                readingTagName = true
                                isClosingTag = false
                                currentTagName.clear()
                                imageTagBuffer.clear()
                            }
                            decodeEntity(eb.toString())
                        } else {
                            ch
                        }

                        if (inTitleTag || inHeadingTag) {
                            if (titleBuf.length < 80 && charToWrite != '\n' && charToWrite != '\r') {
                                titleBuf.append(charToWrite)
                            }
                        }

                        if (charToWrite == '\n' || charToWrite == '\r') {
                            if (consecutiveNewlines < 2 && writtenCount > 0) {
                                writer.write('\n'.code)
                                consecutiveNewlines++
                                writtenCount++
                            }
                        } else if (charToWrite.isWhitespace()) {
                            if (consecutiveNewlines == 0 && writtenCount > 0) {
                                writer.write(' '.code)
                                writtenCount++
                            }
                        } else {
                            if (firstLineBuf.length < 40 && charToWrite != '\n' && charToWrite != '\r') {
                                firstLineBuf.append(charToWrite)
                            }
                            writer.write(charToWrite.code)
                            writtenCount++
                            consecutiveNewlines = 0
                        }
                    }
                }
            }
        } catch (_: Throwable) {}

        val t = titleBuf.toString().trim()
        val fl = firstLineBuf.toString().trim()
        val finalTitle = when {
            t.isNotBlank() && t != "封面" && t != "cover" && !t.contains("html", ignoreCase = true) -> t
            fl.isNotBlank() && (fl.startsWith("第") || fl.contains("章") || fl.contains("节")) -> fl
            fallbackTitle.isNotBlank() -> fallbackTitle
            fl.isNotBlank() -> fl
            else -> "正文"
        }

        return if (writtenCount > 0) finalTitle else null
    }

    private fun streamExtractChaptersSimple(
        epubFile: File, chDir: File, imageDir: File,
        onProgress: ((Float) -> Unit)? = null
    ): List<String> {
        val chapterTitles = mutableListOf<String>()

        try {
            ZipFile(epubFile).use { zip ->
                data class ChapterEntry(val num: Int, val name: String)
                val chapterEntries = mutableListOf<ChapterEntry>()
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val name = entries.nextElement().name
                    val lower = name.lowercase()
                    val match = Regex("""(?:.*/)?chapter(\d+)\.x?html?""").find(lower)
                    if (match != null) {
                        val num = match.groupValues[1].toIntOrNull() ?: continue
                        chapterEntries.add(ChapterEntry(num, name))
                    }
                }
                chapterEntries.sortBy { it.num }

                if (chapterEntries.isEmpty()) return@use emptyList<String>()

                onProgress?.invoke(0.03f)

                val total = chapterEntries.size
                var index = 0
                val imageExtractor = EpubImageExtractor(zip, imageDir)
                for ((_, entryName) in chapterEntries) {
                    try {
                        val html = zip.getInputStream(zip.getEntry(entryName))
                            .bufferedReader(Charsets.UTF_8).use { it.readText() }
                        val markedHtml = replaceEpubImageTags(html, entryName, index, imageExtractor)
                        val (title, body) = extractTitleAndBody(markedHtml, "第${index + 1}章")
                        if (body.isNotBlank()) {
                            val chFile = File(chDir, index.toString().padStart(5, '0') + ".txt")
                            chFile.writeText(body)
                            chapterTitles.add(title)
                            index++
                        }
                    } catch (_: Exception) {
                    }

                    if (index % 10 == 0) System.gc()

                    if (onProgress != null && total > 0) {
                        onProgress(0.03f + index.toFloat() / total * 0.97f)
                    }
                }
            }
        } catch (_: Exception) {
        }

        return chapterTitles
    }

    private fun replaceEpubImageTags(
        xhtml: String,
        chapterPath: String,
        chapterIndex: Int,
        extractor: EpubImageExtractor
    ): String = extractor.replaceImageTags(xhtml, chapterIndex, chapterPath)

    private fun extractTitleAndBody(html: String, fallbackTitle: String): Pair<String, String> {
        var title = fallbackTitle
        val titleMatch = Regex("""<title[^>]*>(.*?)</title>""", RegexOption.IGNORE_CASE).find(html)
        if (titleMatch != null) {
            val t = titleMatch.groupValues[1].trim()
            if (t.isNotBlank() && t != "封面") title = t
        } else {
            val hMatch = Regex("""<h[1-6][^>]*>(.*?)</h[1-6]>""", RegexOption.IGNORE_CASE).find(html)
            if (hMatch != null) {
                val t = hMatch.groupValues[1].trim()
                if (t.isNotBlank()) title = t
            }
        }

        val bodyMatch = Regex(
            """<body[^>]*>(.*?)</body>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
        ).find(html)
        val bodyHtml = bodyMatch?.groupValues?.get(1) ?: ""

        if (bodyHtml.isBlank()) return Pair(title, "")

        var text = bodyHtml
            .replace(Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("""</?p[^>]*>""", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("""</?div[^>]*>""", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("""<[^>]+>"""), "")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&#39;", "'")

        text = text.split('\n')
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .joinToString("\n\n")

        return Pair(title, text)
    }

    private fun getIndexFile(context: Context): File {
        val dir = File(context.filesDir, BOOKS_DIR).also { it.mkdirs() }
        return File(dir, "index.json")
    }

    private fun loadIndex(context: Context): List<LocalBook> {
        val file = getIndexFile(context)
        if (!file.exists() || file.length() == 0L) {
            return rebuildIndexFromDisk(context)
        }
        return try {
            val content = file.readText()
            if (content.isBlank()) return rebuildIndexFromDisk(context)
            val arr = JSONArray(content)
            val result = mutableListOf<LocalBook>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val bId = o.optString("bookId", "")
                if (bId.isBlank()) continue
                val cover = o.optString("coverUrl", "").ifBlank { null }
                if (!cover.isNullOrBlank()) {
                    cacheCoverUrl(bId, cover)
                }
                result.add(LocalBook(
                    bookId = bId,
                    title = o.optString("title", o.optString("bookName", "未知书名")),
                    author = o.optString("author", ""),
                    chapterCount = o.optInt("chapterCount", 0),
                    source = o.optString("source", "qimao"),
                    downloadedAt = o.optLong("downloadedAt", 0),
                    pinnedAt = o.optLong("pinnedAt", 0),
                    coverUrl = cover
                ))
            }
            if (result.isEmpty() && hasLocalBooksOnDisk(context)) {
                return rebuildIndexFromDisk(context)
            }
            result.sortedWith(compareByDescending<LocalBook> { it.pinnedAt > 0 }
                .thenByDescending { it.pinnedAt }
                .thenByDescending { it.downloadedAt })
        } catch (_: Throwable) {
            rebuildIndexFromDisk(context)
        }
    }

    private fun hasLocalBooksOnDisk(context: Context): Boolean {
        val booksDir = File(context.filesDir, BOOKS_DIR)
        return booksDir.exists() && booksDir.listFiles { f -> f.isDirectory && File(f, "meta.json").exists() }?.isNotEmpty() == true
    }

    private fun rebuildIndexFromDisk(context: Context): List<LocalBook> {
        val booksDir = File(context.filesDir, BOOKS_DIR)
        if (!booksDir.exists() || !booksDir.isDirectory) return emptyList()
        val dirs = booksDir.listFiles { f -> f.isDirectory } ?: return emptyList()
        val books = mutableListOf<LocalBook>()
        for (d in dirs) {
            val metaFile = File(d, "meta.json")
            if (metaFile.exists() && metaFile.length() > 0) {
                try {
                    val json = JSONObject(metaFile.readText())
                    val bId = json.optString("bookId", d.name)
                    val cover = json.optString("coverUrl", "").ifBlank { null }
                    if (!cover.isNullOrBlank()) {
                        cacheCoverUrl(bId, cover)
                    }
                    books.add(LocalBook(
                        bookId = bId,
                        title = json.optString("title", json.optString("bookName", d.name)),
                        author = json.optString("author", ""),
                        chapterCount = json.optInt("chapterCount", 0),
                        source = json.optString("source", "qimao"),
                        downloadedAt = json.optLong("downloadedAt", d.lastModified()),
                        pinnedAt = json.optLong("pinnedAt", 0),
                        coverUrl = cover
                    ))
                } catch (_: Throwable) {}
            }
        }
        val sorted = books.sortedWith(compareByDescending<LocalBook> { it.pinnedAt > 0 }
            .thenByDescending { it.pinnedAt }
            .thenByDescending { it.downloadedAt })
        if (sorted.isNotEmpty()) {
            saveIndex(context, sorted)
        }
        return sorted
    }

    private fun saveIndex(context: Context, books: List<LocalBook>) {
        val arr = JSONArray()
        for (b in books) {
            arr.put(JSONObject().apply {
                put("bookId", b.bookId)
                put("title", b.title)
                put("author", b.author)
                put("source", b.source)
                put("chapterCount", b.chapterCount)
                put("downloadedAt", b.downloadedAt)
                put("pinnedAt", b.pinnedAt)
                if (!b.coverUrl.isNullOrBlank()) {
                    put("coverUrl", b.coverUrl)
                }
            })
        }
        val targetFile = getIndexFile(context)
        val tmpFile = File(targetFile.parentFile, "index.json.tmp_${System.currentTimeMillis()}")
        try {
            tmpFile.writeText(arr.toString(), Charsets.UTF_8)
            if (!tmpFile.renameTo(targetFile)) {
                tmpFile.copyTo(targetFile, overwrite = true)
                tmpFile.delete()
            }
        } catch (_: Throwable) {
            targetFile.writeText(arr.toString(), Charsets.UTF_8)
        } finally {
            if (tmpFile.exists()) tmpFile.delete()
        }
    }
}
