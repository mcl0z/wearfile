package com.wearfile.mcl.mta

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

object MtaProtocol {
    val ADV_SERVICE_UUID: UUID = UUID.fromString("00003331-0000-1000-8000-008123456789")

    val SCAN_SERVICE_UUID: UUID = UUID.fromString("00003331-0000-1000-8000-00805f9b34fb")

    val MAIN_SERVICE_UUID: UUID = UUID.fromString("00009955-0000-1000-8000-00805f9b34fb")

    val CHAR_STATUS_UUID: UUID = UUID.fromString("00009954-0000-1000-8000-00805f9b34fb")

    val CHAR_P2P_UUID: UUID = UUID.fromString("00009953-0000-1000-8000-00805f9b34fb")

    val SCAN_RESP_UUID: UUID = UUID.fromString("0000ffff-0000-1000-8000-00805f9b34fb")

    const val BRAND_GENERIC: Int = 0xFF
    const val DEFAULT_MAC_PLACEHOLDER = "02:00:00:00:00:00"

    fun buildCapabilityUuid(supports5Ghz: Boolean, brandId: Int = BRAND_GENERIC): UUID {
        val flag = if (supports5Ghz) 0x01 else 0x00
        val short16 = ((flag and 0xFF) shl 8) or (brandId and 0xFF)
        return UUID.fromString(String.format(Locale.US, "%08x-0000-1000-8000-00805f9b34fb", short16))
    }

    fun buildIdentityPayload(randomId: ByteArray): ByteArray {
        val out = ByteArray(6)
        if (randomId.isNotEmpty()) out[0] = randomId[0]
        if (randomId.size >= 2) out[1] = randomId[1]
        return out
    }

    fun buildNameScanResponse(randomId: ByteArray, deviceName: String): ByteArray {
        val out = ByteArray(27)
        if (randomId.isNotEmpty()) out[8] = randomId[0]
        if (randomId.size >= 2) out[9] = randomId[1]
        val raw = deviceName.toByteArray(Charsets.UTF_8)
        val copyLen = minOf(raw.size, 16)
        System.arraycopy(raw, 0, out, 10, copyLen)
        if (raw.size > 16) {
            var end = 15
            while (end > 0 && (out[10 + end].toInt() and 0xC0) == 0x80) end--
            for (i in end until 15) out[10 + i] = 0
            out[25] = '\t'.code.toByte()
        }
        out[26] = 1
        return out
    }

    fun parseNameScanResponse(data: ByteArray): Pair<String, String>? {
        if (data.size < 26) return null
        val senderId = String.format(Locale.US, "%02x%02x", data[8], data[9])
        val nameSlice = data.copyOfRange(10, 26)
        var end = nameSlice.size
        var truncated = false
        for (i in nameSlice.indices) {
            val b = nameSlice[i]
            if (b == 0.toByte()) {
                end = i
                break
            }
            if (b == '\t'.code.toByte()) {
                end = i
                truncated = true
                break
            }
        }
        val rawName = String(nameSlice, 0, end, Charsets.UTF_8).trim()
        val display = if (truncated && rawName.isNotEmpty()) "$rawName…" else rawName
        return senderId to display
    }

    fun isAllianceServiceUuid(uuid: UUID): Boolean {
        if (uuid == ADV_SERVICE_UUID || uuid == SCAN_SERVICE_UUID) return true
        val hi = (uuid.mostSignificantBits ushr 32) and 0xFFFF_FFFFL
        return hi in 0x00003331L..0x00003334L
    }

    fun parseCapabilityUuid(uuid: UUID): Pair<Boolean, Int>? {
        if (uuid == SCAN_RESP_UUID || isAllianceServiceUuid(uuid)) return null
        if (uuid.leastSignificantBits != -0x7fffff7fa064cb05L) return null
        val short16 = ((uuid.mostSignificantBits ushr 32) and 0xFFFFL).toInt()
        val hiByte = (short16 ushr 8) and 0xFF
        val loByte = short16 and 0xFF
        if (hiByte != 0x00 && hiByte != 0x01) return null
        return (hiByte == 0x01) to loByte
    }

    fun brandName(brandId: Int): String = when (brandId and 0xFF) {
        11 -> "realme"
        in 10..19 -> "OPPO"
        in 20..29 -> "vivo"
        32 -> "Black Shark"
        in 30..39 -> "Xiaomi"
        in 41..45 -> "OnePlus"
        in 50..59 -> "Meizu"
        in 60..69 -> "Nubia"
        in 70..75 -> "Samsung"
        in 80..89 -> "ZTE"
        in 90..95 -> "Smartisan"
        in 100..109 -> "Lenovo"
        in 110..119 -> "Motorola"
        in 120..129 -> "NIO"
        in 140..149 -> "Honor"
        160 -> "ROG"
        in 161..169 -> "ASUS"
        in 170..179 -> "Hisense"
        else -> "MTA"
    }

    fun senderIdHex(randomId: ByteArray): String =
        if (randomId.size >= 2) String.format(Locale.US, "%02x%02x", randomId[0], randomId[1]) else "0000"
}

data class MtaDeviceInfo(
    val state: Int = 0,
    val key: String? = null,
    val mac: String = MtaProtocol.DEFAULT_MAC_PLACEHOLDER,
    val catShare: Int? = 1
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("state", state)
        if (!key.isNullOrBlank()) put("key", key)
        put("mac", mac)
        if (catShare != null) put("catShare", catShare)
    }

    companion object {
        fun fromJson(raw: String): MtaDeviceInfo? = runCatching {
            val o = JSONObject(raw)
            MtaDeviceInfo(
                state = o.optInt("state", 0),
                key = if (o.isNull("key")) null else o.optString("key").takeIf { it.isNotBlank() },
                mac = o.optString("mac", MtaProtocol.DEFAULT_MAC_PLACEHOLDER),
                catShare = if (o.has("catShare") && !o.isNull("catShare")) o.optInt("catShare") else null
            )
        }.getOrNull()
    }
}

data class MtaP2pInfo(
    val id: String,
    val ssid: String,
    val psk: String,
    val mac: String,
    val port: Int,
    val key: String? = null,
    val catShare: Int? = 1
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("ssid", ssid)
        put("psk", psk)
        put("mac", mac)
        put("port", port)
        if (!key.isNullOrBlank()) put("key", key)
        if (catShare != null) put("catShare", catShare)
    }

    companion object {
        fun fromJson(raw: String): MtaP2pInfo? = runCatching {
            val o = JSONObject(raw)
            val ssid = o.optString("ssid").trim()
            val psk = o.optString("psk").trim()
            val port = o.optInt("port", -1)
            if (ssid.isEmpty() || port !in 1..65535) return null
            MtaP2pInfo(
                id = o.optString("id"),
                ssid = ssid,
                psk = psk,
                mac = o.optString("mac"),
                port = port,
                key = if (o.isNull("key")) null else o.optString("key").takeIf { it.isNotBlank() },
                catShare = if (o.has("catShare") && !o.isNull("catShare")) o.optInt("catShare") else null
            )
        }.getOrNull()
    }
}

data class MtaSendRequest(
    val taskId: String,
    val senderId: String,
    val senderName: String,
    val fileName: String,
    val mimeType: String,
    val fileCount: Int,
    val totalSize: Long,
    val catShareText: String? = null
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("taskId", taskId)
        put("id", taskId)
        put("senderId", senderId)
        put("senderName", senderName)
        put("fileName", fileName)
        put("mimeType", mimeType)
        put("fileCount", fileCount)
        put("totalSize", totalSize)
        if (catShareText != null) put("catShareText", catShareText)
    }

    companion object {
        fun fromJson(o: JSONObject): MtaSendRequest {
            val taskId = o.optString("taskId").ifBlank { o.optString("id") }.ifBlank { "task" }
            val senderId = o.optString("senderId").ifBlank { "unknown" }
            val senderName = o.optString("senderName").ifBlank { "MTA Device" }
            val fileName = o.optString("fileName").ifBlank { "file" }
            val mimeType = o.optString("mimeType").ifBlank { "application/octet-stream" }
            val fileCount = o.optInt("fileCount", 1).coerceAtLeast(1)
            val totalSize = o.optLong("totalSize", 0L).coerceAtLeast(0L)
            val text = if (o.has("catShareText") && !o.isNull("catShareText")) o.optString("catShareText") else null
            return MtaSendRequest(taskId, senderId, senderName, fileName, mimeType, fileCount, totalSize, text)
        }
    }
}

data class MtaWsMessage(
    val type: String,
    val id: Int,
    val name: String,
    val payload: JSONObject? = null
) {
    fun encode(): String = if (payload != null) "$type:$id:$name?${payload}" else "$type:$id:$name"

    companion object {
        private val PATTERN = Regex("""^(\w+):(\d+):(\w+)(\?(.*))?$""", RegexOption.DOT_MATCHES_ALL)

        fun parse(text: String): MtaWsMessage? {
            val m = PATTERN.matchEntire(text.trim()) ?: return null
            val type = m.groupValues[1]
            val id = m.groupValues[2].toIntOrNull() ?: return null
            val name = m.groupValues[3]
            val rawJson = m.groupValues[5]
            val payload = if (rawJson.isNotBlank()) runCatching { JSONObject(rawJson) }.getOrNull() else null
            return MtaWsMessage(type, id, name, payload)
        }

        fun versionNegotiation(id: Int = 0): MtaWsMessage = MtaWsMessage(
            type = "action",
            id = id,
            name = "versionNegotiation",
            payload = JSONObject()
                .put("version", 1)
                .put("versions", JSONArray().put(1))
        )

        fun versionNegotiationAck(id: Int): MtaWsMessage = MtaWsMessage(
            type = "ack",
            id = id,
            name = "versionNegotiation",
            payload = JSONObject()
                .put("version", 1)
                .put("threadLimit", 5)
        )

        fun sendRequest(id: Int, req: MtaSendRequest): MtaWsMessage =
            MtaWsMessage("action", id, "sendRequest", req.toJson())

        fun ack(id: Int, name: String, payload: JSONObject? = null): MtaWsMessage =
            MtaWsMessage("ack", id, name, payload)

        fun status(id: Int, taskId: String, statusType: Int, reason: String): MtaWsMessage = MtaWsMessage(
            type = "action",
            id = id,
            name = "status",
            payload = JSONObject()
                .put("taskId", taskId)
                .put("id", taskId)
                .put("type", statusType)
                .put("reason", reason)
        )
    }
}

data class MtaPeer(
    val bleAddress: String,
    val senderId: String,
    val name: String,
    val brand: String,
    val supports5Ghz: Boolean,
    val rssi: Int,
    val lastSeenMs: Long = System.currentTimeMillis()
)

data class MtaIncomingPrompt(
    val taskId: String,
    val senderName: String,
    val fileName: String,
    val fileCount: Int,
    val totalBytes: Long,
    val textPreview: String? = null
)

data class MtaProgress(
    val sending: Boolean,
    val peerName: String,
    val detail: String,
    val transferredBytes: Long,
    val totalBytes: Long,
    val state: MtaTransferState
) {
    val fraction: Float
        get() = when {
            state == MtaTransferState.DONE -> 1f
            totalBytes > 0L -> (transferredBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            else -> 0f
        }
}

enum class MtaTransferState { CONNECTING, WAITING_ACCEPT, RUNNING, DONE, FAILED, CANCELLED }

data class MtaStatus(
    val receiving: Boolean = false,
    val scanning: Boolean = false,
    val alias: String = "",
    val senderId: String = "",
    val error: String? = null
)
