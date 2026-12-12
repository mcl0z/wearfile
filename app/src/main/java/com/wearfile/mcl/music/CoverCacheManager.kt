package com.wearfile.mcl.music

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.util.Log
import android.util.LruCache
import com.wearfile.mcl.music.Song
import com.wearfile.mcl.music.MusicApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

object CoverCacheManager {

    private const val TAG = "CoverCacheManager"
    private const val MIN_VALID_BYTES = 1024L

    private val memoryCache = object : LruCache<String, Bitmap>(24) {
        override fun sizeOf(key: String, value: Bitmap): Int {
            return 1
        }
    }

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    fun sanitizeId(id: String): String {
        return id.replace(Regex("[^a-zA-Z0-9_-]"), "_")
    }

    fun getSongCacheKey(song: Song): String {
        val platform = song.platform.ifBlank { "unknown" }
        val id = song.id.ifBlank { song.title }
        return "${platform}_${sanitizeId(id)}"
    }

    fun getCoverDir(context: Context): File {
        return File(context.filesDir, "cached_covers").apply {
            if (!exists()) mkdirs()
        }
    }

    fun getCachedCoverFile(context: Context, song: Song): File? {
        val rawUrl = song.coverUrl
        if (!rawUrl.isNullOrBlank()) {
            val cleanPath = if (rawUrl.startsWith("file://")) rawUrl.removePrefix("file://") else rawUrl
            val directFile = File(cleanPath)
            if (directFile.exists() && directFile.length() >= MIN_VALID_BYTES) {
                return directFile
            }
        }

        val scopedFile = File(getCoverDir(context), "${getSongCacheKey(song)}.jpg")
        if (scopedFile.exists() && scopedFile.length() >= MIN_VALID_BYTES) {
            return scopedFile
        }

        val legacyFile = File(getCoverDir(context), "${sanitizeId(song.id)}.jpg")
        return if (legacyFile.exists() && legacyFile.length() >= MIN_VALID_BYTES) legacyFile else null
    }

    suspend fun loadCover(context: Context, song: Song, targetSizePx: Int = 240): Bitmap? = withContext(Dispatchers.IO) {
        val cacheKey = getSongCacheKey(song)

        synchronized(memoryCache) {
            val memBmp = memoryCache.get(cacheKey)
            if (memBmp != null && !memBmp.isRecycled) {
                return@withContext memBmp
            }
        }

        val diskFile = getCachedCoverFile(context, song)
        if (diskFile != null) {
            val bmp = decodeSampledBitmapFromFile(diskFile.absolutePath, targetSizePx)
            if (bmp != null) {
                val squareBmp = cropToSquare(bmp)
                putInMemory(cacheKey, squareBmp)
                return@withContext squareBmp
            }
        }

        val localAudio = song.audioUrl
        if (song.platform == "local" || (localAudio != null && (localAudio.startsWith("/") || localAudio.startsWith("file://")))) {
            val localAudioPath = if (localAudio != null && localAudio.startsWith("file://")) localAudio.removePrefix("file://") else localAudio
            if (!localAudioPath.isNullOrBlank()) {
                val audioFile = File(localAudioPath)
                if (audioFile.exists()) {
                    val extractedBmp = extractEmbeddedPicture(audioFile, targetSizePx)
                    if (extractedBmp != null) {
                        val squareBmp = cropToSquare(extractedBmp)
                        saveToDisk(context, cacheKey, squareBmp)
                        putInMemory(cacheKey, squareBmp)
                        return@withContext squareBmp
                    }
                }
            }
        }

        var coverUrl = song.coverUrl
        if (coverUrl.isNullOrBlank()) {
            if (song.platform == "netease") {
                try {
                    val fetched = MusicApi.fetchNeteaseSongDetail(song.id)
                    if (!fetched.isNullOrBlank()) {
                        coverUrl = fetched
                        song.coverUrl = fetched
                    }
                } catch (_: Exception) {}
            }
        }

        if (coverUrl.isNullOrBlank()) {
            return@withContext null
        }

        var reqUrl = coverUrl.trim()
        if (reqUrl.startsWith("http://") && !reqUrl.contains("127.0.0.1") && !reqUrl.contains("localhost")) {
            reqUrl = reqUrl.replaceFirst("http://", "https://")
        }

        try {
            val reqBuilder = Request.Builder()
                .url(reqUrl)
                .addHeader("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")

            if (reqUrl.contains("hdslb.com") || reqUrl.contains("bilibili.com")) {
                reqBuilder.addHeader("Referer", "https://www.bilibili.com/")
            }

            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.isSuccessful) {
                    val bytes = resp.body?.bytes()
                    if (bytes != null && bytes.size >= MIN_VALID_BYTES) {
                        val bmp = decodeSampledBitmapFromByteArray(bytes, targetSizePx)
                        if (bmp != null) {
                            val squareBmp = cropToSquare(bmp)
                            saveToDisk(context, cacheKey, squareBmp)
                            putInMemory(cacheKey, squareBmp)
                            return@withContext squareBmp
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Network cover download failed for ${song.title}: ${e.message}")
        }

        return@withContext null
    }

    private fun putInMemory(key: String, bmp: Bitmap) {
        synchronized(memoryCache) {
            memoryCache.put(key, bmp)
        }
    }

    private fun saveToDisk(context: Context, cacheKey: String, bmp: Bitmap) {
        try {
            val targetFile = File(getCoverDir(context), "${cacheKey}.jpg")
            val tempFile = File(getCoverDir(context), "${cacheKey}.tmp_${System.currentTimeMillis()}")
            FileOutputStream(tempFile).use { out ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 85, out)
            }
            if (tempFile.exists() && tempFile.length() >= MIN_VALID_BYTES) {
                if (targetFile.exists()) targetFile.delete()
                tempFile.renameTo(targetFile)
            } else {
                tempFile.delete()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to save cover to disk: ${e.message}")
        }
    }

    private fun extractEmbeddedPicture(audioFile: File, targetSizePx: Int): Bitmap? {
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(audioFile.absolutePath)
            val picBytes = mmr.embeddedPicture
            if (picBytes != null && picBytes.isNotEmpty()) {
                decodeSampledBitmapFromByteArray(picBytes, targetSizePx)
            } else null
        } catch (_: Exception) {
            null
        } finally {
            try { mmr.release() } catch (_: Exception) {}
        }
    }

    private fun cropToSquare(bmp: Bitmap): Bitmap {
        if (bmp.width == bmp.height) return bmp
        val minEdge = minOf(bmp.width, bmp.height)
        val xOffset = (bmp.width - minEdge) / 2
        val yOffset = (bmp.height - minEdge) / 2
        val cropped = Bitmap.createBitmap(bmp, xOffset, yOffset, minEdge, minEdge)
        if (cropped != bmp && !bmp.isRecycled) {
            bmp.recycle()
        }
        return cropped
    }

    private fun decodeSampledBitmapFromFile(path: String, targetSize: Int): Bitmap? {
        try {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, options)
            options.inSampleSize = calculateInSampleSize(options, targetSize, targetSize)
            options.inJustDecodeBounds = false
            return BitmapFactory.decodeFile(path, options)
        } catch (_: Exception) {
            return null
        }
    }

    private fun decodeSampledBitmapFromByteArray(bytes: ByteArray, targetSize: Int): Bitmap? {
        try {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            options.inSampleSize = calculateInSampleSize(options, targetSize, targetSize)
            options.inJustDecodeBounds = false
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        } catch (_: Exception) {
            return null
        }
    }

    private fun calculateInSampleSize(options: BitmapFactory.Options, reqWidth: Int, reqHeight: Int): Int {
        val (height: Int, width: Int) = options.run { outHeight to outWidth }
        var inSampleSize = 1
        if (height > reqHeight || width > reqWidth) {
            val halfHeight: Int = height / 2
            val halfWidth: Int = width / 2
            while (halfHeight / inSampleSize >= reqHeight && halfWidth / inSampleSize >= reqWidth) {
                inSampleSize *= 2
            }
        }
        return inSampleSize
    }
}
