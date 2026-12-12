package com.wearfile.mcl.reader

import com.github.junrar.Archive
import com.github.junrar.ArchiveOptions
import com.github.junrar.rarfile.rar5.Rar5MainHeader
import net.lingala.zip4j.ZipFile
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.Locale
import java.util.concurrent.CancellationException

class ComicArchiveException(message: String, cause: Throwable? = null) : IOException(message, cause)

object ComicArchiveReader {
    const val SOURCE = "comic_import"
    val imageExtensions = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")
    private const val MAX_ENTRIES = 10000
    private const val MAX_PAGES = 5000
    private const val MAX_PAGE_BYTES = 32L * 1024 * 1024
    private const val MAX_EXPANDED_BYTES = 512L * 1024 * 1024
    private const val MAX_DICTIONARY_BYTES = 32L * 1024 * 1024
    private const val ENCRYPTED = "暂不支持加密漫画压缩包，请先移除密码后导入"

    val naturalOrder: Comparator<String> = Comparator { left, right ->
        val a = left.lowercase(Locale.ROOT)
        val b = right.lowercase(Locale.ROOT)
        var i = 0
        var j = 0
        var result = 0
        while (i < a.length && j < b.length && result == 0) {
            if (a[i] in '0'..'9' && b[j] in '0'..'9') {
                val startA = i
                val startB = j
                while (i < a.length && a[i] in '0'..'9') i++
                while (j < b.length && b[j] in '0'..'9') j++
                val numA = a.substring(startA, i).trimStart('0').ifEmpty { "0" }
                val numB = b.substring(startB, j).trimStart('0').ifEmpty { "0" }
                result = numA.length.compareTo(numB.length)
                if (result == 0) result = numA.compareTo(numB)
                if (result == 0) result = (i - startA).compareTo(j - startB)
            } else {
                result = a[i++].compareTo(b[j++])
            }
        }
        if (result == 0) result = (a.length - i).compareTo(b.length - j)
        if (result == 0) result = left.compareTo(right)
        result
    }

    private fun pageName(raw: String): String? {
        val name = raw.replace('\\', '/')
        val segments = name.trimEnd('/').split('/')
        if (name.startsWith('/') || name.contains('\u0000') ||
            segments.any { it == ".." || it.contains(':') }) {
            throw ComicArchiveException("压缩包含有不安全的文件路径，请重新打包后导入")
        }
        if (segments.any { it.startsWith('.') || it.equals("__MACOSX", true) }) return null
        return name.takeIf { BookFileFormats.extension(it) in imageExtensions }
    }

    private class Budget(private val checkActive: () -> Unit) {
        var total = 0L
        fun sink(delegate: OutputStream, expectedSize: Long): OutputStream {
            if (expectedSize > MAX_PAGE_BYTES) throw ComicArchiveException("压缩包单个文件超过 32 MB，请缩小图片后导入")
            return object : OutputStream() {
                var count = 0L
                override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
                override fun write(b: ByteArray, off: Int, len: Int) {
                    checkActive()
                    count += len
                    total += len
                    if (count > MAX_PAGE_BYTES || total > MAX_EXPANDED_BYTES) {
                        throw ComicArchiveException("压缩包解压后过大（单文件 32 MB，总计 512 MB），请拆分成独立压缩包后导入")
                    }
                    delegate.write(b, off, len)
                }
            }
        }
    }

    fun extract(
        file: File,
        output: File,
        isReadableImage: (File) -> Boolean = ::hasImageSignature,
        checkActive: () -> Unit = {},
        onProgress: (Int, Int) -> Unit = { _, _ -> }
    ): List<File> {
        if (!BookFileFormats.isComic(file.name)) throw ComicArchiveException("请选择 CBZ、CBR、ZIP 或 RAR 漫画压缩包")
        if (file.length() > BookFileFormats.MAX_IMPORT_BYTES) throw ComicArchiveException("漫画压缩包超过 256 MB，请拆分后导入")
        if (file.length() == 0L) throw ComicArchiveException("漫画压缩包为空")
        require(!output.exists()) { "解压目录必须是新目录" }
        if (!output.mkdirs()) throw ComicArchiveException("无法创建漫画缓存，请检查存储空间")
        try {
            val signature = file.inputStream().use { input -> ByteArray(8).also { input.read(it) } }
            val zip = signature[0] == 0x50.toByte() && signature[1] == 0x4b.toByte() &&
                ((signature[2] == 3.toByte() && signature[3] == 4.toByte()) ||
                    (signature[2] == 5.toByte() && signature[3] == 6.toByte()))
            val rar = signature.take(6) == listOf<Byte>(0x52, 0x61, 0x72, 0x21, 0x1a, 0x07)
            val expectsZip = BookFileFormats.extension(file.name) in setOf("cbz", "zip")
            if ((expectsZip && !zip) || (!expectsZip && !rar)) {
                throw ComicArchiveException("漫画压缩包已损坏或格式与扩展名不符（CBZ/ZIP 需 ZIP，CBR/RAR 需 RAR）")
            }
            val budget = Budget(checkActive)
            val candidates = if (zip) extractZip(file, output, budget, checkActive, onProgress)
                else extractRar(file, output, budget, checkActive, onProgress)
            val pages = candidates.filter { page ->
                checkActive()
                val valid = isReadableImage(page)
                if (!valid) page.delete()
                valid
            }
            if (pages.isEmpty()) throw ComicArchiveException("压缩包中没有可显示的图片（支持 JPG、PNG、WebP、GIF、BMP）")
            return pages.mapIndexed { index, page ->
                val target = pageFile(output, index, page.name)
                if (page != target && !page.renameTo(target)) throw ComicArchiveException("无法保存漫画页面，请检查存储空间")
                target
            }
        } catch (e: Exception) {
            output.deleteRecursively()
            if (e is ComicArchiveException || e is CancellationException) throw e
            val causes = generateSequence<Throwable>(e) { it.cause }.toList()
            causes.filterIsInstance<CancellationException>().firstOrNull()?.let { throw it }
            causes.filterIsInstance<ComicArchiveException>().firstOrNull()?.let { throw it }
            val detail = causes.joinToString(" ") { it.javaClass.simpleName + " " + it.message.orEmpty() }.lowercase(Locale.ROOT)
            val message = when {
                "password" in detail || "encrypted" in detail || "decipher" in detail -> ENCRYPTED
                "dictionary" in detail -> "RAR 字典超过手表内存限制（32 MB），请使用较小字典重新打包"
                "unsupported" in detail -> "压缩包使用了暂不支持的压缩方式，请重新打包为 ZIP 或标准 RAR"
                "no space" in detail || "enospc" in detail -> "存储空间不足，无法导入漫画"
                else -> "漫画压缩包已损坏或无法读取，请检查文件后重试"
            }
            throw ComicArchiveException(message, e)
        }
    }

    private fun pageFile(output: File, index: Int, name: String) =
        File(output, index.toString().padStart(5, '0') + "." + BookFileFormats.extension(name))

    private fun extractZip(file: File, output: File, budget: Budget, checkActive: () -> Unit,
                           onProgress: (Int, Int) -> Unit): List<File> = ZipFile(file).use { archive ->
        if (!archive.isValidZipFile) throw ComicArchiveException("ZIP 压缩包已损坏")
        val headers = archive.fileHeaders
        if (headers.size > MAX_ENTRIES) throw ComicArchiveException("压缩包文件数超过 10000，请拆分后导入")
        if (headers.any { it.isEncrypted }) throw ComicArchiveException(ENCRYPTED)
        val selected = headers.mapNotNull { header ->
            checkActive()
            val name = pageName(header.fileName)
            name?.takeUnless { header.isDirectory }?.let { header to it }
        }.sortedWith { a, b -> naturalOrder.compare(a.second, b.second) }
        if (selected.size > MAX_PAGES) throw ComicArchiveException("漫画超过 5000 页，请拆分后导入")
        selected.mapIndexed { index, (header, name) ->
            checkActive()
            val target = pageFile(output, index, name)
            archive.getInputStream(header).use { input -> target.outputStream().use { stream ->
                input.copyTo(budget.sink(stream, header.uncompressedSize), 64 * 1024)
            } }
            onProgress(index + 1, selected.size)
            target
        }
    }

    private fun extractRar(file: File, output: File, budget: Budget, checkActive: () -> Unit,
                           onProgress: (Int, Int) -> Unit): List<File> {
        val options = ArchiveOptions.builder().maxDictionarySize(MAX_DICTIONARY_BYTES).build()
        return Archive(file, options).use { archive ->
            if (archive.isPasswordProtected) throw ComicArchiveException(ENCRYPTED)
            if (archive.hasBrokenHeaders()) throw ComicArchiveException("RAR 压缩包头已损坏")
            val headers = archive.fileHeaders
            if (headers.size > MAX_ENTRIES) throw ComicArchiveException("压缩包文件数超过 10000，请拆分后导入")
            if (archive.mainHeader?.isMultiVolume == true ||
                archive.headers.filterIsInstance<Rar5MainHeader>().any { it.isVolume || it.isNextVolume } ||
                headers.any { it.isSplitBefore || it.isSplitAfter }) {
                throw ComicArchiveException("暂不支持多卷 RAR，请合并为单个压缩包后导入")
            }
            val selected = headers.mapNotNull { header ->
                checkActive()
                val name = pageName(header.fileName)
                name?.takeUnless { header.isDirectory || header.redirection != null }?.let { header to it }
            }.sortedWith { a, b -> naturalOrder.compare(a.second, b.second) }
            if (selected.size > MAX_PAGES) throw ComicArchiveException("漫画超过 5000 页，请拆分后导入")
            val targets = selected.mapIndexed { index, (header, name) -> header to pageFile(output, index, name) }.toMap()
            var completed = 0
            for (header in headers) {
                checkActive()
                if (header.isDirectory || header.redirection != null) continue
                val target = targets[header]
                val discard = object : OutputStream() {
                    override fun write(b: Int) {}
                    override fun write(b: ByteArray, off: Int, len: Int) {}
                }
                (target?.outputStream() ?: discard).use { stream ->
                    archive.extractFile(header, budget.sink(stream, header.fullUnpackSize))
                }
                if (target != null) onProgress(++completed, selected.size)
            }
            selected.map { targets.getValue(it.first) }
        }
    }

    private fun hasImageSignature(file: File): Boolean {
        val bytes = file.inputStream().use { input -> ByteArray(12).also { input.read(it) } }
        fun ascii(start: Int, value: String) = value.indices.all { bytes[start + it] == value[it].code.toByte() }
        return when (BookFileFormats.extension(file.name)) {
            "jpg", "jpeg" -> bytes[0] == 0xff.toByte() && bytes[1] == 0xd8.toByte() && bytes[2] == 0xff.toByte()
            "png" -> bytes[0] == 0x89.toByte() && ascii(1, "PNG\r\n\u001a\n")
            "webp" -> ascii(0, "RIFF") && ascii(8, "WEBP")
            "gif" -> ascii(0, "GIF87a") || ascii(0, "GIF89a")
            "bmp" -> ascii(0, "BM")
            else -> false
        }
    }
}
