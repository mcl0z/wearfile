package com.wearfile.mcl.localsend

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class LocalSendTransferTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun httpsRegisterAndMultiFileSubdirTransferNoOverwrite() {
        val receiverId = LocalSendIdentity.generate()
        val senderId = LocalSendIdentity.generate()
        val saveDir = tmp.newFolder("recv_https")
        val srcDir = tmp.newFolder("src_https")
        val sub = File(srcDir, "album").apply { mkdirs() }
        val f1 = File(srcDir, "hello.txt").apply { writeText("Hello LocalSend!") }
        val f2 = File(sub, "bin.dat").apply { writeBytes(ByteArray(128 * 1024) { (it % 251).toByte() }) }

        val serverInfoRef = AtomicReference<LocalSendDeviceInfo>()
        val server = LocalSendServer(
            saveRootDir = saveDir,
            port = 0,
            sslContext = receiverId.serverSslContext(),
            selfInfoProvider = { serverInfoRef.get() },
            pinProvider = { "" },
            quickSaveProvider = { true },
            onRequestApproval = { _, cb -> cb(true) }
        )
        server.start()
        try {
            val serverInfo = LocalSendDeviceInfo(
                alias = "WatchReceiver",
                fingerprint = receiverId.fingerprint,
                port = server.boundPort,
                protocol = "https"
            )
            serverInfoRef.set(serverInfo)
            val senderInfo = LocalSendDeviceInfo(
                alias = "PhoneSender",
                fingerprint = senderId.fingerprint,
                port = 53317,
                protocol = "https"
            )

            val discovered = LocalSendClient.probe("127.0.0.1", server.boundPort, senderInfo)
            assertNotNull(discovered)
            assertEquals("WatchReceiver", discovered!!.info.alias)
            assertEquals(receiverId.fingerprint, discovered.info.fingerprint)

            val items = LocalSendClient.collectOutgoingItems(listOf(f1, sub))
            assertEquals(2, items.size)
            val res1 = LocalSendClient.sendFiles(discovered, senderInfo, items)
            assertEquals(LocalSendClient.SendResult.Success, res1)

            assertEquals("Hello LocalSend!", File(saveDir, "hello.txt").readText())
            assertArrayEquals(f2.readBytes(), File(saveDir, "album/bin.dat").readBytes())

            val res2 = LocalSendClient.sendFiles(
                discovered,
                senderInfo,
                LocalSendClient.collectOutgoingItems(listOf(f1))
            )
            assertEquals(LocalSendClient.SendResult.Success, res2)
            assertTrue(File(saveDir, "hello (1).txt").isFile)
            assertTrue(saveDir.listFiles().orEmpty().none { it.name.endsWith(".wf-part") })
        } finally {
            server.stop()
        }
    }

    @Test
    fun pinProtectionApprovalRejectionAndTextMessage() {
        val saveDir = tmp.newFolder("recv_http")
        val srcFile = File(tmp.newFolder("src_http"), "doc.txt").apply { writeText("pin test") }
        val allowAccept = AtomicBoolean(false)
        val receivedText = AtomicReference<Pair<String, String>?>()
        val serverInfoRef = AtomicReference<LocalSendDeviceInfo>()

        val server = LocalSendServer(
            saveRootDir = saveDir,
            port = 0,
            sslContext = null,
            selfInfoProvider = { serverInfoRef.get() },
            pinProvider = { "2468" },
            quickSaveProvider = { false },
            onRequestApproval = { _, cb -> cb(allowAccept.get()) },
            onTextReceived = { sender, text -> receivedText.set(sender to text) }
        )
        server.start()
        try {
            val serverInfo = LocalSendDeviceInfo(
                alias = "WatchPin",
                fingerprint = "server-fp-1",
                port = server.boundPort,
                protocol = "http"
            )
            serverInfoRef.set(serverInfo)
            val peer = LocalSendPeer("127.0.0.1", serverInfo)
            val senderInfo = LocalSendDeviceInfo(
                alias = "Tester",
                fingerprint = "sender-fp-1",
                port = 53317,
                protocol = "http"
            )
            val items = LocalSendClient.collectOutgoingItems(listOf(srcFile))

            assertEquals(
                LocalSendClient.SendResult.PinRequired,
                LocalSendClient.sendFiles(peer, senderInfo, items, pin = null)
            )

            allowAccept.set(false)
            assertEquals(
                LocalSendClient.SendResult.Rejected,
                LocalSendClient.sendFiles(peer, senderInfo, items, pin = "2468")
            )

            allowAccept.set(true)
            assertEquals(
                LocalSendClient.SendResult.Success,
                LocalSendClient.sendText(peer, senderInfo, "https://example.com", pin = "2468")
            )
            assertEquals("Tester" to "https://example.com", receivedText.get())

            assertEquals(
                LocalSendClient.SendResult.Success,
                LocalSendClient.sendFiles(peer, senderInfo, items, pin = "2468")
            )
            assertEquals("pin test", File(saveDir, "doc.txt").readText())
        } finally {
            server.stop()
        }
    }

    @Test
    fun chunkedUploadAndSha256MismatchCleanup() {
        val saveDir = tmp.newFolder("recv_chunked")
        val serverInfoRef = AtomicReference<LocalSendDeviceInfo>()
        val server = LocalSendServer(
            saveRootDir = saveDir,
            port = 0,
            sslContext = null,
            selfInfoProvider = { serverInfoRef.get() },
            pinProvider = { "" },
            quickSaveProvider = { true },
            onRequestApproval = { _, cb -> cb(true) }
        )
        server.start()
        try {
            val serverInfo = LocalSendDeviceInfo(
                alias = "WatchChunk",
                fingerprint = "srv-chunk",
                port = server.boundPort,
                protocol = "http"
            )
            serverInfoRef.set(serverInfo)

            val prepBody = JSONObject()
                .put("info", LocalSendDeviceInfo(alias = "Raw", fingerprint = "raw-fp", protocol = "http").toJson())
                .put(
                    "files",
                    JSONObject()
                        .put("ok1", LocalSendFileMeta("ok1", "chunked.txt", 11, "text/plain").toJson())
                        .put("bad1", LocalSendFileMeta("bad1", "bad.txt", 4, "text/plain", sha256 = "0".repeat(64)).toJson())
                ).toString()

            val (prepStatus, prepResp) = rawHttp(
                server.boundPort,
                "POST /api/localsend/v2/prepare-upload HTTP/1.1\r\n" +
                    "Host: 127.0.0.1\r\n" +
                    "Content-Type: application/json\r\n" +
                    "Content-Length: ${prepBody.toByteArray().size}\r\n\r\n" +
                    prepBody
            )
            assertEquals(200, prepStatus)
            val prepJson = JSONObject(prepResp)
            val sessionId = prepJson.getString("sessionId")
            val tokOk = prepJson.getJSONObject("files").getString("ok1")
            val tokBad = prepJson.getJSONObject("files").getString("bad1")

            val chunkedPayload = "6\r\nHello \r\n5\r\nChunk\r\n0\r\n\r\n"
            val (upStatus, _) = rawHttp(
                server.boundPort,
                "POST /api/localsend/v2/upload?sessionId=$sessionId&fileId=ok1&token=$tokOk HTTP/1.1\r\n" +
                    "Host: 127.0.0.1\r\n" +
                    "Transfer-Encoding: chunked\r\n\r\n" +
                    chunkedPayload
            )
            assertEquals(200, upStatus)
            assertEquals("Hello Chunk", File(saveDir, "chunked.txt").readText())

            val (badStatus, _) = rawHttp(
                server.boundPort,
                "POST /api/localsend/v2/upload?sessionId=$sessionId&fileId=bad1&token=$tokBad HTTP/1.1\r\n" +
                    "Host: 127.0.0.1\r\n" +
                    "Content-Length: 4\r\n\r\n" +
                    "test"
            )
            assertEquals(422, badStatus)
            assertTrue(saveDir.listFiles().orEmpty().none { it.name == "bad.txt" || it.name.endsWith(".wf-part") })
        } finally {
            server.stop()
        }
    }

    private fun rawHttp(port: Int, rawRequest: String): Pair<Int, String> {
        Socket("127.0.0.1", port).use { sock ->
            sock.soTimeout = 10_000
            sock.getOutputStream().write(rawRequest.toByteArray(Charsets.UTF_8))
            sock.getOutputStream().flush()
            val reader = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8))
            val statusLine = reader.readLine().orEmpty()
            val code = statusLine.split(' ').getOrNull(1)?.toIntOrNull() ?: -1
            var line: String?
            while (true) {
                line = reader.readLine()
                if (line.isNullOrEmpty()) break
            }
            val body = reader.readText()
            return code to body
        }
    }
}
