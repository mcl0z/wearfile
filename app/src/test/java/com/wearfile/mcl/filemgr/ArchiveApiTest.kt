package com.wearfile.mcl.filemgr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.Charset
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ArchiveApiTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun zipBytes(vararg entries: Pair<String, String>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z -> entries.forEach { (n, c) -> z.putNextEntry(ZipEntry(n)); z.write(c.toByteArray()); z.closeEntry() } }
        return bos.toByteArray()
    }

    private fun gbkZip(): ByteArray {
        val gbk = Charset.forName("GBK")
        var b = zipBytes("XXXX/YYYY.txt" to "hi", "ZZZZZZ.txt" to "root")
        fun replace(src: ByteArray, from: ByteArray, to: ByteArray): ByteArray {
            require(from.size == to.size)
            val out = src.copyOf()
            var i = 0
            while (i <= out.size - from.size) {
                if (from.indices.all { out[i + it] == from[it] }) { to.copyInto(out, i); i += from.size } else i++
            }
            return out
        }
        b = replace(b, "XXXX/YYYY.txt".toByteArray(), "说明/你好.txt".toByteArray(gbk))
        b = replace(b, "ZZZZZZ.txt".toByteArray(), "根目录.txt".toByteArray(gbk))
        fun clearFlag(sig: ByteArray, off: Int) {
            var i = 0
            while (i <= b.size - 4 - off - 2) {
                if (b[i] == sig[0] && b[i + 1] == sig[1] && b[i + 2] == sig[2] && b[i + 3] == sig[3]) {
                    b[i + off + 1] = (b[i + off + 1].toInt() and 0xF7).toByte()
                }
                i++
            }
        }
        clearFlag(byteArrayOf(0x50, 0x4B, 0x03, 0x04), 6)
        clearFlag(byteArrayOf(0x50, 0x4B, 0x01, 0x02), 8)
        return b
    }

    @Test fun kindDetection() {
        assertEquals(ArchiveApi.Kind.TAR_GZ, ArchiveApi.kindOf("a.tar.gz"))
        assertEquals(ArchiveApi.Kind.TAR_GZ, ArchiveApi.kindOf("A.TGZ"))
        assertEquals(ArchiveApi.Kind.GZ, ArchiveApi.kindOf("note.txt.gz"))
        assertEquals(ArchiveApi.Kind.ZIP, ArchiveApi.kindOf("x.zip"))
        assertEquals(null, ArchiveApi.kindOf("x.apk"))
        assertEquals(null, ArchiveApi.kindOf(".zip"))
    }

    @Test fun extractsZipWithUtf8Names() {
        val f = File(tmp.root, "a.zip").apply { writeBytes(zipBytes("dir/hello.txt" to "hello", "你好.txt" to "x")) }
        val out = ArchiveApi.extract(f)
        assertEquals("a", out.name)
        assertEquals("hello", File(out, "dir/hello.txt").readText())
        assertTrue(File(out, "你好.txt").isFile)
    }

    @Test fun extractsZipWithGbkNames() {
        val f = File(tmp.root, "g.zip").apply { writeBytes(gbkZip()) }
        val out = ArchiveApi.extract(f)
        assertEquals("hi", File(out, "说明/你好.txt").readText())
        assertEquals("root", File(out, "根目录.txt").readText())
    }

    @Test fun zipSlipEntriesAreDropped() {
        val f = File(tmp.root, "e.zip").apply { writeBytes(zipBytes("../evil.txt" to "pwn", "/abs.txt" to "pwn", "ok/fine.txt" to "fine")) }
        val out = ArchiveApi.extract(f)
        assertFalse(File(tmp.root, "evil.txt").exists())
        assertEquals("fine", File(out, "ok/fine.txt").readText())
        assertEquals("pwn", File(out, "abs.txt").readText())
    }

    @Test fun neverOverwritesExistingFolder() {
        val f = File(tmp.root, "a.zip").apply { writeBytes(zipBytes("x.txt" to "1")) }
        val first = ArchiveApi.extract(f)
        val second = ArchiveApi.extract(f)
        assertEquals("a", first.name)
        assertEquals("a (1)", second.name)
    }

    @Test fun extractsSingleGz() {
        val bos = ByteArrayOutputStream()
        GZIPOutputStream(bos).use { it.write("single".toByteArray()) }
        val f = File(tmp.root, "note.txt.gz").apply { writeBytes(bos.toByteArray()) }
        val out = ArchiveApi.extract(f)
        assertEquals("note.txt", out.name)
        assertEquals("single", out.readText())
    }

    @Test fun zipRoundTrip() {
        val src = File(tmp.root, "src").apply { mkdirs() }
        File(src, "a.txt").writeText("A")
        File(src, "sub").mkdirs(); File(src, "sub/b.txt").writeText("B")
        val z = ArchiveApi.zip(listOf(src), tmp.root)
        assertEquals("src.zip", z.name)
        val out = ArchiveApi.extract(z)
        assertEquals("A", File(out, "src/a.txt").readText())
        assertEquals("B", File(out, "src/sub/b.txt").readText())
    }
}
