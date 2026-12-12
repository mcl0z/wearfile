package com.wearfile.mcl.mta

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.wearfile.mcl.filemgr.StorageAccess
import com.wearfile.mcl.localsend.LocalSendClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

object MtaManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val random = SecureRandom()

    private val _status = MutableStateFlow(MtaStatus())
    val status: StateFlow<MtaStatus> = _status.asStateFlow()

    private val peerMap = ConcurrentHashMap<String, MtaPeer>()
    private val _peers = MutableStateFlow<List<MtaPeer>>(emptyList())
    val peers: StateFlow<List<MtaPeer>> = _peers.asStateFlow()

    private val _pendingSendFiles = MutableStateFlow<List<File>>(emptyList())
    val pendingSendFiles: StateFlow<List<File>> = _pendingSendFiles.asStateFlow()

    private val _pendingPrompt = MutableStateFlow<MtaIncomingPrompt?>(null)
    val pendingPrompt: StateFlow<MtaIncomingPrompt?> = _pendingPrompt.asStateFlow()

    private val _progress = MutableStateFlow<MtaProgress?>(null)
    val progress: StateFlow<MtaProgress?> = _progress.asStateFlow()

    private val _lastText = MutableStateFlow<Pair<String, String>?>(null)
    val lastText: StateFlow<Pair<String, String>?> = _lastText.asStateFlow()

    @Volatile private var promptCallback: ((Boolean) -> Unit)? = null
    @Volatile private var activeCancel: (() -> Unit)? = null
    @Volatile private var clearProgressJob: Job? = null
    @Volatile private var scanEngine: MtaBleEngine? = null
    @Volatile private var scanStopJob: Job? = null
    @Volatile private var receivingBleEngine: MtaBleEngine? = null
    private val incomingBusy = AtomicBoolean(false)

    internal fun attachReceivingEngine(engine: MtaBleEngine) {
        receivingBleEngine = engine
    }

    internal fun detachReceivingEngine(engine: MtaBleEngine?) {
        if (receivingBleEngine === engine) {
            receivingBleEngine = null
        }
    }

    private fun acquireTransferLocks(context: Context): () -> Unit {
        val appCtx = context.applicationContext
        val wakeLock = runCatching {
            val pm = appCtx.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "WearFile:MtaTransfer")?.apply {
                setReferenceCounted(false)
                acquire(5 * 60 * 1000L)
            }
        }.getOrNull()
        @Suppress("DEPRECATION")
        val wifiLock = runCatching {
            val wm = appCtx.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val mode = if (Build.VERSION.SDK_INT >= 29) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wm?.createWifiLock(mode, "WearFile:MtaWifi")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }.getOrNull()
        return {
            runCatching { if (wifiLock?.isHeld == true) wifiLock.release() }
            runCatching { if (wakeLock?.isHeld == true) wakeLock.release() }
        }
    }

    fun requiredPermissions(): Array<String> = buildList {
        addAll(StorageAccess.runtimePermissions)
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= 31) {
            add(Manifest.permission.BLUETOOTH_SCAN)
            add(Manifest.permission.BLUETOOTH_ADVERTISE)
            add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            add(Manifest.permission.NEARBY_WIFI_DEVICES)
        }
    }.distinct().toTypedArray()

    fun hasPermissions(context: Context): Boolean =
        StorageAccess.hasAccess(context) &&
            requiredPermissions().filter { it !in StorageAccess.runtimePermissions }.all { perm ->
                ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
            }

    fun startReceiving(context: Context) {
        ContextCompat.startForegroundService(
            context,
            Intent(context, MtaService::class.java).setAction(MtaService.ACTION_START)
        )
    }

    fun stopReceiving(context: Context) {
        context.stopService(Intent(context, MtaService::class.java))
    }

    fun startScan(context: Context) {
        stopScan()
        peerMap.clear()
        _peers.value = emptyList()
        val appCtx = context.applicationContext
        val lm = appCtx.getSystemService(Context.LOCATION_SERVICE) as? android.location.LocationManager
        val locationOff = lm != null && !androidx.core.location.LocationManagerCompat.isLocationEnabled(lm)
        val eng = MtaBleEngine(appCtx)
        val selfId = _status.value.senderId
        val started = eng.startScanning(
            selfSenderId = selfId,
            onPeerFound = { peer ->
                val dedupKey = peer.senderId.takeIf { it.isNotBlank() && it != "0000" } ?: peer.bleAddress
                val prev = peerMap[dedupKey]
                val merged = if (prev != null && peer.name.startsWith("互传设备") && !prev.name.startsWith("互传设备")) {
                    peer.copy(name = prev.name, brand = if (peer.brand == "MTA") prev.brand else peer.brand)
                } else {
                    peer
                }
                peerMap[dedupKey] = merged
                _peers.value = peerMap.values.sortedByDescending { it.rssi }
            },
            onError = { err ->
                _status.value = _status.value.copy(scanning = false, error = err)
            }
        )
        if (started) {
            scanEngine = eng
            _status.value = _status.value.copy(
                scanning = true,
                error = if (locationOff) "手表定位开关未开启，可能无法扫描到手机；请开启定位后重试" else null
            )
            scanStopJob = scope.launch {
                delay(45_000)
                stopScan()
            }
        }
    }

    fun stopScan() {
        scanStopJob?.cancel()
        scanStopJob = null
        scanEngine?.stopScanning()
        scanEngine = null
        if (_status.value.scanning) {
            _status.value = _status.value.copy(scanning = false)
        }
    }

    fun queueSendFiles(files: List<File>) {
        _pendingSendFiles.value = files
    }

    fun clearPendingSend() {
        _pendingSendFiles.value = emptyList()
    }

    private val sendBusy = AtomicBoolean(false)

    fun sendQueuedTo(
        context: Context,
        peer: MtaPeer,
        onDone: (MtaTransferServer.Result) -> Unit
    ) {
        val files = _pendingSendFiles.value
        if (files.isEmpty()) {
            onDone(MtaTransferServer.Result.Failed("No files selected"))
            return
        }
        if (!sendBusy.compareAndSet(false, true)) {
            onDone(MtaTransferServer.Result.Failed("Transfer already in progress"))
            return
        }
        stopScan()
        scope.launch {
            val res = try {
                performSend(context.applicationContext, peer, files, textMessage = null)
            } finally {
                sendBusy.set(false)
            }
            if (res is MtaTransferServer.Result.Success) {
                _pendingSendFiles.value = emptyList()
            }
            withContext(Dispatchers.Main) { onDone(res) }
        }
    }

    fun sendTextTo(
        context: Context,
        peer: MtaPeer,
        text: String,
        onDone: (MtaTransferServer.Result) -> Unit
    ) {
        if (!sendBusy.compareAndSet(false, true)) {
            onDone(MtaTransferServer.Result.Failed("Transfer already in progress"))
            return
        }
        stopScan()
        scope.launch {
            val res = try {
                performSend(context.applicationContext, peer, emptyList(), textMessage = text)
            } finally {
                sendBusy.set(false)
            }
            withContext(Dispatchers.Main) { onDone(res) }
        }
    }

    fun respondPrompt(accept: Boolean) {
        val cb = promptCallback
        promptCallback = null
        _pendingPrompt.value = null
        cb?.invoke(accept)
    }

    fun dismissLastText() {
        _lastText.value = null
    }

    fun cancelTransfer() {
        respondPrompt(false)
        activeCancel?.invoke()
    }

    fun dismissProgress() {
        clearProgressJob?.cancel()
        _progress.value = null
    }

    private fun performSend(
        context: Context,
        peer: MtaPeer,
        files: List<File>,
        textMessage: String?
    ): MtaTransferServer.Result {
        val cancelFlag = AtomicBoolean(false)
        val items = if (files.isNotEmpty()) LocalSendClient.collectOutgoingItems(files) else emptyList()
        if (files.isNotEmpty() && items.isEmpty()) {
            return MtaTransferServer.Result.Failed("Empty selection")
        }

        publishProgress(
            MtaProgress(
                sending = true,
                peerName = peer.name,
                detail = "正在建立高速直连…",
                transferredBytes = 0L,
                totalBytes = items.sumOf { it.size },
                state = MtaTransferState.CONNECTING
            )
        )

        receivingBleEngine?.pauseAdvertising()
        val releaseLocks = acquireTransferLocks(context)
        val groupRes = MtaWifiP2p.createHostGroup(context)
        val group = groupRes.getOrElse { err ->
            releaseLocks()
            receivingBleEngine?.resumeAdvertising()
            val msg = err.message ?: "无法创建直连热点"
            publishTerminalFailure(sending = true, peerName = peer.name, msg = msg)
            return MtaTransferServer.Result.Failed(msg)
        }

        val randomId = ByteArray(2).also { random.nextBytes(it) }
        val senderId = MtaProtocol.senderIdHex(randomId)
        val taskId = (100_000_000 + random.nextInt(900_000_000)).toString()
        val server = MtaTransferServer(
            taskId = taskId,
            senderId = senderId,
            senderName = MtaPrefs.alias(context),
            peerName = peer.name,
            items = items,
            textMessage = textMessage,
            onProgress = { publishProgress(it) }
        )

        activeCancel = {
            cancelFlag.set(true)
            server.cancel()
        }

        return try {
            val port = server.start()
            val crypto = MtaSessionCrypto.generate()
            val ble = MtaBleEngine(context)
            val plainP2p = MtaP2pInfo(
                id = senderId,
                ssid = group.ssid,
                psk = group.psk,
                mac = group.mac,
                port = port,
                catShare = 1
            )
            val gattRes = ble.exchangeP2pCredentials(peer.bleAddress) { receiverInfo ->
                val peerKey = receiverInfo.key
                if (!peerKey.isNullOrBlank()) crypto.encryptP2pInfo(plainP2p, peerKey) else plainP2p
            }
            if (gattRes.isFailure) {
                val msg = gattRes.exceptionOrNull()?.message ?: "BLE handshake failed"
                publishTerminalFailure(sending = true, peerName = peer.name, msg = msg)
                return MtaTransferServer.Result.Failed(msg)
            }
            if (cancelFlag.get()) return MtaTransferServer.Result.Cancelled
            server.awaitCompletion(timeoutSec = 180L)
        } finally {
            activeCancel = null
            server.stop()
            group.close()
            releaseLocks()
            receivingBleEngine?.resumeAdvertising()
        }
    }

    internal fun handleIncomingP2p(context: Context, p2pInfo: MtaP2pInfo) {
        if (!incomingBusy.compareAndSet(false, true)) {
            Log.i("WearFileMTA", "Ignored duplicate incoming P2P while transfer is active")
            return
        }
        stopScan()
        receivingBleEngine?.pauseAdvertising()
        scope.launch {
            val releaseLocks = acquireTransferLocks(context)
            val cancelFlag = AtomicBoolean(false)
            activeCancel = { cancelFlag.set(true) }
            try {
                _status.value = _status.value.copy(error = null)
                publishProgress(
                    MtaProgress(
                        sending = false,
                        peerName = "互传设备",
                        detail = "正在建立高速直连…",
                        transferredBytes = 0L,
                        totalBytes = 0L,
                        state = MtaTransferState.CONNECTING
                    )
                )

                val connRes = MtaWifiP2p.connectToPeer(
                    context = context,
                    ssid = p2pInfo.ssid,
                    psk = p2pInfo.psk,
                    targetPort = p2pInfo.port
                )
                val conn = connRes.getOrElse { err ->
                    val friendly = MtaDiagnostics.friendlyTransferError(
                        rawMessage = err.message ?: "连接手机热点失败",
                        vpnActive = MtaWifiP2p.hasActiveVpn(context)
                    )
                    publishTerminalFailure(sending = false, peerName = "互传设备", msg = friendly)
                    return@launch
                }
                try {
                    publishProgress(
                        MtaProgress(
                            sending = false,
                            peerName = "互传设备",
                            detail = "正在安全握手…",
                            transferredBytes = 0L,
                            totalBytes = 0L,
                            state = MtaTransferState.CONNECTING
                        )
                    )
                    val startMs = System.currentTimeMillis()
                    val saveDir = File(File(StorageAccess.root(context), Environment.DIRECTORY_DOWNLOADS), "MutualTransfer")
                    val res = MtaTransferClient.receive(
                        host = conn.gatewayIp,
                        port = p2pInfo.port,
                        saveRootDir = saveDir,
                        socketFactory = conn.socketFactory,
                        cancelled = cancelFlag,
                        onApproval = { prompt ->
                            if (MtaPrefs.quickSave(context)) true
                            else awaitUserApproval(prompt)
                        },
                        onProgress = { publishProgress(it) }
                    )
                    when (res) {
                        is MtaTransferClient.ReceiveResult.Success -> {
                            _status.value = _status.value.copy(error = null)
                            res.text?.let { txt -> onTextReceived(context, p2pInfo.ssid, txt) }
                        }
                        is MtaTransferClient.ReceiveResult.Failed -> {
                            val sec = ((System.currentTimeMillis() - startMs) / 1000L).coerceAtLeast(0L)
                            val shortErr = res.message.replace(Regex("\\s+"), " ").take(28)
                            val fullTag = "${conn.diagnosticTag()} ${sec}s $shortErr"
                            val friendly = MtaDiagnostics.friendlyTransferError(
                                rawMessage = res.message,
                                vpnActive = conn.vpnActive,
                                networkLost = conn.isNetworkLost(),
                                diagnosticTag = fullTag
                            )
                            publishTerminalFailure(sending = false, peerName = "互传设备", msg = friendly)
                        }
                        MtaTransferClient.ReceiveResult.Rejected,
                        MtaTransferClient.ReceiveResult.Cancelled -> {
                            publishProgress(
                                MtaProgress(
                                    sending = false,
                                    peerName = "互传设备",
                                    detail = "已取消本次传输",
                                    transferredBytes = 0L,
                                    totalBytes = 0L,
                                    state = MtaTransferState.CANCELLED
                                )
                            )
                        }
                    }
                } finally {
                    conn.close()
                }
            } finally {
                activeCancel = null
                releaseLocks()
                incomingBusy.set(false)
                receivingBleEngine?.resumeAdvertising()
            }
        }
    }

    private fun awaitUserApproval(prompt: MtaIncomingPrompt): Boolean {
        val latch = CountDownLatch(1)
        val decision = AtomicBoolean(false)
        promptCallback = { ok ->
            decision.set(ok)
            latch.countDown()
        }
        _pendingPrompt.value = prompt
        val completed = latch.await(60, TimeUnit.SECONDS)
        if (!completed) {
            promptCallback = null
            _pendingPrompt.value = null
        }
        return completed && decision.get()
    }

    private fun onTextReceived(context: Context, sender: String, text: String) {
        _lastText.value = sender to text
        scope.launch(Dispatchers.Main) {
            runCatching {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("MutualTransfer", text))
            }
        }
    }

    internal fun publishStatus(s: MtaStatus) {
        _status.value = s
    }

    internal fun publishProgress(p: MtaProgress) {
        clearProgressJob?.cancel()
        _progress.value = p
        if (p.state == MtaTransferState.DONE || p.state == MtaTransferState.CANCELLED) {
            clearProgressJob = scope.launch {
                delay(4500)
                if (_progress.value == p) _progress.value = null
            }
        }
    }

    internal fun reportError(msg: String) {
        Log.e("WearFileMTA", msg)
        _status.value = _status.value.copy(error = msg)
    }

    private fun publishTerminalFailure(sending: Boolean, peerName: String, msg: String) {
        Log.e("WearFileMTA", "Transfer failed (sending=$sending, peer=$peerName): $msg")
        publishProgress(
            MtaProgress(
                sending = sending,
                peerName = peerName,
                detail = msg,
                transferredBytes = 0L,
                totalBytes = 0L,
                state = MtaTransferState.FAILED
            )
        )
    }
}
