package com.wearfile.mcl.reader

import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.zip.ZipFile

internal class EpubImageExtractor(
    private val zip: ZipFile,
    private val imageRoot: File,
    private val maxImageBytes: Long = 6L * 1024 * 1024,
    private val maxTotalBytes: Long = 32L * 1024 * 1024,
    private val maxImages: Int = 256
) {
    private var totalBytes = 0L
    private var imageCount = 0
    private val perChapterCount = HashMap<Int, Int>()

    fun replaceImageTags(xhtml: String, chapterIndex: Int, chapterPath: String): String {
        val imgTag = Regex("<img\\b[^>]*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val srcAttr = Regex("""(?i)\bsrc\s*=\s*(['\"])(.*?)\1""")
        return imgTag.replace(xhtml) { match ->
            val src = srcAttr.find(match.value)?.groupValues?.get(2) ?: return@replace ""
            extract(src, chapterIndex, chapterPath)?.let { "\n$it\n" } ?: ""
        }
    }

    fun extract(src: String, chapterIndex: Int, chapterPath: String): String? {
        val source = decodeBasicEntities(src.trim())
        if (source.isBlank() || source.startsWith("//") || source.startsWith("#") ||
            source.startsWith("data:", ignoreCase = true) ||
            Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(source)) return null

        val entryPath = runCatching { EpubPackageParser.resolvePackagePath(chapterPath, source) }.getOrNull() ?: return null
        val entry = zip.getEntry(entryPath) ?: return null
        if (entry.isDirectory || entry.size == 0L || entry.size > maxImageBytes || imageCount >= maxImages) return null

        val extension = entryPath.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val mediaExt = when (extension) {
            "jpg", "jpeg", "png", "gif", "webp" -> extension
            "svg" -> return null
            else -> return null
        }
        val chapterDir = File(imageRoot, chapterIndex.toString().padStart(5, '0'))
        if (!chapterDir.exists() && !chapterDir.mkdirs()) return null
        val ordinal = perChapterCount[chapterIndex] ?: 0
        val filename = "img_${ordinal.toString().padStart(3, '0')}.$mediaExt"
        val output = File(chapterDir, filename)
        var written = 0L
        try {
            zip.getInputStream(entry).use { input ->
                FileOutputStream(output).use { out ->
                    val buffer = ByteArray(8 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        written += count
                        if (written > maxImageBytes || totalBytes + written > maxTotalBytes) {
                            output.delete()
                            return null
                        }
                        out.write(buffer, 0, count)
                    }
                }
            }
        } catch (_: Exception) {
            output.delete()
            return null
        }
        if (written <= 0) {
            output.delete()
            return null
        }
        totalBytes += written
        imageCount++
        perChapterCount[chapterIndex] = ordinal + 1
        val relativePath = chapterDir.name + "/" + filename
        return "$MARKER_PREFIX$relativePath$MARKER_SUFFIX"
    }

    companion object {
        const val MARKER_PREFIX = "[[H2EPUB_IMAGE:"
        const val MARKER_SUFFIX = "]]"
        val markerRegex = Regex("\\[\\[H2EPUB_IMAGE:([0-9]{5}/img_[0-9]{3}\\.(?:jpg|jpeg|png|gif|webp))]]", RegexOption.IGNORE_CASE)

        fun decodeBasicEntities(value: String): String = value
            .replace("&amp;", "&", ignoreCase = true)
            .replace("&quot;", "\"", ignoreCase = true)
            .replace("&#39;", "'", ignoreCase = true)
            .replace("&apos;", "'", ignoreCase = true)
    }
}
