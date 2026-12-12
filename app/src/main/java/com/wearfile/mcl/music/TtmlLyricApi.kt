package com.wearfile.mcl.music

import com.wearfile.mcl.music.LyricLine
import com.wearfile.mcl.music.TimedWord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

object TtmlLyricApi {

    private const val BIKONOO_TTML_URL = "https://amlldb.bikonoo.com/ncm-lyrics/%s.ttml"
    private const val NETEASE_LRC_URL = "https://music.163.com/api/song/lyric?id=%s&lv=1&kv=1&tv=-1"

    private val client = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build()

    private val LRC_PATTERN = Pattern.compile("\\[(\\d{2}):(\\d{2}\\.\\d{2,3})\\](.*)")
    private val TTML_P_PATTERN = Pattern.compile("<p\\b([^>]*)>(.*?)</p>", Pattern.CASE_INSENSITIVE or Pattern.DOTALL)
    private val TTML_ATTR_PATTERN = Pattern.compile("(begin|end|dur)=\"([^\"]+)\"", Pattern.CASE_INSENSITIVE)
    private val TTML_TRANSLATION_PATTERN = Pattern.compile("<span\\b[^>]*(ttm:role|role|class)=\"([^\"]*translation[^\"]*)\"[^>]*>(.*?)</span>", Pattern.CASE_INSENSITIVE or Pattern.DOTALL)
    private val TTML_SPAN_PATTERN = Pattern.compile("<span\\b([^>]*)>(.*?)</span>", Pattern.CASE_INSENSITIVE or Pattern.DOTALL)
    private val TTML_TAG_PATTERN = Pattern.compile("<[^>]+>", Pattern.CASE_INSENSITIVE)
    private val PARENTHESIS_PATTERN = Pattern.compile("^(.*?)\\s*[\\(（\\[【]([^\\(\\)（）\\[\\]【】]+)[\\)）\\]】]\\s*$")

    private fun httpGet(url: String, headers: Map<String, String> = emptyMap()): String? {
        return try {
            val reqBuilder = Request.Builder().url(url)
            headers.forEach { (k, v) -> reqBuilder.addHeader(k, v) }
            client.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string() else null
            }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun fetchLyric(songId: String): List<LyricLine> = withContext(Dispatchers.IO) {
        val cleanId = songId.trim()
        if (cleanId.isEmpty()) return@withContext emptyList()

        val ttml = httpGet(String.format(BIKONOO_TTML_URL, cleanId))
        if (!ttml.isNullOrEmpty() && ttml.contains("<tt")) {
            val parsed = parseTtml(ttml)
            if (parsed.isNotEmpty()) {
                return@withContext parsed
            }
        }

        val headers = mapOf(
            "Referer" to "https://music.163.com/",
            "User-Agent" to "Mozilla/5.0"
        )
        val lrcBody = httpGet(String.format(NETEASE_LRC_URL, cleanId), headers)
        if (!lrcBody.isNullOrEmpty()) {
            return@withContext parseNeteaseLyricJson(lrcBody)
        }

        emptyList()
    }

    fun parseTtml(ttml: String): List<LyricLine> {
        val list = mutableListOf<LyricLine>()
        val paragraphMatcher = TTML_P_PATTERN.matcher(ttml)

        while (paragraphMatcher.find()) {
            val attrs = paragraphMatcher.group(1) ?: ""
            val body = paragraphMatcher.group(2) ?: ""

            val beginMs = parseTtmlAttrTime(attrs, "begin")
            var endMs = parseTtmlAttrTime(attrs, "end")
            if (beginMs < 0) continue

            val translation = extractTtmlTranslation(body).takeIf { it.isNotBlank() }
            val timedWords = extractTimedWords(body)
            var mainText = buildTimedWordText(timedWords)

            if (mainText.isBlank()) {
                mainText = cleanupTtmlText(removeTranslationSpan(body))
            }
            if (mainText.isBlank() && translation.isNullOrBlank()) continue

            if (endMs < beginMs && timedWords.isNotEmpty()) {
                endMs = timedWords.last().endTimeMs
            }
            if (endMs < beginMs) {
                endMs = beginMs
            }

            list.add(
                extractParenthesisTranslation(
                    LyricLine(
                        startTimeMs = beginMs,
                        endTimeMs = endMs,
                        text = mainText.ifBlank { translation ?: "" },
                        translation = translation,
                        timedWords = timedWords.takeIf { it.isNotEmpty() }
                    )
                )
            )
        }

        list.sortBy { it.startTimeMs }
        return list
    }

    private fun parseNeteaseLyricJson(jsonStr: String): List<LyricLine> {
        return try {
            val obj = JSONObject(jsonStr)
            val lrcObj = obj.optJSONObject("lrc") ?: return emptyList()
            val lrc = lrcObj.optString("lyric", "")
            if (lrc.isBlank()) return emptyList()

            val tlyricObj = obj.optJSONObject("tlyric")
            val tlyric = tlyricObj?.optString("lyric", "")

            val originLines = parseLrc(lrc)
            if (tlyric.isNullOrBlank()) return originLines

            val transLines = parseLrc(tlyric)
            val transMap = transLines.associate { it.startTimeMs to it.text }

            originLines.map { line ->
                val trans = transMap[line.startTimeMs]
                val mergedLine = if (!trans.isNullOrBlank() && trans != line.text) {
                    line.copy(translation = trans)
                } else {
                    line
                }
                extractParenthesisTranslation(mergedLine)
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun parseLrc(lrc: String, tlyric: String? = null): List<LyricLine> {
        val list = mutableListOf<LyricLine>()
        if (lrc.isBlank()) return list

        lrc.lines().forEach { rawLine ->
            val line = rawLine.trim()
            val m = LRC_PATTERN.matcher(line)
            while (m.find()) {
                val min = m.group(1) ?: "00"
                val sec = m.group(2) ?: "00.00"
                val text = m.group(3)?.trim() ?: ""
                val timeMs = parseTime(min, sec)
                list.add(LyricLine(startTimeMs = timeMs, text = text))
            }
        }
        list.sortBy { it.startTimeMs }

        val transMap = if (!tlyric.isNullOrBlank()) {
            val transLines = parseLrc(tlyric)
            transLines.associate { it.startTimeMs to it.text }
        } else emptyMap()

        return list.map { line ->
            val trans = transMap[line.startTimeMs]
            val mergedLine = if (!trans.isNullOrBlank() && trans != line.text) {
                line.copy(translation = trans)
            } else {
                line
            }
            extractParenthesisTranslation(mergedLine)
        }
    }

    fun extractParenthesisTranslation(line: LyricLine): LyricLine {
        val rawText = line.text.trim()
        val matcher = PARENTHESIS_PATTERN.matcher(rawText)
        if (matcher.matches()) {
            val mainPart = matcher.group(1)?.trim().orEmpty()
            val bracketContent = matcher.group(2)?.trim().orEmpty()

            if (mainPart.isNotEmpty() && bracketContent.isNotEmpty()) {
                val effectiveTrans = if (!line.translation.isNullOrBlank()) {
                    line.translation
                } else {
                    bracketContent
                }
                return line.copy(
                    text = mainPart,
                    translation = effectiveTrans
                )
            }
        }
        return line
    }

    private fun parseTtmlAttrTime(attrs: String, key: String): Long {
        val matcher = TTML_ATTR_PATTERN.matcher(attrs)
        while (matcher.find()) {
            if (key.equals(matcher.group(1), ignoreCase = true)) {
                return parseTtmlTime(matcher.group(2) ?: "")
            }
        }
        return -1L
    }

    private fun parseTtmlTime(timeText: String): Long {
        val value = timeText.trim()
        return try {
            when {
                value.endsWith("ms") -> value.dropLast(2).toLong()
                value.endsWith("s") -> (value.dropLast(1).toFloat() * 1000f).toLong()
                value.matches(Regex("\\d+(\\.\\d+)?")) -> (value.toFloat() * 1000f).toLong()
                value.contains(":") -> {
                    val parts = value.split(":")
                    if (parts.size == 3) {
                        val hour = parts[0].toLong()
                        val min = parts[1].toLong()
                        val sec = parts[2].toFloat()
                        ((hour * 3600 + min * 60) * 1000 + sec * 1000f).toLong()
                    } else if (parts.size == 2) {
                        val min = parts[0].toLong()
                        val sec = parts[1].toFloat()
                        (min * 60 * 1000 + sec * 1000f).toLong()
                    } else -1L
                }
                else -> -1L
            }
        } catch (_: Exception) {
            -1L
        }
    }

    private fun extractTtmlTranslation(body: String): String {
        val matcher = TTML_TRANSLATION_PATTERN.matcher(body)
        return if (matcher.find()) {
            cleanupTtmlText(matcher.group(3) ?: "")
        } else ""
    }

    private fun removeTranslationSpan(body: String): String {
        return TTML_TRANSLATION_PATTERN.matcher(body).replaceAll("")
    }

    private fun cleanupTtmlText(text: String): String {
        var result = text.replace(Regex("(?i)<br\\s*/?>"), "\n")
        result = TTML_TAG_PATTERN.matcher(result).replaceAll("")
        return result.replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&#10;", "\n")
            .replace("&#32;", " ")
            .replace("&nbsp;", " ")
            .replace("&#160;", " ")
            .trim()
    }

    private fun cleanupSpanText(text: String): String {
        var result = text.replace(Regex("(?i)<br\\s*/?>"), " ")
        result = TTML_TAG_PATTERN.matcher(result).replaceAll("")
        result = result.replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&#10;", "\n")
            .replace("&#32;", " ")
            .replace("&nbsp;", " ")
            .replace("&#160;", " ")
        return result.replace(Regex("[\\r\\n]+"), " ")
    }

    private fun extractTimedWords(body: String): List<TimedWord> {
        val words = mutableListOf<TimedWord>()
        val cleanBody = removeTranslationSpan(body)
        val matcher = TTML_SPAN_PATTERN.matcher(cleanBody)
        var lastEnd = 0

        while (matcher.find()) {
            val spanStart = matcher.start()
            val spanEnd = matcher.end()
            val attrs = matcher.group(1) ?: ""
            val rawContent = matcher.group(2) ?: ""

            val wordText = cleanupSpanText(rawContent)
            if (wordText.isEmpty()) continue

            val interSpanText = if (spanStart > lastEnd) cleanBody.substring(lastEnd, spanStart) else ""
            val hasInterSpanSpace = interSpanText.contains(" ") || interSpanText.contains("\t") || interSpanText.contains("\n")

            if (hasInterSpanSpace && words.isNotEmpty()) {
                val prev = words.last()
                if (!prev.text.endsWith(" ")) {
                    words[words.size - 1] = prev.copy(text = prev.text + " ")
                }
            }

            val start = parseTtmlAttrTime(attrs, "begin")
            var end = parseTtmlAttrTime(attrs, "end")
            if (start < 0) continue
            if (end < start) end = start + 200L

            words.add(TimedWord(text = wordText, startTimeMs = start, endTimeMs = end))
            lastEnd = spanEnd
        }

        for (i in 0 until words.size - 1) {
            val curr = words[i]
            val next = words[i + 1]
            val currText = curr.text
            val nextText = next.text

            if (currText.isNotEmpty() && nextText.isNotEmpty()) {
                val lastChar = currText.last()
                val firstChar = nextText.first()
                val isCurrLatin = (lastChar in 'a'..'z') || (lastChar in 'A'..'Z') || (lastChar in '0'..'9') || lastChar == ')' || lastChar == ']' || lastChar == '}' || lastChar == ',' || lastChar == '.' || lastChar == '!' || lastChar == '?'
                val isNextLatin = (firstChar in 'a'..'z') || (firstChar in 'A'..'Z') || (firstChar in '0'..'9') || firstChar == '(' || firstChar == '[' || firstChar == '{'

                if (isCurrLatin && isNextLatin && !currText.endsWith(" ") && !nextText.startsWith(" ")) {
                    words[i] = curr.copy(text = currText + " ")
                }
            }
        }

        return words
    }

    private fun buildTimedWordText(timedWords: List<TimedWord>): String {
        if (timedWords.isEmpty()) return ""
        val sb = StringBuilder()
        for (w in timedWords) {
            sb.append(w.text)
        }
        return sb.toString().trim()
    }

    private fun parseTime(min: String, sec: String): Long {
        return try {
            val minute = min.toInt()
            val second = sec.toFloat()
            (minute * 60 * 1000 + second * 1000f).toLong()
        } catch (_: Exception) {
            0L
        }
    }
}
