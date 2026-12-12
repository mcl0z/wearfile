package com.wearfile.mcl

import com.wearfile.mcl.filemgr.FileApi
import com.wearfile.mcl.localsend.LocalSendHttpCodec
import com.wearfile.mcl.reader.TextEncodingHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files

class BugfixRegressionTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `bounded body throws IOException on premature EOF instead of silent truncation`() {
        val raw = ("POST /upload HTTP/1.1\r\n" +
            "Host: localhost\r\n" +
            "Content-Length: 100\r\n" +
            "\r\n" +
            "short-body").toByteArray(Charsets.UTF_8)
        val req = LocalSendHttpCodec.readRequest(ByteArrayInputStream(raw))
        val buf = ByteArray(1024)
        try {
            while (req.body.read(buf) >= 0) {
            }
            fail("Expected IOException when peer truncates Content-Length body")
        } catch (expected: IOException) {
            assertTrue(expected.message.orEmpty().contains("Unexpected EOF"))
        }
    }

    @Test
    fun `chunked body rejects negative chunk length with 400`() {
        val raw = ("POST /upload HTTP/1.1\r\n" +
            "Host: localhost\r\n" +
            "Transfer-Encoding: chunked\r\n" +
            "\r\n" +
            "-4\r\nabcd\r\n0\r\n\r\n").toByteArray(Charsets.UTF_8)
        val req = LocalSendHttpCodec.readRequest(ByteArrayInputStream(raw))
        try {
            req.body.read(ByteArray(16))
            fail("Expected HttpError(400) for negative chunk size")
        } catch (expected: LocalSendHttpCodec.HttpError) {
            assertEquals(400, expected.status)
        }
    }

    @Test
    fun `copyRecursively skips symlink loop without stack overflow`() {
        val src = tmp.newFolder("src_dir")
        File(src, "hello.txt").writeText("world")
        val loop = File(src, "loop_back").toPath()
        val created = runCatching { Files.createSymbolicLink(loop, src.toPath()) }.isSuccess
        if (!created) return

        val dest = tmp.newFolder("dest_dir")
        val copied = FileApi.copyRecursively(src, dest)
        assertTrue(File(copied, "hello.txt").isFile)
        assertEquals("world", File(copied, "hello.txt").readText())
        assertTrue(!File(copied, "loop_back").exists())
    }

    @Test
    fun `dirSize stops promptly when isActive returns false`() {
        val dir = tmp.newFolder("size_dir")
        repeat(5) { i -> File(dir, "f$i.bin").writeBytes(ByteArray(100)) }
        var checks = 0
        val partial = FileApi.dirSize(dir) { ++checks <= 2 }
        assertTrue("Expected cancelled dirSize to stop early, got $partial", partial < 500L)
    }

    @Test
    fun `streaming txt parser splits large headerless file to prevent OOM`() {
        val txt = tmp.newFile("headerless.txt")
        val line = "这是一段没有标准章节标题的长文本内容，用于测试流式自动分章保护。".repeat(20)
        txt.bufferedWriter(Charsets.UTF_8).use { w ->
            repeat(120) {
                w.write(line)
                w.newLine()
                if (it % 15 == 0) w.newLine()
            }
        }
        val chapters = mutableListOf<Pair<String, Int>>()
        val count = TextEncodingHelper.parseTxtChaptersStreaming(txt, "无标题长文") { _, title, content ->
            chapters.add(title to content.length)
        }
        assertTrue("Expected multiple auto-split chapters, got $count", count >= 3)
        assertTrue("No single chapter should exceed safe ceiling", chapters.all { it.second <= 26_000 })
    }
}
