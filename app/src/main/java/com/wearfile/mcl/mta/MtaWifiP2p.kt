package com.wearfile.mcl.mta

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiConfiguration
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Looper
import androidx.core.content.ContextCompat
import java.io.Closeable
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.net.SocketFactory

@SuppressLint("MissingPermission")
object MtaWifiP2p {

    private const val DEFAULT_P2P_GATEWAY = "192.168.49.1"

    class ClientConnection(
        val gatewayIp: String,
        val socketFactory: SocketFactory?,
        val diagnosticTag: () -> String = { "" },
        val vpnActive: Boolean = false,
        val isNetworkLost: () -> Boolean = { false },
        private val onClose: () -> Unit
    ) : Closeable {
        override fun close() = runCatching { onClose() }.let {}
    }

    internal enum class BindMode {
        NET_BIND,
        PROCESS_ONLY
    }

    internal data class LocalBindProbe(
        val mode: BindMode,
        val bindSocketError: String?
    )

    internal fun probeLocalBindSocket(
        binder: (Socket) -> Unit,
        retryDelayMs: Long = 500L
    ): LocalBindProbe {
        fun tryLocalBind(): String? {
            val s = Socket()
            return try {
                binder(s)
                null
            } catch (e: Exception) {
                e.message ?: e.javaClass.simpleName
            } finally {
                runCatching { s.close() }
            }
        }

        val firstErr = tryLocalBind() ?: return LocalBindProbe(BindMode.NET_BIND, null)
        val lower = firstErr.lowercase(Locale.US)
        if ("eperm" in lower || "permitted" in lower) {
            if (retryDelayMs > 0) runCatching { Thread.sleep(retryDelayMs) }
            val secondErr = tryLocalBind()
            if (secondErr == null) return LocalBindProbe(BindMode.NET_BIND, null)
            return LocalBindProbe(BindMode.PROCESS_ONLY, secondErr)
        }
        return LocalBindProbe(BindMode.PROCESS_ONLY, firstErr)
    }

    fun hasActiveVpn(context: Context): Boolean = runCatching {
        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        @Suppress("DEPRECATION")
        cm.allNetworks.any { n ->
            cm.getNetworkCapabilities(n)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        }
    }.getOrDefault(false)

    class HostGroup(
        val ssid: String,
        val psk: String,
        val mac: String,
        private val onClose: () -> Unit
    ) : Closeable {
        override fun close() = runCatching { onClose() }.let {}
    }

    fun hasWifiP2pService(context: Context): Boolean =
        context.applicationContext.getSystemService(Context.WIFI_P2P_SERVICE) is WifiP2pManager

    fun connectToPeer(
        context: Context,
        ssid: String,
        psk: String,
        targetPort: Int = 0,
        timeoutSec: Long = 35L
    ): Result<ClientConnection> {
        val appCtx = context.applicationContext
        val wm = appCtx.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        if (wm != null && !wm.isWifiEnabled) {
            return Result.failure(IllegalStateException("请先开启手表 Wi-Fi"))
        }
        if (!ssid.startsWith("DIRECT-")) {
            return Result.failure(IllegalStateException("热点名称异常: ${ssid.take(18)}"))
        }
        return when {
            Build.VERSION.SDK_INT >= 29 && hasWifiP2pService(appCtx) ->
                connectP2pApi29(appCtx, ssid, psk, minOf(timeoutSec, 20L))
            Build.VERSION.SDK_INT >= 29 ->
                connectSpecifierApi29(appCtx, ssid, psk, targetPort, timeoutSec)
            else ->
                connectLegacy(appCtx, ssid, psk, timeoutSec)
        }
    }

    @Suppress("DEPRECATION")
    private fun connectSpecifierApi29(
        context: Context,
        ssid: String,
        psk: String,
        targetPort: Int,
        timeoutSec: Long
    ): Result<ClientConnection> {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return Result.failure(IllegalStateException("ConnectivityManager unavailable"))
        val vpnActive = hasActiveVpn(context)

        val spec = WifiNetworkSpecifier.Builder()
            .setSsid(ssid)
            .setWpa2Passphrase(psk)
            .build()
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(spec)
            .build()

        val latch = CountDownLatch(1)
        val ipReadyLatch = CountDownLatch(1)
        val connectedNet = AtomicReference<Network?>(null)
        val localIpRef = AtomicReference<InetAddress?>(null)
        val dhcpServerRef = AtomicReference<String?>(null)
        val failed = AtomicReference<String?>(null)
        val lostFlag = java.util.concurrent.atomic.AtomicBoolean(false)

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                connectedNet.set(network)
                lostFlag.set(false)
                latch.countDown()
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: android.net.LinkProperties) {
                val addr = linkProperties.linkAddresses
                    .map { it.address }
                    .firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
                if (addr != null) {
                    localIpRef.set(addr)
                    ipReadyLatch.countDown()
                }
                if (Build.VERSION.SDK_INT >= 30) {
                    val dhcp = linkProperties.dhcpServerAddress?.hostAddress
                        ?.takeIf { it.isNotBlank() && it != "0.0.0.0" }
                    if (dhcp != null) dhcpServerRef.set(dhcp)
                }
            }

            override fun onLost(network: Network) {
                if (connectedNet.get() == network) {
                    lostFlag.set(true)
                }
            }

            override fun onUnavailable() {
                failed.compareAndSet(null, "未搜到热点 $ssid（请确认手表已开 Wi-Fi 且手机保持在互传页）")
                latch.countDown()
            }
        }

        return try {
            cm.requestNetwork(request, callback, (timeoutSec * 1000L).toInt())
            if (!latch.await(timeoutSec + 2, TimeUnit.SECONDS)) {
                runCatching { cm.unregisterNetworkCallback(callback) }
                return Result.failure(IllegalStateException("连接手机热点超时，请重试"))
            }
            val net = connectedNet.get()
            if (net == null) {
                runCatching { cm.unregisterNetworkCallback(callback) }
                return Result.failure(IllegalStateException(failed.get() ?: "连接手机热点失败"))
            }
            ipReadyLatch.await(3, TimeUnit.SECONDS)
            var activeNet = net
            var localIp = localIpRef.get() ?: cm.getLinkProperties(activeNet)?.linkAddresses
                ?.map { it.address }
                ?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
            val gw = resolveGatewayIp(cm, activeNet, dhcpServerRef.get(), localIp)
            if (localIp == null) {
                localIp = findLocalIpForGateway(gw)
            }

            var bindProcOk = bindProcessWithRetry(cm, activeNet)
            if (!bindProcOk && localIp != null) {
                val altNet = findWifiNetworkByLocalIp(cm, localIp, exclude = activeNet)
                if (altNet != null && bindProcessWithRetry(cm, altNet, retries = 2)) {
                    activeNet = altNet
                    bindProcOk = true
                }
            }

            val probe = probeLocalBindSocket(binder = { s -> activeNet.bindSocket(s) })
            val bindSockTag = when {
                probe.bindSocketError == null -> "ok"
                "eperm" in probe.bindSocketError.lowercase(Locale.US) -> "EPERM"
                else -> probe.bindSocketError.take(12)
            }
            val localHint = localIp?.hostAddress?.substringAfterLast('.') ?: "-"
            val gwHint = gw.substringAfterLast('.')
            val diagTagProvider: () -> String = {
                "bp=${if (bindProcOk) 1 else 0} bs=$bindSockTag ip=$localHint->$gwHint vpn=${if (vpnActive) 1 else 0} lost=${if (lostFlag.get()) 1 else 0}"
            }
            val factory: SocketFactory? = when {
                probe.mode == BindMode.NET_BIND -> activeNet.socketFactory
                localIp != null -> ResilientNetworkSocketFactory(
                    binder = { s -> activeNet.bindSocket(s) },
                    localAddress = localIp
                )
                else -> null
            }
            Result.success(
                ClientConnection(
                    gatewayIp = gw,
                    socketFactory = factory,
                    diagnosticTag = diagTagProvider,
                    vpnActive = vpnActive,
                    isNetworkLost = { lostFlag.get() },
                    onClose = {
                        runCatching { cm.bindProcessToNetwork(null) }
                        runCatching { cm.unregisterNetworkCallback(callback) }
                    }
                )
            )
        } catch (e: Exception) {
            runCatching { cm.bindProcessToNetwork(null) }
            runCatching { cm.unregisterNetworkCallback(callback) }
            Result.failure(e)
        }
    }

    internal class ResilientNetworkSocketFactory(
        private val binder: (Socket) -> Unit,
        private val localAddress: InetAddress? = null
    ) : SocketFactory() {
        private fun prepareSocket(socket: Socket): Socket {
            try {
                binder(socket)
            } catch (_: IOException) {
                if (localAddress != null) {
                    runCatching { socket.bind(InetSocketAddress(localAddress, 0)) }
                }
            } catch (_: SecurityException) {
                if (localAddress != null) {
                    runCatching { socket.bind(InetSocketAddress(localAddress, 0)) }
                }
            }
            return socket
        }

        override fun createSocket(): Socket = prepareSocket(Socket())

        override fun createSocket(host: String, port: Int): Socket =
            prepareSocket(Socket()).apply { connect(InetSocketAddress(host, port)) }

        override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
            prepareSocket(Socket()).apply {
                if (!isBound) bind(InetSocketAddress(localHost, localPort))
                connect(InetSocketAddress(host, port))
            }

        override fun createSocket(host: InetAddress, port: Int): Socket =
            prepareSocket(Socket()).apply { connect(InetSocketAddress(host, port)) }

        override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket =
            prepareSocket(Socket()).apply {
                if (!isBound) bind(InetSocketAddress(localAddress, localPort))
                connect(InetSocketAddress(address, port))
            }
    }

    private fun bindProcessWithRetry(
        cm: ConnectivityManager,
        network: Network,
        retries: Int = 3
    ): Boolean {
        val delays = longArrayOf(250L, 400L, 600L)
        for (attempt in 0 until retries) {
            if (runCatching { cm.bindProcessToNetwork(network) }.getOrDefault(false)) {
                runCatching { Thread.sleep(200) }
                return true
            }
            if (attempt + 1 < retries) {
                runCatching { Thread.sleep(delays[attempt.coerceAtMost(delays.lastIndex)]) }
            }
        }
        return false
    }

    @Suppress("DEPRECATION")
    private fun findWifiNetworkByLocalIp(
        cm: ConnectivityManager,
        localIp: InetAddress,
        exclude: Network
    ): Network? = runCatching {
        cm.allNetworks.firstOrNull { candidate ->
            candidate != exclude &&
                cm.getNetworkCapabilities(candidate)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true &&
                cm.getLinkProperties(candidate)?.linkAddresses?.any { it.address == localIp } == true
        }
    }.getOrNull()

    internal fun findLocalIpForGateway(gatewayIp: String): InetAddress? = runCatching {
        val prefix = gatewayIp.substringBeforeLast('.', "")
        if (prefix.isEmpty()) return null
        val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .sortedByDescending { it.name.startsWith("wlan") || it.name.startsWith("p2p") }
        for (nif in interfaces) {
            if (!nif.isUp || nif.isLoopback) continue
            for (addr in nif.inetAddresses.toList()) {
                if (addr is Inet4Address && !addr.isLoopbackAddress) {
                    val host = addr.hostAddress ?: continue
                    if (host != gatewayIp && host.startsWith("$prefix.")) {
                        return addr
                    }
                }
            }
        }
        null
    }.getOrNull()

    private fun resolveGatewayIp(
        cm: ConnectivityManager,
        network: Network,
        dhcpServerIp: String? = null,
        localIp: InetAddress? = null
    ): String {
        if (!dhcpServerIp.isNullOrBlank() && dhcpServerIp != "0.0.0.0") return dhcpServerIp
        val lp = cm.getLinkProperties(network)
        if (Build.VERSION.SDK_INT >= 30) {
            val dhcp = lp?.dhcpServerAddress?.hostAddress?.takeIf { it.isNotBlank() && it != "0.0.0.0" }
            if (dhcp != null) return dhcp
        }
        val gw = lp?.routes?.firstNotNullOfOrNull { route ->
            (route.gateway as? Inet4Address)?.hostAddress?.takeIf { it != "0.0.0.0" }
        }
        if (gw != null) return gw
        val host = localIp?.hostAddress
        if (host != null) {
            val parts = host.split('.')
            if (parts.size == 4) return "${parts[0]}.${parts[1]}.${parts[2]}.1"
        }
        return DEFAULT_P2P_GATEWAY
    }

    @Suppress("DEPRECATION")
    private fun connectP2pApi29(context: Context, ssid: String, psk: String, timeoutSec: Long): Result<ClientConnection> {
        val appCtx = context.applicationContext
        val wm = appCtx.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        if (wm != null && !wm.isWifiEnabled) {
            return Result.failure(IllegalStateException("请先开启手表 Wi-Fi"))
        }
        if (!ssid.startsWith("DIRECT-")) {
            return Result.failure(IllegalStateException("SSID 异常: ${ssid.take(18)}"))
        }
        val manager = appCtx.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
            ?: return Result.failure(IllegalStateException("WifiP2pManager unavailable"))
        val channel = manager.initialize(appCtx, Looper.getMainLooper(), null)
            ?: return Result.failure(IllegalStateException("WifiP2pManager.initialize failed"))

        val latch = CountDownLatch(1)
        val ownerIpRef = AtomicReference<String?>(null)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                if (intent.action != WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION) return
                val p2pInfo = intent.getParcelableExtra<WifiP2pInfo>(WifiP2pManager.EXTRA_WIFI_P2P_INFO)
                if (p2pInfo != null && p2pInfo.groupFormed && !p2pInfo.isGroupOwner) {
                    val host = p2pInfo.groupOwnerAddress?.hostAddress?.takeIf { it.isNotBlank() }
                        ?: DEFAULT_P2P_GATEWAY
                    if (ownerIpRef.compareAndSet(null, host)) {
                        latch.countDown()
                    }
                }
            }
        }

        fun cleanup() {
            runCatching { appCtx.unregisterReceiver(receiver) }
            runCatching { manager.cancelConnect(channel, null) }
            runCatching { manager.removeGroup(channel, null) }
            if (Build.VERSION.SDK_INT >= 27) runCatching { channel.close() }
        }

        ContextCompat.registerReceiver(
            appCtx,
            receiver,
            IntentFilter(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION),
            ContextCompat.RECEIVER_EXPORTED
        )

        return try {
            val existingLatch = CountDownLatch(1)
            val hasGroup = AtomicReference(false)
            manager.requestGroupInfo(channel) { g ->
                hasGroup.set(g != null)
                existingLatch.countDown()
            }
            existingLatch.await(1500, TimeUnit.MILLISECONDS)
            if (hasGroup.get()) {
                val rmLatch = CountDownLatch(1)
                manager.removeGroup(channel, object : WifiP2pManager.ActionListener {
                    override fun onSuccess() = rmLatch.countDown()
                    override fun onFailure(reason: Int) = rmLatch.countDown()
                })
                rmLatch.await(2, TimeUnit.SECONDS)
            }

            val config = WifiP2pConfig.Builder()
                .setNetworkName(ssid)
                .setPassphrase(psk)
                .build()

            val connectLatch = CountDownLatch(1)
            val connectErr = AtomicReference<Int?>(null)
            manager.connect(channel, config, object : WifiP2pManager.ActionListener {
                override fun onSuccess() = connectLatch.countDown()
                override fun onFailure(reason: Int) {
                    connectErr.set(reason)
                    connectLatch.countDown()
                }
            })
            if (!connectLatch.await(8, TimeUnit.SECONDS)) {
                cleanup()
                return Result.failure(IllegalStateException("P2P connect call timeout"))
            }
            connectErr.get()?.let { code ->
                cleanup()
                val reason = when (code) {
                    WifiP2pManager.P2P_UNSUPPORTED -> "设备不支持 Wi-Fi Direct"
                    WifiP2pManager.BUSY -> "Wi-Fi P2P 忙，请重试"
                    else -> "P2P ERROR($code)，请确认已授予定位权限且定位开关已开"
                }
                return Result.failure(IllegalStateException(reason))
            }

            val deadline = System.currentTimeMillis() + timeoutSec * 1000L
            while (ownerIpRef.get() == null && System.currentTimeMillis() < deadline) {
                if (latch.await(1500, TimeUnit.MILLISECONDS)) break
                val pollLatch = CountDownLatch(1)
                manager.requestConnectionInfo(channel) { info ->
                    if (info != null && info.groupFormed && !info.isGroupOwner) {
                        val host = info.groupOwnerAddress?.hostAddress?.takeIf { it.isNotBlank() }
                            ?: DEFAULT_P2P_GATEWAY
                        if (ownerIpRef.compareAndSet(null, host)) latch.countDown()
                    }
                    pollLatch.countDown()
                }
                pollLatch.await(1, TimeUnit.SECONDS)
            }

            val gw = ownerIpRef.get()
            if (gw == null) {
                cleanup()
                return Result.failure(IllegalStateException("P2P group connect timeout ($ssid)"))
            }
            Result.success(
                ClientConnection(
                    gatewayIp = gw,
                    socketFactory = null,
                    onClose = ::cleanup
                )
            )
        } catch (e: Exception) {
            cleanup()
            Result.failure(e)
        }
    }

    @Suppress("DEPRECATION")
    private fun connectLegacy(context: Context, ssid: String, psk: String, timeoutSec: Long): Result<ClientConnection> {
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            ?: return Result.failure(IllegalStateException("WifiManager unavailable"))
        val conf = WifiConfiguration().apply {
            SSID = "\"$ssid\""
            preSharedKey = "\"$psk\""
        }
        val netId = wm.addNetwork(conf)
        if (netId < 0) return Result.failure(IllegalStateException("addNetwork failed"))
        wm.enableNetwork(netId, true)
        wm.reconnect()
        val deadline = System.currentTimeMillis() + timeoutSec * 1000L
        while (System.currentTimeMillis() < deadline) {
            val curSsid = wm.connectionInfo?.ssid?.trim('"').orEmpty()
            val ip = wm.connectionInfo?.ipAddress ?: 0
            if (curSsid == ssid && ip != 0) {
                val dhcpGw = wm.dhcpInfo?.gateway ?: 0
                val gw = if (dhcpGw != 0) intToIpv4(dhcpGw) else DEFAULT_P2P_GATEWAY
                return Result.success(
                    ClientConnection(
                        gatewayIp = gw,
                        socketFactory = null,
                        onClose = {
                            wm.disconnect()
                            wm.removeNetwork(netId)
                            wm.reconnect()
                        }
                    )
                )
            }
            Thread.sleep(300)
        }
        wm.removeNetwork(netId)
        return Result.failure(IllegalStateException("Legacy Wi-Fi connect timeout"))
    }

    fun createHostGroup(context: Context): Result<HostGroup> {
        val manager = context.applicationContext.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
            ?: return Result.failure(IllegalStateException("本手表无 Wi-Fi Direct 服务，发送请用 LocalSend"))
        val channel = manager.initialize(context, Looper.getMainLooper(), null)
            ?: return Result.failure(IllegalStateException("WifiP2pManager.initialize failed"))

        val rmLatch = CountDownLatch(1)
        manager.removeGroup(channel, object : WifiP2pManager.ActionListener {
            override fun onSuccess() = rmLatch.countDown()
            override fun onFailure(reason: Int) = rmLatch.countDown()
        })
        rmLatch.await(2, TimeUnit.SECONDS)

        val createLatch = CountDownLatch(1)
        val createErr = AtomicReference<Int?>(null)
        manager.createGroup(channel, object : WifiP2pManager.ActionListener {
            override fun onSuccess() = createLatch.countDown()
            override fun onFailure(reason: Int) {
                createErr.set(reason)
                createLatch.countDown()
            }
        })
        if (!createLatch.await(10, TimeUnit.SECONDS)) {
            runCatching { channel.close() }
            return Result.failure(IllegalStateException("createGroup timeout"))
        }
        createErr.get()?.let { code ->
            runCatching { channel.close() }
            return Result.failure(IllegalStateException("createGroup failed (code $code)"))
        }

        var group: WifiP2pGroup? = null
        val deadline = System.currentTimeMillis() + 8000L
        while (System.currentTimeMillis() < deadline) {
            val infoLatch = CountDownLatch(1)
            val ref = AtomicReference<WifiP2pGroup?>(null)
            manager.requestGroupInfo(channel) { g ->
                ref.set(g)
                infoLatch.countDown()
            }
            infoLatch.await(1500, TimeUnit.MILLISECONDS)
            val g = ref.get()
            if (g != null && !g.networkName.isNullOrBlank() && !g.passphrase.isNullOrBlank()) {
                group = g
                break
            }
            Thread.sleep(250)
        }
        val g = group ?: run {
            runCatching { manager.removeGroup(channel, null) }
            runCatching { channel.close() }
            return Result.failure(IllegalStateException("Cannot read Wi-Fi P2P group credentials"))
        }

        val mac = resolveLocalP2pMac(context, manager, channel, g)
        return Result.success(
            HostGroup(
                ssid = g.networkName,
                psk = g.passphrase,
                mac = mac,
                onClose = {
                    runCatching { manager.removeGroup(channel, null) }
                    if (Build.VERSION.SDK_INT >= 27) runCatching { channel.close() }
                }
            )
        )
    }

    fun probeLocalP2pMac(context: Context): String {
        val manual = MtaPrefs.manualP2pMac(context)
        if (MtaPrefs.isValidMac(manual)) return manual.uppercase(Locale.US)
        readInterfaceMac()?.let { return it }
        return MtaProtocol.DEFAULT_MAC_PLACEHOLDER
    }

    private fun resolveLocalP2pMac(
        context: Context,
        manager: WifiP2pManager,
        channel: WifiP2pManager.Channel,
        group: WifiP2pGroup
    ): String {
        val manual = MtaPrefs.manualP2pMac(context)
        if (MtaPrefs.isValidMac(manual)) return manual.uppercase(Locale.US)
        group.owner?.deviceAddress?.takeIf { MtaPrefs.isValidMac(it) }?.let { return it.uppercase(Locale.US) }
        if (Build.VERSION.SDK_INT >= 29) {
            val devLatch = CountDownLatch(1)
            val devRef = AtomicReference<WifiP2pDevice?>(null)
            manager.requestDeviceInfo(channel) { d ->
                devRef.set(d)
                devLatch.countDown()
            }
            devLatch.await(1500, TimeUnit.MILLISECONDS)
            devRef.get()?.deviceAddress?.takeIf { MtaPrefs.isValidMac(it) }?.let { return it.uppercase(Locale.US) }
        }
        readInterfaceMac()?.let { return it }
        return MtaProtocol.DEFAULT_MAC_PLACEHOLDER
    }

    private fun readInterfaceMac(): String? = runCatching {
        val candidates = NetworkInterface.getNetworkInterfaces().toList()
            .sortedByDescending { it.name.startsWith("p2p") }
        for (nif in candidates) {
            if (!nif.name.startsWith("p2p") && !nif.name.startsWith("wlan")) continue
            val hw = nif.hardwareAddress ?: continue
            if (hw.size != 6) continue
            val mac = hw.joinToString(":") { "%02X".format(Locale.US, it) }
            if (MtaPrefs.isValidMac(mac)) return mac
        }
        null
    }.getOrNull()

    private fun intToIpv4(ip: Int): String =
        "${ip and 0xFF}.${(ip ushr 8) and 0xFF}.${(ip ushr 16) and 0xFF}.${(ip ushr 24) and 0xFF}"
}
