package com.wearfile.mcl.mta

import com.wearfile.mcl.localsend.LocalSendHttpCodec
import com.wearfile.mcl.localsend.LocalSendIdentity
import com.wearfile.mcl.localsend.LocalSendOutgoingItem
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class MtaTransferServer(
    private val taskId: String,
    private val senderId: String,
    private val senderName: String,
    private val peerName: String,
    private val items: List<LocalSendOutgoingItem>,
    private val textMessage: String? = null,
    private val identity: LocalSendIdentity = LocalSendIdentity.generate(),
    private val onProgress: (MtaProgress) -> Unit = {}
) {
    sealed class Result {
        data object Success : Result()
        data object Rejected : Result()
        data object Cancelled : Result()
        data class Failed(val message: String) : Result()
    }

    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile var boundPort: Int = 0
        private set

    private val pool = Executors.newCachedThreadPool { r ->
        Thread(r, "mta-srv").apply { isDaemon = true }
    }
    private val cancelled = AtomicBoolean(false)
    private val resultRef = AtomicReference<Result?>(null)
    private val doneLatch = CountDownLatch(1)
    private val totalBytes: Long = items.sumOf { it.size.coerceAtLeast(0L) }
        .let { if (it > 0L) it else (textMessage?.toByteArray()?.size?.toLong() ?: 0L) }

    fun start(): Int {
        val ss = identity.serverSslContext().serverSocketFactory.createServerSocket()
        ss.reuseAddress = true
        ss.bind(InetSocketAddress(0))
        boundPort = ss.localPort
        serverSocket = ss
        pool.execute {
            while (!ss.isClosed && !cancelled.get()) {
                val client = try { ss.accept() } catch (_: IOException) { break }
                pool.execute { handleClient(client) }
            }
        }
        return boundPort
    }

    fun awaitCompletion(timeoutSec: Long = 180L): Result {
        val finished = doneLatch.await(timeoutSec, TimeUnit.SECONDS)
        if (!finished) {
            finish(Result.Failed("Timeout waiting for receiver"))
        }
        return resultRef.get() ?: Result.Failed("Unknown state")
    }

    fun cancel() {
        cancelled.set(true)
        finish(Result.Cancelled)
        stop()
    }

    fun stop() {
        runCatching { serverSocket?.close() }
        serverSocket = null
        pool.shutdownNow()
    }

    private fun finish(res: Result) {
        if (resultRef.compareAndSet(null, res)) {
            val st = when (res) {
                Result.Success -> MtaTransferState.DONE
                Result.Cancelled -> MtaTransferState.CANCELLED
                Result.Rejected, is Result.Failed -> MtaTransferState.FAILED
            }
            onProgress(
                MtaProgress(
                    sending = true,
                    peerName = peerName,
                    detail = if (res is Result.Failed) res.message else "",
                    transferredBytes = if (res == Result.Success) totalBytes else 0L,
                    totalBytes = totalBytes,
                    state = st
                )
            )
            doneLatch.countDown()
        }
    }

    private fun handleClient(socket: Socket) {
        socket.use { sock ->
            sock.soTimeout = 90_000
            sock.tcpNoDelay = true
            val input = BufferedInputStream(sock.getInputStream(), 16 * 1024)
            val out = BufferedOutputStream(sock.getOutputStream(), 32 * 1024)
            try {
                val req = LocalSendHttpCodec.readRequest(input)
                val upgrade = req.headers["upgrade"].orEmpty()
                when {
                    upgrade.equals("websocket", ignoreCase = true) -> handleWebSocket(req, input, out)
                    req.method == "GET" && req.path == "/download" -> handleDownload(req, out)
                    else -> LocalSendHttpCodec.respondEmpty(out, 404)
                }
            } catch (e: Exception) {
                if (!cancelled.get() && resultRef.get() == null) {
                }
            }
        }
    }

    private fun handleWebSocket(req: LocalSendHttpCodec.Request, input: InputStream, out: OutputStream) {
        val wsKey = req.headers["sec-websocket-key"] ?: run {
            LocalSendHttpCodec.respondEmpty(out, 400)
            return
        }
        val accept = computeWsAccept(wsKey)
        val handshake = "HTTP/1.1 101 Switching Protocols\r\n" +
            "Upgrade: websocket\r\n" +
            "Connection: Upgrade\r\n" +
            "Sec-WebSocket-Accept: $accept\r\n\r\n"
        out.write(handshake.toByteArray(Charsets.US_ASCII))
        out.flush()

        onProgress(
            MtaProgress(
                sending = true,
                peerName = peerName,
                detail = items.firstOrNull()?.relativeName ?: "text",
                transferredBytes = 0L,
                totalBytes = totalBytes,
                state = MtaTransferState.WAITING_ACCEPT
            )
        )

        writeWsText(out, MtaWsMessage.versionNegotiation(0).encode())

        try {
            while (!cancelled.get() && resultRef.get() == null) {
                val frameText = readWsText(input, out) ?: break
                val msg = MtaWsMessage.parse(frameText) ?: continue
                when {
                    msg.type == "ack" && msg.name == "versionNegotiation" -> {
                        val fileName = when {
                            textMessage != null && items.isEmpty() -> "message.txt"
                            items.size == 1 -> items.first().relativeName.substringAfterLast('/')
                            else -> "${items.first().relativeName.substringAfterLast('/')}.zip"
                        }
                        val mime = when {
                            textMessage != null && items.isEmpty() -> "text/plain"
                            items.size == 1 -> items.first().mimeType
                            else -> "application/zip"
                        }
                        val sendReq = MtaSendRequest(
                            taskId = taskId,
                            senderId = senderId,
                            senderName = senderName,
                            fileName = fileName,
                            mimeType = mime,
                            fileCount = maxOf(items.size, 1),
                            totalSize = totalBytes,
                            catShareText = textMessage
                        )
                        writeWsText(out, MtaWsMessage.sendRequest(1, sendReq).encode())
                    }
                    msg.type == "ack" && msg.name == "sendRequest" -> {
                        onProgress(
                            MtaProgress(
                                sending = true,
                                peerName = peerName,
                                detail = items.firstOrNull()?.relativeName ?: "text",
                                transferredBytes = 0L,
                                totalBytes = totalBytes,
                                state = MtaTransferState.RUNNING
                            )
                        )
                    }
                    msg.name == "status" -> {
                        writeWsText(out, MtaWsMessage.ack(msg.id, "status").encode())
                        val statusType = msg.payload?.optInt("type", -1) ?: -1
                        val reason = msg.payload?.optString("reason").orEmpty()
                        when (statusType) {
                            1 -> finish(Result.Success)
                            3 -> finish(Result.Rejected)
                            else -> finish(Result.Failed(reason.ifBlank { "Status $statusType" }))
                        }
                        break
                    }
                }
            }
        } finally {
            if (!cancelled.get() && resultRef.get() == null) {
                finish(Result.Failed("Peer disconnected"))
            }
        }
    }

    private fun handleDownload(req: LocalSendHttpCodec.Request, out: OutputStream) {
        val reqTaskId = req.query["taskId"].orEmpty()
        if (reqTaskId != taskId) {
            LocalSendHttpCodec.respondEmpty(out, 404)
            return
        }
        val headers = "HTTP/1.1 200 OK\r\n" +
            "Content-Type: application/zip\r\n" +
            "Transfer-Encoding: chunked\r\n" +
            "Connection: close\r\n\r\n"
        out.write(headers.toByteArray(Charsets.US_ASCII))
        out.flush()

        val chunkOut = ChunkedOutputStream(out)
        val zos = ZipOutputStream(chunkOut).apply {
            setLevel(Deflater.NO_COMPRESSION)
        }
        var sentRawBytes = 0L
        var lastReport = 0L
        try {
            if (items.isEmpty() && textMessage != null) {
                val bytes = textMessage.toByteArray(Charsets.UTF_8)
                zos.putNextEntry(ZipEntry("message.txt"))
                zos.write(bytes)
                zos.closeEntry()
            } else {
                val buf = ByteArray(64 * 1024)
                val usedNames = HashSet<String>(items.size)
                for (item in items) {
                    if (cancelled.get()) return
                    val rawName = item.relativeName.trimStart('/').ifEmpty { item.file.name }
                    var entryName = rawName
                    if (!usedNames.add(entryName)) {
                        val dot = rawName.lastIndexOf('.')
                        val base = if (dot > 0) rawName.substring(0, dot) else rawName
                        val ext = if (dot > 0) rawName.substring(dot) else ""
                        var idx = 1
                        while (!usedNames.add("$base ($idx)$ext")) idx++
                        entryName = "$base ($idx)$ext"
                    }
                    zos.putNextEntry(ZipEntry(entryName))
                    item.file.inputStream().use { ins ->
                        while (true) {
                            if (cancelled.get()) return
                            val r = ins.read(buf)
                            if (r < 0) break
                            zos.write(buf, 0, r)
                            sentRawBytes += r
                            val now = System.currentTimeMillis()
                            if (now - lastReport >= 150L) {
                                lastReport = now
                                onProgress(
                                    MtaProgress(
                                        sending = true,
                                        peerName = peerName,
                                        detail = entryName,
                                        transferredBytes = sentRawBytes,
                                        totalBytes = totalBytes,
                                        state = MtaTransferState.RUNNING
                                    )
                                )
                            }
                        }
                    }
                    zos.closeEntry()
                }
            }
            if (cancelled.get()) return
            zos.finish()
            chunkOut.finish()
            out.flush()
        } catch (e: Exception) {
            if (!cancelled.get()) finish(Result.Failed(e.message ?: "Download stream failed"))
        }
    }

    private fun computeWsAccept(key: String): String {
        val sha1 = MessageDigest.getInstance("SHA-1")
            .digest((key.trim() + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(Charsets.US_ASCII))
        return Base64.getEncoder().encodeToString(sha1)
    }

    private fun writeWsText(out: OutputStream, text: String) {
        val payload = text.toByteArray(Charsets.UTF_8)
        out.write(0x81)
        when {
            payload.size <= 125 -> out.write(payload.size)
            payload.size <= 65535 -> {
                out.write(126)
                out.write((payload.size ushr 8) and 0xFF)
                out.write(payload.size and 0xFF)
            }
            else -> {
                out.write(127)
                val len = payload.size.toLong()
                for (shift in 56 downTo 0 step 8) out.write(((len ushr shift) and 0xFF).toInt())
            }
        }
        out.write(payload)
        out.flush()
    }

    private fun readWsText(input: InputStream, out: OutputStream): String? {
        while (true) {
            val b0 = input.read()
            if (b0 < 0) return null
            val b1 = input.read()
            if (b1 < 0) return null
            val opcode = b0 and 0x0F
            val masked = (b1 and 0x80) != 0
            var len = (b1 and 0x7F).toLong()
            if (len == 126L) {
                len = ((readByte(input) shl 8) or readByte(input)).toLong()
            } else if (len == 127L) {
                len = 0L
                repeat(8) { len = (len shl 8) or readByte(input).toLong() }
            }
            if (len < 0 || len > 4 * 1024 * 1024) return null
            val mask = if (masked) ByteArray(4).also { readFully(input, it) } else null
            val data = ByteArray(len.toInt()).also { readFully(input, it) }
            if (mask != null) {
                for (i in data.indices) data[i] = (data[i].toInt() xor mask[i % 4].toInt()).toByte()
            }
            when (opcode) {
                0x1 -> return String(data, Charsets.UTF_8)
                0x8 -> return null
                0x9 -> {
                    out.write(0x8A)
                    out.write(data.size.coerceAtMost(125))
                    out.write(data, 0, data.size.coerceAtMost(125))
                    out.flush()
                }
                else -> continue
            }
        }
    }

    private fun readByte(input: InputStream): Int {
        val v = input.read()
        if (v < 0) throw EOFException()
        return v
    }

    private fun readFully(input: InputStream, buf: ByteArray) {
        var off = 0
        while (off < buf.size) {
            val r = input.read(buf, off, buf.size - off)
            if (r < 0) throw EOFException()
            off += r
        }
    }

    private class ChunkedOutputStream(private val out: OutputStream) : OutputStream() {
        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
        override fun write(b: ByteArray, off: Int, len: Int) {
            if (len <= 0) return
            out.write("${Integer.toHexString(len)}\r\n".toByteArray(Charsets.US_ASCII))
            out.write(b, off, len)
            out.write("\r\n".toByteArray(Charsets.US_ASCII))
        }
        fun finish() {
            out.write("0\r\n\r\n".toByteArray(Charsets.US_ASCII))
            out.flush()
        }
    }
}
