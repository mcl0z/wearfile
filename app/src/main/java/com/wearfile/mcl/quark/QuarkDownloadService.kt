package com.wearfile.mcl.quark

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Environment
import android.os.IBinder
import android.os.PowerManager
import android.os.StatFs
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.wearfile.mcl.MainActivity
import com.wearfile.mcl.R
import com.wearfile.mcl.filemgr.FileApi
import com.wearfile.mcl.filemgr.search.SearchIndex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class QuarkTransfer(val name: String, val progress: Float, val queued: Int, val result: String? = null)

class QuarkDownloadService : Service() {
    companion object {
        private const val STOP = "quark.stop"
        private const val CHANNEL = "quark_downloads"
        private const val NOTIFICATION = 3102
        private val mutable = MutableStateFlow<QuarkTransfer?>(null)
        val status = mutable.asStateFlow()
        fun enqueue(context: Context, file: QuarkFile) {
            QuarkProtocol.safeName(file.name)
            require(!file.directory && file.id.isNotBlank())
            ContextCompat.startForegroundService(context, Intent(context, QuarkDownloadService::class.java)
                .putExtra("id", file.id).putExtra("name", file.name).putExtra("size", file.size))
        }
        fun stop(context: Context) { context.stopService(Intent(context, QuarkDownloadService::class.java)) }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = Channel<QuarkFile>(16)
    @Volatile private var activeCall: Call? = null
    private val pending = AtomicInteger()
    private var completed = false
    private var latestStartId = 0
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.quark_title), NotificationManager.IMPORTANCE_LOW))
        scope.launch {
            for (file in queue) {
                pending.decrementAndGet()
                val wake = (getSystemService(POWER_SERVICE) as PowerManager)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "wearfile:quark-download")
                try {
                    wake.acquire(2 * 60 * 60 * 1000L)
                    publish(file.name, -1f)
                    transfer(file)
                    SearchIndex.invalidate()
                    publish(file.name, 1f, "done")
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) {
                    currentCoroutineContext().ensureActive()
                    publish(file.name, -1f, "failed")
                }
                finally { if (wake.isHeld) wake.release() }
                kotlinx.coroutines.withContext(Dispatchers.Main) {
                    if (pending.get() == 0) completed = stopSelfResult(latestStartId)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) { stopSelf(); return START_NOT_STICKY }
        latestStartId = startId
        startForeground(NOTIFICATION, notification(getString(R.string.quark_download), -1f))
        val id = intent?.getStringExtra("id")
        val name = intent?.getStringExtra("name")
        if (id.isNullOrBlank() || name == null) { stopSelf(startId); return START_NOT_STICKY }
        try { QuarkProtocol.safeName(name) } catch (_: Exception) { stopSelf(startId); return START_NOT_STICKY }
        completed = false
        pending.incrementAndGet()
        if (!queue.trySend(QuarkFile(id, name, false, intent.getLongExtra("size", 0))).isSuccess) {
            pending.decrementAndGet()
            android.widget.Toast.makeText(this, R.string.quark_queue_full, android.widget.Toast.LENGTH_LONG).show()
        }
        return START_NOT_STICKY
    }

    private fun publish(name: String, progress: Float, result: String? = null) {
        mutable.value = QuarkTransfer(name, progress, pending.get(), result)
        val text = when (result) { "done" -> getString(R.string.quark_download_done); "failed" -> getString(R.string.quark_download_failed); else -> name }
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION, notification(text, progress))
    }

    private fun notification(text: String, progress: Float): android.app.Notification {
        val cancel = PendingIntent.getService(this, 0, Intent(this, QuarkDownloadService::class.java).setAction(STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(getString(R.string.quark_title)).setContentText(text).setContentIntent(open)
            .setOnlyAlertOnce(true).setOngoing(true).setProgress(100, (progress.coerceAtLeast(0f) * 100).toInt(), progress < 0)
            .addAction(0, getString(R.string.quark_cancel_download), cancel).build()
    }

    private suspend fun transfer(file: QuarkFile) {
        val directory = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val link = QuarkRepository(this).download(file)
        QuarkTransferEngine(QuarkRepository.http).save(file, link.url, link.cookies, directory,
            availableBytes = { StatFs(directory.path).availableBytes },
            activeCall = { activeCall = it }, progress = { publish(file.name, it) })
    }

    override fun onDestroy() {
        scope.cancel(); queue.close()
        activeCall?.cancel()
        if (!completed) mutable.value = mutable.value?.let { QuarkTransfer(it.name, it.progress, 0, "cancelled") }
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}
