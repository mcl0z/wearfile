package com.wearfile.mcl.baidu

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import com.wearfile.mcl.filemgr.FileApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

object BaiduDownloads {
    private val lock = Mutex()

    suspend fun enqueue(context: Context, file: BaiduFile): Long = withContext(Dispatchers.IO) {
        val name = BaiduPolicy.safeName(file.name)
        val url = BaiduRepository(context).downloadLink(file)
        lock.withLock {
            val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
                ?: throw IOException("System downloads unavailable")
            val directory = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Downloads directory unavailable")
            val reserved = mutableSetOf<String>()
            manager.query(DownloadManager.Query())?.use { cursor ->
                val column = cursor.getColumnIndex(DownloadManager.COLUMN_LOCAL_URI)
                while (column >= 0 && cursor.moveToNext()) {
                    cursor.getString(column)?.let { reserved += it }
                }
            }
            var target = FileApi.uniqueTarget(directory, name)
            val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
            var suffix = 1
            while (target.exists() || Uri.fromFile(target).toString() in reserved) {
                target = java.io.File(directory, name.substring(0, dot) + " (${suffix++})" + name.substring(dot))
            }
            try {
                manager.enqueue(DownloadManager.Request(Uri.parse(url))
                    .setTitle(target.name)
                    .addRequestHeader("User-Agent", "pan.baidu.com")
                    .setDestinationUri(Uri.fromFile(target))
                    .setAllowedOverMetered(true)
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED))
            } catch (e: Exception) {
                throw IOException("Unable to enqueue download")
            }
        }
    }

    fun openDownloads(context: Context) {
        context.startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
