package com.wearfile.mcl.quark

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import java.io.IOException

class QuarkAuthException : IOException("Quark login required")
class QuarkFile(val id: String, val name: String, val directory: Boolean, val size: Long)
class QuarkPage(val files: List<QuarkFile>, val more: Boolean, val page: Int)
class QuarkLogin(val token: String, val requestId: String, val qrContent: String, val expiresAt: Long)
class QuarkFolder(val id: String, val name: String)

internal object QuarkProtocol {
    const val API = "https://drive.quark.cn/1/clouddrive"
    const val REFERER = "https://pan.quark.cn/"
    const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
    const val SUCCESS = 2000000
    const val PAGE_SIZE = 100

    fun qrContent(token: String): String {
        require(token.isNotBlank() && token.length <= 2048)
        return "https://su.quark.cn/4_eMHBJ".toHttpUrlOrNull()!!.newBuilder()
            .addQueryParameter("token", token).addQueryParameter("client_id", "532")
            .addQueryParameter("ssb", "weblogin").addQueryParameter("uc_param_str", "")
            .addQueryParameter("uc_biz_str", "S:custom|OPT:SAREA@0|OPT:IMMERSIVE@1|OPT:BACK_BTN_STYLE@0")
            .build().toString()
    }

    fun loginStatus(status: Int): String = when (status) {
        SUCCESS -> "approved"
        50004001 -> "pending"
        50004002 -> "expired"
        50004003 -> "error"
        50004004 -> "denied"
        else -> "error"
    }

    fun checkApi(json: JSONObject) {
        val status = json.optInt("status", -1)
        val code = json.optInt("code", -1)
        if (status == 401 || code in listOf(401, 41001, 32001)) throw QuarkAuthException()
        if (status != 200 || code != 0) throw IOException("Quark request rejected")
    }

    fun page(json: JSONObject, page: Int): QuarkPage {
        checkApi(json)
        val array = json.getJSONObject("data").getJSONArray("list")
        val files = (0 until array.length()).map {
            val item = array.getJSONObject(it)
            val id = item.getString("fid")
            if (id.isBlank() || id.length > 256) throw IOException("Invalid file id")
            QuarkFile(id, item.getString("file_name"), item.optBoolean("dir", item.optInt("file_type") == 0),
                item.optLong("size").coerceAtLeast(0))
        }
        val total = json.optJSONObject("metadata")?.optLong("_total", -1) ?: -1
        val more = if (total >= 0) page.toLong() * PAGE_SIZE < total && files.isNotEmpty() else files.size == PAGE_SIZE
        return QuarkPage(files, more, page)
    }

    fun trustedDownload(url: String): String {
        val parsed = url.toHttpUrlOrNull() ?: throw IOException("Invalid download address")
        val domains = listOf("quark.cn", "quarkcs.com", "uc.cn", "aliyuncs.com")
        if (parsed.scheme != "https" || parsed.port != 443 || parsed.username.isNotEmpty() || parsed.password.isNotEmpty() ||
            domains.none { parsed.host == it || parsed.host.endsWith(".$it") }) throw IOException("Untrusted download address")
        return parsed.toString()
    }

    fun safeName(name: String): String {
        if (name.isBlank() || name == "." || name == ".." || name.toByteArray().size > 220 ||
            name.any { it == '/' || it == '\\' || it.code < 32 || it.code == 127 }) throw IOException("Invalid filename")
        return name
    }
}
