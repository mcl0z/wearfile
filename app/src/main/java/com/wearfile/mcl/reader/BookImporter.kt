package com.wearfile.mcl.reader

import android.content.Context
import java.io.File
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

object BookImporter {
    private const val ID_PREFIX = "wf_"
    private const val KEEP_BOOKS = 6

    class Imported(val bookId: String, val title: String, val comic: Boolean)

    fun bookId(file: File): String {
        val raw = "${file.absolutePath}|${file.length()}|${file.lastModified()}"
        val hash = MessageDigest.getInstance("SHA-1").digest(raw.toByteArray())
        return ID_PREFIX + hash.take(10).joinToString("") { "%02x".format(it) }
    }

    suspend fun import(
        context: Context, file: File, comic: Boolean, onMessage: (String) -> Unit = {}
    ): Imported {
        val bookId = bookId(file)
        val title = file.nameWithoutExtension.ifBlank { file.name }
        val ext = BookFileFormats.extension(file.name)
        val existing = LocalLibrary.getBookMeta(context, bookId)
        if (existing != null && File(LocalLibrary.getBooksDir(context), bookId).isDirectory) {
            return Imported(bookId, existing.title, existing.source == ComicArchiveReader.SOURCE)
        }
        val job = coroutineContext
        val tmpDir = File(context.cacheDir, "wf_import_$bookId").also { it.deleteRecursively(); it.mkdirs() }
        try {
            when {
                comic -> {
                    onMessage("解析漫画压缩包...")
                    LocalLibrary.deleteBook(context, bookId)
                    LocalLibrary.saveComicArchiveFromFile(context, bookId, title, "", file, null,
                        checkActive = { job.ensureActive() })
                }
                ext == "epub" -> {
                    onMessage("解析 EPUB...")
                    val tmp = File(tmpDir, "book.epub")
                    file.copyTo(tmp, overwrite = true)
                    LocalLibrary.saveEpubFromFile(context, bookId, title, "", tmp, null, source = "epub_import")
                }
                else -> {
                    onMessage("智能解析文本...")
                    LocalLibrary.saveFromTxtFile(context, bookId, title, "", file, null, "txt_import")
                }
            }
        } finally {
            tmpDir.deleteRecursively()
        }
        trim(context, bookId)
        return Imported(bookId, title, comic)
    }

    private fun trim(context: Context, keep: String) {
        val mine = LocalLibrary.getBooks(context).filter { it.bookId.startsWith(ID_PREFIX) && it.bookId != keep }
            .sortedByDescending { it.downloadedAt }
        mine.drop(KEEP_BOOKS - 1).forEach { LocalLibrary.deleteBook(context, it.bookId, clearProgress = false) }
    }
}
