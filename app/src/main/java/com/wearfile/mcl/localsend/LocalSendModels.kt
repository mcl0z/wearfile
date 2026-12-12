package com.wearfile.mcl.localsend

import org.json.JSONObject
import java.io.File
import java.net.URLConnection

object LocalSendProtocol {
    const val DEFAULT_PORT = 53317
    const val MULTICAST_GROUP = "224.0.0.167"
    const val PROTOCOL_VERSION = "2.1"
    const val MAX_JSON_BYTES = 2 * 1024 * 1024
    const val MAX_FILES_PER_SESSION = 2000

    fun sanitizeRelativePath(raw: String): List<String> {
        val cleaned = raw.replace('\\', '/').trim().trim('/')
        if (cleaned.isEmpty()) return listOf("file")
        val segments = cleaned.split('/').mapNotNull { seg ->
            val trimmed = seg.trim()
            when {
                trimmed.isEmpty() || trimmed == "." || trimmed == ".." -> null
                trimmed.any { it.code < 32 || it == ':' || it == '*' || it == '?' || it == '"' || it == '<' || it == '>' || it == '|' } ->
                    trimmed.map { c ->
                        if (c.code < 32 || c in ":*?\"<>|") '_' else c
                    }.joinToString("").trim('.').ifEmpty { null }
                else -> trimmed
            }
        }
        return segments.ifEmpty { listOf("file") }
    }

    fun guessMimeType(fileName: String): String {
        val lower = fileName.lowercase()
        return when {
            lower.endsWith(".apk") -> "application/vnd.android.package-archive"
            lower.endsWith(".jpg") || lower.endsWith(".jpeg") -> "image/jpeg"
            lower.endsWith(".png") -> "image/png"
            lower.endsWith(".webp") -> "image/webp"
            lower.endsWith(".gif") -> "image/gif"
            lower.endsWith(".mp3") -> "audio/mpeg"
            lower.endsWith(".flac") -> "audio/flac"
            lower.endsWith(".wav") -> "audio/wav"
            lower.endsWith(".m4a") -> "audio/mp4"
            lower.endsWith(".mp4") -> "video/mp4"
            lower.endsWith(".mkv") -> "video/x-matroska"
            lower.endsWith(".pdf") -> "application/pdf"
            lower.endsWith(".epub") -> "application/epub+zip"
            lower.endsWith(".txt") || lower.endsWith(".md") || lower.endsWith(".log") -> "text/plain"
            lower.endsWith(".json") -> "application/json"
            lower.endsWith(".zip") -> "application/zip"
            lower.endsWith(".7z") -> "application/x-7z-compressed"
            lower.endsWith(".rar") -> "application/vnd.rar"
            else -> runCatching { URLConnection.guessContentTypeFromName(fileName) }.getOrNull()
                ?: "application/octet-stream"
        }
    }
}

data class LocalSendDeviceInfo(
    val alias: String,
    val version: String = LocalSendProtocol.PROTOCOL_VERSION,
    val deviceModel: String? = null,
    val deviceType: String = "mobile",
    val fingerprint: String,
    val port: Int = LocalSendProtocol.DEFAULT_PORT,
    val protocol: String = "https",
    val download: Boolean = false
) {
    fun toJson(announce: Boolean? = null): JSONObject = JSONObject().apply {
        put("alias", alias)
        put("version", version)
        if (!deviceModel.isNullOrBlank()) put("deviceModel", deviceModel)
        put("deviceType", deviceType)
        put("fingerprint", fingerprint)
        put("port", port)
        put("protocol", protocol)
        put("download", download)
        if (announce != null) put("announce", announce)
    }

    companion object {
        fun fromJson(obj: JSONObject, fallbackPort: Int = LocalSendProtocol.DEFAULT_PORT): LocalSendDeviceInfo? {
            val alias = obj.optString("alias").trim()
            val fingerprint = obj.optString("fingerprint").trim()
            if (alias.isEmpty() || fingerprint.isEmpty()) return null
            val protocol = obj.optString("protocol", "https").lowercase().let {
                if (it == "http") "http" else "https"
            }
            val port = obj.optInt("port", fallbackPort).takeIf { it in 1..65535 } ?: fallbackPort
            val rawModel = if (obj.isNull("deviceModel")) null else obj.optString("deviceModel").takeIf { it.isNotBlank() }
            val rawType = if (obj.isNull("deviceType")) "mobile" else obj.optString("deviceType", "mobile").ifBlank { "mobile" }
            return LocalSendDeviceInfo(
                alias = alias,
                version = obj.optString("version", LocalSendProtocol.PROTOCOL_VERSION).ifBlank { "2.0" },
                deviceModel = rawModel,
                deviceType = rawType,
                fingerprint = fingerprint,
                port = port,
                protocol = protocol,
                download = obj.optBoolean("download", false)
            )
        }
    }
}

data class LocalSendPeer(
    val ip: String,
    val info: LocalSendDeviceInfo,
    val lastSeenMs: Long = System.currentTimeMillis()
) {
    val id: String get() = info.fingerprint
    val baseUrl: String get() = "${info.protocol}://$ip:${info.port}"
}

data class LocalSendFileMeta(
    val id: String,
    val fileName: String,
    val size: Long,
    val fileType: String,
    val sha256: String? = null,
    val preview: String? = null
) {
    val isInlineTextOnly: Boolean
        get() = preview != null && fileType.startsWith("text/") && size <= 64 * 1024

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("fileName", fileName)
        put("size", size)
        put("fileType", fileType)
        if (!sha256.isNullOrBlank()) put("sha256", sha256)
        if (preview != null) put("preview", preview)
    }

    companion object {
        fun fromJson(keyId: String, obj: JSONObject): LocalSendFileMeta? {
            val id = obj.optString("id", keyId).ifBlank { keyId }
            val fileName = obj.optString("fileName").trim()
            val size = obj.optLong("size", -1L)
            val fileType = obj.optString("fileType", "application/octet-stream").ifBlank { "application/octet-stream" }
            if (id.isEmpty() || fileName.isEmpty() || size < 0L) return null
            val sha = if (obj.isNull("sha256")) null else obj.optString("sha256").takeIf { it.isNotBlank() }
            val preview = if (obj.isNull("preview")) null else obj.optString("preview")
            return LocalSendFileMeta(id, fileName, size, fileType, sha, preview)
        }
    }
}

data class LocalSendOutgoingItem(
    val id: String,
    val file: File,
    val relativeName: String,
    val size: Long = file.length(),
    val mimeType: String = LocalSendProtocol.guessMimeType(relativeName)
) {
    fun toMeta(): LocalSendFileMeta = LocalSendFileMeta(
        id = id,
        fileName = relativeName,
        size = size,
        fileType = mimeType
    )
}

data class IncomingRequestPrompt(
    val requestId: String,
    val senderAlias: String,
    val senderModel: String?,
    val senderIp: String,
    val fileCount: Int,
    val totalBytes: Long,
    val firstFileName: String,
    val textPreview: String? = null
)

enum class TransferDirection { RECEIVE, SEND }
enum class TransferState { WAITING_ACCEPT, RUNNING, DONE, FAILED, CANCELLED }

data class TransferProgress(
    val direction: TransferDirection,
    val peerName: String,
    val currentFileName: String,
    val completedFiles: Int,
    val totalFiles: Int,
    val transferredBytes: Long,
    val totalBytes: Long,
    val state: TransferState,
    val error: String? = null
) {
    val fraction: Float
        get() = when {
            state == TransferState.DONE -> 1f
            totalBytes > 0L -> (transferredBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            totalFiles > 0 -> (completedFiles.toFloat() / totalFiles.toFloat()).coerceIn(0f, 1f)
            else -> 0f
        }
}

data class LocalSendStatus(
    val running: Boolean = false,
    val alias: String = "",
    val ip: String? = null,
    val port: Int = LocalSendProtocol.DEFAULT_PORT,
    val https: Boolean = true,
    val failed: Boolean = false
)
