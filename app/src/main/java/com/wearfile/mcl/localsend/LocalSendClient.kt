package com.wearfile.mcl.localsend

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.Proxy
import java.net.URLEncoder
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

object LocalSendClient {
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    private val OCTET_MEDIA = "application/octet-stream".toMediaType()
    private val sharedBaseClient: OkHttpClient = OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY)
        .retryOnConnectionFailure(false)
        .build()

    sealed class SendResult {
        data object Success : SendResult()
        data object PinRequired : SendResult()
        data object Rejected : SendResult()
        data object Busy : SendResult()
        data object Cancelled : SendResult()
        data class Failed(val message: String) : SendResult()
    }

    private fun buildClient(
        protocol: String,
        expectedFingerprint: String? = null,
        connectTimeoutSec: Long = 5,
        readTimeoutSec: Long = 65
    ): OkHttpClient {
        val builder = sharedBaseClient.newBuilder()
            .connectTimeout(connectTimeoutSec, TimeUnit.SECONDS)
            .readTimeout(readTimeoutSec, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
        if (protocol == "https") {
            val (ctx, tm) = LocalSendIdentity.clientTls(expectedFingerprint)
            builder.sslSocketFactory(ctx.socketFactory, tm)
            builder.hostnameVerifier { _, _ -> true }
        }
        return builder.build()
    }

    fun register(
        ip: String,
        port: Int,
        protocol: String,
        selfInfo: LocalSendDeviceInfo,
        expectedFingerprint: String? = null
    ): LocalSendPeer? {
        val client = buildClient(protocol, expectedFingerprint, connectTimeoutSec = 3, readTimeoutSec = 4)
        val url = "$protocol://$ip:$port/api/localsend/v2/register"
        val req = Request.Builder()
            .url(url)
            .post(selfInfo.toJson().toString().toRequestBody(JSON_MEDIA))
            .build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val raw = resp.body?.string().orEmpty()
                val json = JSONObject(raw)
                val info = LocalSendDeviceInfo.fromJson(json, fallbackPort = port) ?: return@use null
                if (info.fingerprint.equals(selfInfo.fingerprint, ignoreCase = true)) return@use null
                LocalSendPeer(ip = ip, info = info)
            }
        }.getOrNull()
    }

    fun probe(ip: String, port: Int, selfInfo: LocalSendDeviceInfo): LocalSendPeer? {
        register(ip, port, "https", selfInfo)?.let { return it }
        return register(ip, port, "http", selfInfo)
    }

    fun collectOutgoingItems(inputs: List<File>): List<LocalSendOutgoingItem> {
        val out = ArrayList<LocalSendOutgoingItem>()
        fun walk(file: File, prefix: String, depth: Int) {
            if (out.size >= LocalSendProtocol.MAX_FILES_PER_SESSION || depth > 24) return
            if (!file.exists()) return
            if (runCatching { Files.isSymbolicLink(file.toPath()) }.getOrDefault(false)) return
            val rel = if (prefix.isEmpty()) file.name else "$prefix/${file.name}"
            if (file.isFile) {
                out += LocalSendOutgoingItem(
                    id = UUID.randomUUID().toString(),
                    file = file,
                    relativeName = rel
                )
            } else if (file.isDirectory) {
                file.listFiles()?.sortedBy { it.name.lowercase() }?.forEach { child ->
                    walk(child, rel, depth + 1)
                }
            }
        }
        inputs.forEach { walk(it, "", 0) }
        return out
    }

    fun sendText(
        peer: LocalSendPeer,
        selfInfo: LocalSendDeviceInfo,
        text: String,
        pin: String? = null
    ): SendResult {
        val bytes = text.toByteArray(Charsets.UTF_8)
        val fileId = UUID.randomUUID().toString()
        val meta = LocalSendFileMeta(
            id = fileId,
            fileName = "message.txt",
            size = bytes.size.toLong(),
            fileType = "text/plain",
            preview = text
        )
        val expectedFp = if (peer.info.protocol == "https") peer.info.fingerprint else null
        val client = buildClient(peer.info.protocol, expectedFp)
        val payload = JSONObject()
            .put("info", selfInfo.toJson())
            .put("files", JSONObject().put(fileId, meta.toJson()))
        val url = buildUrl(peer.baseUrl, "/api/localsend/v2/prepare-upload", pin?.takeIf { it.isNotBlank() }?.let { mapOf("pin" to it) })
        val req = Request.Builder().url(url).post(payload.toString().toRequestBody(JSON_MEDIA)).build()
        return try {
            client.newCall(req).execute().use { resp ->
                when (resp.code) {
                    204 -> SendResult.Success
                    200 -> {
                        val json = JSONObject(resp.body?.string().orEmpty())
                        val sessionId = json.optString("sessionId")
                        val token = json.optJSONObject("files")?.optString(fileId).orEmpty()
                        if (sessionId.isEmpty() || token.isEmpty()) return@use SendResult.Success
                        val upUrl = buildUrl(
                            peer.baseUrl,
                            "/api/localsend/v2/upload",
                            mapOf("sessionId" to sessionId, "fileId" to fileId, "token" to token)
                        )
                        val upReq = Request.Builder()
                            .url(upUrl)
                            .post(bytes.toRequestBody(OCTET_MEDIA))
                            .build()
                        client.newCall(upReq).execute().use { upResp ->
                            if (upResp.isSuccessful) SendResult.Success
                            else SendResult.Failed("HTTP ${upResp.code}")
                        }
                    }
                    401 -> SendResult.PinRequired
                    403 -> SendResult.Rejected
                    409 -> SendResult.Busy
                    else -> SendResult.Failed("HTTP ${resp.code}")
                }
            }
        } catch (e: Exception) {
            SendResult.Failed(e.message ?: "Network error")
        }
    }

    fun sendFiles(
        peer: LocalSendPeer,
        selfInfo: LocalSendDeviceInfo,
        items: List<LocalSendOutgoingItem>,
        pin: String? = null,
        cancelled: AtomicBoolean = AtomicBoolean(false),
        onProgress: (TransferProgress) -> Unit = {}
    ): SendResult {
        if (items.isEmpty()) return SendResult.Failed("No files")
        val totalBytes = items.sumOf { it.size.coerceAtLeast(0L) }
        val expectedFp = if (peer.info.protocol == "https") peer.info.fingerprint else null
        val client = buildClient(peer.info.protocol, expectedFp)

        onProgress(
            TransferProgress(
                direction = TransferDirection.SEND,
                peerName = peer.info.alias,
                currentFileName = items.first().relativeName,
                completedFiles = 0,
                totalFiles = items.size,
                transferredBytes = 0L,
                totalBytes = totalBytes,
                state = TransferState.WAITING_ACCEPT
            )
        )

        val filesJson = JSONObject()
        items.forEach { filesJson.put(it.id, it.toMeta().toJson()) }
        val prepareBody = JSONObject()
            .put("info", selfInfo.toJson())
            .put("files", filesJson)

        val prepareUrl = buildUrl(
            peer.baseUrl,
            "/api/localsend/v2/prepare-upload",
            pin?.takeIf { it.isNotBlank() }?.let { mapOf("pin" to it) }
        )

        val sessionId: String
        val tokenMap = HashMap<String, String>()
        try {
            val prepCall = client.newCall(
                Request.Builder().url(prepareUrl).post(prepareBody.toString().toRequestBody(JSON_MEDIA)).build()
            )
            prepCall.execute().use { resp ->
                if (cancelled.get()) return finishCancel(peer, items, totalBytes, onProgress)
                when (resp.code) {
                    204 -> {
                        onProgress(
                            TransferProgress(
                                direction = TransferDirection.SEND,
                                peerName = peer.info.alias,
                                currentFileName = items.last().relativeName,
                                completedFiles = items.size,
                                totalFiles = items.size,
                                transferredBytes = totalBytes,
                                totalBytes = totalBytes,
                                state = TransferState.DONE
                            )
                        )
                        return SendResult.Success
                    }
                    200 -> {
                        val json = JSONObject(resp.body?.string().orEmpty())
                        sessionId = json.optString("sessionId")
                        val tokensObj = json.optJSONObject("files")
                        if (sessionId.isEmpty() || tokensObj == null) {
                            return finishFail(peer, items, totalBytes, "Invalid prepare response", onProgress)
                        }
                        val keys = tokensObj.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            tokenMap[k] = tokensObj.optString(k)
                        }
                    }
                    401 -> return SendResult.PinRequired
                    403 -> return finishFail(peer, items, totalBytes, "Rejected", onProgress).let { SendResult.Rejected }
                    409 -> return finishFail(peer, items, totalBytes, "Busy", onProgress).let { SendResult.Busy }
                    else -> return finishFail(peer, items, totalBytes, "HTTP ${resp.code}", onProgress)
                }
            }
        } catch (e: Exception) {
            if (cancelled.get()) return finishCancel(peer, items, totalBytes, onProgress)
            return finishFail(peer, items, totalBytes, e.message ?: "Connect failed", onProgress)
        }

        var sentBytesTotal = 0L
        var completed = 0
        for (item in items) {
            if (cancelled.get()) {
                sendCancel(client, peer.baseUrl, sessionId)
                return finishCancel(peer, items, totalBytes, onProgress)
            }
            val token = tokenMap[item.id]
            if (token.isNullOrEmpty()) {
                completed++
                continue
            }

            val uploadUrl = buildUrl(
                peer.baseUrl,
                "/api/localsend/v2/upload",
                mapOf("sessionId" to sessionId, "fileId" to item.id, "token" to token)
            )
            val baseOffset = sentBytesTotal
            val body = streamingFileBody(item.file, cancelled) { deltaWritten ->
                onProgress(
                    TransferProgress(
                        direction = TransferDirection.SEND,
                        peerName = peer.info.alias,
                        currentFileName = item.relativeName,
                        completedFiles = completed,
                        totalFiles = items.size,
                        transferredBytes = baseOffset + deltaWritten,
                        totalBytes = totalBytes,
                        state = TransferState.RUNNING
                    )
                )
            }
            try {
                client.newCall(Request.Builder().url(uploadUrl).post(body).build()).execute().use { resp ->
                    if (cancelled.get()) {
                        sendCancel(client, peer.baseUrl, sessionId)
                        return finishCancel(peer, items, totalBytes, onProgress)
                    }
                    if (!resp.isSuccessful) {
                        sendCancel(client, peer.baseUrl, sessionId)
                        return finishFail(peer, items, totalBytes, "HTTP ${resp.code}", onProgress)
                    }
                }
            } catch (e: Exception) {
                sendCancel(client, peer.baseUrl, sessionId)
                if (cancelled.get()) return finishCancel(peer, items, totalBytes, onProgress)
                return finishFail(peer, items, totalBytes, e.message ?: "Upload failed", onProgress)
            }

            sentBytesTotal += item.size
            completed++
            onProgress(
                TransferProgress(
                    direction = TransferDirection.SEND,
                    peerName = peer.info.alias,
                    currentFileName = item.relativeName,
                    completedFiles = completed,
                    totalFiles = items.size,
                    transferredBytes = sentBytesTotal,
                    totalBytes = totalBytes,
                    state = if (completed >= items.size) TransferState.DONE else TransferState.RUNNING
                )
            )
        }
        return SendResult.Success
    }

    private fun streamingFileBody(
        file: File,
        cancelled: AtomicBoolean,
        onBytes: (Long) -> Unit
    ): RequestBody = object : RequestBody() {
        override fun contentType() = OCTET_MEDIA
        override fun contentLength(): Long = file.length()
        override fun writeTo(sink: BufferedSink) {
            val buf = ByteArray(64 * 1024)
            var written = 0L
            var lastReport = 0L
            file.inputStream().use { ins ->
                while (true) {
                    if (cancelled.get()) throw IOException("Cancelled")
                    val r = ins.read(buf)
                    if (r < 0) break
                    sink.write(buf, 0, r)
                    written += r
                    val now = System.currentTimeMillis()
                    if (now - lastReport >= 150L) {
                        lastReport = now
                        onBytes(written)
                    }
                }
            }
            sink.flush()
            onBytes(written)
        }
    }

    private fun sendCancel(client: OkHttpClient, baseUrl: String, sessionId: String) {
        runCatching {
            val url = buildUrl(baseUrl, "/api/localsend/v2/cancel", mapOf("sessionId" to sessionId))
            client.newCall(Request.Builder().url(url).post(ByteArray(0).toRequestBody(null)).build())
                .execute().close()
        }
    }

    private fun finishCancel(
        peer: LocalSendPeer,
        items: List<LocalSendOutgoingItem>,
        totalBytes: Long,
        onProgress: (TransferProgress) -> Unit
    ): SendResult {
        onProgress(
            TransferProgress(
                direction = TransferDirection.SEND,
                peerName = peer.info.alias,
                currentFileName = "",
                completedFiles = 0,
                totalFiles = items.size,
                transferredBytes = 0L,
                totalBytes = totalBytes,
                state = TransferState.CANCELLED
            )
        )
        return SendResult.Cancelled
    }

    private fun finishFail(
        peer: LocalSendPeer,
        items: List<LocalSendOutgoingItem>,
        totalBytes: Long,
        msg: String,
        onProgress: (TransferProgress) -> Unit
    ): SendResult {
        onProgress(
            TransferProgress(
                direction = TransferDirection.SEND,
                peerName = peer.info.alias,
                currentFileName = "",
                completedFiles = 0,
                totalFiles = items.size,
                transferredBytes = 0L,
                totalBytes = totalBytes,
                state = TransferState.FAILED,
                error = msg
            )
        )
        return SendResult.Failed(msg)
    }

    private fun buildUrl(base: String, path: String, query: Map<String, String>? = null): String {
        if (query.isNullOrEmpty()) return "$base$path"
        val q = query.entries.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }
        return "$base$path?$q"
    }
}
