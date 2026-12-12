package com.wearfile.mcl.baidu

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
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class BaiduRepository(context: Context) {
    private val store = BaiduTokenStore(context.applicationContext)

    companion object {
        private const val BROKER = "https://h2read.mcl0.dpdns.org/wearfile/baidu/"
        private const val PAGE_SIZE = 200
        private val tokenLock = Mutex()
        private var generation = 0L
        private val client = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS).followSslRedirects(false).build()
    }

    suspend fun hasSession(): Boolean = withContext(Dispatchers.IO) {
        tokenLock.withLock { store.read() != null }
    }

    suspend fun startLogin(): BaiduLoginSession {
        val json = post("oauth/start", JSONObject())
        return BaiduLoginSession(
            json.getString("session_id"), json.getString("session_secret"),
            BaiduPolicy.trustedUrl(json.getString("authorize_url")),
            json.optString("qr_image_url").takeIf { it.isNotBlank() && it != "null" }
                ?.let { BaiduPolicy.trustedUrl(it) },
            json.optString("user_code").takeIf { it.isNotBlank() && it != "null" },
            json.optInt("interval", 5).coerceIn(5, 60), json.getLong("expires_at")
        )
    }

    suspend fun pollLogin(session: BaiduLoginSession): BaiduLoginStatus {
        val epoch = tokenLock.withLock { generation }
        val json = post("oauth/status", JSONObject().put("session_id", session.id).put("session_secret", session.secret))
        val status = json.getString("status")
        if (status == "approved") {
            val token = parseToken(json.getJSONObject("token"))
            withContext(Dispatchers.IO) {
                tokenLock.withLock {
                    currentCoroutineContext().ensureActive()
                    if (epoch != generation) throw BaiduAuthException()
                    store.write(token)
                }
            }
        }
        return BaiduLoginStatus(status, json.optInt("interval", session.interval).coerceIn(5, 60),
            json.optString("error").takeIf { it.isNotBlank() && it != "null" })
    }

    suspend fun logout() = withContext(Dispatchers.IO) {
        tokenLock.withLock { generation++; store.clear() }
    }

    private fun parseToken(json: JSONObject): BaiduToken {
        val access = json.optString("access_token")
        val refresh = json.optString("refresh_token")
        if (access.isBlank() || refresh.isBlank() || access == "null" || refresh == "null") {
            throw IOException("Invalid login response")
        }
        return BaiduToken(access, refresh, BaiduPolicy.expiresAt(System.currentTimeMillis(), json.optLong("expires_in", 2592000)))
    }

    private suspend fun accessToken(forceRefresh: Boolean = false, rejected: String? = null): String = withContext(Dispatchers.IO) {
        tokenLock.withLock {
            val token = store.read() ?: throw BaiduAuthException()
            if (rejected != null && token.access != rejected) return@withLock token.access
            if (!forceRefresh && token.expiresAt > System.currentTimeMillis() + 60_000) return@withLock token.access
            val json = post("oauth/refresh", JSONObject().put("refresh_token", token.refresh))
            if (json.optString("error") in listOf("invalid_grant", "invalid_token", "expired_token")) {
                store.clear(); throw BaiduAuthException()
            }
            val renewed = parseToken(json)
            currentCoroutineContext().ensureActive()
            store.write(renewed)
            renewed.access
        }
    }

    private suspend fun cloudRequest(group: String, params: Map<String, String>): JSONObject {
        suspend fun request(token: String): JSONObject {
            val url = "https://pan.baidu.com/rest/2.0/xpan/$group".toHttpUrl().newBuilder()
                .addQueryParameter("access_token", token)
            params.forEach { (key, value) -> url.addQueryParameter(key, value) }
            return execute(Request.Builder().url(url.build()).header("User-Agent", "pan.baidu.com").build())
        }
        val original = accessToken()
        var json = request(original)
        if (json.optInt("errno") in listOf(110, 111, -6)) json = request(accessToken(true, original))
        val errno = json.optInt("errno", -1)
        if (errno in listOf(110, 111, -6)) throw BaiduAuthException()
        if (errno != 0) throw IOException("Baidu API error ($errno)")
        return json
    }

    suspend fun listFiles(path: String, start: Int = 0): BaiduPage {
        require(path.startsWith('/') && start >= 0)
        val json = cloudRequest("file", mapOf("method" to "list", "dir" to path,
            "start" to start.toString(), "limit" to PAGE_SIZE.toString(), "order" to "name", "folder" to "0"))
        val list = json.getJSONArray("list")
        val files = (0 until list.length()).map { index ->
            val item = list.getJSONObject(index)
            BaiduFile(item.getLong("fs_id"), item.getString("path"), item.getString("server_filename"),
                item.optInt("isdir") == 1, item.optLong("size"))
        }
        return BaiduPage(files, if (json.has("has_more")) json.optInt("has_more") == 1 else list.length() == PAGE_SIZE,
            start + list.length())
    }

    internal suspend fun downloadLink(file: BaiduFile): String {
        require(!file.isDirectory)
        val json = cloudRequest("multimedia", mapOf("method" to "filemetas", "fsids" to "[${file.id}]", "dlink" to "1"))
        val list = json.optJSONArray("list")
        if (list == null || list.length() == 0) throw IOException("File no longer exists")
        val link = list.getJSONObject(0).getString("dlink")
        val url = BaiduPolicy.trustedUrl(link, download = true).toHttpUrl().newBuilder()
        if (url.build().queryParameter("access_token") == null) url.addQueryParameter("access_token", accessToken())
        return url.build().toString()
    }

    private suspend fun post(path: String, body: JSONObject): JSONObject = execute(Request.Builder()
        .url(BROKER + path).post(body.toString().toRequestBody("application/json".toMediaType())).build())

    private suspend fun execute(request: Request): JSONObject = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(IOException("Cloud connection failed"))
            }
            override fun onResponse(call: Call, response: Response) {
                try {
                    response.use {
                        val source = it.body?.source() ?: throw IOException("Empty cloud response")
                        source.request(4L * 1024 * 1024 + 1)
                        if (source.buffer.size > 4L * 1024 * 1024) throw IOException("Cloud response too large")
                        val json = JSONObject(source.readUtf8())
                        if (!it.isSuccessful && json.optString("error") !in listOf("invalid_grant", "invalid_token", "expired_token")) {
                            throw IOException("Cloud request failed (${it.code})")
                        }
                        if (continuation.isActive) continuation.resume(json)
                    }
                } catch (e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                } catch (_: Exception) {
                    if (continuation.isActive) continuation.resumeWithException(IOException("Cloud response failed"))
                }
            }
        })
    }
}
