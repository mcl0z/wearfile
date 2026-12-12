package com.wearfile.mcl.directlink

import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

object DirectLinkParser {

    private val URL_RE = Regex(
        """(?:https?://)?(?:qfile\.qq\.com/q/[A-Za-z0-9]+|(?:[A-Za-z0-9-]+\.)*(?:lanz[a-z0-9]{1,6}|lanrar|woozooo|lzpan)\.(?:com|cn|net|top|me)/[A-Za-z0-9._~:/?#@!$&'()*+,;=%-]+)""",
        RegexOption.IGNORE_CASE
    )

    private val CN_PASSWORD_RE = Regex(
        """(?:提取码|访问码|分享码|校验码|密码|口令)\s*(?:[:：=为是]\s*)?([A-Za-z0-9]{2,16})""",
        RegexOption.IGNORE_CASE
    )

    private val EN_PASSWORD_RE = Regex(
        """\b(?:pwd|pass(?:word)?|code)\s*[:：=\s]\s*([A-Za-z0-9]{2,16})""",
        RegexOption.IGNORE_CASE
    )

    private val TRAILING_CODE_RE = Regex(
        """^[\s,，;；\-—/|【\[（(]{1,4}([A-Za-z0-9]{4,6})(?=$|[\s,，.。;；!！?？\]】）)])"""
    )

    private val QQ_PATH_RE = Regex("""^/q/([A-Za-z0-9]+)$""")
    private val LANZOU_HOST_RE = Regex(
        """^(?:[a-z0-9-]+\.)*(?:lanz[a-z0-9]{1,6}|lanrar|woozooo|lzpan)\.(?:com|cn|net|top|me)$""",
        RegexOption.IGNORE_CASE
    )
    private val LANZOU_MOBILE_TP_RE = Regex("""^/tp/([A-Za-z0-9_-]+)(/.*)?$""", RegexOption.IGNORE_CASE)

    private val FILESET_ID_RE = Regex(
        """fileset_id[^a-f0-9]*([a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12})""",
        RegexOption.IGNORE_CASE
    )
    private val TITLE_RE = Regex("""<title>([^<]*)</title>""", RegexOption.IGNORE_CASE)
    private val IFRAME_FN_RE = Regex("""<iframe[^>]+src\s*=\s*["'](/?fn\?[^"']+)["']""", RegexOption.IGNORE_CASE)
    private val LANZOU_OFF_START_RE = Regex("""<div[^>]+class\s*=\s*["']off["'][^>]*>""", RegexOption.IGNORE_CASE)
    private val DIV_TAG_RE = Regex("""<(/?)div\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val CONTENT_RANGE_TOTAL_RE = Regex("""bytes\s+\d+-\d+/(\d+)""", RegexOption.IGNORE_CASE)

    data class LanzouFileAjaxParams(
        val ajaxPath: String,
        val action: String,
        val sign: String,
        val signs: String,
        val websign: String,
        val websignkey: String,
        val ves: String,
        val kd: String,
        val requiresPassword: Boolean
    )

    data class LanzouFolderAjaxParams(
        val lx: String,
        val fid: String,
        val uid: String,
        val t: String,
        val k: String,
        val up: String,
        val rep: String,
        val requiresPassword: Boolean
    )

    fun extractFromText(raw: String, explicitPassword: String? = null): ExtractedShare? {
        val text = raw
            .replace('\u3000', ' ')
            .replace('\u00A0', ' ')
            .trim()
        if (text.isEmpty() || text.length > 8192) return null

        val match = URL_RE.find(text) ?: return null
        val candidate = match.value.trimEnd('.', ',', ';', ':', ')', ']', '}', '\'', '"', '!', '?')
        val normalizedUrl = if (candidate.startsWith("http://", true) || candidate.startsWith("https://", true)) {
            candidate
        } else {
            "https://$candidate"
        }
        val uri = runCatching { URI(normalizedUrl) }.getOrNull() ?: return null
        val host = uri.host?.lowercase() ?: return null
        val path = uri.rawPath.orEmpty()

        val provider = when {
            host == "qfile.qq.com" && QQ_PATH_RE.matches(path) -> ShareProvider.QQ_FLASH
            LANZOU_HOST_RE.matches(host) && path.length > 1 -> ShareProvider.LANZOU
            else -> return null
        }

        val afterUrl = text.substring(match.range.last + 1)
        val autoPwd = extractPasswordFromShareText(text, afterUrl, uri.rawQuery, provider)
        val pwd = explicitPassword?.trim()?.takeIf { it.isNotEmpty() } ?: autoPwd

        return when (provider) {
            ShareProvider.QQ_FLASH ->
                ExtractedShare(ShareProvider.QQ_FLASH, "https://qfile.qq.com$path", pwd)

            ShareProvider.LANZOU -> {
                val normalizedPath = LANZOU_MOBILE_TP_RE.matchEntire(path)?.let { m ->
                    "/${m.groupValues[1]}${m.groupValues[2]}"
                } ?: path
                val query = uri.rawQuery?.takeIf { it.isNotBlank() }?.let { "?$it" }.orEmpty()
                ExtractedShare(ShareProvider.LANZOU, "https://$host$normalizedPath$query", pwd)
            }
        }
    }

    private fun extractPasswordFromShareText(
        fullText: String,
        afterUrl: String,
        rawQuery: String?,
        provider: ShareProvider
    ): String? {
        CN_PASSWORD_RE.find(afterUrl)?.groupValues?.getOrNull(1)?.let { return it }
        EN_PASSWORD_RE.find(afterUrl)?.groupValues?.getOrNull(1)?.let { return it }

        CN_PASSWORD_RE.find(fullText)?.groupValues?.getOrNull(1)?.let { return it }
        EN_PASSWORD_RE.find(fullText)?.groupValues?.getOrNull(1)?.let { return it }

        if (!rawQuery.isNullOrBlank()) {
            val queryPwd = rawQuery.split('&').mapNotNull { kv ->
                val idx = kv.indexOf('=')
                if (idx <= 0) return@mapNotNull null
                val k = kv.substring(0, idx).lowercase()
                if (k == "pwd" || k == "p" || k == "password") {
                    runCatching { URLDecoder.decode(kv.substring(idx + 1), "UTF-8") }.getOrNull()
                        ?.trim()?.takeIf { it.isNotEmpty() }
                } else null
            }.firstOrNull()
            if (queryPwd != null) return queryPwd
        }

        if (provider == ShareProvider.LANZOU) {
            val trailing = TRAILING_CODE_RE.find(afterUrl)?.groupValues?.getOrNull(1)
            if (trailing != null && !trailing.equals("http", true) && !trailing.equals("https", true)) {
                return trailing
            }
        }
        return null
    }

    fun resolveTotalLength(
        bodyContentLength: Long,
        contentLengthHeader: String?,
        contentRangeHeader: String?,
        expectedSize: Long
    ): Long {
        if (bodyContentLength > 0L) return bodyContentLength
        val headerLen = contentLengthHeader?.trim()?.toLongOrNull() ?: -1L
        if (headerLen > 0L) return headerLen
        if (!contentRangeHeader.isNullOrBlank()) {
            val rangeTotal = CONTENT_RANGE_TOTAL_RE.find(contentRangeHeader)?.groupValues?.getOrNull(1)?.toLongOrNull()
            if (rangeTotal != null && rangeTotal > 0L) return rangeTotal
        }
        if (expectedSize > 0L) return expectedSize
        return -1L
    }

    fun extractQqFilesetId(html: String): String? =
        FILESET_ID_RE.find(html)?.groupValues?.getOrNull(1)

    fun extractHtmlTitle(html: String): String? {
        val raw = TITLE_RE.find(html)?.groupValues?.getOrNull(1)?.trim() ?: return null
        val cleaned = raw
            .replace(Regex("""\s*[-_|｜·]\s*(QQ\s*闪传|腾讯\s*QQ|蓝奏云).*$""", RegexOption.IGNORE_CASE), "")
            .trim()
        return cleaned.takeIf { it.isNotEmpty() }
    }

    fun extractLegacyQqFile(html: String, shareUrl: String, pageTitle: String?): ResolvedEntry? {
        val start = html.indexOf("\"download_limit_status\"")
        if (start < 0) return null
        val marker = "},\""
        val markerIndex = html.indexOf(marker, start)
        if (markerIndex < 0) return null
        val idStart = markerIndex + marker.length
        val idEnd = html.indexOf('"', idStart)
        if (idEnd < 0) return null
        val id = html.substring(idStart, idEnd)
        if (id.isEmpty() || id.length > 1024 || id.any { it.isWhitespace() || it == '<' || it == '>' }) {
            return null
        }
        return ResolvedEntry(
            id = id,
            name = pageTitle?.ifBlank { null } ?: "qqsc-download",
            size = 0L,
            isDirectory = false,
            provider = ShareProvider.QQ_FLASH,
            shareUrl = shareUrl
        )
    }

    fun parseQqFileList(json: JSONObject, shareUrl: String, filesetId: String): List<ResolvedEntry> {
        val retcode = json.optInt("retcode", -1)
        if (retcode != 0) {
            val msg = json.optString("message").ifBlank { "QQ 文件列表获取失败 ($retcode)" }
            throw DirectLinkException(DirectLinkException.Kind.PARSE_FAILED, msg)
        }
        val lists = json.optJSONObject("data")?.optJSONArray("file_lists")
        val arr = lists?.optJSONObject(0)?.optJSONArray("file_list") ?: return emptyList()
        val out = ArrayList<ResolvedEntry>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val isDir = item.optBoolean("is_dir", false)
            val name = item.optString("name")
            if (name.isBlank()) continue
            val physical = item.optJSONObject("physical")
            val id = if (isDir) {
                item.optString("id").ifBlank { physical?.optString("id").orEmpty() }
            } else {
                physical?.optString("id").orEmpty().ifBlank { item.optString("id") }
            }
            if (id.isBlank()) continue
            val size = item.optLong("size", physical?.optLong("size", 0L) ?: 0L).coerceAtLeast(0L)
            out.add(
                ResolvedEntry(
                    id = id,
                    name = name,
                    size = size,
                    isDirectory = isDir,
                    provider = ShareProvider.QQ_FLASH,
                    shareUrl = shareUrl,
                    filesetId = filesetId
                )
            )
        }
        return out.sortedWith(compareBy<ResolvedEntry>({ !it.isDirectory }, { it.name.lowercase() }))
    }

    fun parseQqBatchDownloadUrl(
        json: JSONObject,
        fileName: String,
        expectedSize: Long = -1L
    ): DirectDownloadInfo {
        val retcode = json.optInt("retcode", -1)
        if (retcode != 0) {
            val msg = json.optString("message").ifBlank { "QQ 下载直链获取失败 ($retcode)" }
            throw DirectLinkException(DirectLinkException.Kind.PARSE_FAILED, msg)
        }
        val rsp = json.optJSONObject("data")?.optJSONArray("download_rsp")?.optJSONObject(0)
        val rawUrl = rsp?.optString("url").orEmpty()
        if (rawUrl.isBlank() || rawUrl.startsWith("&filename=")) {
            throw DirectLinkException(DirectLinkException.Kind.NOT_FOUND, "QQ 文件不可下载或已失效")
        }
        val safeUrl = ensureHttpUrl(rawUrl, "QQ 闪传")
        val sep = if (safeUrl.contains('?')) '&' else '?'
        val finalUrl = if (safeUrl.contains("filename=", ignoreCase = true)) {
            safeUrl
        } else {
            "$safeUrl${sep}filename=${URLEncoder.encode(fileName, "UTF-8").replace("+", "%20")}"
        }
        return DirectDownloadInfo(
            url = finalUrl,
            fileName = fileName,
            expectedSize = expectedSize.takeIf { it > 0L } ?: -1L
        )
    }

    fun isLanzouWafPage(html: String): Boolean {
        if (html.contains("acw_sc__v2")) return true
        if (html.contains("var arg1=") && html.length < 12_000 && !html.contains("ajaxm.php") && !html.contains("filemoreajax.php")) {
            return true
        }
        return false
    }

    fun isLanzouNotFound(html: String): Boolean =
        extractLanzouOffMessage(html) != null ||
            html.contains("文件取消分享了") ||
            html.contains("来晚啦...文件取消分享了") ||
            html.contains("文件不存在") ||
            html.contains("访问地址错误") ||
            html.contains("文件地址错误") ||
            html.contains("请注意ID大小写")

    fun extractLanzouOffMessage(html: String): String? {
        val startMatch = LANZOU_OFF_START_RE.find(html) ?: return null
        val contentStart = startMatch.range.last + 1
        var depth = 1
        var endPos = -1
        for (tag in DIV_TAG_RE.findAll(html, contentStart)) {
            if (tag.groupValues[1] == "/") depth-- else depth++
            if (depth == 0) {
                endPos = tag.range.first
                break
            }
        }
        if (endPos <= contentStart) return null
        val text = html.substring(contentStart, endPos).replace(Regex("""<[^>]+>"""), "").trim()
        return text.takeIf { it.isNotEmpty() && it.length <= 80 }
    }

    fun isLanzouFolderPage(html: String): Boolean = html.contains("filemoreajax.php")

    fun extractLanzouIframePath(html: String): String? {
        val clean = stripJsComments(html)
        val raw = IFRAME_FN_RE.find(clean)?.groupValues?.getOrNull(1) ?: return null
        return if (raw.startsWith("/")) raw else "/$raw"
    }

    fun extractLanzouFileName(html: String): String? {
        val patterns = listOf(
            Regex("""<div class="b">([^<]+)</div>"""),
            Regex("""id="filenajax"[^>]*>([^<]+)<"""),
            Regex("""<div style="font-size:\s*30px[^>]*>([^<]+)</div>""")
        )
        for (p in patterns) {
            val hit = p.find(html)?.groupValues?.getOrNull(1)?.trim()
            if (!hit.isNullOrBlank()) return hit
        }
        return extractHtmlTitle(html)
    }

    fun extractLanzouFileSize(html: String): Long {
        val patterns = listOf(
            Regex("""文件大小[：:]\s*(?:<[^>]+>)*\s*([\d.]+\s*[KMGTP]?B?)""", RegexOption.IGNORE_CASE),
            Regex("""大小[：:]\s*(?:<[^>]+>)*\s*([\d.]+\s*[KMGTP]?B?)""", RegexOption.IGNORE_CASE)
        )
        for (p in patterns) {
            val hit = p.find(html)?.groupValues?.getOrNull(1)
            val parsed = parseHumanSize(hit)
            if (parsed > 0L) return parsed
        }
        return -1L
    }

    fun extractLanzouFileAjaxParams(html: String): LanzouFileAjaxParams? {
        val clean = stripJsComments(html)
        val ajaxPathMatch = Regex("""url\s*:\s*['"](/?ajaxm\.php[^'"]*)['"]""").find(clean)
            ?: return null
        val rawAjaxPath = ajaxPathMatch.groupValues[1]
        val ajaxPath = if (rawAjaxPath.startsWith("/")) rawAjaxPath else "/$rawAjaxPath"
        val vars = parseJsStringVars(clean)

        val dataObjBlock = Regex("""data\s*:\s*\{([^}]+)\}""", RegexOption.DOT_MATCHES_ALL)
            .findAll(clean)
            .firstOrNull { it.groupValues[1].contains("sign") }
            ?.groupValues?.get(1)
            .orEmpty()

        val dataStrExpr = if (dataObjBlock.isEmpty()) {
            Regex("""data\s*:\s*([^\r\n,}]+)""")
                .findAll(clean)
                .firstOrNull { it.groupValues[1].contains("sign") }
                ?.groupValues?.get(1)
                .orEmpty()
        } else {
            ""
        }

        fun resolveField(field: String, default: String = ""): String {
            if (dataObjBlock.isNotEmpty()) {
                val m = Regex("""['"]?$field['"]?\s*:\s*(['"])([^'"]*)\1""").find(dataObjBlock)
                if (m != null) return m.groupValues[2]
                val ref = Regex("""['"]?$field['"]?\s*:\s*([A-Za-z_$][A-Za-z0-9_$]*)""").find(dataObjBlock)
                    ?.groupValues?.get(1)
                if (ref != null && vars.containsKey(ref)) return vars[ref].orEmpty()
            }
            if (dataStrExpr.isNotEmpty()) {
                val lit = Regex("""(?:^|[&'"])$field=([^&'"+]+)""").find(dataStrExpr)?.groupValues?.get(1)
                if (!lit.isNullOrBlank()) return lit
                val dyn = Regex("""(?:^|[&'"])$field=['"]\s*\+\s*([A-Za-z_$][A-Za-z0-9_$]*)""")
                    .find(dataStrExpr)?.groupValues?.get(1)
                if (dyn != null && vars.containsKey(dyn)) return vars[dyn].orEmpty()
            }
            return default
        }

        val action = resolveField("action", "downprocess").ifBlank { "downprocess" }
        var sign = resolveField("sign")
        if (sign.isBlank()) {
            sign = vars["wp_sign"]
                ?: vars["skdkvip"]
                ?: vars["ajaxdata"]
                ?: vars.values.firstOrNull { it.length >= 24 && it.all { c -> c.isLetterOrDigit() || c == '_' || c == '-' } }
                ?: ""
        }
        if (sign.isBlank()) return null

        val signs = resolveField("signs")
        val websign = resolveField("websign")
        val websignkey = resolveField("websignkey")
        val ves = resolveField("ves", "1").ifBlank { "1" }
        val kd = resolveField("kd", "1").ifBlank { "1" }
        val requiresPwd = dataObjBlock.contains("'p'") || dataObjBlock.contains("\"p\"") ||
            Regex("""\bp\s*:""").containsMatchIn(dataObjBlock) ||
            dataStrExpr.contains("&p=") ||
            html.contains("id=\"pwd\"") ||
            html.contains("name=\"pwd\"")

        return LanzouFileAjaxParams(
            ajaxPath = ajaxPath,
            action = action,
            sign = sign,
            signs = signs,
            websign = websign,
            websignkey = websignkey,
            ves = ves,
            kd = kd,
            requiresPassword = requiresPwd
        )
    }

    fun extractLanzouFolderAjaxParams(html: String): LanzouFolderAjaxParams? {
        val clean = stripJsComments(html)
        if (!clean.contains("filemoreajax.php")) return null
        val vars = parseJsStringVars(clean)
        val dataBlock = Regex("""data\s*:\s*\{([^}]+)\}""", RegexOption.DOT_MATCHES_ALL)
            .findAll(clean)
            .firstOrNull { it.groupValues[1].contains("fid") && it.groupValues[1].contains("uid") }
            ?.groupValues?.get(1)
            ?: return null

        fun resolveField(field: String, default: String = ""): String {
            val quoted = Regex("""['"]?$field['"]?\s*:\s*(['"])([^'"]*)\1""").find(dataBlock)
            if (quoted != null) return quoted.groupValues[2]
            val num = Regex("""['"]?$field['"]?\s*:\s*(\d+)""").find(dataBlock)
            if (num != null) return num.groupValues[1]
            val ref = Regex("""['"]?$field['"]?\s*:\s*([A-Za-z_$][A-Za-z0-9_$]*)""").find(dataBlock)
                ?.groupValues?.get(1)
            if (ref != null && vars.containsKey(ref)) return vars[ref].orEmpty()
            return default
        }

        val fid = resolveField("fid")
        val uid = resolveField("uid")
        val t = resolveField("t")
        val k = resolveField("k")
        if (fid.isBlank() || uid.isBlank() || t.isBlank() || k.isBlank()) return null

        return LanzouFolderAjaxParams(
            lx = resolveField("lx", "2").ifBlank { "2" },
            fid = fid,
            uid = uid,
            t = t,
            k = k,
            up = resolveField("up", "1").ifBlank { "1" },
            rep = resolveField("rep", "0").ifBlank { "0" },
            requiresPassword = html.contains("id=\"pwd\"") || dataBlock.contains("pwd")
        )
    }

    fun parseLanzouFolderResponse(
        json: JSONObject,
        origin: String,
        password: String?
    ): List<ResolvedEntry> {
        val zt = json.optInt("zt", 0)
        if (zt != 1) {
            val info = json.optString("info").ifBlank { "获取蓝奏云列表失败" }
            val kind = when {
                info.contains("密码") -> DirectLinkException.Kind.WRONG_PASSWORD
                else -> DirectLinkException.Kind.PARSE_FAILED
            }
            throw DirectLinkException(kind, info)
        }
        val arr = json.optJSONArray("text") ?: return emptyList()
        val out = ArrayList<ResolvedEntry>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val id = item.optString("id")
            if (id.isBlank()) continue
            val name = item.optString("name_all").ifBlank { item.optString("name") }
            if (name.isBlank()) continue
            val sizeText = item.optString("size").takeIf { it.isNotBlank() }
            out.add(
                ResolvedEntry(
                    id = id,
                    name = name,
                    size = parseHumanSize(sizeText),
                    isDirectory = false,
                    provider = ShareProvider.LANZOU,
                    shareUrl = "$origin/$id",
                    password = password,
                    sizeText = sizeText
                )
            )
        }
        return out
    }

    fun parseLanzouDirectResponse(
        json: JSONObject,
        fallbackName: String,
        expectedSize: Long = -1L
    ): DirectDownloadInfo {
        val zt = json.optInt("zt", 0)
        if (zt != 1) {
            val inf = json.optString("inf").ifBlank { "蓝奏云直链解析失败" }
            val kind = if (inf.contains("密码")) DirectLinkException.Kind.WRONG_PASSWORD
            else DirectLinkException.Kind.PARSE_FAILED
            throw DirectLinkException(kind, inf)
        }
        val dom = json.optString("dom").trimEnd('/')
        val urlPart = json.optString("url").trimStart('/')
        if (dom.isBlank() || urlPart.isBlank()) {
            throw DirectLinkException(DirectLinkException.Kind.PARSE_FAILED, "蓝奏云未返回有效下载地址")
        }
        val combined = if (urlPart.startsWith("http://", true) || urlPart.startsWith("https://", true)) {
            urlPart
        } else {
            "$dom/file/$urlPart"
        }
        val name = json.optString("inf").takeIf { it.isNotBlank() && it != "0" } ?: fallbackName
        return DirectDownloadInfo(
            url = ensureHttpUrl(combined, "蓝奏云"),
            fileName = name,
            expectedSize = expectedSize.takeIf { it > 0L } ?: -1L
        )
    }

    sealed class QaiuParseOutcome {
        data class Direct(val info: DirectDownloadInfo) : QaiuParseOutcome()
        data object IsFolder : QaiuParseOutcome()
    }

    fun parseQaiuParserResponse(
        json: JSONObject,
        fallbackName: String,
        expectedSize: Long = -1L
    ): QaiuParseOutcome {
        val code = json.optInt("code", -1)
        val success = json.optBoolean("success", code == 200)
        if (code == 200 && success) {
            val dataObj = json.optJSONObject("data")
            val directLink = when {
                dataObj != null -> listOf(
                    dataObj.optString("directLink"),
                    dataObj.optString("downUrl"),
                    dataObj.optString("downurl"),
                    dataObj.optString("url")
                ).firstOrNull { it.startsWith("http://", true) || it.startsWith("https://", true) }.orEmpty()

                else -> json.optString("data").takeIf {
                    it.startsWith("http://", true) || it.startsWith("https://", true)
                }.orEmpty()
            }
            if (directLink.isNotBlank()) {
                val safeUrl = ensureHttpUrl(directLink, "蓝奏云解析")
                val fileInfo = dataObj?.optJSONObject("fileInfo")
                val name = listOf(
                    fileInfo?.optString("fileName").orEmpty(),
                    fileInfo?.optString("name").orEmpty(),
                    dataObj?.optString("fileName").orEmpty(),
                    dataObj?.optString("name").orEmpty(),
                    inferFileNameFromUrl(safeUrl).orEmpty()
                ).firstOrNull { it.isNotBlank() } ?: fallbackName
                val sizeFromApi = fileInfo?.optLong("size", -1L)?.takeIf { it > 0L }
                    ?: dataObj?.optLong("size", -1L)?.takeIf { it > 0L }
                    ?: expectedSize.takeIf { it > 0L }
                    ?: -1L
                return QaiuParseOutcome.Direct(
                    DirectDownloadInfo(url = safeUrl, fileName = name, expectedSize = sizeFromApi)
                )
            }
        }

        val rawMsg = json.optString("msg").ifBlank { json.optString("message") }
        if (rawMsg.contains("目录分享") || rawMsg.contains("目录解析") || rawMsg.contains("文件夹")) {
            return QaiuParseOutcome.IsFolder
        }
        val cleanMsg = cleanQaiuErrorMessage(rawMsg)
        val kind = when {
            rawMsg.contains("需要访问密码") || rawMsg.contains("请输入密码") || rawMsg.contains("密码不能为空") ->
                DirectLinkException.Kind.NEED_PASSWORD
            rawMsg.contains("密码错误") || rawMsg.contains("密码不正确") ->
                DirectLinkException.Kind.WRONG_PASSWORD
            rawMsg.contains("取消分享") || rawMsg.contains("不存在") || rawMsg.contains("失效") || rawMsg.contains("地址错误") ->
                DirectLinkException.Kind.NOT_FOUND
            else -> DirectLinkException.Kind.PARSE_FAILED
        }
        throw DirectLinkException(kind, cleanMsg.ifBlank { "蓝奏云直链解析失败" })
    }

    fun parseQaiuFileListResponse(
        json: JSONObject,
        shareUrl: String,
        password: String?
    ): List<ResolvedEntry> {
        val code = json.optInt("code", -1)
        val success = json.optBoolean("success", code == 200)
        if (code != 200 || !success) {
            val rawMsg = json.optString("msg").ifBlank { json.optString("message") }
            val cleanMsg = cleanQaiuErrorMessage(rawMsg)
            val kind = when {
                rawMsg.contains("需要访问密码") || rawMsg.contains("请输入密码") -> DirectLinkException.Kind.NEED_PASSWORD
                rawMsg.contains("密码错误") || rawMsg.contains("密码不正确") -> DirectLinkException.Kind.WRONG_PASSWORD
                rawMsg.contains("取消分享") || rawMsg.contains("不存在") || rawMsg.contains("地址错误") -> DirectLinkException.Kind.NOT_FOUND
                else -> DirectLinkException.Kind.PARSE_FAILED
            }
            throw DirectLinkException(kind, cleanMsg.ifBlank { "获取蓝奏云文件列表失败" })
        }

        val arr = json.optJSONArray("data") ?: return emptyList()
        val out = ArrayList<ResolvedEntry>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val name = item.optString("fileName").ifBlank { item.optString("name") }
            if (name.isBlank()) continue
            val fileId = item.optString("fileId").ifBlank { item.optString("id") }.ifBlank { "item_$i" }
            val fileType = item.optString("fileType").lowercase()
            val parserUrl = item.optString("parserUrl").takeIf {
                it.startsWith("http://", true) || it.startsWith("https://", true)
            }
            val isDir = fileType == "folder" || fileType == "dir" ||
                (parserUrl != null && parserUrl.contains("getFileList", ignoreCase = true))
            val sizeStr = item.optString("sizeStr").takeIf { it.isNotBlank() && it != "null" }
            val rawSize = item.optLong("size", 0L).coerceAtLeast(0L)
            val size = if (rawSize > 0L) rawSize else parseHumanSize(sizeStr)

            out.add(
                ResolvedEntry(
                    id = fileId,
                    name = name,
                    size = size,
                    isDirectory = isDir,
                    provider = ShareProvider.LANZOU,
                    shareUrl = shareUrl,
                    password = password,
                    sizeText = sizeStr,
                    directParserUrl = parserUrl
                )
            )
        }
        return out.sortedWith(compareBy<ResolvedEntry> { !it.isDirectory })
    }

    private fun cleanQaiuErrorMessage(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val marker = "解析异常:"
        val idx = trimmed.indexOf(marker)
        val body = if (idx >= 0) trimmed.substring(idx + marker.length).trim() else trimmed
        return body.removePrefix("蓝奏云-lz:").trim()
    }

    fun parseCustomApiResponse(
        body: String,
        fallbackName: String,
        expectedSize: Long = -1L
    ): DirectDownloadInfo {
        val trimmed = body.trim()
        if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) {
            val url = ensureHttpUrl(trimmed.lineSequence().first().trim(), "自定义接口")
            return DirectDownloadInfo(
                url = url,
                fileName = inferFileNameFromUrl(url) ?: fallbackName,
                expectedSize = expectedSize.takeIf { it > 0L } ?: -1L
            )
        }
        val json = runCatching { JSONObject(trimmed) }.getOrNull()
            ?: throw DirectLinkException(DirectLinkException.Kind.PARSE_FAILED, "解析接口返回非 JSON 或直链")
        val dataObj = json.optJSONObject("data")
        val dataStr = json.optString("data").takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }.orEmpty()
        val candidates = listOf(
            json.optString("directLink"),
            json.optString("downUrl"),
            json.optString("downurl"),
            json.optString("directUrl"),
            json.optString("download_url"),
            json.optString("url"),
            dataObj?.optString("directLink").orEmpty(),
            dataObj?.optString("downUrl").orEmpty(),
            dataObj?.optString("downurl").orEmpty(),
            dataObj?.optString("directUrl").orEmpty(),
            dataObj?.optString("download_url").orEmpty(),
            dataObj?.optString("url").orEmpty(),
            dataStr
        )
        val rawUrl = candidates.firstOrNull { it.startsWith("http://", true) || it.startsWith("https://", true) }
            ?: throw DirectLinkException(
                DirectLinkException.Kind.PARSE_FAILED,
                cleanQaiuErrorMessage(json.optString("msg").ifBlank { json.optString("message") })
                    .ifBlank { "解析接口未返回直链" }
            )
        val fileInfo = dataObj?.optJSONObject("fileInfo")
        val nameCandidates = listOf(
            json.optString("name"),
            json.optString("fileName"),
            dataObj?.optString("name").orEmpty(),
            dataObj?.optString("fileName").orEmpty(),
            fileInfo?.optString("fileName").orEmpty()
        )
        val name = nameCandidates.firstOrNull { it.isNotBlank() } ?: inferFileNameFromUrl(rawUrl) ?: fallbackName
        val apiSize = listOf(
            json.optString("filesize"),
            json.optString("sizeStr"),
            json.optString("size"),
            dataObj?.optString("filesize").orEmpty(),
            dataObj?.optString("sizeStr").orEmpty(),
            dataObj?.optString("size").orEmpty(),
            fileInfo?.optString("size").orEmpty()
        ).firstNotNullOfOrNull { s ->
            s.trim().takeIf { it.isNotEmpty() && it != "null" }?.let { rawSize ->
                rawSize.toLongOrNull()?.takeIf { it > 0L } ?: parseHumanSize(rawSize).takeIf { it > 0L }
            }
        }
        return DirectDownloadInfo(
            url = ensureHttpUrl(rawUrl, "解析接口"),
            fileName = name,
            expectedSize = apiSize ?: expectedSize.takeIf { it > 0L } ?: -1L
        )
    }

    fun inferFileNameFromUrl(url: String): String? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        val query = uri.rawQuery.orEmpty()
        val fromQuery = query.split('&').mapNotNull { kv ->
            val idx = kv.indexOf('=')
            if (idx <= 0) return@mapNotNull null
            val k = kv.substring(0, idx).lowercase()
            if (k == "filename" || k == "fn" || k == "name") {
                runCatching { URLDecoder.decode(kv.substring(idx + 1), "UTF-8") }.getOrNull()
            } else null
        }.firstOrNull { it.isNotBlank() }
        if (fromQuery != null) return fromQuery
        val lastSeg = uri.rawPath.orEmpty().substringAfterLast('/')
        return runCatching { URLDecoder.decode(lastSeg, "UTF-8") }.getOrNull()
            ?.takeIf { it.isNotBlank() && it.contains('.') }
    }

    fun ensureHttpUrl(value: String, serviceName: String): String {
        val uri = runCatching { URI(value.trim()) }.getOrNull()
            ?: throw DirectLinkException(DirectLinkException.Kind.PARSE_FAILED, "${serviceName}返回了无效链接")
        val scheme = uri.scheme?.lowercase()
        if ((scheme != "https" && scheme != "http") || uri.host.isNullOrBlank()) {
            throw DirectLinkException(DirectLinkException.Kind.PARSE_FAILED, "${serviceName}未返回有效 HTTP(S) 链接")
        }
        return uri.toString()
    }

    private fun stripJsComments(src: String): String = src
        .replace(Regex("""/\*[\s\S]*?\*/"""), "")
        .replace(Regex("""(?m)^\s*//.*$"""), "")

    private fun parseJsStringVars(src: String): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        val re = Regex("""\b(?:var|let|const)\s+([A-Za-z_$][A-Za-z0-9_$]*)\s*=\s*(['"])([^'"]*)\2""")
        re.findAll(src).forEach { m ->
            map[m.groupValues[1]] = m.groupValues[3]
        }
        return map
    }

    internal fun parseHumanSize(text: String?): Long {
        if (text.isNullOrBlank()) return 0L
        val m = Regex("""([\d.]+)\s*([KMGTP]?B?)""", RegexOption.IGNORE_CASE).find(text.trim()) ?: return 0L
        val num = m.groupValues[1].toDoubleOrNull() ?: return 0L
        return when (m.groupValues[2].uppercase()) {
            "K", "KB" -> (num * 1024).toLong()
            "M", "MB" -> (num * 1024 * 1024).toLong()
            "G", "GB" -> (num * 1024 * 1024 * 1024).toLong()
            else -> num.toLong()
        }
    }
}
