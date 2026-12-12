package com.wearfile.mcl.music

import android.content.Context
import com.wearfile.mcl.music.LyricLine
import com.wearfile.mcl.music.Song
import com.wearfile.mcl.music.TimedWord
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

object LyricCacheManager {

    private fun getCacheDir(context: Context): File {
        return File(context.filesDir, "matched_lyrics").apply {
            if (!exists()) mkdirs()
        }
    }

    fun saveLyric(context: Context, song: Song, lyrics: List<LyricLine>) {
        if (lyrics.isEmpty()) return
        try {
            val dir = getCacheDir(context)
            val jsonArray = JSONArray()

            for (line in lyrics) {
                val obj = JSONObject()
                obj.put("timeMs", line.startTimeMs)
                obj.put("endTimeMs", line.endTimeMs)
                obj.put("text", line.text)
                if (line.translation != null) {
                    obj.put("translation", line.translation)
                }

                val words = line.timedWords
                if (!words.isNullOrEmpty()) {
                    val wordsArr = JSONArray()
                    for (w in words) {
                        val wObj = JSONObject()
                        wObj.put("text", w.text)
                        wObj.put("start", w.startTimeMs)
                        wObj.put("end", w.endTimeMs)
                        wordsArr.put(wObj)
                    }
                    obj.put("words", wordsArr)
                }

                jsonArray.put(obj)
            }

            val jsonContent = jsonArray.toString()

            val fileById = File(dir, "${sanitizeFileName(song.id)}.json")
            fileById.writeText(jsonContent)

            val key = normalizeKey(song.title, song.artist)
            if (key.isNotBlank()) {
                val fileByKey = File(dir, "key_${md5(key)}.json")
                fileByKey.writeText(jsonContent)
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun loadLyric(context: Context, song: Song): List<LyricLine>? {
        try {
            val dir = getCacheDir(context)

            val fileById = File(dir, "${sanitizeFileName(song.id)}.json")
            if (fileById.exists() && fileById.length() > 0) {
                val parsed = parseLyricsJson(fileById.readText())
                if (!parsed.isNullOrEmpty()) return parsed
            }

            val key = normalizeKey(song.title, song.artist)
            if (key.isNotBlank()) {
                val fileByKey = File(dir, "key_${md5(key)}.json")
                if (fileByKey.exists() && fileByKey.length() > 0) {
                    val parsed = parseLyricsJson(fileByKey.readText())
                    if (!parsed.isNullOrEmpty()) return parsed
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return null
    }

    fun hasCachedLyric(context: Context, song: Song): Boolean {
        try {
            val dir = getCacheDir(context)
            val fileById = File(dir, "${sanitizeFileName(song.id)}.json")
            if (fileById.exists() && fileById.length() > 0) return true

            val key = normalizeKey(song.title, song.artist)
            if (key.isNotBlank()) {
                val fileByKey = File(dir, "key_${md5(key)}.json")
                if (fileByKey.exists() && fileByKey.length() > 0) return true
            }
        } catch (_: Exception) {}
        return false
    }

    fun hasTtmlWords(lyrics: List<LyricLine>?): Boolean {
        if (lyrics.isNullOrEmpty()) return false
        return lyrics.any { it.timedWords?.isNotEmpty() == true }
    }

    private fun parseLyricsJson(jsonStr: String): List<LyricLine>? {
        return try {
            val jsonArray = JSONArray(jsonStr)
            val list = ArrayList<LyricLine>(jsonArray.length())
            for (i in 0 until jsonArray.length()) {
                val obj = jsonArray.getJSONObject(i)
                val timeMs = obj.optLong("timeMs", 0L)
                val endTimeMs = obj.optLong("endTimeMs", timeMs)
                val text = obj.optString("text", "")
                val translation = if (obj.has("translation")) obj.optString("translation") else null

                val wordsList = if (obj.has("words")) {
                    val wordsArr = obj.optJSONArray("words")
                    if (wordsArr != null && wordsArr.length() > 0) {
                        val wList = ArrayList<TimedWord>(wordsArr.length())
                        for (j in 0 until wordsArr.length()) {
                            val wObj = wordsArr.getJSONObject(j)
                            val wText = wObj.optString("text", "")
                            val wStart = wObj.optLong("start", timeMs)
                            val wEnd = wObj.optLong("end", endTimeMs)
                            if (wText.isNotEmpty()) {
                                wList.add(TimedWord(text = wText, startTimeMs = wStart, endTimeMs = wEnd))
                            }
                        }
                        if (wList.isNotEmpty()) wList else null
                    } else null
                } else null

                if (text.isNotBlank()) {
                    list.add(
                        LyricLine(
                            startTimeMs = timeMs,
                            endTimeMs = endTimeMs,
                            text = text,
                            translation = translation,
                            timedWords = wordsList
                        )
                    )
                }
            }
            if (list.isNotEmpty()) list else null
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    private fun sanitizeFileName(name: String): String {
        return name.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(64)
    }

    fun cleanTitle(title: String): String {
        return title
            .replace(Regex("""【.*?】|\[.*?\]|\(.*?\)|（.*?）"""), " ")
            .replace(Regex("(?i)official|video|audio|lyrics|mv|hd|4k|1080p|60fps|remix|live|flac|mp3|伴奏|完整版|高音质|原版"), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .ifBlank { title.trim() }
    }

    private fun normalizeKey(title: String, artist: String): String {
        val cleanT = cleanTitle(title).lowercase()
        val cleanA = artist.replace(Regex("(?i)official|artist|unknown|未知"), "").trim().lowercase()
        return "$cleanT#$cleanA"
    }

    private fun md5(input: String): String {
        val md = MessageDigest.getInstance("MD5")
        val bytes = md.digest(input.toByteArray())
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
