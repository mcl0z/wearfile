package com.wearfile.mcl.directlink

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

enum class ShareProvider {
    QQ_FLASH,
    LANZOU
}

data class ExtractedShare(
    val provider: ShareProvider,
    val url: String,
    val password: String? = null
)

data class ResolvedEntry(
    val id: String,
    val name: String,
    val size: Long,
    val isDirectory: Boolean,
    val provider: ShareProvider,
    val shareUrl: String,
    val filesetId: String? = null,
    val password: String? = null,
    val sizeText: String? = null,
    val directParserUrl: String? = null
)

data class DirectDownloadInfo(
    val url: String,
    val fileName: String,
    val headers: Map<String, String> = emptyMap(),
    val expectedSize: Long = -1L
)

sealed class ResolveResult {
    data class FileList(
        val title: String,
        val entries: List<ResolvedEntry>,
        val canLoadMore: Boolean = false
    ) : ResolveResult()

    data class SingleDirect(
        val info: DirectDownloadInfo
    ) : ResolveResult()
}

enum class DirectDownloadPhase {
    PREPARING,
    DOWNLOADING,
    DONE,
    FAILED,
    CANCELLED
}

data class DirectDownloadState(
    val fileName: String,
    val info: DirectDownloadInfo? = null,
    val sourceEntry: ResolvedEntry? = null,
    val phase: DirectDownloadPhase = DirectDownloadPhase.PREPARING,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = -1L,
    val speedBytesPerSec: Long = 0L,
    val savedFileName: String? = null,
    val errorMessage: String? = null
) {
    val hasKnownTotal: Boolean
        get() = totalBytes > 0L

    val fraction: Float
        get() = when {
            phase == DirectDownloadPhase.DONE -> 1f
            totalBytes > 0L -> (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            else -> 0f
        }

    val isActive: Boolean
        get() = phase == DirectDownloadPhase.PREPARING || phase == DirectDownloadPhase.DOWNLOADING
}

class DirectLinkException(
    val kind: Kind,
    override val message: String
) : Exception(message) {
    enum class Kind {
        UNSUPPORTED_URL,
        NEED_PASSWORD,
        WRONG_PASSWORD,
        WAF_BLOCKED,
        NOT_FOUND,
        NETWORK,
        PARSE_FAILED
    }
}

data class DirectLinkHistoryItem(
    val url: String,
    val password: String,
    val title: String,
    val provider: ShareProvider
)

object DirectLinkPrefs {
    private const val PREFS = "direct_link_prefs"
    private const val KEY_CUSTOM_LANZOU_API = "custom_lanzou_api"
    private const val KEY_HISTORY = "history"
    private const val MAX_HISTORY = 6

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun customLanzouApi(context: Context): String =
        prefs(context).getString(KEY_CUSTOM_LANZOU_API, "").orEmpty().trim()

    fun setCustomLanzouApi(context: Context, template: String) {
        prefs(context).edit().putString(KEY_CUSTOM_LANZOU_API, template.trim()).apply()
    }

    fun history(context: Context): List<DirectLinkHistoryItem> {
        val raw = prefs(context).getString(KEY_HISTORY, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                val url = obj.optString("url").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val provider = runCatching { ShareProvider.valueOf(obj.optString("provider")) }
                    .getOrNull() ?: return@mapNotNull null
                DirectLinkHistoryItem(
                    url = url,
                    password = obj.optString("password"),
                    title = obj.optString("title").ifBlank { url },
                    provider = provider
                )
            }
        }.getOrDefault(emptyList())
    }

    fun recordHistory(context: Context, item: DirectLinkHistoryItem) {
        val next = listOf(item) + history(context).filterNot { it.url == item.url }
        val arr = JSONArray()
        next.take(MAX_HISTORY).forEach {
            arr.put(
                JSONObject()
                    .put("url", it.url)
                    .put("password", it.password)
                    .put("title", it.title)
                    .put("provider", it.provider.name)
            )
        }
        prefs(context).edit().putString(KEY_HISTORY, arr.toString()).apply()
    }

    fun clearHistory(context: Context) {
        prefs(context).edit().remove(KEY_HISTORY).apply()
    }
}
