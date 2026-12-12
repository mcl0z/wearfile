package com.wearfile.mcl.quark

import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class QuarkProtocolTest {
    @Test fun qrEncodesWithoutLeakingIntoOtherParameters() {
        val url = QuarkProtocol.qrContent("a+b&client_id=evil").toHttpUrl()
        assertEquals("https", url.scheme)
        assertEquals("su.quark.cn", url.host)
        assertEquals("a+b&client_id=evil", url.queryParameter("token"))
        assertEquals(listOf("532"), url.queryParameterValues("client_id"))
    }
    @Test fun loginStatesAreExplicit() {
        assertEquals("pending", QuarkProtocol.loginStatus(50004001))
        assertEquals("expired", QuarkProtocol.loginStatus(50004002))
        assertEquals("denied", QuarkProtocol.loginStatus(50004004))
        assertEquals("approved", QuarkProtocol.loginStatus(2000000))
        assertEquals("error", QuarkProtocol.loginStatus(900000))
    }
    @Test fun parsePagesAndDirectoryFlags() {
        val json = JSONObject("""{"status":200,"code":0,"data":{"list":[{"fid":"folder1","file_name":"书籍","file_type":0},{"fid":"file1","file_name":"a.txt","file_type":1,"size":15}]},"metadata":{"_total":201}}""")
        val result = QuarkProtocol.page(json, 1)
        assertTrue(result.more)
        assertTrue(result.files[0].directory)
        assertFalse(result.files[1].directory)
        assertEquals(15L, result.files[1].size)
        assertFalse(QuarkProtocol.page(json, 3).more)
    }
    @Test fun emptyPagesStopEvenWithStaleTotal() {
        assertFalse(QuarkProtocol.page(JSONObject("""{"status":200,"code":0,"data":{"list":[]},"metadata":{"_total":200}}"""), 1).more)
    }
    @Test fun authErrorsAreNotSuccessfulEmptyLists() {
        try { QuarkProtocol.page(JSONObject("""{"status":401,"code":41001}"""), 1); fail() }
        catch (_: QuarkAuthException) { }
        try { QuarkProtocol.page(JSONObject("""{"status":400,"code":123}"""), 1); fail() }
        catch (_: IOException) { }
    }
    @Test fun filenamesCannotTraverseOrExceedByteLimit() {
        assertEquals("书籍.epub", QuarkProtocol.safeName("书籍.epub"))
        listOf("", ".", "..", "../a", "a/b", "a\\b", "a\u0000b", "书".repeat(80)).forEach {
            try { QuarkProtocol.safeName(it); fail("Unsafe name") } catch (_: IOException) { }
        }
    }
    @Test fun downloadRedirectsMustRemainHttpsAndTrusted() {
        assertEquals("https://drive.quark.cn/a", QuarkProtocol.trustedDownload("https://drive.quark.cn/a"))
        assertEquals("https://a.quarkcs.com/a", QuarkProtocol.trustedDownload("https://a.quarkcs.com/a"))
        listOf("http://drive.quark.cn/a", "https://quark.cn.evil.test/a", "https://evilquark.cn/a",
            "https://user@drive.quark.cn/a", "https://drive.quark.cn:8443/a", "https://127.0.0.1/a").forEach {
            try { QuarkProtocol.trustedDownload(it); fail("Unsafe redirect") } catch (_: IOException) { }
        }
    }
    @Test fun cookiesFollowDomainPathSecureAndHostOnlyRules() {
        val origin = "https://pan.quark.cn/account/info".toHttpUrl()
        val jar = QuarkCookies()
        jar.accept(origin, listOf(
            Cookie.parse(origin, "__pus=secret; Domain=.quark.cn; Path=/; Secure; HttpOnly")!!,
            Cookie.parse(origin, "hostonly=value; Path=/; Secure")!!,
            Cookie.parse(origin, "pathonly=value; Domain=.quark.cn; Path=/account; Secure")!!))
        assertTrue(jar.header("https://drive.quark.cn/file".toHttpUrl()).contains("__pus=secret"))
        assertFalse(jar.header("https://drive.quark.cn/file".toHttpUrl()).contains("hostonly="))
        assertFalse(jar.header("https://drive.quark.cn/file".toHttpUrl()).contains("pathonly="))
        assertEquals("", jar.header("https://download.aliyuncs.com/file".toHttpUrl()))
        assertEquals("", jar.header("https://evilquark.cn/file".toHttpUrl()))
        assertEquals("", jar.header("http://drive.quark.cn/file".toHttpUrl()))
    }
    @Test fun expiredCookiesRemoveOldValues() {
        val url = "https://pan.quark.cn/".toHttpUrl()
        val jar = QuarkCookies()
        jar.accept(url, listOf(Cookie.parse(url, "__pus=old; Domain=quark.cn; Path=/; Secure")!!))
        jar.accept(url, listOf(Cookie.parse(url, "__pus=gone; Domain=quark.cn; Path=/; Max-Age=0; Secure")!!))
        assertEquals("", jar.header(url))
    }
}
