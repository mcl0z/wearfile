package com.wearfile.mcl.localsend

import org.json.JSONObject
import java.net.DatagramPacket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

class LocalSendDiscovery(
    private val port: Int = LocalSendProtocol.DEFAULT_PORT,
    private val multicastGroup: String = LocalSendProtocol.MULTICAST_GROUP,
    private val selfInfoProvider: () -> LocalSendDeviceInfo,
    private val onPeerDiscovered: (LocalSendPeer) -> Unit,
    private val onRespondRegister: (LocalSendPeer) -> Boolean
) {
    @Volatile private var running = false
    @Volatile private var socket: MulticastSocket? = null
    private var listenerThread: Thread? = null
    private var scheduler: ScheduledExecutorService? = null

    fun start() {
        if (running) return
        running = true
        var ms: MulticastSocket? = null
        try {
            val groupAddr = InetAddress.getByName(multicastGroup)
            ms = MulticastSocket(null).apply {
                reuseAddress = true
                bind(InetSocketAddress(port))
                timeToLive = 2
            }
            joinBestInterface(ms, groupAddr)
            socket = ms

            scheduler = Executors.newSingleThreadScheduledExecutor { r ->
                Thread(r, "ls-disc-tx").apply { isDaemon = true }
            }
            listenerThread = Thread({ listenLoop(ms) }, "ls-disc-rx").apply {
                isDaemon = true
                start()
            }
            announce()
        } catch (e: Exception) {
            running = false
            runCatching { ms?.close() }
            socket = null
            throw e
        }
    }

    fun stop() {
        running = false
        runCatching { scheduler?.shutdownNow() }
        scheduler = null
        runCatching { socket?.close() }
        socket = null
        listenerThread = null
    }

    fun announce() {
        val exec = scheduler ?: return
        listOf(0L, 250L, 800L).forEach { delay ->
            runCatching {
                exec.schedule({ sendMulticast(announce = true) }, delay, TimeUnit.MILLISECONDS)
            }
        }
    }

    private fun sendMulticast(announce: Boolean) {
        val ms = socket ?: return
        if (!running || ms.isClosed) return
        runCatching {
            val payload = selfInfoProvider().toJson(announce = announce).toString().toByteArray(Charsets.UTF_8)
            val group = InetAddress.getByName(multicastGroup)
            ms.send(DatagramPacket(payload, payload.size, group, port))
        }
    }

    private fun listenLoop(ms: MulticastSocket) {
        val buf = ByteArray(16 * 1024)
        while (running && !ms.isClosed) {
            val pkt = DatagramPacket(buf, buf.size)
            try {
                ms.receive(pkt)
            } catch (_: Exception) {
                break
            }
            val senderIp = pkt.address?.hostAddress?.takeIf { it.isNotBlank() } ?: continue
            val text = runCatching {
                String(pkt.data, pkt.offset, pkt.length, Charsets.UTF_8).trim()
            }.getOrNull() ?: continue
            if (!text.startsWith("{")) continue
            val json = runCatching { JSONObject(text) }.getOrNull() ?: continue
            val info = LocalSendDeviceInfo.fromJson(json, fallbackPort = port) ?: continue
            val self = selfInfoProvider()
            if (info.fingerprint.equals(self.fingerprint, ignoreCase = true)) continue

            val peer = LocalSendPeer(ip = senderIp, info = info)
            onPeerDiscovered(peer)

            val shouldReply = json.optBoolean("announce", false)
            if (shouldReply) {
                scheduler?.execute {
                    val registered = runCatching { onRespondRegister(peer) }.getOrDefault(false)
                    if (!registered) sendMulticast(announce = false)
                }
            }
        }
    }

    private fun joinBestInterface(ms: MulticastSocket, group: InetAddress) {
        val nif = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback && it.supportsMulticast() }
                .filter { it.inetAddresses.toList().any { addr -> addr is Inet4Address && addr.isSiteLocalAddress } }
                .sortedByDescending { it.name.startsWith("wlan") }
                .firstOrNull()
        }.getOrNull()
        if (nif != null) {
            val joined = runCatching {
                ms.networkInterface = nif
                ms.joinGroup(InetSocketAddress(group, port), nif)
            }.isSuccess
            if (joined) return
        }
        @Suppress("DEPRECATION")
        runCatching { ms.joinGroup(group) }
    }
}
