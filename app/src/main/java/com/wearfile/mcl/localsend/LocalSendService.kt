package com.wearfile.mcl.localsend

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Environment
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.wearfile.mcl.MainActivity
import com.wearfile.mcl.R
import com.wearfile.mcl.filemgr.StorageAccess
import com.wearfile.mcl.lan.LanTransfer
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

class LocalSendService : Service() {

    private var server: LocalSendServer? = null
    private var discovery: LocalSendDiscovery? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var watchdog: ScheduledExecutorService? = null
    @Volatile private var lastTraffic = System.currentTimeMillis()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val alias = LocalSendPrefs.alias(this)
        val port = LocalSendPrefs.port(this)
        val https = LocalSendPrefs.useHttps(this)
        val ip = LanTransfer.localIp()
        startForeground(NOTIF_ID, buildNotification(alias, ip, port))

        stopEngine()
        if (!StorageAccess.hasAccess(this)) return fail(alias, port, https)

        try {
            val sslCtx = if (https) {
                LocalSendManager.identity(this).serverSslContext()
            } else null

            val saveDir = File(File(StorageAccess.root(this), Environment.DIRECTORY_DOWNLOADS), "LocalSend")
            val selfInfo = { LocalSendManager.currentSelfInfo(this) }

            val srv = LocalSendServer(
                saveRootDir = saveDir,
                port = port,
                sslContext = sslCtx,
                selfInfoProvider = selfInfo,
                pinProvider = { LocalSendPrefs.pin(this) },
                quickSaveProvider = { LocalSendPrefs.quickSave(this) },
                onPeerRegistered = { LocalSendManager.upsertPeer(it) },
                onRequestApproval = { prompt, cb -> LocalSendManager.showPrompt(prompt, cb) },
                onTextReceived = { sender, text -> LocalSendManager.onTextReceived(this, sender, text) },
                onProgress = { LocalSendManager.publishProgress(it) },
                onTraffic = { lastTraffic = System.currentTimeMillis() }
            )
            srv.start()
            server = srv

            acquireLocks()

            val disc = LocalSendDiscovery(
                port = port,
                selfInfoProvider = selfInfo,
                onPeerDiscovered = { LocalSendManager.upsertPeer(it) },
                onRespondRegister = { peer ->
                    val expectedFp = if (peer.info.protocol == "https") peer.info.fingerprint else null
                    LocalSendClient.register(
                        ip = peer.ip,
                        port = peer.info.port,
                        protocol = peer.info.protocol,
                        selfInfo = selfInfo(),
                        expectedFingerprint = expectedFp
                    ) != null
                }
            )
            runCatching { disc.start() }
            discovery = disc

            LocalSendManager.attachService(
                onAnnounce = { discovery?.announce() },
                onCancelReceive = { server?.cancelActiveReceive() }
            )
        } catch (_: Exception) {
            return fail(alias, port, https)
        }

        lastTraffic = System.currentTimeMillis()
        watchdog = Executors.newSingleThreadScheduledExecutor().also {
            it.scheduleWithFixedDelay({
                val active = LocalSendManager.progress.value?.state in setOf(
                    TransferState.RUNNING, TransferState.WAITING_ACCEPT
                )
                if (!active && System.currentTimeMillis() - lastTraffic > IDLE_LIMIT_MS) {
                    stopSelf()
                }
            }, 1, 1, TimeUnit.MINUTES)
        }
        LocalSendManager.publishStatus(
            LocalSendStatus(running = true, alias = alias, ip = ip, port = port, https = https)
        )
        return START_NOT_STICKY
    }

    private fun acquireLocks() {
        runCatching {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION")
            wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "wearfile:localsend")
                .apply { setReferenceCounted(false); acquire() }
            multicastLock = wm.createMulticastLock("wearfile:localsend-mc")
                .apply { setReferenceCounted(false); acquire() }
        }
    }

    private fun fail(alias: String, port: Int, https: Boolean): Int {
        LocalSendManager.publishStatus(
            LocalSendStatus(running = false, alias = alias, port = port, https = https, failed = true)
        )
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        return START_NOT_STICKY
    }

    private fun stopEngine() {
        watchdog?.shutdownNow(); watchdog = null
        LocalSendManager.detachService()
        discovery?.stop(); discovery = null
        server?.stop(); server = null
        runCatching { multicastLock?.takeIf { it.isHeld }?.release() }
        multicastLock = null
        runCatching { wifiLock?.takeIf { it.isHeld }?.release() }
        wifiLock = null
    }

    override fun onDestroy() {
        stopEngine()
        if (!LocalSendManager.status.value.failed) {
            LocalSendManager.publishStatus(LocalSendStatus())
        }
        super.onDestroy()
    }

    private fun buildNotification(alias: String, ip: String?, port: Int): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.ls_title), NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stop = PendingIntent.getService(
            this, 2, Intent(this, LocalSendService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val text = if (ip != null) "$alias · $ip:$port" else alias
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(getString(R.string.ls_title))
            .setContentText(text)
            .setContentIntent(open)
            .addAction(0, getString(R.string.lan_stop), stop)
            .setOngoing(true)
            .build()
    }

    companion object {
        const val ACTION_START = "com.wearfile.mcl.localsend.START"
        const val ACTION_STOP = "com.wearfile.mcl.localsend.STOP"
        private const val CHANNEL = "localsend_transfer"
        private const val NOTIF_ID = 43
        private const val IDLE_LIMIT_MS = 30 * 60 * 1000L
    }
}
