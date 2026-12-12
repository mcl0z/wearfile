package com.wearfile.mcl.baidu

import java.io.IOException
import java.net.URI

internal object BaiduPolicy {
    fun safeName(name: String): String {
        if (name.isBlank() || name == "." || name == ".." || name.length > 240 ||
            name.any { it == '/' || it == '\\' || it.code < 32 || it.code == 127 }) {
            throw IOException("Invalid cloud filename")
        }
        return name
    }

    fun trustedUrl(url: String, download: Boolean = false): String {
        val uri = try { URI(url) } catch (_: Exception) { throw IOException("Invalid cloud URL") }
        val host = uri.host?.lowercase().orEmpty()
        val domains = if (download) listOf("baidu.com", "baidupcs.com", "baidubce.com") else listOf("baidu.com")
        if (uri.scheme != "https" || uri.rawUserInfo != null || uri.port !in listOf(-1, 443) ||
            domains.none { host == it || host.endsWith(".$it") }) {
            throw IOException("Untrusted cloud URL")
        }
        return url
    }

    fun expiresAt(now: Long, seconds: Long): Long = now + seconds.coerceIn(1, 366L * 24 * 3600) * 1000
    fun parent(path: String): String = path.trimEnd('/').substringBeforeLast('/', "").ifEmpty { "/" }
}

class BaiduAuthException : IOException("Baidu login required")

data class BaiduFile(val id: Long, val path: String, val name: String, val isDirectory: Boolean, val size: Long)
data class BaiduPage(val files: List<BaiduFile>, val hasMore: Boolean, val nextStart: Int)
class BaiduLoginSession(
    val id: String, val secret: String, val authorizeUrl: String, val qrImageUrl: String?,
    val userCode: String?, val interval: Int, val expiresAt: Long
)
data class BaiduLoginStatus(val status: String, val interval: Int, val error: String? = null)
