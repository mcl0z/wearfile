package com.wearfile.mcl.directlink

import android.os.Environment
import com.wearfile.mcl.filemgr.DirectoryCache
import com.wearfile.mcl.filemgr.FileApi
import com.wearfile.mcl.filemgr.search.SearchIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

object DirectLinkRepository {

    private const val QQ_ORIGIN = "https://qfile.qq.com"
    private const val QQ_GET_FILE_LIST_API =
        "https://qfile.qq.com/http2rpc/gotrpc/noauth/trpc.file.FileFlashTrans/GetFileList"
    private const val QQ_BATCH_DOWNLOAD_API =
        "https://qfile.qq.com/http2rpc/gotrpc/noauth/trpc.qqntv2.richmedia.InnerProxy/BatchDownload"
    private const val QQ_COOKIE = "uin=9000002; p_uin=9000002"
    private const val QAIU_BASE = "https://lz.qaiu.top"
    private const val DESKTOP_UA =
        "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/138.0.0.0 Safari/537.36"
    private const val JSON_MEDIA = "application/json; charset=utf-8"

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val noRedirectClient: OkHttpClient = client.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private val downloadClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    suspend fun resolveShare(
        share: ExtractedShare,
        parentId: String = "",
        filesetIdOverride: String? = null,
        page: Int = 1,
        customLanzouApi: String = "",
        subListUrl: String? = null
    ): ResolveResult = withContext(Dispatchers.IO) {
        when (share.provider) {
            ShareProvider.QQ_FLASH -> resolveQqShare(share.url, parentId, filesetIdOverride)
            ShareProvider.LANZOU -> resolveLanzouShare(share.url, share.password, page, customLanzouApi, subListUrl)
        }
    }

    suspend fun resolveEntryDirect(
        entry: ResolvedEntry,
        customLanzouApi: String = ""
    ): DirectDownloadInfo = withContext(Dispatchers.IO) {
        val knownSize = entry.size.takeIf { it > 0L } ?: -1L
        when (entry.provider) {
            ShareProvider.QQ_FLASH -> resolveQqBatchDownload(entry.id, entry.name, entry.shareUrl, knownSize)
            ShareProvider.LANZOU -> {
                if (!entry.directParserUrl.isNullOrBlank()) {
                    resolveThirdPartyDirectUrl(entry.directParserUrl, entry.name, knownSize)
                } else if (customLanzouApi.isNotBlank()) {
                    resolveViaCustomApi(customLanzouApi, entry.shareUrl, entry.password, entry.name, knownSize)
                } else {
                    when (val res = resolveLanzouShare(entry.shareUrl, entry.password, page = 1, customLanzouApi = "")) {
                        is ResolveResult.SingleDirect -> {
                            val mergedSize = if (res.info.expectedSize > 0L) res.info.expectedSize else knownSize
                            res.info.copy(expectedSize = mergedSize)
                        }
                        is ResolveResult.FileList -> throw DirectLinkException(
                            DirectLinkException.Kind.PARSE_FAILED,
                            "目标链接为文件夹，请展开后选择具体文件"
                        )
                    }
                }
            }
        }
    }

    private fun resolveQqShare(
        shareUrl: String,
        parentId: String,
        filesetIdOverride: String?
    ): ResolveResult {
        var filesetId = filesetIdOverride
        var pageTitle: String? = null
        var pageHtml: String? = null

        if (filesetId.isNullOrBlank()) {
            val req = Request.Builder()
                .url(shareUrl)
                .header("Accept", "text/html,application/xhtml+xml")
                .header("Cookie", QQ_COOKIE)
                .header("User-Agent", DESKTOP_UA)
                .get()
                .build()
            val html = executeText(req, "QQ 闪传")
            pageHtml = html
            pageTitle = DirectLinkParser.extractHtmlTitle(html)
            filesetId = DirectLinkParser.extractQqFilesetId(html)
        }

        if (!filesetId.isNullOrBlank()) {
            try {
                val entries = fetchQqFileList(filesetId, parentId, shareUrl)
                if (entries.isNotEmpty() || parentId.isNotEmpty()) {
                    return ResolveResult.FileList(
                        title = pageTitle ?: "QQ 闪传",
                        entries = entries,
                        canLoadMore = false
                    )
                }
            } catch (e: DirectLinkException) {
                val fallback = pageHtml?.let { DirectLinkParser.extractLegacyQqFile(it, shareUrl, pageTitle) }
                if (fallback != null) {
                    return ResolveResult.FileList(
                        title = fallback.name,
                        entries = listOf(fallback),
                        canLoadMore = false
                    )
                }
                throw e
            }
        }

        val legacy = pageHtml?.let { DirectLinkParser.extractLegacyQqFile(it, shareUrl, pageTitle) }
            ?: throw DirectLinkException(
                DirectLinkException.Kind.NOT_FOUND,
                "QQ 闪传链接无效、已过期或页面结构变化"
            )
        return ResolveResult.FileList(title = legacy.name, entries = listOf(legacy), canLoadMore = false)
    }

    private fun fetchQqFileList(filesetId: String, parentId: String, shareUrl: String): List<ResolvedEntry> {
        val reqInfo = JSONObject()
            .put("parent_id", parentId)
            .put("req_depth", 1)
            .put("count", 50)
            .put("filter_condition", JSONObject().put("file_category", 0))
            .put(
                "sort_conditions",
                JSONArray().put(JSONObject().put("sort_field", 0).put("sort_order", 0))
            )
        val body = JSONObject()
            .put("fileset_id", filesetId)
            .put("req_infos", JSONArray().put(reqInfo))
            .put("support_folder_status", true)

        val req = Request.Builder()
            .url(QQ_GET_FILE_LIST_API)
            .header("Accept", "application/json")
            .header("Cookie", QQ_COOKIE)
            .header("Origin", QQ_ORIGIN)
            .header("Referer", shareUrl)
            .header("User-Agent", DESKTOP_UA)
            .header("x-oidb", """{"uint32_command":"0x93d4","uint32_service_type":"1"}""")
            .post(body.toString().toRequestBody(JSON_MEDIA.toMediaType()))
            .build()

        val json = executeJson(req, "QQ 闪传")
        return DirectLinkParser.parseQqFileList(json, shareUrl, filesetId)
    }

    private fun resolveQqBatchDownload(
        physicalId: String,
        fileName: String,
        shareUrl: String,
        expectedSize: Long
    ): DirectDownloadInfo {
        val dlItem = JSONObject()
            .put("batch_id", physicalId)
            .put(
                "scene",
                JSONObject()
                    .put("business_type", 4)
                    .put("app_type", 22)
                    .put("scene_type", 5)
            )
            .put("index_node", JSONObject().put("file_uuid", physicalId))
            .put("url_type", 2)
            .put("download_scene", 0)

        val body = JSONObject()
            .put("req_head", JSONObject().put("agent", 8))
            .put("download_info", JSONArray().put(dlItem))
            .put("scene_type", 103)

        val req = Request.Builder()
            .url(QQ_BATCH_DOWNLOAD_API)
            .header("Accept", "application/json")
            .header("Cookie", QQ_COOKIE)
            .header("Origin", QQ_ORIGIN)
            .header("Referer", shareUrl)
            .header("User-Agent", DESKTOP_UA)
            .header("x-oidb", """{"uint32_command":"0x9248","uint32_service_type":"4"}""")
            .post(body.toString().toRequestBody(JSON_MEDIA.toMediaType()))
            .build()

        val json = executeJson(req, "QQ 闪传")
        return DirectLinkParser.parseQqBatchDownloadUrl(json, fileName, expectedSize)
    }

    private fun resolveLanzouShare(
        shareUrl: String,
        password: String?,
        page: Int,
        customLanzouApi: String,
        subListUrl: String? = null
    ): ResolveResult {
        if (customLanzouApi.isNotBlank()) {
            val direct = resolveViaCustomApi(customLanzouApi, shareUrl, password, "lanzou-download", -1L)
            return ResolveResult.SingleDirect(direct)
        }
        if (!subListUrl.isNullOrBlank()) {
            val safeSub = DirectLinkParser.ensureHttpUrl(subListUrl, "蓝奏云目录")
            val json = executeJson(
                Request.Builder().url(safeSub).header("User-Agent", DESKTOP_UA).get().build(),
                "蓝奏云目录"
            )
            val entries = DirectLinkParser.parseQaiuFileListResponse(json, shareUrl, password)
            return ResolveResult.FileList(
                title = "蓝奏云目录",
                entries = entries,
                canLoadMore = false
            )
        }
        return resolveLanzouViaQaiu(shareUrl, password)
    }

    private fun resolveLanzouViaQaiu(shareUrl: String, password: String?): ResolveResult {
        val encodedUrl = URLEncoder.encode(shareUrl, "UTF-8")
        val pwdQuery = if (!password.isNullOrBlank()) {
            "&pwd=${URLEncoder.encode(password, "UTF-8")}"
        } else {
            ""
        }

        val parserReq = Request.Builder()
            .url("$QAIU_BASE/json/parser?url=$encodedUrl$pwdQuery")
            .header("Accept", "application/json")
            .header("User-Agent", DESKTOP_UA)
            .get()
            .build()
        val parserJson = executeJsonAllowErrorBody(parserReq, "蓝奏云解析")

        return when (val outcome = DirectLinkParser.parseQaiuParserResponse(parserJson, "lanzou-download")) {
            is DirectLinkParser.QaiuParseOutcome.Direct -> ResolveResult.SingleDirect(outcome.info)
            DirectLinkParser.QaiuParseOutcome.IsFolder -> {
                val listReq = Request.Builder()
                    .url("$QAIU_BASE/v2/getFileList?url=$encodedUrl$pwdQuery")
                    .header("Accept", "application/json")
                    .header("User-Agent", DESKTOP_UA)
                    .get()
                    .build()
                val listJson = executeJsonAllowErrorBody(listReq, "蓝奏云目录")
                val entries = DirectLinkParser.parseQaiuFileListResponse(listJson, shareUrl, password)
                ResolveResult.FileList(
                    title = "蓝奏云文件",
                    entries = entries,
                    canLoadMore = false
                )
            }
        }
    }

    private fun resolveThirdPartyDirectUrl(
        parserUrl: String,
        fileName: String,
        expectedSize: Long
    ): DirectDownloadInfo {
        val safeUrl = DirectLinkParser.ensureHttpUrl(parserUrl, "蓝奏云解析")
        val req = Request.Builder()
            .url(safeUrl)
            .header("Accept", "*/*")
            .header("User-Agent", DESKTOP_UA)
            .get()
            .build()
        return try {
            noRedirectClient.newCall(req).execute().use { resp ->
                val location = resp.header("Location")
                if (resp.isRedirect && !location.isNullOrBlank()) {
                    val direct = DirectLinkParser.ensureHttpUrl(location, "蓝奏云解析")
                    val inferred = DirectLinkParser.inferFileNameFromUrl(direct) ?: fileName
                    DirectDownloadInfo(
                        url = direct,
                        fileName = inferred,
                        expectedSize = expectedSize.takeIf { it > 0L } ?: -1L
                    )
                } else {
                    val body = resp.body?.string().orEmpty()
                    if (body.trimStart().startsWith("{")) {
                        val json = JSONObject(body)
                        when (val out = DirectLinkParser.parseQaiuParserResponse(json, fileName, expectedSize)) {
                            is DirectLinkParser.QaiuParseOutcome.Direct -> out.info
                            DirectLinkParser.QaiuParseOutcome.IsFolder -> throw DirectLinkException(
                                DirectLinkException.Kind.PARSE_FAILED,
                                "该条目为文件夹，请点开查看"
                            )
                        }
                    } else if (resp.isSuccessful) {
                        DirectDownloadInfo(
                            url = safeUrl,
                            fileName = fileName,
                            expectedSize = expectedSize.takeIf { it > 0L } ?: -1L
                        )
                    } else {
                        throw DirectLinkException(
                            DirectLinkException.Kind.NETWORK,
                            "获取蓝奏云直链失败 (HTTP ${resp.code})"
                        )
                    }
                }
            }
        } catch (e: DirectLinkException) {
            throw e
        } catch (e: Exception) {
            throw DirectLinkException(
                DirectLinkException.Kind.NETWORK,
                "蓝奏云直链获取失败: ${e.message ?: "网络异常"}"
            )
        }
    }

    private fun resolveViaCustomApi(
        template: String,
        shareUrl: String,
        password: String?,
        fallbackName: String,
        expectedSize: Long
    ): DirectDownloadInfo {
        val encodedUrl = URLEncoder.encode(shareUrl, "UTF-8")
        val encodedPwd = URLEncoder.encode(password.orEmpty(), "UTF-8")
        val apiUrl = if (template.contains("{url}")) {
            template.replace("{url}", encodedUrl).replace("{pwd}", encodedPwd)
        } else {
            val sep = if (template.contains('?')) '&' else '?'
            val base = "${template}${sep}url=$encodedUrl"
            if (!password.isNullOrBlank()) "$base&pwd=$encodedPwd" else base
        }
        val safeApiUrl = DirectLinkParser.ensureHttpUrl(apiUrl, "自定义接口")
        val req = Request.Builder()
            .url(safeApiUrl)
            .header("User-Agent", DESKTOP_UA)
            .get()
            .build()
        val body = executeText(req, "自定义接口")
        return DirectLinkParser.parseCustomApiResponse(body, fallbackName, expectedSize)
    }

    suspend fun downloadToDownloads(
        info: DirectDownloadInfo,
        cancelled: AtomicBoolean,
        activeCallRef: AtomicReference<okhttp3.Call?>,
        onProgress: (done: Long, total: Long, speedBytesPerSec: Long) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        if (!dir.isDirectory && !dir.mkdirs()) {
            throw IOException("无法创建 Download 目录")
        }
        val rootCanonical = dir.canonicalFile

        val reqBuilder = Request.Builder()
            .url(info.url)
            .header("User-Agent", DESKTOP_UA)
            .header("Accept-Encoding", "identity")
        info.headers.forEach { (k, v) -> reqBuilder.header(k, v) }

        val call = downloadClient.newCall(reqBuilder.build())
        activeCallRef.set(call)
        val part = File(rootCanonical, ".dl-${UUID.randomUUID().toString().replace("-", "").take(8)}.wf-part")
        try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IOException("下载失败 (HTTP ${resp.code})")
                }
                val body = resp.body ?: throw IOException("下载响应体为空")
                val initialTotal = DirectLinkParser.resolveTotalLength(
                    bodyContentLength = body.contentLength(),
                    contentLengthHeader = resp.header("Content-Length"),
                    contentRangeHeader = resp.header("Content-Range"),
                    expectedSize = info.expectedSize
                )
                val headerName = parseContentDispositionName(resp.header("Content-Disposition"))
                val safeName = sanitizeDownloadName(headerName ?: info.fileName)

                onProgress(0L, initialTotal, 0L)

                var finalTotal = initialTotal
                var done = 0L
                BufferedOutputStream(part.outputStream(), 64 * 1024).use { os ->
                    val ins = body.byteStream()
                    val buf = ByteArray(16 * 1024)
                    val startMs = System.currentTimeMillis()
                    var lastReportMs = 0L
                    var speedWindowStartMs = startMs
                    var speedWindowBytes = 0L
                    var currentSpeed = 0L
                    var reportedFirstChunk = false

                    while (true) {
                        if (cancelled.get()) throw IOException("已取消下载")
                        val r = ins.read(buf)
                        if (r < 0) break
                        if (r == 0) continue
                        os.write(buf, 0, r)
                        done += r
                        speedWindowBytes += r

                        if (finalTotal > 0L && done > finalTotal) {
                            finalTotal = done
                        }

                        val now = System.currentTimeMillis()
                        val speedDeltaMs = now - speedWindowStartMs
                        if (speedDeltaMs >= 400L) {
                            currentSpeed = (speedWindowBytes * 1000L / speedDeltaMs).coerceAtLeast(0L)
                            speedWindowStartMs = now
                            speedWindowBytes = 0L
                        } else if (currentSpeed == 0L && now > startMs) {
                            currentSpeed = (done * 1000L / (now - startMs)).coerceAtLeast(0L)
                        }

                        if (!reportedFirstChunk || now - lastReportMs >= 80L) {
                            reportedFirstChunk = true
                            lastReportMs = now
                            onProgress(done, finalTotal, currentSpeed)
                        }
                    }
                    os.flush()
                    val totalElapsed = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                    val finalSpeed = if (currentSpeed > 0L) currentSpeed else (done * 1000L / totalElapsed)
                    val settledTotal = if (done > 0L) done else finalTotal
                    onProgress(done, settledTotal, finalSpeed)
                }

                if (cancelled.get()) throw IOException("已取消下载")
                val target = FileApi.uniqueTarget(rootCanonical, safeName)
                if (!part.renameTo(target)) {
                    part.copyTo(target, overwrite = false)
                    part.delete()
                }
                DirectoryCache.invalidateAll()
                SearchIndex.invalidate()
                target
            }
        } finally {
            activeCallRef.compareAndSet(call, null)
            if (part.exists()) runCatching { part.delete() }
        }
    }

    private fun executeText(req: Request, serviceName: String): String {
        return try {
            client.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw DirectLinkException(
                        DirectLinkException.Kind.NETWORK,
                        "${serviceName}请求失败 (HTTP ${resp.code})"
                    )
                }
                text
            }
        } catch (e: DirectLinkException) {
            throw e
        } catch (e: Exception) {
            throw DirectLinkException(DirectLinkException.Kind.NETWORK, "${serviceName}网络异常: ${e.message ?: "连接失败"}")
        }
    }

    private fun executeJson(req: Request, serviceName: String): JSONObject {
        val text = executeText(req, serviceName)
        return runCatching { JSONObject(text) }.getOrElse {
            throw DirectLinkException(DirectLinkException.Kind.PARSE_FAILED, "${serviceName}返回了非 JSON 响应")
        }
    }

    private fun executeJsonAllowErrorBody(req: Request, serviceName: String): JSONObject {
        return try {
            client.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                val parsed = runCatching { JSONObject(text) }.getOrNull()
                if (parsed != null) return parsed
                if (!resp.isSuccessful) {
                    throw DirectLinkException(
                        DirectLinkException.Kind.NETWORK,
                        "${serviceName}请求失败 (HTTP ${resp.code})"
                    )
                }
                throw DirectLinkException(DirectLinkException.Kind.PARSE_FAILED, "${serviceName}返回了非 JSON 响应")
            }
        } catch (e: DirectLinkException) {
            throw e
        } catch (e: Exception) {
            throw DirectLinkException(DirectLinkException.Kind.NETWORK, "${serviceName}网络异常: ${e.message ?: "连接失败"}")
        }
    }

    private fun originOf(url: String): String {
        val uri = URI(url)
        val portPart = if (uri.port > 0) ":${uri.port}" else ""
        return "${uri.scheme}://${uri.host}$portPart"
    }

    private fun parseContentDispositionName(header: String?): String? {
        if (header.isNullOrBlank()) return null
        val utf8 = Regex("""filename\*\s*=\s*(?:UTF-8''|utf-8'')([^;]+)""").find(header)?.groupValues?.getOrNull(1)
        if (!utf8.isNullOrBlank()) {
            return runCatching { URLDecoder.decode(utf8.trim().trim('"'), "UTF-8") }.getOrNull()
        }
        val plain = Regex("""filename\s*=\s*"?([^";]+)"?""", RegexOption.IGNORE_CASE).find(header)?.groupValues?.getOrNull(1)
        return plain?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun sanitizeDownloadName(raw: String): String {
        val cleaned = raw
            .replace('/', '_')
            .replace('\\', '_')
            .replace('\u0000', '_')
            .trim()
        return runCatching { FileApi.validateName(cleaned) }.getOrDefault("download_${System.currentTimeMillis()}.bin")
    }
}
