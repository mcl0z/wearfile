package com.wearfile.mcl.reader

object ErrorUtils {

    fun friendly(e: Throwable): String =
        friendly(e.message?.takeIf { !it.equals("null", ignoreCase = true) } ?: e.javaClass.simpleName)

    fun friendly(rawMsg: String?): String {
        val msg = rawMsg?.trim().orEmpty()
        if (msg.isBlank() || msg.equals("null", ignoreCase = true) || msg == "null: null") {
            return "操作失败：没有返回具体原因，请重试"
        }

        val lower = msg.lowercase()

        val chineseCount = msg.count { it in '\u4e00'..'\u9fa5' }
        if (msg.matches(Regex("^[\\u4e00-\\u9fa5（【\"'].*")) || chineseCount >= 4) {
            val clean = msg.replace("null", "").trim()
            return if (clean.isNotBlank()) clean else "操作失败：没有返回具体原因，请重试"
        }

        if (lower.contains("210") || lower.contains("429") || lower.contains("too many request") || lower.contains("rate limit")) {
            return "请求过于频繁（源站限流），请稍等 30 秒后重试"
        }

        if (lower.contains("unable to resolve host") || lower.contains("unknownhost") ||
            lower.contains("eai_nodata") || lower.contains("eai_again") || lower.contains("no address associated")
        ) return "域名解析失败：$msg"

        if (lower.contains("connection reset") || lower.contains("software caused connection abort") ||
            lower.contains("econnreset")
        ) return "连接被重置（可能是网络封锁或源站不稳）：$msg"

        if (lower.contains("connection refused") || lower.contains("connectexception") || lower.contains("failed to connect")) {
            return "无法连接到服务器：$msg"
        }

        if (lower.contains("timeout") || lower.contains("timed out")) {
            return "请求超时：$msg"
        }

        if (lower.contains("sslhandshake") || lower.contains("certpathvalidator") || lower.contains("sslprotocol") ||
            lower.contains("certificate")
        ) return "安全连接失败（证书/SSL）：$msg"

        if (lower.contains("network is unreachable") || lower.contains("no address associated with hostname")) {
            return "当前没有可用网络：$msg"
        }

        Regex("(?:invalid\\s+status(?:\\s+code)?|http|status)\\D{0,4}(\\d{3})", RegexOption.IGNORE_CASE)
            .find(msg)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { code ->
                return when (code) {
                    401 -> "源站要求登录（HTTP 401），请在源设置中登录后重试"
                    403 -> "源站拒绝访问（HTTP 403）：可能需要登录、地区受限或被反爬拦截"
                    404 -> "源站资源不存在（HTTP 404）"
                    410 -> "源站接口已下线（HTTP 410），该源需要作者更新"
                    429 -> "请求过于频繁（HTTP 429），请稍后重试"
                    in 500..599 -> "源站服务器错误（HTTP $code），请稍后重试"
                    else -> "源站返回 HTTP $code"
                }
            }

        if (lower.contains("unexpected end of input") || lower.contains("unexpected token") || lower.contains("json")) {
            return "源返回的数据格式异常（可能被拦截或接口变了）：$msg"
        }

        if (lower.contains("no space left") || lower.contains("enospc")) return "存储空间不足"
        if (lower.contains("filenotfound") || lower.contains("file not found")) return "文件不存在"

        return if (msg.length <= 160) msg else msg.take(160) + "…"
    }
}
