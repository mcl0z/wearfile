package com.wearfile.mcl.remote

import android.content.Context
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.widget.Toast
import com.wearfile.mcl.R
import com.wearfile.mcl.filemgr.search.SearchIndex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException

object RemoteDownloads {
    data class Status(
        val name: String,
        val progress: Float,
        val queued: Int,
        val result: Result? = null
    )
    enum class Result { DONE, FAILED, CANCELLED }

    private class Job(val hostId: String, val file: RemoteFile)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = Channel<Job>(Channel.UNLIMITED)
    private val main = Handler(Looper.getMainLooper())
    private val _status = MutableStateFlow<Status?>(null)
    val status: StateFlow<Status?> = _status.asStateFlow()

    private val pending = java.util.concurrent.atomic.AtomicInteger(0)
    @Volatile private var cancelled = false
    private var started = false

    private fun ensureWorker(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        scope.launch {
            for (job in queue) {
                pending.decrementAndGet()
                run(app, job)
            }
        }
    }

    fun enqueue(context: Context, hostId: String, file: RemoteFile) {
        ensureWorker(context)
        val count = pending.incrementAndGet()
        cancelled = false
        if (_status.value == null || _status.value?.result != null) {
            _status.value = Status(file.name, -1f, (count - 1).coerceAtLeast(0))
        } else {
            _status.value = _status.value?.copy(queued = count)
        }
        queue.trySend(Job(hostId, file))
    }

    fun cancel() { cancelled = true }

    private fun toast(app: Context, res: Int, arg: String = "") {
        main.post { Toast.makeText(app, app.getString(res, arg), Toast.LENGTH_SHORT).show() }
    }

    private fun run(app: Context, job: Job) {
        if (cancelled) { finish(app, job.file.name, Result.CANCELLED); return }
        val wake = (app.getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "wearfile:download").apply { acquire(2 * 60 * 60 * 1000L) }
        var currentName = job.file.name
        fun publish(name: String, progress: Float) {
            if (name.isNotBlank()) currentName = name
            _status.value = Status(
                if (job.file.isDirectory) job.file.name + (if (currentName != job.file.name) "/" + currentName else "") else job.file.name,
                progress, pending.get().coerceAtLeast(0)
            )
        }
        publish(job.file.name, -1f)
        try {
            val sftp = RemoteSessions.active?.takeIf { it.host.id == job.hostId && it.sftp.isConnected }?.sftp
                ?: throw IOException("Not connected")
            val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val r = if (job.file.isDirectory) {
                sftp.downloadDirectory(job.file.path, dir) { name, done, total ->
                    if (cancelled) throw IOException("cancelled")
                    publish(name, if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else -1f)
                }
            } else {
                sftp.downloadFile(job.file.path, dir) { done, total ->
                    if (cancelled) throw IOException("cancelled")
                    publish(job.file.name, if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else -1f)
                }
            }
            r.onSuccess {
                SearchIndex.invalidate()
                toast(app, R.string.ssh_downloaded, it.name)
                finish(app, it.name, Result.DONE)
            }.onFailure {
                if (cancelled) finish(app, job.file.name, Result.CANCELLED)
                else { toast(app, R.string.ssh_download_failed); finish(app, job.file.name, Result.FAILED) }
            }
        } catch (e: Exception) {
            if (cancelled) finish(app, job.file.name, Result.CANCELLED)
            else { toast(app, R.string.ssh_download_failed); finish(app, job.file.name, Result.FAILED) }
        } finally {
            if (wake.isHeld) wake.release()
        }
    }

    private fun finish(app: Context, name: String, result: Result) {
        if (pending.get() > 0 && !cancelled) {
            return
        }
        if (pending.get() <= 0) cancelled = false
        _status.value = Status(name, 1f, 0, result)
        main.postDelayed({
            if (_status.value?.result != null && pending.get() <= 0) _status.value = null
        }, 2500)
    }
}
