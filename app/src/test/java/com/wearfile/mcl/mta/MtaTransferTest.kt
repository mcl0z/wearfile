package com.wearfile.mcl.mta

import com.wearfile.mcl.localsend.LocalSendClient
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetAddress
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory

class MtaTransferTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun endToEndWssAndStreamingZipTransfer() {
        val srcDir = tmp.newFolder("mta_src")
        val nested = File(srcDir, "trip").apply { mkdirs() }
        val f1 = File(srcDir, "note.txt").apply { writeText("Hello Mutual Transfer!") }
        val f2 = File(nested, "photo.bin").apply { writeBytes(ByteArray(96 * 1024) { (it * 7 % 256).toByte() }) }
        val saveDir = tmp.newFolder("mta_recv")

        val items = LocalSendClient.collectOutgoingItems(listOf(f1, nested))
        val server = MtaTransferServer(
            taskId = "123456789",
            senderId = "a1b2",
            senderName = "WatchSender",
            peerName = "PhoneReceiver",
            items = items
        )
        val port = server.start()
        val exec = Executors.newSingleThreadExecutor()
        try {
            val serverFuture = exec.submit<MtaTransferServer.Result> { server.awaitCompletion(30) }
            val recvRes = MtaTransferClient.receive(
                host = "127.0.0.1",
                port = port,
                saveRootDir = saveDir,
                onApproval = { prompt ->
                    assertEquals("WatchSender", prompt.senderName)
                    assertEquals(2, prompt.fileCount)
                    true
                }
            )
            assertTrue("Expected Success, got $recvRes", recvRes is MtaTransferClient.ReceiveResult.Success)
            val serverRes = serverFuture.get(15, TimeUnit.SECONDS)
            assertEquals(MtaTransferServer.Result.Success, serverRes)

            assertEquals("Hello Mutual Transfer!", File(saveDir, "note.txt").readText())
            assertArrayEquals(f2.readBytes(), File(saveDir, "trip/photo.bin").readBytes())
            assertTrue(saveDir.listFiles().orEmpty().none { it.name.endsWith(".wf-part") })
        } finally {
            server.stop()
            exec.shutdownNow()
        }
    }

    @Test
    fun receiverRejectsAndServerGetsRejectedStatus() {
        val srcFile = File(tmp.newFolder("mta_rej_src"), "secret.txt").apply { writeText("nope") }
        val saveDir = tmp.newFolder("mta_rej_dst")
        val server = MtaTransferServer(
            taskId = "987654",
            senderId = "c3d4",
            senderName = "Watch",
            peerName = "Phone",
            items = LocalSendClient.collectOutgoingItems(listOf(srcFile))
        )
        val port = server.start()
        val exec = Executors.newSingleThreadExecutor()
        try {
            val serverFuture = exec.submit<MtaTransferServer.Result> { server.awaitCompletion(20) }
            val recvRes = MtaTransferClient.receive(
                host = "127.0.0.1",
                port = port,
                saveRootDir = saveDir,
                onApproval = { false }
            )
            assertEquals(MtaTransferClient.ReceiveResult.Rejected, recvRes)
            assertEquals(MtaTransferServer.Result.Rejected, serverFuture.get(10, TimeUnit.SECONDS))
            assertTrue(saveDir.listFiles().isNullOrEmpty())
        } finally {
            server.stop()
            exec.shutdownNow()
        }
    }

    @Test
    fun textTransferFastPathWorksEndToEnd() {
        val saveDir = tmp.newFolder("mta_text_dst")
        val server = MtaTransferServer(
            taskId = "555666",
            senderId = "e5f6",
            senderName = "Watch",
            peerName = "Phone",
            items = emptyList(),
            textMessage = "WearFile MTA 文本测试"
        )
        val port = server.start()
        val exec = Executors.newSingleThreadExecutor()
        try {
            val serverFuture = exec.submit<MtaTransferServer.Result> { server.awaitCompletion(20) }
            val recvRes = MtaTransferClient.receive(
                host = "127.0.0.1",
                port = port,
                saveRootDir = saveDir,
                onApproval = { prompt ->
                    assertEquals("WearFile MTA 文本测试", prompt.textPreview)
                    true
                }
            )
            assertTrue(recvRes is MtaTransferClient.ReceiveResult.Success)
            assertEquals("WearFile MTA 文本测试", (recvRes as MtaTransferClient.ReceiveResult.Success).text)
            assertEquals(MtaTransferServer.Result.Success, serverFuture.get(10, TimeUnit.SECONDS))
        } finally {
            server.stop()
            exec.shutdownNow()
        }
    }

    @Test
    fun epermBindSocketFallsBackAndCompletesTransfer() {
        val srcFile = File(tmp.newFolder("mta_eperm_src"), "ok.txt").apply { writeText("OPPO_EPERM_OK") }
        val saveDir = tmp.newFolder("mta_eperm_dst")
        val server = MtaTransferServer(
            taskId = "777888",
            senderId = "1234",
            senderName = "MeizuPhone",
            peerName = "OWW221",
            items = LocalSendClient.collectOutgoingItems(listOf(srcFile))
        )
        val port = server.start()
        val exec = Executors.newSingleThreadExecutor()
        try {
            val serverFuture = exec.submit<MtaTransferServer.Result> { server.awaitCompletion(20) }
            val resilientFactory = MtaWifiP2p.ResilientNetworkSocketFactory(
                binder = { throw SocketException("Binding socket to network 105 failed: EPERM (Operation not permitted)") },
                localAddress = InetAddress.getByName("127.0.0.1")
            )
            val recvRes = MtaTransferClient.receive(
                host = "127.0.0.1",
                port = port,
                saveRootDir = saveDir,
                socketFactory = resilientFactory,
                onApproval = { true }
            )
            assertTrue("Expected Success via fallback, got $recvRes", recvRes is MtaTransferClient.ReceiveResult.Success)
            assertEquals("OPPO_EPERM_OK", File(saveDir, "ok.txt").readText())
            assertEquals(MtaTransferServer.Result.Success, serverFuture.get(10, TimeUnit.SECONDS))
        } finally {
            server.stop()
            exec.shutdownNow()
        }
    }

    @Test
    fun clientRetriesWithoutSocketFactoryOnRawEperm() {
        val srcFile = File(tmp.newFolder("mta_retry_src"), "retry.txt").apply { writeText("RETRY_OK") }
        val saveDir = tmp.newFolder("mta_retry_dst")
        val server = MtaTransferServer(
            taskId = "888999",
            senderId = "5678",
            senderName = "MeizuPhone",
            peerName = "OWW221",
            items = LocalSendClient.collectOutgoingItems(listOf(srcFile))
        )
        val port = server.start()
        val exec = Executors.newSingleThreadExecutor()
        try {
            val serverFuture = exec.submit<MtaTransferServer.Result> { server.awaitCompletion(20) }
            val brokenFactory = object : SocketFactory() {
                private fun fail(): Nothing =
                    throw SocketException("Binding socket to network 105 failed: EPERM (Operation not permitted)")
                override fun createSocket(): Socket = fail()
                override fun createSocket(host: String, port: Int): Socket = fail()
                override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket = fail()
                override fun createSocket(host: InetAddress, port: Int): Socket = fail()
                override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket = fail()
            }
            val recvRes = MtaTransferClient.receive(
                host = "127.0.0.1",
                port = port,
                saveRootDir = saveDir,
                socketFactory = brokenFactory,
                onApproval = { true }
            )
            assertTrue("Expected Success via retry, got $recvRes", recvRes is MtaTransferClient.ReceiveResult.Success)
            assertEquals("RETRY_OK", File(saveDir, "retry.txt").readText())
            assertEquals(MtaTransferServer.Result.Success, serverFuture.get(10, TimeUnit.SECONDS))
        } finally {
            server.stop()
            exec.shutdownNow()
        }
    }

    @Test
    fun clientRetriesWithoutSocketFactoryOnTimeout() {
        val srcFile = File(tmp.newFolder("mta_to_src"), "to.txt").apply { writeText("TIMEOUT_RETRY_OK") }
        val saveDir = tmp.newFolder("mta_to_dst")
        val server = MtaTransferServer(
            taskId = "888777",
            senderId = "9012",
            senderName = "Phone",
            peerName = "Watch",
            items = LocalSendClient.collectOutgoingItems(listOf(srcFile))
        )
        val port = server.start()
        val exec = Executors.newSingleThreadExecutor()
        try {
            val serverFuture = exec.submit<MtaTransferServer.Result> { server.awaitCompletion(20) }
            val timeoutFactory = object : SocketFactory() {
                private fun fail(): Nothing = throw java.net.SocketTimeoutException("connect timed out")
                override fun createSocket(): Socket = fail()
                override fun createSocket(host: String, port: Int): Socket = fail()
                override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket = fail()
                override fun createSocket(host: InetAddress, port: Int): Socket = fail()
                override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket = fail()
            }
            val recvRes = MtaTransferClient.receive(
                host = "127.0.0.1",
                port = port,
                saveRootDir = saveDir,
                socketFactory = timeoutFactory,
                onApproval = { true }
            )
            assertTrue("Expected Success via timeout retry, got $recvRes", recvRes is MtaTransferClient.ReceiveResult.Success)
            assertEquals("TIMEOUT_RETRY_OK", File(saveDir, "to.txt").readText())
            assertEquals(MtaTransferServer.Result.Success, serverFuture.get(10, TimeUnit.SECONDS))
        } finally {
            server.stop()
            exec.shutdownNow()
        }
    }

    @Test
    fun probeLocalBindSocketDetectsEpermWithoutNetworkTraffic() {
        var attempts = 0
        val epermProbe = MtaWifiP2p.probeLocalBindSocket(
            binder = {
                attempts++
                throw SocketException("Binding socket to network 105 failed: EPERM (Operation not permitted)")
            },
            retryDelayMs = 0L
        )
        assertEquals(2, attempts)
        assertEquals(MtaWifiP2p.BindMode.PROCESS_ONLY, epermProbe.mode)
        assertTrue(epermProbe.bindSocketError?.contains("EPERM") == true)

        val okProbe = MtaWifiP2p.probeLocalBindSocket(binder = {  }, retryDelayMs = 0L)
        assertEquals(MtaWifiP2p.BindMode.NET_BIND, okProbe.mode)
        assertEquals(null, okProbe.bindSocketError)
    }

    @Test
    fun diagnosticsProducesActionableChineseMessages() {
        val vpnMsg = MtaDiagnostics.friendlyTransferError(
            rawMessage = "failed to connect to /192.168.49.1 (port 42437) after 11991ms",
            vpnActive = true,
            diagnosticTag = "bp=1 bs=EPERM vpn=1 lost=0"
        )
        assertTrue(vpnMsg.contains("VPN"))
        assertTrue(vpnMsg.contains("[bp=1 bs=EPERM vpn=1 lost=0]"))

        val lostMsg = MtaDiagnostics.friendlyTransferError(
            rawMessage = "failed to connect to /192.168.49.1",
            networkLost = true
        )
        assertTrue(lostMsg.contains("自动断开"))

        val timeoutMsg = MtaDiagnostics.friendlyTransferError(
            rawMessage = "failed to connect to /192.168.49.1 (port 42437) from /192.168.49.164 after 11991ms",
            diagnosticTag = "bp=1 bs=EPERM vpn=0 lost=0"
        )
        assertTrue(timeoutMsg.contains("LocalSend"))
        assertTrue(timeoutMsg.contains("[bp=1 bs=EPERM vpn=0 lost=0]"))
    }

    @Test
    fun scanParserMergesSplitAdvAndScanResponseFrames() {
        val parser = MtaScanParser()
        val mac = "AA:BB:CC:DD:EE:01"
        val randomId = byteArrayOf(0x12, 0x34)
        val capUuid = MtaProtocol.buildCapabilityUuid(supports5Ghz = true, brandId = 30)

        val first = parser.parse(
            MtaScanParser.RawScanFrame(
                bleAddress = mac,
                rssi = -52,
                recordDeviceName = null,
                serviceUuids = listOf(MtaProtocol.ADV_SERVICE_UUID),
                serviceData = mapOf(capUuid to MtaProtocol.buildIdentityPayload(randomId))
            ),
            selfSenderId = "9999"
        )
        assertTrue(first != null)
        assertEquals("Xiaomi", first!!.brand)
        assertEquals("1234", first.senderId)

        val second = parser.parse(
            MtaScanParser.RawScanFrame(
                bleAddress = mac,
                rssi = -48,
                recordDeviceName = null,
                serviceUuids = emptyList(),
                serviceData = mapOf(MtaProtocol.SCAN_RESP_UUID to MtaProtocol.buildNameScanResponse(randomId, "Xiaomi 14"))
            ),
            selfSenderId = "9999"
        )
        assertTrue(second != null)
        assertEquals("Xiaomi 14", second!!.name)
        assertEquals("Xiaomi", second.brand)
        assertEquals("1234", second.senderId)
        assertTrue(second.supports5Ghz)
    }

    @Test
    fun scanParserExtractsXiaomiManufNameAndIgnoresUnrelatedBleDevices() {
        val parser = MtaScanParser()

        val noise = parser.parse(
            MtaScanParser.RawScanFrame(
                bleAddress = "11:22:33:44:55:66",
                rssi = -60,
                recordDeviceName = "Mi Band 9",
                serviceUuids = emptyList(),
                serviceData = emptyMap(),
                manufacturerData = mapOf(MtaScanParser.MANUF_ID_XIAOMI to "Mi Band 9".toByteArray())
            ),
            selfSenderId = "9999"
        )
        assertEquals(null, noise)

        val phone = parser.parse(
            MtaScanParser.RawScanFrame(
                bleAddress = "AA:BB:CC:DD:EE:02",
                rssi = -45,
                recordDeviceName = null,
                serviceUuids = listOf(MtaProtocol.SCAN_SERVICE_UUID),
                serviceData = emptyMap(),
                manufacturerData = mapOf(
                    MtaScanParser.MANUF_ID_XIAOMI to (byteArrayOf(0x01, 0x02) + "Redmi K70".toByteArray())
                )
            ),
            selfSenderId = "9999"
        )
        assertTrue(phone != null)
        assertEquals("Redmi K70", phone!!.name)
        assertEquals("Xiaomi", phone.brand)
    }
}
