package com.wearfile.mcl.lan

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.wearfile.mcl.MainActivity
import com.wearfile.mcl.R
import com.wearfile.mcl.filemgr.StorageAccess
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

class LanService : Service() {

    private var server: HttpFileServer? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var watchdog: ScheduledExecutorService? = null
    @Volatile private var lastTraffic = System.currentTimeMillis()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        val ip = LanTransfer.localIp()
        val port = LanPrefs.port(this)
        val url = ip?.let { "http://$it:$port" }
        startForeground(NOTIF_ID, buildNotification(url))

        stopServer()
        if (!StorageAccess.hasAccess(this)) return fail()
        try {
            val html = assets.open("lan_index.html").use { it.readBytes() }
            val s = HttpFileServer(
                root = StorageAccess.root(this),
                port = port,
                pin = LanPrefs.pin(this),
                allowWrite = LanPrefs.allowWrite(this),
                indexHtml = { html },
                onTraffic = { lastTraffic = System.currentTimeMillis() }
            )
            s.start()
            server = s
        } catch (_: Exception) {
            return fail()
        }

        lastTraffic = System.currentTimeMillis()
        runCatching {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION")
            wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "wearfile:lan")
                .apply { setReferenceCounted(false); acquire() }
        }
        watchdog = Executors.newSingleThreadScheduledExecutor().also {
            it.scheduleWithFixedDelay({
                if (System.currentTimeMillis() - lastTraffic > IDLE_LIMIT_MS) stopSelf()
            }, 1, 1, TimeUnit.MINUTES)
        }
        LanTransfer.publish(LanStatus(running = true, url = url))
        return START_NOT_STICKY
    }

    private fun fail(): Int {
        LanTransfer.publish(LanStatus(running = false, failed = true))
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        return START_NOT_STICKY
    }

    private fun stopServer() {
        watchdog?.shutdownNow(); watchdog = null
        server?.stop(); server = null
        runCatching { wifiLock?.takeIf { it.isHeld }?.release() }
        wifiLock = null
    }

    override fun onDestroy() {
        stopServer()
        if (!LanTransfer.status.value.failed) LanTransfer.publish(LanStatus())
        super.onDestroy()
    }

    private fun buildNotification(url: String?): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.lan_title), NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, LanService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(getString(R.string.lan_title))
            .setContentText(url ?: getString(R.string.lan_no_network))
            .setContentIntent(open)
            .addAction(0, getString(R.string.lan_stop), stop)
            .setOngoing(true)
            .build()
    }

    companion object {
        const val ACTION_START = "com.wearfile.mcl.lan.START"
        const val ACTION_STOP = "com.wearfile.mcl.lan.STOP"
        private const val CHANNEL = "lan_transfer"
        private const val NOTIF_ID = 42
        private const val IDLE_LIMIT_MS = 30 * 60 * 1000L
    }
}
