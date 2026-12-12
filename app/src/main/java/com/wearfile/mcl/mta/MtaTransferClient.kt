package com.wearfile.mcl.mta

import com.wearfile.mcl.filemgr.FileApi
import com.wearfile.mcl.localsend.LocalSendIdentity
import com.wearfile.mcl.localsend.LocalSendProtocol
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.File
import java.io.IOException
import java.io.PushbackInputStream
import java.net.Proxy
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipInputStream
import javax.net.SocketFactory

object MtaTransferClient {
    private val sharedBaseClient = OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY)
        .retryOnConnectionFailure(false)
        .build()
    private val random = SecureRandom()

    sealed class ReceiveResult {
        data class Success(val files: List<File>, val text: String? = null) : ReceiveResult()
        data object Rejected : ReceiveResult()
        data object Cancelled : ReceiveResult()
        data class Failed(val message: String) : ReceiveResult()
    }

    fun receive(
        host: String,
        port: Int,
        saveRootDir: File,
        socketFactory: SocketFactory? = null,
        cancelled: AtomicBoolean = AtomicBoolean(false),
        onApproval: (MtaIncomingPrompt) -> Boolean,
        onProgress: (MtaProgress) -> Unit = {}
    ): ReceiveResult {
        val first = receiveOnce(host, port, saveRootDir, socketFactory, cancelled, onApproval, onProgress)
        if (first is ReceiveResult.Failed && !cancelled.get()) {
            val lower = first.message.lowercase(Locale.US)
            if ("econnrefused" in lower || "connection refused" in lower) {
                runCatching { Thread.sleep(500) }
                return receiveOnce(host, port, saveRootDir, socketFactory, cancelled, onApproval, onProgress)
            }
            if (socketFactory != null && shouldRetryWithoutBoundFactory(first.message)) {
                runCatching { Thread.sleep(500) }
                return receiveOnce(host, port, saveRootDir, null, cancelled, onApproval, onProgress)
            }
        }
        return first
    }

    private fun shouldRetryWithoutBoundFactory(error: String): Boolean {
        val lower = error.lowercase(Locale.US)
        return "eperm" in lower ||
            "operation not permitted" in lower ||
            "binding socket to network" in lower ||
            "enetunreach" in lower ||
            "network is unreachable" in lower ||
            "handshake timeout" in lower ||
            "timed out" in lower ||
            "timeout" in lower
    }

    private fun receiveOnce(
        host: String,
        port: Int,
        saveRootDir: File,
        socketFactory: SocketFactory?,
        cancelled: AtomicBoolean,
        onApproval: (MtaIncomingPrompt) -> Boolean,
        onProgress: (MtaProgress) -> Unit
    ): ReceiveResult {
        val (sslCtx, tm) = LocalSendIdentity.clientTls(expectedFingerprint = null)
        val builder = sharedBaseClient.newBuilder()
            .proxy(Proxy.NO_PROXY)
            .sslSocketFactory(sslCtx.socketFactory, tm)
            .hostnameVerifier { _, _ -> true }
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
        if (socketFactory != null) builder.socketFactory(socketFactory)
        val wsClient = builder.build()
        val downloadClient = wsClient.newBuilder()
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()

        val wsUrl = "wss://$host:$port/websocket"
        val reqLatch = CountDownLatch(1)
        val incomingReq = AtomicReference<MtaSendRequest?>(null)
        val incomingReqMsgId = AtomicReference<Int?>(null)
        val wsError = AtomicReference<String?>(null)
        val wsOpened = AtomicBoolean(false)
        val wsRef = AtomicReference<WebSocket?>(null)

        val ws = wsClient.newWebSocket(
            Request.Builder().url(wsUrl).build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    wsOpened.set(true)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    val msg = MtaWsMessage.parse(text) ?: return
                    when (msg.name) {
                        "versionNegotiation" -> {
                            webSocket.send(MtaWsMessage.versionNegotiationAck(msg.id).encode())
                        }
                        "sendRequest" -> {
                            val payload = msg.payload ?: return
                            incomingReq.set(MtaSendRequest.fromJson(payload))
                            incomingReqMsgId.set(msg.id)
                            reqLatch.countDown()
                        }
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    wsError.compareAndSet(null, t.message ?: t.javaClass.simpleName)
                    reqLatch.countDown()
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    reqLatch.countDown()
                }
            }
        )
        wsRef.set(ws)

        try {
            val waitSec = if (socketFactory != null) 16L else 22L
            if (!reqLatch.await(waitSec, TimeUnit.SECONDS)) {
                return ReceiveResult.Failed("Handshake timeout (open=${if (wsOpened.get()) 1 else 0})")
            }
            if (cancelled.get()) return ReceiveResult.Cancelled
            val sendReq = incomingReq.get()
                ?: return ReceiveResult.Failed(wsError.get() ?: "No sendRequest (open=${if (wsOpened.get()) 1 else 0})")
            val reqMsgId = incomingReqMsgId.get() ?: 1

            val prompt = MtaIncomingPrompt(
                taskId = sendReq.taskId,
                senderName = sendReq.senderName,
                fileName = sendReq.fileName,
                fileCount = sendReq.fileCount,
                totalBytes = sendReq.totalSize,
                textPreview = sendReq.catShareText
            )
            val accepted = try {
                onApproval(prompt)
            } catch (_: Exception) {
                false
            }
            if (!accepted || cancelled.get()) {
                ws.send(MtaWsMessage.status(98, sendReq.taskId, 3, "user refuse").encode())
                Thread.sleep(150)
                return if (cancelled.get()) ReceiveResult.Cancelled else ReceiveResult.Rejected
            }

            ws.send(MtaWsMessage.ack(reqMsgId, "sendRequest").encode())

            if (!sendReq.catShareText.isNullOrEmpty() && sendReq.mimeType.startsWith("text/") && sendReq.fileCount <= 1) {
                ws.send(MtaWsMessage.status(99, sendReq.taskId, 1, "ok").encode())
                Thread.sleep(150)
                onProgress(
                    MtaProgress(
                        sending = false,
                        peerName = sendReq.senderName,
                        detail = sendReq.fileName,
                        transferredBytes = sendReq.totalSize,
                        totalBytes = sendReq.totalSize,
                        state = MtaTransferState.DONE
                    )
                )
                return ReceiveResult.Success(emptyList(), text = sendReq.catShareText)
            }

            onProgress(
                MtaProgress(
                    sending = false,
                    peerName = sendReq.senderName,
                    detail = sendReq.fileName,
                    transferredBytes = 0L,
                    totalBytes = sendReq.totalSize,
                    state = MtaTransferState.RUNNING
                )
            )

            val savedFiles = downloadAndExtract(
                client = downloadClient,
                host = host,
                port = port,
                req = sendReq,
                saveRootDir = saveRootDir,
                cancelled = cancelled,
                onProgress = onProgress
            )

            if (cancelled.get()) {
                ws.send(MtaWsMessage.status(98, sendReq.taskId, 2, "cancelled").encode())
                Thread.sleep(150)
                return ReceiveResult.Cancelled
            }

            ws.send(MtaWsMessage.status(99, sendReq.taskId, 1, "ok").encode())
            Thread.sleep(200)
            onProgress(
                MtaProgress(
                    sending = false,
                    peerName = sendReq.senderName,
                    detail = savedFiles.lastOrNull()?.name ?: sendReq.fileName,
                    transferredBytes = sendReq.totalSize,
                    totalBytes = sendReq.totalSize,
                    state = MtaTransferState.DONE
                )
            )
            return ReceiveResult.Success(savedFiles)
        } catch (e: Exception) {
            if (cancelled.get()) return ReceiveResult.Cancelled
            runCatching {
                incomingReq.get()?.let {
                    ws.send(MtaWsMessage.status(98, it.taskId, 2, e.message ?: "error").encode())
                }
            }
            return ReceiveResult.Failed(e.message ?: "Transfer failed")
        } finally {
            runCatching { wsRef.get()?.close(1000, "done") }
        }
    }

    private fun downloadAndExtract(
        client: OkHttpClient,
        host: String,
        port: Int,
        req: MtaSendRequest,
        saveRootDir: File,
        cancelled: AtomicBoolean,
        onProgress: (MtaProgress) -> Unit
    ): List<File> {
        val encodedTask = URLEncoder.encode(req.taskId, "UTF-8")
        val url = "https://$host:$port/download?taskId=$encodedTask"
        val call = client.newCall(Request.Builder().url(url).get().build())
        val saved = ArrayList<File>()
        val rootCanonical = saveRootDir.apply { mkdirs() }.canonicalFile

        call.execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("Download HTTP ${resp.code}")
            val bodyStream = resp.body?.byteStream() ?: throw IOException("Empty download body")
            val pushback = PushbackInputStream(bodyStream, 4)
            val magic = ByteArray(4)
            var magicRead = 0
            while (magicRead < 4) {
                val r = pushback.read(magic, magicRead, 4 - magicRead)
                if (r < 0) break
                magicRead += r
            }
            if (magicRead > 0) pushback.unread(magic, 0, magicRead)

            val isZip = magicRead == 4 &&
                magic[0] == 0x50.toByte() && magic[1] == 0x4B.toByte() &&
                magic[2] == 0x03.toByte() && magic[3] == 0x04.toByte()

            var receivedBytes = 0L
            var lastReport = 0L
            val buf = ByteArray(128 * 1024)

            if (isZip) {
                ZipInputStream(pushback).use { zis ->
                    while (!cancelled.get()) {
                        val entry = zis.nextEntry ?: break
                        if (entry.isDirectory) {
                            zis.closeEntry()
                            continue
                        }
                        val target = writeAtomicFromStream(rootCanonical, entry.name) { os ->
                            while (true) {
                                if (cancelled.get()) throw IOException("Cancelled")
                                val r = zis.read(buf)
                                if (r < 0) break
                                os.write(buf, 0, r)
                                receivedBytes += r
                                val now = System.currentTimeMillis()
                                if (now - lastReport >= 150L) {
                                    lastReport = now
                                    onProgress(
                                        MtaProgress(
                                            sending = false,
                                            peerName = req.senderName,
                                            detail = entry.name.substringAfterLast('/'),
                                            transferredBytes = receivedBytes,
                                            totalBytes = req.totalSize,
                                            state = MtaTransferState.RUNNING
                                        )
                                    )
                                }
                            }
                        }
                        saved.add(target)
                        zis.closeEntry()
                    }
                }
            } else {
                val target = writeAtomicFromStream(rootCanonical, req.fileName) { os ->
                    while (true) {
                        if (cancelled.get()) throw IOException("Cancelled")
                        val r = pushback.read(buf)
                        if (r < 0) break
                        os.write(buf, 0, r)
                        receivedBytes += r
                        val now = System.currentTimeMillis()
                        if (now - lastReport >= 150L) {
                            lastReport = now
                            onProgress(
                                MtaProgress(
                                    sending = false,
                                    peerName = req.senderName,
                                    detail = req.fileName,
                                    transferredBytes = receivedBytes,
                                    totalBytes = req.totalSize,
                                    state = MtaTransferState.RUNNING
                                )
                            )
                        }
                    }
                }
                saved.add(target)
            }
        }
        if (!cancelled.get() && saved.isEmpty() && req.fileCount > 0) {
            throw IOException("No files extracted from transfer stream")
        }
        return saved
    }

    private fun writeAtomicFromStream(
        rootCanonical: File,
        rawRelativeName: String,
        writer: (java.io.OutputStream) -> Unit
    ): File {
        val segments = LocalSendProtocol.sanitizeRelativePath(rawRelativeName)
        var dir = rootCanonical
        for (i in 0 until segments.size - 1) {
            val next = File(dir, segments[i])
            val nextCanonical = next.canonicalFile
            if (nextCanonical != rootCanonical && !nextCanonical.path.startsWith(rootCanonical.path + File.separator)) {
                throw IOException("Blocked path traversal: $rawRelativeName")
            }
            if (!next.exists()) next.mkdirs()
            dir = nextCanonical
        }
        val dirCanonical = dir.canonicalFile
        if (dirCanonical != rootCanonical && !dirCanonical.path.startsWith(rootCanonical.path + File.separator)) {
            throw IOException("Blocked path traversal: $rawRelativeName")
        }
        val randTag = ByteArray(4).also { random.nextBytes(it) }.joinToString("") { "%02x".format(Locale.US, it) }
        val part = File(dirCanonical, ".mta-$randTag.wf-part")
        try {
            java.io.BufferedOutputStream(part.outputStream(), 256 * 1024).use(writer)
            val target = FileApi.uniqueTarget(dirCanonical, segments.last())
            if (!part.renameTo(target)) {
                part.copyTo(target, overwrite = false)
                part.delete()
            }
            return target
        } finally {
            if (part.exists()) runCatching { part.delete() }
        }
    }
}
