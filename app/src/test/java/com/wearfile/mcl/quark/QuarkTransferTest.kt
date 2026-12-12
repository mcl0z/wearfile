package com.wearfile.mcl.quark

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class QuarkTransferTest {
    @get:Rule val temp = TemporaryFolder()
    private fun client(reply: (Request) -> Response) = OkHttpClient.Builder()
        .addInterceptor { chain -> reply(chain.request()) }.build()
    private fun response(request: Request, code: Int = 200, text: String = "content", location: String? = null): Response {
        val builder = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("test")
            .body(text.toResponseBody())
        location?.let { builder.header("Location", it) }
        return builder.build()
    }
    private val file get() = QuarkFile("fid", "a.txt", false, 7)
    private fun cookies(): QuarkCookies {
        val origin = "https://drive.quark.cn/".toHttpUrl()
        return QuarkCookies().also { it.accept(origin, listOf(Cookie.parse(origin, "__pus=secret; Domain=.quark.cn; Path=/; Secure")!!)) }
    }

    @Test fun savesFileWithoutOverwritingExisting() = runBlocking {
        val dir = temp.newFolder()
        File(dir, "a.txt").writeText("original")
        val engine = QuarkTransferEngine(client { response(it) })
        val saved = engine.save(file, "https://drive.quark.cn/file", cookies(), dir, { Long.MAX_VALUE }, {}, {})
        assertEquals("a (1).txt", saved.name)
        assertEquals("content", saved.readText())
        assertEquals("original", File(dir, "a.txt").readText())
        assertFalse(dir.list()!!.any { it.endsWith(".wf-part") })
    }
    @Test fun redirectsRecomputeCookiesAndNeverLeakToCdn() = runBlocking {
        val requests = mutableListOf<Request>()
        val engine = QuarkTransferEngine(client {
            requests += it
            if (requests.size == 1) response(it, 302, "", "https://bucket.aliyuncs.com/file") else response(it)
        })
        engine.save(file, "https://drive.quark.cn/file", cookies(), temp.newFolder(), { Long.MAX_VALUE }, {}, {})
        assertEquals(2, requests.size)
        assertEquals("__pus=secret", requests[0].header("Cookie"))
        assertNull(requests[1].header("Cookie"))
    }
    @Test fun rejectsUntrustedRedirectAndCleansPartial() = runBlocking {
        val dir = temp.newFolder()
        var requests = 0
        val engine = QuarkTransferEngine(client { requests++; response(it, 302, "", "https://evil.test/file") })
        try { engine.save(file, "https://drive.quark.cn/file", cookies(), dir, { Long.MAX_VALUE }, {}, {}); fail() }
        catch (_: IOException) { }
        assertEquals(1, requests)
        assertEquals(0, dir.list()!!.size)
    }
    @Test fun rejectsIncompleteAndHttpErrorBodies() = runBlocking {
        for (code in listOf(200, 403)) {
            val dir = temp.newFolder()
            val engine = QuarkTransferEngine(client { response(it, code, "short") })
            try { engine.save(file, "https://drive.quark.cn/file", cookies(), dir, { Long.MAX_VALUE }, {}, {}); fail() }
            catch (_: IOException) { }
            assertEquals(0, dir.list()!!.size)
        }
    }
    @Test fun boundsRedirects() = runBlocking {
        var requests = 0
        val dir = temp.newFolder()
        val engine = QuarkTransferEngine(client { requests++; response(it, 302, "", "/again") })
        try { engine.save(file, "https://drive.quark.cn/file", cookies(), dir, { Long.MAX_VALUE }, {}, {}); fail() }
        catch (_: IOException) { }
        assertEquals(6, requests)
        assertEquals(0, dir.list()!!.size)
    }
    @Test fun insufficientSpaceNeverStartsNetwork() = runBlocking {
        var requests = 0
        val dir = temp.newFolder()
        val engine = QuarkTransferEngine(client { requests++; response(it) })
        try { engine.save(file, "https://drive.quark.cn/file", cookies(), dir, { 0 }, {}, {}); fail() }
        catch (_: IOException) { }
        assertEquals(0, requests)
        assertEquals(0, dir.list()!!.size)
    }
    @Test fun cancellationCleansPartialAndPreservesExisting() {
        val dir = temp.newFolder()
        File(dir, "a.txt").writeText("original")
        val job = Job()
        val engine = QuarkTransferEngine(client { response(it) })
        try {
            runBlocking(job) { engine.save(file, "https://drive.quark.cn/file", cookies(), dir, { Long.MAX_VALUE }, {}, { job.cancel() }) }
            fail()
        } catch (_: CancellationException) { }
        assertEquals(listOf("a.txt"), dir.list()!!.toList())
        assertEquals("original", File(dir, "a.txt").readText())
    }
}
