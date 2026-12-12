package com.wearfile.mcl.directlink

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectLinkParserTest {

    @Test
    fun `extracts QQ flash transfer URL from pasted chat message`() {
        val text = "【QQ闪传】我用QQ闪传给你发了文件《WearFile.apk》等3个文件，点击领取：https://qfile.qq.com/q/ZfBlOYHiQU（有效期7天）。"
        val share = DirectLinkParser.extractFromText(text)
        assertNotNull(share)
        assertEquals(ShareProvider.QQ_FLASH, share!!.provider)
        assertEquals("https://qfile.qq.com/q/ZfBlOYHiQU", share.url)
        assertNull(share.password)
    }

    @Test
    fun `extracts Lanzou URL and auto password from diverse share texts`() {
        val text1 = "蓝奏云下载链接:\nhttps://klyun.lanzouq.com/b0188rlh8h\n密码:1234"
        val share1 = DirectLinkParser.extractFromText(text1)
        assertNotNull(share1)
        assertEquals(ShareProvider.LANZOU, share1!!.provider)
        assertEquals("https://klyun.lanzouq.com/b0188rlh8h", share1.url)
        assertEquals("1234", share1.password)

        val overridden = DirectLinkParser.extractFromText(text1, explicitPassword = "abcd")
        assertEquals("abcd", overridden!!.password)

        val text2 = "分享文件https://wwp.lanzoup.com/iAbc123def密码6688点击下载"
        val share2 = DirectLinkParser.extractFromText(text2)
        assertNotNull(share2)
        assertEquals("https://wwp.lanzoup.com/iAbc123def", share2!!.url)
        assertEquals("6688", share2.password)

        val text3 = "合集下载 https://wwn.lanzoun.com/b0099aa （提取码 f8k2）"
        val share3 = DirectLinkParser.extractFromText(text3)
        assertNotNull(share3)
        assertEquals("https://wwn.lanzoun.com/b0099aa", share3!!.url)
        assertEquals("f8k2", share3.password)

        val text4 = "wwi.lanzoui.com/i778899 a1b2"
        val share4 = DirectLinkParser.extractFromText(text4)
        assertNotNull(share4)
        assertEquals("https://wwi.lanzoui.com/i778899", share4!!.url)
        assertEquals("a1b2", share4.password)

        val text5 = "https://wws.lanzous.com/i5566?pwd=9z8y"
        val share5 = DirectLinkParser.extractFromText(text5)
        assertNotNull(share5)
        assertEquals("9z8y", share5!!.password)

        val shareLanzn = DirectLinkParser.extractFromText("测试包 https://hina2026.lanzn.com/iH9LG4hwnezg 密码：a1b2")
        assertNotNull(shareLanzn)
        assertEquals(ShareProvider.LANZOU, shareLanzn!!.provider)
        assertEquals("https://hina2026.lanzn.com/iH9LG4hwnezg", shareLanzn.url)
        assertEquals("a1b2", shareLanzn.password)

        val shareLanzv = DirectLinkParser.extractFromText("https://wwd.lanzv.com/tp/i99887766")
        assertNotNull(shareLanzv)
        assertEquals("https://wwd.lanzv.com/i99887766", shareLanzv!!.url)

        val shareWoozooo = DirectLinkParser.extractFromText("https://pan.woozooo.com/b012345")
        assertNotNull(shareWoozooo)
        assertEquals("https://pan.woozooo.com/b012345", shareWoozooo!!.url)

        val shareLanzouyun = DirectLinkParser.extractFromText("https://share.lanzouyun.com/i112233")
        assertNotNull(shareLanzouyun)
        assertEquals("https://share.lanzouyun.com/i112233", shareLanzouyun!!.url)
    }

    @Test
    fun `resolves total download length with multi-level fallbacks`() {
        assertEquals(1024L, DirectLinkParser.resolveTotalLength(1024L, "2048", "bytes 0-1023/4096", 8192L))
        assertEquals(2048L, DirectLinkParser.resolveTotalLength(-1L, "2048", "bytes 0-1023/4096", 8192L))
        assertEquals(4096L, DirectLinkParser.resolveTotalLength(-1L, null, "bytes 0-1023/4096", 8192L))
        assertEquals(8192L, DirectLinkParser.resolveTotalLength(-1L, null, null, 8192L))
        assertEquals(-1L, DirectLinkParser.resolveTotalLength(-1L, null, null, -1L))

        val html = """<div class="n_filesize">文件大小：<span>8.6 M</span></div>"""
        assertTrue(DirectLinkParser.extractLanzouFileSize(html) > 8_500_000L)
    }

    @Test
    fun `rejects unsupported domain`() {
        assertNull(DirectLinkParser.extractFromText("https://example.com/file.zip"))
    }

    @Test
    fun `parses QQ fileset id, file list, and batch download url`() {
        val html = """<html><head><title>测试包 - QQ闪传</title></head><body>"fileset_id":"123e4567-e89b-12d3-a456-426614174000"</body></html>"""
        assertEquals("123e4567-e89b-12d3-a456-426614174000", DirectLinkParser.extractQqFilesetId(html))
        assertEquals("测试包", DirectLinkParser.extractHtmlTitle(html))

        val listJson = JSONObject().put("retcode", 0).put(
            "data",
            JSONObject().put(
                "file_lists",
                JSONArray().put(
                    JSONObject().put(
                        "file_list",
                        JSONArray()
                            .put(
                                JSONObject()
                                    .put("name", "WearFile.apk")
                                    .put("is_dir", false)
                                    .put("size", 8900000L)
                                    .put("physical", JSONObject().put("id", "uuid-file-1"))
                            )
                            .put(
                                JSONObject()
                                    .put("id", "dir-1")
                                    .put("name", "SubFolder")
                                    .put("is_dir", true)
                            )
                    )
                )
            )
        )
        val entries = DirectLinkParser.parseQqFileList(
            listJson,
            "https://qfile.qq.com/q/Abc123",
            "123e4567-e89b-12d3-a456-426614174000"
        )
        assertEquals(2, entries.size)
        assertTrue(entries[0].isDirectory)
        assertEquals("SubFolder", entries[0].name)
        assertFalse(entries[1].isDirectory)
        assertEquals("uuid-file-1", entries[1].id)

        val dlJson = JSONObject().put("retcode", 0).put(
            "data",
            JSONObject().put(
                "download_rsp",
                JSONArray().put(JSONObject().put("url", "https://cdn.qq.com/dl?token=xyz"))
            )
        )
        val dl = DirectLinkParser.parseQqBatchDownloadUrl(dlJson, "WearFile.apk", expectedSize = 8900000L)
        assertTrue(dl.url.startsWith("https://cdn.qq.com/dl?token=xyz"))
        assertTrue(dl.url.contains("filename=WearFile.apk"))
        assertEquals(8900000L, dl.expectedSize)
    }

    @Test
    fun `detects Lanzou WAF page and extracts standard file and folder ajax params`() {
        val wafHtml = "<html><script>var arg1='DA12E21F';document.cookie='acw_sc__v2=123';</script></html>"
        assertTrue(DirectLinkParser.isLanzouWafPage(wafHtml))

        val fnHtml = """
            <html><script>
            // var wp_sign = 'fake_commented_sign';
            var ajaxdata = 'real_sign_1234567890abcdef';
            var websign = '';
            var websignkey = 'k99';
            $.ajax({
                type: 'post',
                url: '/ajaxm.php?file=12345',
                data: { 'action':'downprocess', 'signs':ajaxdata, 'sign':ajaxdata, 'websign':websign, 'websignkey':websignkey, 'ves':1 }
            });
            </script></html>
        """.trimIndent()
        val params = DirectLinkParser.extractLanzouFileAjaxParams(fnHtml)
        assertNotNull(params)
        assertEquals("/ajaxm.php?file=12345", params!!.ajaxPath)
        assertEquals("real_sign_1234567890abcdef", params.sign)
        assertEquals("k99", params.websignkey)
        assertFalse(params.requiresPassword)

        val direct = DirectLinkParser.parseLanzouDirectResponse(
            JSONObject().put("zt", 1).put("dom", "https://ken.lanzoui.com").put("url", "abc123?k=v").put("inf", "App.apk"),
            "fallback.apk",
            expectedSize = 5_000_000L
        )
        assertEquals("https://ken.lanzoui.com/file/abc123?k=v", direct.url)
        assertEquals("App.apk", direct.fileName)
        assertEquals(5_000_000L, direct.expectedSize)

        val pwdHtml = """
            <html><script>
            var skdkvip = 'pwd_sign_abcdef1234567890';
            $.ajax({
                type: 'post',
                url: '/ajaxm.php?file=98765',
                data: 'action=downprocess&sign='+skdkvip+'&p='+pwd,
                dataType: 'json'
            });
            </script></html>
        """.trimIndent()
        val pwdParams = DirectLinkParser.extractLanzouFileAjaxParams(pwdHtml)
        assertNotNull(pwdParams)
        assertEquals("pwd_sign_abcdef1234567890", pwdParams!!.sign)
        assertTrue(pwdParams.requiresPassword)

        val offHtml = """<div class="off"><div class="off0"><div class="off1"></div></div>文件地址错误，请注意ID大小写</div>"""
        assertTrue(DirectLinkParser.isLanzouNotFound(offHtml))
        assertEquals("文件地址错误，请注意ID大小写", DirectLinkParser.extractLanzouOffMessage(offHtml))

        assertEquals("demo.apk", DirectLinkParser.extractHtmlTitle("<title>demo.apk | QQ 闪传</title>"))
    }

    @Test
    fun `parses Lanzou folder response and custom API response`() {
        val folderJson = JSONObject().put("zt", 1).put(
            "text",
            JSONArray().put(
                JSONObject()
                    .put("id", "i999abc")
                    .put("name_all", "WearFile-1.9.12.apk")
                    .put("size", "8.6 M")
            )
        )
        val entries = DirectLinkParser.parseLanzouFolderResponse(folderJson, "https://klyun.lanzouq.com", "1234")
        assertEquals(1, entries.size)
        assertEquals("https://klyun.lanzouq.com/i999abc", entries[0].shareUrl)
        assertEquals("WearFile-1.9.12.apk", entries[0].name)
        assertTrue(entries[0].size > 8_000_000L)

        val customJson = DirectLinkParser.parseCustomApiResponse(
            """{"code":200,"data":{"name":"demo.apk","size":"12.5 MB","downUrl":"https://dl.example.com/demo.apk"}}""",
            "fallback.bin"
        )
        assertEquals("https://dl.example.com/demo.apk", customJson.url)
        assertEquals("demo.apk", customJson.fileName)
        assertTrue(customJson.expectedSize > 12_000_000L)

        val customPlain = DirectLinkParser.parseCustomApiResponse(
            "https://dl.example.com/plain.zip\n",
            "fallback.bin"
        )
        assertEquals("https://dl.example.com/plain.zip", customPlain.url)
        assertEquals("plain.zip", customPlain.fileName)
    }

    @Test
    fun `parses third-party qaiu single direct, folder signal, password error, and file list`() {
        val directJson = JSONObject(
            """{"code":200,"msg":"success","success":true,"data":{"directLink":"https://h1065.lanosso.com/abc.apk?fn=%E6%B0%A2%E6%96%87%E4%BB%B6.apk"}}"""
        )
        val out = DirectLinkParser.parseQaiuParserResponse(directJson, "fallback.apk")
        assertTrue(out is DirectLinkParser.QaiuParseOutcome.Direct)
        val info = (out as DirectLinkParser.QaiuParseOutcome.Direct).info
        assertEquals("氢文件.apk", info.fileName)

        val folderSignalJson = JSONObject(
            """{"code":500,"msg":"蓝奏云-lz: url=https://klyun.lanzouq.com/b0188rlh8h - 解析异常: 该链接为蓝奏云目录分享，请使用目录解析接口","success":false,"data":null}"""
        )
        assertEquals(
            DirectLinkParser.QaiuParseOutcome.IsFolder,
            DirectLinkParser.parseQaiuParserResponse(folderSignalJson, "fallback.apk")
        )

        val needPwdJson = JSONObject(
            """{"code":500,"msg":"蓝奏云-lz: url=https://hina2026.lanzn.com/iH9LG4hwnezg - 解析异常: 需要访问密码","success":false,"data":null}"""
        )
        val err = runCatching { DirectLinkParser.parseQaiuParserResponse(needPwdJson, "fallback.apk") }.exceptionOrNull()
        assertTrue(err is DirectLinkException)
        assertEquals(DirectLinkException.Kind.NEED_PASSWORD, (err as DirectLinkException).kind)

        val listJson = JSONObject(
            """{"code":200,"msg":"success","success":true,"data":[{"fileName":"氢文件_1.9.12.apk","fileId":"ibozb4jczo7c","size":9017753,"sizeStr":"8.6 M","fileType":"apk","parserUrl":"https://lz.qaiu.top/v2/redirectUrl/lz/token123"}]}"""
        )
        val entries = DirectLinkParser.parseQaiuFileListResponse(listJson, "https://klyun.lanzouq.com/b0188rlh8h", "1234")
        assertEquals(1, entries.size)
        assertEquals("氢文件_1.9.12.apk", entries[0].name)
        assertEquals(9017753L, entries[0].size)
        assertEquals("https://lz.qaiu.top/v2/redirectUrl/lz/token123", entries[0].directParserUrl)
    }
}
