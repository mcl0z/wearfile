package com.wearfile.mcl.mta

import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

internal class MtaScanParser {

    data class RawScanFrame(
        val bleAddress: String,
        val rssi: Int,
        val recordDeviceName: String?,
        val serviceUuids: List<UUID>,
        val serviceData: Map<UUID, ByteArray>,
        val manufacturerData: Map<Int, ByteArray> = emptyMap(),
        val nowMs: Long = System.currentTimeMillis()
    )

    private data class PartialState(
        var hasAllianceSignal: Boolean = false,
        var senderId: String = "",
        var deviceName: String = "",
        var brandId: Int? = null,
        var supports5Ghz: Boolean = true,
        var lastSeenMs: Long = 0L
    )

    private val byAddress = ConcurrentHashMap<String, PartialState>()

    fun clear() = byAddress.clear()

    fun parse(frame: RawScanFrame, selfSenderId: String): MtaPeer? {
        val hasAllianceUuid = frame.serviceUuids.any { MtaProtocol.isAllianceServiceUuid(it) } ||
            frame.serviceData.keys.any { MtaProtocol.isAllianceServiceUuid(it) }

        var frameSenderId = ""
        var frameDeviceName = ""
        var frameBrandId: Int? = null
        var frameSupports5Ghz: Boolean? = null
        var hasStructuredMtaPayload = false

        for ((uuid, data) in frame.serviceData) {
            when {
                uuid == MtaProtocol.SCAN_RESP_UUID || data.size == 27 -> {
                    MtaProtocol.parseNameScanResponse(data)?.let { (sid, name) ->
                        hasStructuredMtaPayload = true
                        if (sid.isNotBlank() && sid != "0000") frameSenderId = sid
                        if (name.isNotBlank()) frameDeviceName = name
                    }
                }
                data.size == 6 -> {
                    parseSixByteCapability(uuid, data)?.let { (is5g, brand, sid) ->
                        hasStructuredMtaPayload = true
                        frameSupports5Ghz = is5g
                        frameBrandId = brand
                        if (frameSenderId.isEmpty() && sid.isNotEmpty() && sid != "0000") {
                            frameSenderId = sid
                        }
                    }
                }
                else -> {
                    MtaProtocol.parseCapabilityUuid(uuid)?.let { (is5g, brand) ->
                        frameSupports5Ghz = is5g
                        frameBrandId = brand
                        if (frameSenderId.isEmpty() && data.size >= 2) {
                            val sid = MtaProtocol.senderIdHex(data)
                            if (sid != "0000") frameSenderId = sid
                        }
                    }
                }
            }
        }

        val xiaomiManuf = frame.manufacturerData[MANUF_ID_XIAOMI]
        val manufName = xiaomiManuf?.let { extractPrintableBrandName(it) }

        val prev = byAddress[frame.bleAddress]
        val isAllianceFrame = hasAllianceUuid || hasStructuredMtaPayload || (prev?.hasAllianceSignal == true)
        if (!isAllianceFrame) return null

        val state = byAddress.computeIfAbsent(frame.bleAddress) { PartialState() }
        synchronized(state) {
            state.hasAllianceSignal = true
            state.lastSeenMs = frame.nowMs
            if (frameSenderId.isNotBlank()) state.senderId = frameSenderId
            if (frameDeviceName.isNotBlank()) {
                state.deviceName = frameDeviceName
            } else if (state.deviceName.isBlank() && !manufName.isNullOrBlank()) {
                state.deviceName = manufName
            }
            if (frameBrandId != null) {
                state.brandId = frameBrandId
            } else if (state.brandId == null && xiaomiManuf != null) {
                state.brandId = 30
            }
            if (frameSupports5Ghz != null) {
                state.supports5Ghz = frameSupports5Ghz
            }

            if (state.senderId.isNotEmpty() && state.senderId.equals(selfSenderId, ignoreCase = true)) {
                return null
            }

            val resolvedBrandId = state.brandId ?: MtaProtocol.BRAND_GENERIC
            val brand = MtaProtocol.brandName(resolvedBrandId)
            val resolvedSenderId = state.senderId.ifBlank {
                frame.bleAddress.takeLast(5).replace(":", "").lowercase()
            }
            val displayName = state.deviceName.ifBlank {
                frame.recordDeviceName?.trim()?.takeIf { it.isNotBlank() }
                    ?: if (brand != "MTA") "$brand ($resolvedSenderId)" else "互传设备 ($resolvedSenderId)"
            }
            return MtaPeer(
                bleAddress = frame.bleAddress,
                senderId = resolvedSenderId,
                name = displayName,
                brand = brand,
                supports5Ghz = state.supports5Ghz,
                rssi = frame.rssi,
                lastSeenMs = frame.nowMs
            )
        }
    }

    private fun parseSixByteCapability(uuid: UUID, data: ByteArray): Triple<Boolean, Int, String>? {
        val parsed = MtaProtocol.parseCapabilityUuid(uuid)
        if (parsed != null) {
            val sid = if (data.size >= 2) MtaProtocol.senderIdHex(data) else ""
            return Triple(parsed.first, parsed.second, sid)
        }
        val arr = ByteBuffer.allocate(16)
            .putLong(uuid.mostSignificantBits)
            .putLong(uuid.leastSignificantBits)
            .array()
        if (arr[0].toInt() == 0 && arr[1].toInt() == 0 && (arr[2].toInt() == 0 || arr[2].toInt() == 1)) {
            val is5g = arr[2].toInt() == 1
            val brand = arr[3].toInt() and 0xFF
            val sid = if (data.size >= 2) MtaProtocol.senderIdHex(data) else ""
            return Triple(is5g, brand, sid)
        }
        return null
    }

    private fun extractPrintableBrandName(data: ByteArray): String? {
        val candidates = ArrayList<String>()
        val sb = StringBuilder()
        for (b in data) {
            val v = b.toInt() and 0xFF
            if (v in 32..126) {
                sb.append(v.toChar())
            } else {
                if (sb.length >= 4) candidates += sb.toString().trim()
                sb.setLength(0)
            }
        }
        if (sb.length >= 4) candidates += sb.toString().trim()
        return candidates
            .filter { it.length >= 4 }
            .maxByOrNull { s ->
                val boost = if (KNOWN_BRAND_KEYWORDS.any { s.contains(it, ignoreCase = true) }) 100 else 0
                s.length + boost
            }
    }

    companion object {
        const val MANUF_ID_XIAOMI: Int = 0x038F
        private val KNOWN_BRAND_KEYWORDS = listOf(
            "Xiaomi", "Redmi", "Mi", "POCO", "OPPO", "OnePlus", "realme", "vivo", "iQOO", "Meizu", "Honor"
        )
    }
}
