package com.wearfile.mcl.mta

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MtaProtocolTest {

    @Test
    fun ecdhAndAesCtrP2pInfoRoundTrip() {
        val receiver = MtaSessionCrypto.generate()
        val sender = MtaSessionCrypto.generate()

        val s1 = sender.deriveSharedSecret(receiver.publicKeyBase64)
        val s2 = receiver.deriveSharedSecret(sender.publicKeyBase64)
        assertEquals(32, s1.size)
        assertArrayEquals(s1, s2)
        assertEquals(16, MtaSessionCrypto.FIXED_IV.size)

        val plain = MtaP2pInfo(
            id = "ab12",
            ssid = "DIRECT-xy12-WearFile",
            psk = "secret-pass-888",
            mac = "AA:BB:CC:DD:EE:FF",
            port = 8443
        )
        val encrypted = sender.encryptP2pInfo(plain, receiver.publicKeyBase64)
        assertNotEquals(plain.ssid, encrypted.ssid)
        assertNotEquals(plain.psk, encrypted.psk)
        assertEquals(sender.publicKeyBase64, encrypted.key)

        val jsonStr = encrypted.toJson().toString()
        val parsed = MtaP2pInfo.fromJson(jsonStr)
        assertNotNull(parsed)

        val decrypted = receiver.decryptP2pInfo(parsed!!)
        assertEquals(plain.ssid, decrypted.ssid)
        assertEquals(plain.psk, decrypted.psk)
        assertEquals(plain.mac, decrypted.mac)
        assertEquals(plain.port, decrypted.port)
        assertNull(decrypted.key)
    }

    @Test
    fun bleAdvertisementAndScanResponseBytesMatchAllianceSpec() {
        assertEquals("00003331-0000-1000-8000-008123456789", MtaProtocol.ADV_SERVICE_UUID.toString())
        assertEquals("00009955-0000-1000-8000-00805f9b34fb", MtaProtocol.MAIN_SERVICE_UUID.toString())
        assertEquals("00009954-0000-1000-8000-00805f9b34fb", MtaProtocol.CHAR_STATUS_UUID.toString())
        assertEquals("00009953-0000-1000-8000-00805f9b34fb", MtaProtocol.CHAR_P2P_UUID.toString())

        val capUuid = MtaProtocol.buildCapabilityUuid(supports5Ghz = true, brandId = 30)
        val parsedCap = MtaProtocol.parseCapabilityUuid(capUuid)
        assertEquals(true to 30, parsedCap)
        assertEquals("Xiaomi", MtaProtocol.brandName(30))
        assertEquals("OPPO", MtaProtocol.brandName(12))
        assertEquals("realme", MtaProtocol.brandName(11))
        assertEquals("vivo", MtaProtocol.brandName(22))
        assertEquals("Honor", MtaProtocol.brandName(142))

        val randId = byteArrayOf(0x1A, 0x2B)
        val ident = MtaProtocol.buildIdentityPayload(randId)
        assertEquals(6, ident.size)
        assertEquals("1a2b", MtaProtocol.senderIdHex(ident))

        val scanShort = MtaProtocol.buildNameScanResponse(randId, "Watch 2")
        assertEquals(27, scanShort.size)
        assertEquals("1a2b" to "Watch 2", MtaProtocol.parseNameScanResponse(scanShort))

        val scanLong = MtaProtocol.buildNameScanResponse(randId, "我的超级长小米手表名字测试")
        assertEquals(27, scanLong.size)
        assertEquals('\t'.code.toByte(), scanLong[25])
        val parsedLong = MtaProtocol.parseNameScanResponse(scanLong)
        assertNotNull(parsedLong)
        assertEquals("1a2b", parsedLong!!.first)
        assertTrue(parsedLong.second.endsWith("…"))
        assertTrue(!parsedLong.second.contains('\uFFFD'))
    }

    @Test
    fun wsMessageParseAndEncodeRoundTrip() {
        val ver = MtaWsMessage.versionNegotiation(0)
        val encoded = ver.encode()
        assertTrue(encoded.startsWith("action:0:versionNegotiation?"))
        val parsed = MtaWsMessage.parse(encoded)
        assertNotNull(parsed)
        assertEquals("action", parsed!!.type)
        assertEquals(0, parsed.id)
        assertEquals("versionNegotiation", parsed.name)
        assertEquals(1, parsed.payload?.optInt("version"))

        val ack = MtaWsMessage.ack(1, "sendRequest")
        assertEquals("ack:1:sendRequest", ack.encode())
        val parsedAck = MtaWsMessage.parse("ack:1:sendRequest")
        assertNotNull(parsedAck)
        assertNull(parsedAck!!.payload)
    }
}
