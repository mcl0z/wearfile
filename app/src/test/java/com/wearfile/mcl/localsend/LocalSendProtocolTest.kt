package com.wearfile.mcl.localsend

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LocalSendProtocolTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun certificateGeneratesValidSelfSignedX509AndPersistsFingerprint() {
        val store = File(tmp.root, "cert.p12")
        val first = LocalSendIdentity.loadOrCreate(store)
        assertTrue(store.isFile)
        assertEquals(64, first.fingerprint.length)
        assertTrue(first.fingerprint.all { it in '0'..'9' || it in 'A'..'F' })
        first.certificate.verify(first.certificate.publicKey)
        first.certificate.checkValidity()

        val reloaded = LocalSendIdentity.loadOrCreate(store)
        assertEquals(first.fingerprint, reloaded.fingerprint)
    }

    @Test
    fun sanitizeRelativePathBlocksTraversalAndKeepsSubdirs() {
        assertEquals(
            listOf("etc", "passwd"),
            LocalSendProtocol.sanitizeRelativePath("../../etc/passwd")
        )
        assertEquals(
            listOf("photos", "2026", "img.jpg"),
            LocalSendProtocol.sanitizeRelativePath("photos\\2026/./img.jpg")
        )
        assertEquals(
            listOf("file"),
            LocalSendProtocol.sanitizeRelativePath("///../..//")
        )
    }

    @Test
    fun deviceInfoAndFileMetaJsonRoundTrip() {
        val info = LocalSendDeviceInfo(
            alias = "Watch 2",
            version = "2.1",
            deviceModel = "Xiaomi Watch 2",
            deviceType = "mobile",
            fingerprint = "ABCDEF0123456789",
            port = 53317,
            protocol = "https",
            download = false
        )
        val json = info.toJson(announce = true)
        assertEquals(true, json.getBoolean("announce"))
        val parsed = LocalSendDeviceInfo.fromJson(json)
        assertEquals(info, parsed)

        val meta = LocalSendFileMeta(
            id = "f1",
            fileName = "notes/hello.txt",
            size = 11L,
            fileType = "text/plain",
            preview = "hello world"
        )
        assertTrue(meta.isInlineTextOnly)
        val parsedMeta = LocalSendFileMeta.fromJson("f1", JSONObject(meta.toJson().toString()))
        assertNotNull(parsedMeta)
        assertEquals(meta, parsedMeta)
    }
}
