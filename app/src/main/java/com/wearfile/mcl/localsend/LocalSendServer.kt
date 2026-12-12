package com.wearfile.mcl.localsend

import com.wearfile.mcl.filemgr.FileApi
import com.wearfile.mcl.localsend.LocalSendHttpCodec.HttpError
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLContext

class LocalSendServer(
    private val saveRootDir: File,
    private val port: Int = LocalSendProtocol.DEFAULT_PORT,
    private val sslContext: SSLContext?,
    private val selfInfoProvider: () -> LocalSendDeviceInfo,
    private val pinProvider: () -> String,
    private val quickSaveProvider: () -> Boolean,
    private val onPeerRegistered: (LocalSendPeer) -> Unit = {},
    private val onRequestApproval: (IncomingRequestPrompt, (Boolean) -> Unit) -> Unit,
    private val onTextReceived: (senderAlias: String, text: String) -> Unit = { _, _ -> },
    private val onProgress: (TransferProgress) -> Unit = {},
    private val onTraffic: () -> Unit = {}
) {
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile var boundPort: Int = port
        private set

    private val workerId = AtomicInteger()
    private val pool = Executors.newFixedThreadPool(MAX_WORKERS) { r ->
        Thread(r, "ls-http-${workerId.incrementAndGet()}").apply { isDaemon = true }
    }

    private val sessionLock = Any()
    @Volatile private var activeSession: ReceiveSession? = null
    @Volatile private var pendingDecision: PendingApproval? = null

    private class PendingApproval(
        val requestId: String,
        val latch: CountDownLatch = CountDownLatch(1),
        @Volatile var accepted: Boolean = false
    )

    private class ReceiveSession(
        val sessionId: String,
        val senderAlias: String,
        val senderIp: String,
        val files: Map<String, LocalSendFileMeta>,
        val tokens: Map<String, String>,
        val totalBytes: Long,
        val createdAtMs: Long = System.currentTimeMillis(),
        val lastActivityMs: AtomicLong = AtomicLong(System.currentTimeMillis()),
        val completedIds: MutableSet<String> = ConcurrentHashMap.newKeySet(),
        val inFlightPartFiles: MutableSet<File> = ConcurrentHashMap.newKeySet(),
        val transferredBytes: AtomicLong = AtomicLong(0L),
        val cancelled: AtomicBoolean = AtomicBoolean(false)
    )

    fun start() {
        val ss: ServerSocket = if (sslContext != null) {
            sslContext.serverSocketFactory.createServerSocket()
        } else {
            ServerSocket()
        }
        ss.reuseAddress = true
        ss.bind(InetSocketAddress(port))
        boundPort = ss.localPort
        serverSocket = ss
        Thread({
            while (!ss.isClosed) {
                val client = try { ss.accept() } catch (_: IOException) { break }
                try {
                    pool.execute { handleClient(client) }
                } catch (_: Exception) {
                    runCatching { client.close() }
                }
            }
        }, "ls-http-accept").apply { isDaemon = true }.start()
    }

    fun stop() {
        cancelActiveReceive()
        runCatching { serverSocket?.close() }
        serverSocket = null
        pool.shutdownNow()
    }

    fun respondApproval(requestId: String, accept: Boolean) {
        val p = pendingDecision
        if (p != null && p.requestId == requestId) {
            p.accepted = accept
            p.latch.countDown()
        }
    }

    fun cancelActiveReceive() {
        pendingDecision?.let {
            it.accepted = false
            it.latch.countDown()
        }
        val s = synchronized(sessionLock) {
            val cur = activeSession
            activeSession = null
            cur
        }
        if (s != null && s.cancelled.compareAndSet(false, true)) {
            cleanupSessionParts(s)
            onProgress(
                TransferProgress(
                    direction = TransferDirection.RECEIVE,
                    peerName = s.senderAlias,
                    currentFileName = "",
                    completedFiles = s.completedIds.size,
                    totalFiles = s.files.size,
                    transferredBytes = s.transferredBytes.get(),
                    totalBytes = s.totalBytes,
                    state = TransferState.CANCELLED
                )
            )
        }
    }

    private fun handleClient(socket: Socket) {
        socket.use { sock ->
            sock.soTimeout = SOCKET_TIMEOUT_MS
            sock.tcpNoDelay = true
            val ip = sock.inetAddress?.hostAddress.orEmpty()
            val input = BufferedInputStream(sock.getInputStream(), 16 * 1024)
            val out = sock.getOutputStream()
            try {
                val req = LocalSendHttpCodec.readRequest(input)
                onTraffic()
                route(req, ip, out)
            } catch (e: HttpError) {
                runCatching {
                    LocalSendHttpCodec.respondJson(out, e.status, JSONObject().put("message", e.message ?: "error"))
                }
            } catch (_: IOException) {
            } catch (e: Exception) {
                runCatching {
                    LocalSendHttpCodec.respondJson(out, 500, JSONObject().put("message", e.message ?: "error"))
                }
            }
        }
    }

    private fun route(req: LocalSendHttpCodec.Request, ip: String, out: OutputStream) {
        when {
            req.method == "GET" && (req.path == "/api/localsend/v2/info" || req.path == "/api/localsend/v1/info") ->
                LocalSendHttpCodec.respondJson(out, 200, selfInfoProvider().toJson())

            req.method == "POST" && (req.path == "/api/localsend/v2/register" || req.path == "/api/localsend/v1/register") ->
                handleRegister(req, ip, out)

            req.method == "POST" && req.path == "/api/localsend/v2/prepare-upload" ->
                handlePrepareUpload(req, ip, out)

            req.method == "POST" && req.path == "/api/localsend/v2/upload" ->
                handleUpload(req, ip, out)

            req.method == "POST" && req.path == "/api/localsend/v2/cancel" ->
                handleCancel(req, ip, out)

            else -> throw HttpError(404, "Not found")
        }
    }

    private fun handleRegister(req: LocalSendHttpCodec.Request, ip: String, out: OutputStream) {
        val body = LocalSendHttpCodec.readJsonBody(req)
        val peerInfo = LocalSendDeviceInfo.fromJson(body)
        val self = selfInfoProvider()
        if (peerInfo != null && !peerInfo.fingerprint.equals(self.fingerprint, ignoreCase = true) && ip.isNotBlank()) {
            onPeerRegistered(LocalSendPeer(ip = ip, info = peerInfo))
        }
        LocalSendHttpCodec.respondJson(out, 200, self.toJson())
    }

    private fun handlePrepareUpload(req: LocalSendHttpCodec.Request, ip: String, out: OutputStream) {
        val expectedPin = pinProvider().trim()
        if (expectedPin.isNotEmpty()) {
            val givenPin = req.query["pin"].orEmpty().trim()
            if (!MessageDigest.isEqual(givenPin.toByteArray(), expectedPin.toByteArray())) {
                throw HttpError(401, "Invalid PIN")
            }
        }

        val body = LocalSendHttpCodec.readJsonBody(req)
        val infoObj = body.optJSONObject("info") ?: throw HttpError(400, "Missing info")
        val senderInfo = LocalSendDeviceInfo.fromJson(infoObj) ?: throw HttpError(400, "Invalid info")
        val filesObj = body.optJSONObject("files") ?: throw HttpError(400, "Missing files")

        val files = LinkedHashMap<String, LocalSendFileMeta>()
        val keys = filesObj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val fObj = filesObj.optJSONObject(k) ?: throw HttpError(400, "Invalid file entry")
            val meta = LocalSendFileMeta.fromJson(k, fObj) ?: throw HttpError(400, "Invalid file metadata")
            files[meta.id] = meta
            if (files.size > LocalSendProtocol.MAX_FILES_PER_SESSION) {
                throw HttpError(400, "Too many files")
            }
        }
        if (files.isEmpty()) throw HttpError(400, "Empty file list")

        val self = selfInfoProvider()
        if (!senderInfo.fingerprint.equals(self.fingerprint, ignoreCase = true) && ip.isNotBlank()) {
            onPeerRegistered(LocalSendPeer(ip = ip, info = senderInfo))
        }

        val requestId = randomToken(8)
        val approval = synchronized(sessionLock) {
            expireStaleSessionLocked()
            if (activeSession != null || pendingDecision != null) {
                throw HttpError(409, "Blocked by another session")
            }
            if (quickSaveProvider()) null else PendingApproval(requestId).also { pendingDecision = it }
        }

        val totalBytes = files.values.sumOf { it.size.coerceAtLeast(0L) }
        val inlineTexts = files.values.filter { it.isInlineTextOnly }
        val allInlineText = inlineTexts.size == files.size

        if (approval != null) {
            try {
                val prompt = IncomingRequestPrompt(
                    requestId = requestId,
                    senderAlias = senderInfo.alias,
                    senderModel = senderInfo.deviceModel,
                    senderIp = ip,
                    fileCount = files.size,
                    totalBytes = totalBytes,
                    firstFileName = files.values.first().fileName,
                    textPreview = if (allInlineText) inlineTexts.joinToString("\n") { it.preview.orEmpty() } else null
                )
                onRequestApproval(prompt) { accept -> respondApproval(requestId, accept) }
                val completed = approval.latch.await(APPROVAL_TIMEOUT_SEC, TimeUnit.SECONDS)
                if (!completed || !approval.accepted) {
                    throw HttpError(403, "Rejected")
                }
            } finally {
                synchronized(sessionLock) {
                    if (pendingDecision === approval) pendingDecision = null
                }
            }
        }

        if (allInlineText) {
            val combined = inlineTexts.joinToString("\n") { it.preview.orEmpty() }
            onTextReceived(senderInfo.alias, combined)
            onProgress(
                TransferProgress(
                    direction = TransferDirection.RECEIVE,
                    peerName = senderInfo.alias,
                    currentFileName = files.values.first().fileName,
                    completedFiles = files.size,
                    totalFiles = files.size,
                    transferredBytes = totalBytes,
                    totalBytes = totalBytes,
                    state = TransferState.DONE
                )
            )
            LocalSendHttpCodec.respondEmpty(out, 204)
            return
        }

        val sessionId = randomToken(16)
        val tokens = LinkedHashMap<String, String>(files.size)
        val tokensJson = JSONObject()
        files.keys.forEach { fileId ->
            val tok = randomToken(16)
            tokens[fileId] = tok
            tokensJson.put(fileId, tok)
        }

        val session = ReceiveSession(
            sessionId = sessionId,
            senderAlias = senderInfo.alias,
            senderIp = normalizeIp(ip),
            files = files,
            tokens = tokens,
            totalBytes = totalBytes
        )
        synchronized(sessionLock) {
            expireStaleSessionLocked()
            if (activeSession != null) throw HttpError(409, "Blocked by another session")
            activeSession = session
        }

        onProgress(
            TransferProgress(
                direction = TransferDirection.RECEIVE,
                peerName = senderInfo.alias,
                currentFileName = files.values.first().fileName,
                completedFiles = 0,
                totalFiles = files.size,
                transferredBytes = 0L,
                totalBytes = totalBytes,
                state = TransferState.RUNNING
            )
        )

        val resp = JSONObject()
            .put("sessionId", sessionId)
            .put("files", tokensJson)
        LocalSendHttpCodec.respondJson(out, 200, resp)
    }

    private fun handleUpload(req: LocalSendHttpCodec.Request, ip: String, out: OutputStream) {
        val sessionId = req.query["sessionId"].orEmpty()
        val fileId = req.query["fileId"].orEmpty()
        val token = req.query["token"].orEmpty()
        if (sessionId.isEmpty() || fileId.isEmpty() || token.isEmpty()) {
            throw HttpError(400, "Missing parameters")
        }

        val session = synchronized(sessionLock) { activeSession }
            ?: throw HttpError(409, "No active session")
        if (session.cancelled.get()) throw HttpError(409, "Session cancelled")
        if (session.sessionId != sessionId) throw HttpError(403, "Invalid session")
        if (session.senderIp.isNotEmpty() && session.senderIp != normalizeIp(ip)) {
            throw HttpError(403, "Invalid sender IP")
        }
        val expectedToken = session.tokens[fileId] ?: throw HttpError(403, "Unknown fileId")
        if (!MessageDigest.isEqual(token.toByteArray(), expectedToken.toByteArray())) {
            throw HttpError(403, "Invalid token")
        }
        val meta = session.files[fileId] ?: throw HttpError(400, "Unknown file metadata")
        if (session.completedIds.contains(fileId)) {
            LocalSendHttpCodec.respondEmpty(out, 200)
            return
        }
        if (!req.chunked && req.contentLength < 0L) {
            throw HttpError(400, "Content-Length or chunked encoding required")
        }

        val rootCanonical = saveRootDir.apply { mkdirs() }.canonicalFile
        val safePartSuffix = fileId.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(24).ifEmpty { "f" }
        val partFile = File(rootCanonical, ".ls-${sessionId.take(8)}-$safePartSuffix-${randomToken(4)}.wf-part")
        session.inFlightPartFiles.add(partFile)
        session.lastActivityMs.set(System.currentTimeMillis())

        val shaDigest = if (!meta.sha256.isNullOrBlank()) MessageDigest.getInstance("SHA-256") else null
        var lastReportMs = 0L
        var lastTrafficMs = 0L
        var uploadFailed = false
        try {
            java.io.BufferedOutputStream(partFile.outputStream(), 256 * 1024).use { os ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    if (session.cancelled.get()) throw HttpError(409, "Session cancelled")
                    val r = req.body.read(buf)
                    if (r < 0) break
                    if (r == 0) continue
                    os.write(buf, 0, r)
                    shaDigest?.update(buf, 0, r)
                    val now = System.currentTimeMillis()
                    session.lastActivityMs.set(now)
                    if (now - lastTrafficMs >= 1000L) {
                        lastTrafficMs = now
                        onTraffic()
                    }
                    val writtenTotal = session.transferredBytes.addAndGet(r.toLong())
                    if (now - lastReportMs >= 150L) {
                        lastReportMs = now
                        onProgress(
                            TransferProgress(
                                direction = TransferDirection.RECEIVE,
                                peerName = session.senderAlias,
                                currentFileName = meta.fileName,
                                completedFiles = session.completedIds.size,
                                totalFiles = session.files.size,
                                transferredBytes = writtenTotal,
                                totalBytes = session.totalBytes,
                                state = TransferState.RUNNING
                            )
                        )
                    }
                }
            }

            if (session.cancelled.get()) throw HttpError(409, "Session cancelled")

            if (shaDigest != null) {
                val actual = shaDigest.digest().joinToString("") { "%02x".format(Locale.US, it) }
                if (!actual.equals(meta.sha256, ignoreCase = true)) {
                    throw HttpError(422, "SHA-256 mismatch")
                }
            }

            val segments = LocalSendProtocol.sanitizeRelativePath(meta.fileName)
            var targetDir = rootCanonical
            for (i in 0 until segments.size - 1) {
                val next = File(targetDir, segments[i])
                val nextCanonical = next.canonicalFile
                if (nextCanonical != rootCanonical && !nextCanonical.path.startsWith(rootCanonical.path + File.separator)) {
                    throw HttpError(403, "Invalid path")
                }
                if (!next.exists()) next.mkdirs()
                targetDir = nextCanonical
            }
            val targetDirCanonical = targetDir.canonicalFile
            if (targetDirCanonical != rootCanonical && !targetDirCanonical.path.startsWith(rootCanonical.path + File.separator)) {
                throw HttpError(403, "Invalid path")
            }
            val target = FileApi.uniqueTarget(targetDirCanonical, segments.last())
            if (!partFile.renameTo(target)) {
                partFile.copyTo(target, overwrite = false)
                partFile.delete()
            }
            session.inFlightPartFiles.remove(partFile)
            session.completedIds.add(fileId)

            val finishedAll = session.completedIds.size >= session.files.size
            if (finishedAll) {
                synchronized(sessionLock) {
                    if (activeSession === session) activeSession = null
                }
            }
            onProgress(
                TransferProgress(
                    direction = TransferDirection.RECEIVE,
                    peerName = session.senderAlias,
                    currentFileName = meta.fileName,
                    completedFiles = session.completedIds.size,
                    totalFiles = session.files.size,
                    transferredBytes = if (finishedAll) session.totalBytes else session.transferredBytes.get(),
                    totalBytes = session.totalBytes,
                    state = if (finishedAll) TransferState.DONE else TransferState.RUNNING
                )
            )
            LocalSendHttpCodec.respondEmpty(out, 200)
        } catch (e: Exception) {
            uploadFailed = true
            throw e
        } finally {
            session.inFlightPartFiles.remove(partFile)
            if (partFile.exists()) runCatching { partFile.delete() }
            if (uploadFailed && !session.cancelled.get() && session.inFlightPartFiles.isEmpty()) {
                val cleared = synchronized(sessionLock) {
                    if (activeSession === session) {
                        activeSession = null
                        true
                    } else false
                }
                if (cleared) {
                    onProgress(
                        TransferProgress(
                            direction = TransferDirection.RECEIVE,
                            peerName = session.senderAlias,
                            currentFileName = meta.fileName,
                            completedFiles = session.completedIds.size,
                            totalFiles = session.files.size,
                            transferredBytes = session.transferredBytes.get(),
                            totalBytes = session.totalBytes,
                            state = TransferState.FAILED
                        )
                    )
                }
            }
        }
    }

    private fun handleCancel(req: LocalSendHttpCodec.Request, ip: String, out: OutputStream) {
        val sessionId = req.query["sessionId"].orEmpty()
        if (sessionId.isEmpty()) throw HttpError(400, "Missing sessionId")
        val normalizedIp = normalizeIp(ip)
        val match = synchronized(sessionLock) {
            val cur = activeSession
            if (cur != null && cur.sessionId == sessionId &&
                (cur.senderIp.isEmpty() || cur.senderIp == normalizedIp)
            ) {
                activeSession = null
                cur
            } else null
        }
        if (match != null && match.cancelled.compareAndSet(false, true)) {
            cleanupSessionParts(match)
            onProgress(
                TransferProgress(
                    direction = TransferDirection.RECEIVE,
                    peerName = match.senderAlias,
                    currentFileName = "",
                    completedFiles = match.completedIds.size,
                    totalFiles = match.files.size,
                    transferredBytes = match.transferredBytes.get(),
                    totalBytes = match.totalBytes,
                    state = TransferState.CANCELLED
                )
            )
        }
        LocalSendHttpCodec.respondEmpty(out, 200)
    }

    private fun expireStaleSessionLocked() {
        val cur = activeSession ?: return
        if (System.currentTimeMillis() - cur.lastActivityMs.get() > SESSION_IDLE_EXPIRE_MS) {
            cur.cancelled.set(true)
            cleanupSessionParts(cur)
            activeSession = null
        }
    }

    private fun cleanupSessionParts(session: ReceiveSession) {
        session.inFlightPartFiles.toList().forEach { f ->
            runCatching { if (f.exists()) f.delete() }
        }
        session.inFlightPartFiles.clear()
    }

    private fun normalizeIp(raw: String): String =
        raw.removePrefix("::ffff:").lowercase(Locale.US)

    companion object {
        private const val MAX_WORKERS = 8
        private const val SOCKET_TIMEOUT_MS = 60_000
        private const val APPROVAL_TIMEOUT_SEC = 60L
        private const val SESSION_IDLE_EXPIRE_MS = 5 * 60 * 1000L
        private val RANDOM = SecureRandom()

        private fun randomToken(bytes: Int): String = ByteArray(bytes).also { RANDOM.nextBytes(it) }
            .joinToString("") { "%02x".format(Locale.US, it) }
    }
}
