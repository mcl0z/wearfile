package com.wearfile.mcl.quark

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal class QuarkDownload(val url: String, val cookies: QuarkCookies)

class QuarkRepository(context: Context) {
    private val store = QuarkCookieStore(context.applicationContext)
    private var loginCookies = QuarkCookies()
    private var loginEpoch = -1L
    private var currentLogin: QuarkLogin? = null
    companion object {
        private val lock = Mutex()
        private var epoch = 0L
        internal val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS).callTimeout(35, TimeUnit.SECONDS)
            .followRedirects(false).followSslRedirects(false).build()
    }

    suspend fun hasSession(): Boolean = withContext(Dispatchers.IO) {
        lock.withLock { QuarkCookies(store.read()).authenticated() }
    }

    suspend fun startLogin(): QuarkLogin {
        loginEpoch = lock.withLock { epoch }
        currentLogin = null
        loginCookies = QuarkCookies()
        val requestId = UUID.randomUUID().toString()
        val json = get("https://uop.quark.cn/cas/ajax/getTokenForQrcodeLogin", loginCookies,
            mapOf("client_id" to "532", "v" to "1.2", "request_id" to requestId))
        if (json.optInt("status") != QuarkProtocol.SUCCESS) throw IOException("QR request failed")
        val token = json.getJSONObject("data").getJSONObject("members").getString("token")
        currentCoroutineContext().ensureActive()
        return QuarkLogin(token, requestId, QuarkProtocol.qrContent(token), System.currentTimeMillis() + 300_000)
            .also { currentLogin = it }
    }

    suspend fun pollLogin(session: QuarkLogin): String {
        if (currentLogin !== session || session.expiresAt <= System.currentTimeMillis()) return "expired"
        val result = get("https://uop.quark.cn/cas/ajax/getServiceTicketByQrcodeToken", loginCookies,
            mapOf("client_id" to "532", "v" to "1.2", "request_id" to session.requestId, "token" to session.token))
        val status = QuarkProtocol.loginStatus(result.optInt("status"))
        if (status != "approved") return status
        val ticket = result.optJSONObject("data")?.optJSONObject("members")?.optString("service_ticket").orEmpty()
        if (ticket.isBlank()) return "pending"
        get("https://pan.quark.cn/account/info", loginCookies, mapOf("st" to ticket, "lw" to "scan"))
        get("https://pan.quark.cn/account/user_login_method_info", loginCookies, mapOf("fr" to "pc", "platform" to "pc"))
        get("https://drive-pc.quark.cn/1/clouddrive/auth/pc/flush", loginCookies,
            mapOf("pr" to "ucpro", "fr" to "pc", "uc_param_str" to ""))
        val check = api(loginCookies, "/file/sort", mapOf("pdir_fid" to "0", "_page" to "1", "_size" to "1"))
        QuarkProtocol.checkApi(check)
        if (!loginCookies.authenticated()) throw QuarkAuthException()
        withContext(Dispatchers.IO) {
            lock.withLock {
                currentCoroutineContext().ensureActive()
                if (loginEpoch != epoch || currentLogin !== session) throw QuarkAuthException()
                store.write(loginCookies.snapshot())
            }
        }
        currentLogin = null
        loginCookies = QuarkCookies()
        return "approved"
    }

    suspend fun logout() = withContext(Dispatchers.IO) {
        lock.withLock { epoch++; store.clear(); currentLogin = null; loginCookies = QuarkCookies() }
    }

    suspend fun listFiles(folder: String, page: Int): QuarkPage = withContext(Dispatchers.IO) {
        require(folder.isNotBlank() && folder.length <= 256 && page >= 1)
        val (cookies, reqEpoch) = lock.withLock {
            val c = QuarkCookies(store.read())
            if (!c.authenticated()) throw QuarkAuthException()
            Pair(c, epoch)
        }
        val json = api(cookies, "/file/sort", mapOf("pdir_fid" to folder, "_page" to page.toString(),
            "_size" to QuarkProtocol.PAGE_SIZE.toString(), "_fetch_total" to "1", "_sort" to "file_type:asc,file_name:asc",
            "fetch_all_file" to "1", "fetch_risk_file_name" to "1"))
        val result = QuarkProtocol.page(json, page)
        currentCoroutineContext().ensureActive()
        lock.withLock {
            if (reqEpoch == epoch) store.write(cookies.snapshot())
        }
        result
    }

    internal suspend fun download(file: QuarkFile): QuarkDownload = withContext(Dispatchers.IO) {
        require(!file.directory)
        val (cookies, reqEpoch) = lock.withLock {
            val c = QuarkCookies(store.read())
            if (!c.authenticated()) throw QuarkAuthException()
            Pair(c, epoch)
        }
        val json = api(cookies, "/file/download", body = JSONObject().put("fids", JSONArray().put(file.id)))
        QuarkProtocol.checkApi(json)
        val data = json.optJSONArray("data")
        if (data == null || data.length() == 0) throw IOException("Download link unavailable")
        val item = data.getJSONObject(0)
        val url = QuarkProtocol.trustedDownload(item.getString("download_url"))
        currentCoroutineContext().ensureActive()
        lock.withLock {
            if (reqEpoch == epoch) store.write(cookies.snapshot())
        }
        QuarkDownload(url, cookies)
    }

    private suspend fun api(cookies: QuarkCookies, path: String, params: Map<String, String> = emptyMap(), body: JSONObject? = null): JSONObject {
        val url = (QuarkProtocol.API + path).toHttpUrl().newBuilder()
            .addQueryParameter("pr", "ucpro").addQueryParameter("fr", "pc")
        params.forEach { (key, value) -> url.addQueryParameter(key, value) }
        val request = request(url.build().toString(), cookies)
        if (body != null) request.post(body.toString().toRequestBody("application/json".toMediaType()))
        return execute(request.build(), cookies)
    }

    private suspend fun get(url: String, cookies: QuarkCookies, params: Map<String, String>): JSONObject {
        val builder = url.toHttpUrl().newBuilder()
        params.forEach { (key, value) -> builder.addQueryParameter(key, value) }
        return execute(request(builder.build().toString(), cookies).build(), cookies)
    }

    private fun request(url: String, cookies: QuarkCookies): Request.Builder = Request.Builder().url(url)
        .header("User-Agent", QuarkProtocol.UA).header("Referer", QuarkProtocol.REFERER)
        .header("Accept", "application/json").also {
            val header = cookies.header(url.toHttpUrl())
            if (header.isNotEmpty()) it.header("Cookie", header)
        }

    private suspend fun execute(request: Request, cookies: QuarkCookies): JSONObject = withContext(Dispatchers.IO) {
        val call = http.newCall(request)
        val response = suspendCancellableCoroutine<Response> { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(IOException("Quark connection failed"))
                }
                override fun onResponse(call: Call, response: Response) {
                    continuation.resume(response) { _, value, _ -> value.close() }
                }
            })
        }
        try {
            response.use {
                if (it.code == 401) throw QuarkAuthException()
                if (!it.isSuccessful) throw IOException("Quark request failed")
                cookies.accept(request.url, Cookie.parseAll(request.url, it.headers))
                val source = it.body?.source() ?: throw IOException("Empty response")
                source.request(4L * 1024 * 1024 + 1)
                if (source.buffer.size > 4L * 1024 * 1024) throw IOException("Response too large")
                val json = JSONObject(source.readUtf8())
                currentCoroutineContext().ensureActive()
                json
            }
        } finally { call.cancel() }
    }
}
