package com.wearfile.mcl.baidu

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class BaiduPolicyTest {
    @Test fun filenamesAreSingleSafeComponents() {
        assertEquals("书本.epub", BaiduPolicy.safeName("书本.epub"))
        listOf("", " ", ".", "..", "../x", "a/b", "a\\b", "a\u0000b", "a\nb", "x".repeat(241)).forEach {
            try { BaiduPolicy.safeName(it); fail("Accepted unsafe filename") } catch (_: IOException) { }
        }
    }
    @Test fun urlsAreHttpsAndDomainBounded() {
        listOf("https://openapi.baidu.com/qrcode?x=1", "https://pan.baidu.com/file").forEach {
            assertEquals(it, BaiduPolicy.trustedUrl(it))
        }
        assertEquals("https://d.pcs.baidu.com/file", BaiduPolicy.trustedUrl("https://d.pcs.baidu.com/file", true))
        assertEquals("https://d.baidupcs.com/file", BaiduPolicy.trustedUrl("https://d.baidupcs.com/file", true))
        listOf("http://pan.baidu.com/file", "https://baidu.com.evil.test/file", "https://evilbaidu.com/file",
            "https://user@pan.baidu.com/file", "https://127.0.0.1/file", "file:///tmp/x", "https://pan.baidu.com:8443/file").forEach {
            try { BaiduPolicy.trustedUrl(it, true); fail("Accepted untrusted URL") } catch (_: IOException) { }
        }
    }
    @Test fun parentAndTokenExpiryAreBounded() {
        assertEquals("/", BaiduPolicy.parent("/"))
        assertEquals("/", BaiduPolicy.parent("/书籍"))
        assertEquals("/书籍", BaiduPolicy.parent("/书籍/小说/"))
        assertEquals(2000L, BaiduPolicy.expiresAt(1000, -1))
        assertEquals(1000L + 366L * 86400 * 1000, BaiduPolicy.expiresAt(1000, Long.MAX_VALUE))
    }
}
