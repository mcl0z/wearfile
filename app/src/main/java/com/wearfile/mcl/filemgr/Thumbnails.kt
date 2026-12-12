package com.wearfile.mcl.filemgr

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File

object Thumbnails {
    private const val TARGET_PX = 96

    private val cache = object : LruCache<String, Bitmap>(4 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val failed = LinkedHashSet<String>()
    private const val MAX_FAILED = 256
    private val gate = Semaphore(2)
    private val requestLocks = Array(16) { Mutex() }

    fun supports(entry: FileEntry): Boolean = entry.isImageFile() || entry.isVideoFile()

    private fun keyOf(entry: FileEntry) = entry.key + "|" + entry.lastModified + "|" + entry.size

    fun peek(entry: FileEntry): Bitmap? = synchronized(this) { cache.get(keyOf(entry)) }

    suspend fun load(entry: FileEntry): Bitmap? {
        val key = keyOf(entry)
        synchronized(this) {
            cache.get(key)?.let { return it }
            if (key in failed) return null
        }
        return requestLocks[(key.hashCode() and Int.MAX_VALUE) % requestLocks.size].withLock {
            gate.withPermit {
                synchronized(this) {
                    cache.get(key)?.let { return@withPermit it }
                    if (key in failed) return@withPermit null
                }
                val bmp = withContext(Dispatchers.IO) {
                    runCatching { if (entry.isVideoFile()) videoFrame(entry.path) else imageFile(entry.path) }.getOrNull()
                }
                synchronized(this) {
                    if (bmp != null) cache.put(key, bmp) else {
                        failed.add(key)
                        if (failed.size > MAX_FAILED) failed.remove(failed.first())
                    }
                }
                bmp
            }
        }
    }

    private fun imageFile(path: String): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val sample = ThumbnailSizing.sample(bounds.outWidth, bounds.outHeight, TARGET_PX)
        return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
            ?.let { centerCrop(it) }
    }

    private fun videoFrame(path: String): Bitmap? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(File(path).absolutePath)
            val frame = if (android.os.Build.VERSION.SDK_INT >= 27) {
                val width = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: TARGET_PX
                val height = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: TARGET_PX
                val (scaledWidth, scaledHeight) = ThumbnailSizing.video(width, height, TARGET_PX)
                r.getScaledFrameAtTime(1_000_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, scaledWidth, scaledHeight)
            } else r.getFrameAtTime(1_000_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            frame?.let { centerCrop(it) }
        } finally {
            runCatching { r.release() }
        }
    }

    private fun centerCrop(src: Bitmap): Bitmap {
        val side = minOf(src.width, src.height)
        val x = (src.width - side) / 2
        val y = (src.height - side) / 2
        val square = Bitmap.createBitmap(src, x, y, side, side)
        val out = if (side > TARGET_PX) Bitmap.createScaledBitmap(square, TARGET_PX, TARGET_PX, true) else square
        if (square !== out) square.recycle()
        if (src !== square && src !== out) src.recycle()
        return out
    }
}
