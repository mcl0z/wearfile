package com.wearfile.mcl.localsend

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

object LocalSendManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _status = MutableStateFlow(LocalSendStatus())
    val status: StateFlow<LocalSendStatus> = _status.asStateFlow()

    private val peerMap = ConcurrentHashMap<String, LocalSendPeer>()
    private val _peers = MutableStateFlow<List<LocalSendPeer>>(emptyList())
    val peers: StateFlow<List<LocalSendPeer>> = _peers.asStateFlow()

    private val _pendingPrompt = MutableStateFlow<IncomingRequestPrompt?>(null)
    val pendingPrompt: StateFlow<IncomingRequestPrompt?> = _pendingPrompt.asStateFlow()

    private val _progress = MutableStateFlow<TransferProgress?>(null)
    val progress: StateFlow<TransferProgress?> = _progress.asStateFlow()

    private val _pendingSendFiles = MutableStateFlow<List<File>>(emptyList())
    val pendingSendFiles: StateFlow<List<File>> = _pendingSendFiles.asStateFlow()

    private val _lastText = MutableStateFlow<Pair<String, String>?>(null)
    val lastText: StateFlow<Pair<String, String>?> = _lastText.asStateFlow()

    @Volatile private var promptCallback: ((Boolean) -> Unit)? = null
    @Volatile private var activeSendCancel: AtomicBoolean? = null
    @Volatile private var activeServiceCancelReceive: (() -> Unit)? = null
    @Volatile private var activeServiceAnnounce: (() -> Unit)? = null
    @Volatile private var clearProgressJob: Job? = null
    @Volatile private var cachedIdentity: LocalSendIdentity? = null
    private val identityLock = Any()

    fun identity(context: Context): LocalSendIdentity {
        cachedIdentity?.let { return it }
        return synchronized(identityLock) {
            cachedIdentity ?: LocalSendIdentity.loadOrCreate(LocalSendPrefs.certStoreFile(context))
                .also { cachedIdentity = it }
        }
    }

    fun start(context: Context) {
        ContextCompat.startForegroundService(
            context,
            Intent(context, LocalSendService::class.java).setAction(LocalSendService.ACTION_START)
        )
    }

    fun stop(context: Context) {
        context.stopService(Intent(context, LocalSendService::class.java))
    }

    fun refreshPeers() {
        activeServiceAnnounce?.invoke()
    }

    fun probeManual(context: Context, rawHost: String, onDone: (LocalSendPeer?) -> Unit) {
        scope.launch {
            val trimmed = rawHost.trim()
            val idx = trimmed.lastIndexOf(':')
            val host = if (idx > 0) trimmed.substring(0, idx).trim() else trimmed
            val port = if (idx > 0) trimmed.substring(idx + 1).trim().toIntOrNull()
                ?.takeIf { it in 1..65535 } ?: LocalSendProtocol.DEFAULT_PORT
            else LocalSendProtocol.DEFAULT_PORT
            val peer = if (host.isNotBlank()) {
                LocalSendClient.probe(host, port, currentSelfInfo(context))
            } else null
            if (peer != null) upsertPeer(peer)
            kotlinx.coroutines.withContext(Dispatchers.Main) { onDone(peer) }
        }
    }

    fun queueSendFiles(files: List<File>) {
        _pendingSendFiles.value = files
    }

    fun clearPendingSend() {
        _pendingSendFiles.value = emptyList()
    }

    fun sendQueuedTo(
        context: Context,
        peer: LocalSendPeer,
        pin: String? = null,
        onResult: (LocalSendClient.SendResult) -> Unit
    ) {
        val files = _pendingSendFiles.value
        if (files.isEmpty()) {
            onResult(LocalSendClient.SendResult.Failed("No files selected"))
            return
        }
        if (activeSendCancel != null) {
            onResult(LocalSendClient.SendResult.Failed("Transfer already in progress"))
            return
        }
        val cancelFlag = AtomicBoolean(false)
        activeSendCancel = cancelFlag
        scope.launch {
            val res = try {
                val items = LocalSendClient.collectOutgoingItems(files)
                LocalSendClient.sendFiles(
                    peer = peer,
                    selfInfo = currentSelfInfo(context),
                    items = items,
                    pin = pin,
                    cancelled = cancelFlag,
                    onProgress = { publishProgress(it) }
                )
            } finally {
                if (activeSendCancel === cancelFlag) activeSendCancel = null
            }
            if (res is LocalSendClient.SendResult.Success) {
                _pendingSendFiles.value = emptyList()
            } else if (res is LocalSendClient.SendResult.PinRequired) {
                _progress.value = null
            }
            kotlinx.coroutines.withContext(Dispatchers.Main) { onResult(res) }
        }
    }

    fun sendTextTo(
        context: Context,
        peer: LocalSendPeer,
        text: String,
        pin: String? = null,
        onResult: (LocalSendClient.SendResult) -> Unit
    ) {
        scope.launch {
            val res = LocalSendClient.sendText(peer, currentSelfInfo(context), text, pin)
            kotlinx.coroutines.withContext(Dispatchers.Main) { onResult(res) }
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
        activeSendCancel?.set(true)
        activeServiceCancelReceive?.invoke()
    }

    fun currentSelfInfo(context: Context): LocalSendDeviceInfo {
        val https = LocalSendPrefs.useHttps(context)
        val fp = if (https) {
            identity(context).fingerprint
        } else {
            LocalSendPrefs.httpFingerprint(context)
        }
        val model = runCatching { Build.MODEL }.getOrNull()?.takeIf { it.isNotBlank() }
        return LocalSendDeviceInfo(
            alias = LocalSendPrefs.alias(context),
            deviceModel = model,
            deviceType = "mobile",
            fingerprint = fp,
            port = LocalSendPrefs.port(context),
            protocol = if (https) "https" else "http",
            download = false
        )
    }

    internal fun attachService(onAnnounce: () -> Unit, onCancelReceive: () -> Unit) {
        activeServiceAnnounce = onAnnounce
        activeServiceCancelReceive = onCancelReceive
    }

    internal fun detachService() {
        activeServiceAnnounce = null
        activeServiceCancelReceive = null
        promptCallback?.invoke(false)
        promptCallback = null
        _pendingPrompt.value = null
    }

    internal fun publishStatus(s: LocalSendStatus) {
        _status.value = s
    }

    internal fun upsertPeer(peer: LocalSendPeer) {
        peerMap[peer.id] = peer.copy(lastSeenMs = System.currentTimeMillis())
        _peers.value = peerMap.values.sortedByDescending { it.lastSeenMs }
    }

    internal fun clearPeers() {
        peerMap.clear()
        _peers.value = emptyList()
    }

    internal fun showPrompt(prompt: IncomingRequestPrompt, onDecision: (Boolean) -> Unit) {
        promptCallback = onDecision
        _pendingPrompt.value = prompt
    }

    internal fun onTextReceived(context: Context, senderAlias: String, text: String) {
        _lastText.value = senderAlias to text
        scope.launch(Dispatchers.Main) {
            runCatching {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("LocalSend", text))
            }
        }
    }

    internal fun publishProgress(p: TransferProgress) {
        clearProgressJob?.cancel()
        _progress.value = p
        if (p.state == TransferState.DONE || p.state == TransferState.FAILED || p.state == TransferState.CANCELLED) {
            clearProgressJob = scope.launch {
                delay(3200)
                if (_progress.value == p) _progress.value = null
            }
        }
    }
}
