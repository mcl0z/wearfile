package com.wearfile.mcl.mta

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.wearfile.mcl.MainActivity
import com.wearfile.mcl.R
import java.security.SecureRandom
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

class MtaService : Service() {

    private var ble: MtaBleEngine? = null
    private var crypto: MtaSessionCrypto? = null
    private var watchdog: ScheduledExecutorService? = null
    @Volatile private var lastActivityMs = System.currentTimeMillis()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val alias = MtaPrefs.alias(this)
        startForeground(NOTIF_ID, buildNotification(alias))

        stopEngine()
        if (!MtaManager.hasPermissions(this)) {
            return fail(alias, getString(R.string.mta_need_perm))
        }

        val sessionCrypto = MtaSessionCrypto.generate()
        crypto = sessionCrypto
        val randomId = ByteArray(2).also { SecureRandom().nextBytes(it) }
        val senderId = MtaProtocol.senderIdHex(randomId)
        val mac = MtaWifiP2p.probeLocalP2pMac(this)

        val engine = MtaBleEngine(this)
        var startErr: String? = null
        val ok = engine.startReceiving(
            alias = alias,
            randomId = randomId,
            supports5Ghz = MtaPrefs.supports5Ghz(this),
            deviceInfoProvider = {
                MtaDeviceInfo(
                    state = 0,
                    key = sessionCrypto.publicKeyBase64,
                    mac = mac,
                    catShare = 1
                )
            },
            onP2pReceived = { rawP2p ->
                lastActivityMs = System.currentTimeMillis()
                val decrypted = runCatching { sessionCrypto.decryptP2pInfo(rawP2p) }.getOrElse { err ->
                    MtaManager.reportError("P2P 凭证解密失败: ${err.message}")
                    return@startReceiving
                }
                MtaManager.handleIncomingP2p(applicationContext, decrypted)
            },
            onError = { err ->
                startErr = err
                MtaManager.publishStatus(
                    MtaManager.status.value.copy(receiving = false, error = err)
                )
                if (ble != null) stopSelf()
            }
        )

        if (!ok) {
            return fail(alias, startErr ?: getString(R.string.mta_start_failed))
        }
        ble = engine
        MtaManager.attachReceivingEngine(engine)
        lastActivityMs = System.currentTimeMillis()
        watchdog = Executors.newSingleThreadScheduledExecutor().also {
            it.scheduleWithFixedDelay({
                val active = MtaManager.progress.value?.state in setOf(
                    MtaTransferState.CONNECTING, MtaTransferState.WAITING_ACCEPT, MtaTransferState.RUNNING
                )
                if (!active && System.currentTimeMillis() - lastActivityMs > IDLE_LIMIT_MS) {
                    stopSelf()
                }
            }, 1, 1, TimeUnit.MINUTES)
        }
        MtaManager.publishStatus(
            MtaManager.status.value.copy(
                receiving = true,
                alias = alias,
                senderId = senderId,
                error = null
            )
        )
        return START_NOT_STICKY
    }

    private fun fail(alias: String, err: String): Int {
        MtaManager.publishStatus(
            MtaManager.status.value.copy(receiving = false, alias = alias, error = err)
        )
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        return START_NOT_STICKY
    }

    private fun stopEngine() {
        watchdog?.shutdownNow(); watchdog = null
        MtaManager.detachReceivingEngine(ble)
        ble?.stopReceiving(); ble = null
        crypto = null
    }

    override fun onDestroy() {
        stopEngine()
        MtaManager.publishStatus(MtaManager.status.value.copy(receiving = false))
        super.onDestroy()
    }

    private fun buildNotification(alias: String): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.mta_title), NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stop = PendingIntent.getService(
            this, 3, Intent(this, MtaService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(getString(R.string.mta_title))
            .setContentText(alias)
            .setContentIntent(open)
            .addAction(0, getString(R.string.lan_stop), stop)
            .setOngoing(true)
            .build()
    }

    companion object {
        const val ACTION_START = "com.wearfile.mcl.mta.START"
        const val ACTION_STOP = "com.wearfile.mcl.mta.STOP"
        private const val CHANNEL = "mta_transfer"
        private const val NOTIF_ID = 44
        private const val IDLE_LIMIT_MS = 20 * 60 * 1000L
    }
}
