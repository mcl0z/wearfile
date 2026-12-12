package com.wearfile.mcl.reader

import java.io.File
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.Charset
import java.nio.charset.CharsetDecoder
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

object TextEncodingHelper {

    private const val MAX_INMEMORY_BYTES = 8L * 1024 * 1024

    val CHARSET_GB18030: Charset by lazy {
        try {
            Charset.forName("GB18030")
        } catch (_: Throwable) {
            try {
                Charset.forName("GBK")
            } catch (_: Throwable) {
                Charset.forName("GB2312")
            }
        }
    }

    val CHARSET_BIG5: Charset by lazy {
        try {
            Charset.forName("Big5")
        } catch (_: Throwable) {
            StandardCharsets.UTF_8
        }
    }

    fun detectCharset(file: File): Charset {
        if (!file.exists() || file.length() == 0L) return StandardCharsets.UTF_8
        val sampleSize = minOf(file.length(), 64 * 1024L).toInt()
        val buffer = ByteArray(sampleSize)
        val readBytes = file.inputStream().use { it.read(buffer, 0, sampleSize) }
        if (readBytes <= 0) return StandardCharsets.UTF_8
        return detectCharset(buffer, readBytes)
    }

    fun detectCharset(bytes: ByteArray, length: Int = bytes.size): Charset {
        val len = minOf(bytes.size, length)
        if (len < 2) return StandardCharsets.UTF_8

        if (len >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return StandardCharsets.UTF_8
        }
        if (len >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return StandardCharsets.UTF_16LE
        }
        if (len >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return StandardCharsets.UTF_16BE
        }

        val candidates = listOf(
            StandardCharsets.UTF_8,
            CHARSET_GB18030,
            CHARSET_BIG5
        )

        var bestCharset = StandardCharsets.UTF_8
        var highestScore = Double.NEGATIVE_INFINITY

        for (charset in candidates) {
            val score = scoreCharset(bytes, len, charset)
            if (score > highestScore) {
                highestScore = score
                bestCharset = charset
            }
        }

        return bestCharset
    }

    private fun scoreCharset(bytes: ByteArray, length: Int, charset: Charset): Double {
        return try {
            val decoder: CharsetDecoder = charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE)
                .replaceWith("\uFFFD")

            val byteBuf = ByteBuffer.wrap(bytes, 0, length)
            val charBuf = CharBuffer.allocate(length * 2)
            decoder.decode(byteBuf, charBuf, true)
            charBuf.flip()

            val text = charBuf.toString()
            if (text.isEmpty()) return -100.0

            var chineseCount = 0
            var punctuationCount = 0
            var asciiAlphaCount = 0
            var replacementCount = 0
            var weirdSymbolCount = 0

            for (i in 0 until text.length) {
                val c = text[i]
                when {
                    c == '\uFFFD' || c == '?' -> replacementCount++
                    c in '\u4E00'..'\u9FA5' -> chineseCount++
                    c in "，。！？“”‘’《》【】…—（）()、；：\n\r\t " -> punctuationCount++
                    (c in 'a'..'z') || (c in 'A'..'Z') || (c in '0'..'9') -> asciiAlphaCount++
                    c.isISOControl() && c != '\n' && c != '\r' && c != '\t' -> weirdSymbolCount++
                    c in '\u0080'..'\u024F' -> weirdSymbolCount++
                }
            }

            val total = text.length.toDouble()
            val score = (chineseCount * 4.0 + punctuationCount * 2.0 + asciiAlphaCount * 1.0
                    - replacementCount * 15.0 - weirdSymbolCount * 8.0) / total

            score
        } catch (_: Throwable) {
            -1000.0
        }
    }

    fun forEachLineAuto(file: File, maxLineLength: Int = 16384, onLine: (String) -> Unit) {
        val charset = detectCharset(file)
        file.reader(charset).buffered().use { reader ->
            val sb = StringBuilder(256)
            val cbuf = CharArray(4096)
            var n: Int
            var isFirstLine = true
            while (reader.read(cbuf).also { n = it } != -1) {
                for (i in 0 until n) {
                    val c = cbuf[i]
                    if (c == '\n') {
                        var line = sb.toString()
                        sb.setLength(0)
                        if (line.endsWith('\r')) {
                            line = line.substring(0, line.length - 1)
                        }
                        if (isFirstLine && line.isNotEmpty() && line[0] == '\uFEFF') {
                            line = line.substring(1)
                        }
                        isFirstLine = false
                        onLine(line)
                    } else if (c == '\r') {
                        if (sb.length >= maxLineLength) {
                            var line = sb.toString()
                            sb.setLength(0)
                            if (isFirstLine && line.isNotEmpty() && line[0] == '\uFEFF') {
                                line = line.substring(1)
                            }
                            isFirstLine = false
                            onLine(line)
                        } else {
                            sb.append(c)
                        }
                    } else {
                        sb.append(c)
                        if (sb.length >= maxLineLength) {
                            var line = sb.toString()
                            sb.setLength(0)
                            if (isFirstLine && line.isNotEmpty() && line[0] == '\uFEFF') {
                                line = line.substring(1)
                            }
                            isFirstLine = false
                            onLine(line)
                        }
                    }
                }
            }
            if (sb.isNotEmpty()) {
                var line = sb.toString()
                if (line.endsWith('\r')) line = line.substring(0, line.length - 1)
                if (isFirstLine && line.isNotEmpty() && line[0] == '\uFEFF') {
                    line = line.substring(1)
                }
                onLine(line)
            }
        }
    }

    fun readTextAuto(file: File): String {
        if (file.length() > MAX_INMEMORY_BYTES) {
            val sb = StringBuilder()
            forEachLineAuto(file) { line ->
                if (sb.isNotEmpty()) sb.append('\n')
                sb.append(line)
            }
            return sb.toString()
        }
        val charset = detectCharset(file)
        val text = file.readText(charset)
        return if (text.isNotEmpty() && text[0] == '\uFEFF') text.substring(1) else text
    }

    fun parseTxtChaptersStreaming(
        file: File,
        defaultTitle: String,
        onChapter: (index: Int, title: String, content: String) -> Unit
    ): Int {
        val chapterRegex = Regex(
            """^\s*(第\s*[0-9零一二三四五六七八九十百千万]+\s*[章回节卷集部篇折].*|Chapter\s*\d+.*|CHAPTER\s*\d+.*|Section\s*\d+.*|序[章言]?.*|楔子.*|引子.*|尾声.*|终章.*|后记.*|番外.*|前言.*|感言.*|完本感言.*|写在最后.*|\d+\s*[.、\s]\s*第?[0-9零一二三四五六七八九十百千万]*[章回节卷]?.*|【\s*第?[0-9零一二三四五六七八九十百千万]+[章回节卷].*】)$""",
            RegexOption.IGNORE_CASE
        )

        var chapterCount = 0
        var currentTitle = defaultTitle.ifBlank { "第1章" }
        var currentContent = StringBuilder()
        var autoPartIndex = 1
        val softChunkChars = 16_000
        val hardChunkChars = 24_000

        fun flushChapter() {
            val contentStr = currentContent.toString()
            if (contentStr.isNotBlank() || chapterCount == 0) {
                onChapter(chapterCount, currentTitle, contentStr)
                chapterCount++
            }
            currentContent.setLength(0)
        }

        forEachLineAuto(file) { line ->
            val trimmed = line.trim()
            val match = chapterRegex.find(trimmed)
            if (match != null && (currentContent.isNotBlank() || chapterCount > 0)) {
                flushChapter()
                currentTitle = match.value.trim()
                autoPartIndex = 1
            } else {
                currentContent.appendLine(line)
                if (currentContent.length >= hardChunkChars ||
                    (currentContent.length >= softChunkChars && trimmed.isEmpty())
                ) {
                    val baseTitle = currentTitle.substringBefore(" (")
                    flushChapter()
                    autoPartIndex++
                    currentTitle = "$baseTitle ($autoPartIndex)"
                }
            }
        }

        flushChapter()
        return chapterCount
    }

    fun parseTxtChapters(file: File, defaultTitle: String): List<LocalChapter> {
        val chapterRegex = Regex(
            """^\s*(第\s*[0-9零一二三四五六七八九十百千万]+\s*[章回节卷集部篇折].*|Chapter\s*\d+.*|CHAPTER\s*\d+.*|Section\s*\d+.*|序[章言]?.*|楔子.*|引子.*|尾声.*|终章.*|后记.*|番外.*|前言.*|感言.*|完本感言.*|写在最后.*|\d+\s*[.、\s]\s*第?[0-9零一二三四五六七八九十百千万]*[章回节卷]?.*|【\s*第?[0-9零一二三四五六七八九十百千万]+[章回节卷].*】)$""",
            RegexOption.IGNORE_CASE
        )

        val chapters = mutableListOf<LocalChapter>()
        var currentTitle = defaultTitle.ifBlank { "第1章" }
        var currentContent = StringBuilder()

        forEachLineAuto(file) { line ->
            val trimmed = line.trim()
            val match = chapterRegex.find(trimmed)
            if (match != null && (currentContent.isNotBlank() || chapters.isNotEmpty())) {
                if (currentContent.isNotBlank()) {
                    chapters += LocalChapter(currentTitle, currentContent.toString())
                }
                currentTitle = match.value.trim()
                currentContent = StringBuilder()
            } else {
                currentContent.appendLine(line)
            }
        }

        if (currentContent.isNotBlank() || chapters.isEmpty()) {
            chapters += LocalChapter(currentTitle, currentContent.toString())
        }

        if (chapters.size == 1 && chapters[0].content.length > 8000) {
            val single = chapters[0]
            val splitted = splitIntoParts(single.title, single.content, 6000)
            if (splitted.isNotEmpty()) {
                return splitted
            }
        }

        return chapters
    }

    private fun splitIntoParts(baseTitle: String, fullText: String, targetPartSize: Int): List<LocalChapter> {
        val lines = fullText.lines()
        val parts = mutableListOf<LocalChapter>()
        var partIndex = 1
        var currentPart = StringBuilder()

        for (line in lines) {
            currentPart.appendLine(line)
            if (currentPart.length >= targetPartSize) {
                parts += LocalChapter("第${partIndex}部分", currentPart.toString())
                partIndex++
                currentPart = StringBuilder()
            }
        }

        if (currentPart.isNotBlank()) {
            parts += LocalChapter("第${partIndex}部分", currentPart.toString())
        }

        return if (parts.isNotEmpty()) parts else listOf(LocalChapter(baseTitle, fullText))
    }
}
