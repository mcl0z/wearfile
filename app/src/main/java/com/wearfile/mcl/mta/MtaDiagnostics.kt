package com.wearfile.mcl.mta

import java.util.Locale

internal object MtaDiagnostics {

    fun formatUnreachable(
        gw: String,
        localIp: String?,
        vpnActive: Boolean,
        networkLost: Boolean,
        bindProcessOk: Boolean,
        bindSocketTag: String,
        rawError: String?
    ): String {
        val tag = "bp=${if (bindProcessOk) 1 else 0} bs=$bindSocketTag vpn=${if (vpnActive) 1 else 0} lost=${if (networkLost) 1 else 0}"
        val base = when {
            vpnActive -> "检测到手表开着 VPN，拦截了互传直连；请先关闭 VPN 后重试"
            networkLost -> "手表连上热点后自动断开，请关闭蓝牙共享网络/自动切网后重试"
            "eperm" in bindSocketTag.lowercase(Locale.US) ->
                "已连上热点(${localIp ?: gw})，但手表系统拦截了直连路由；请关闭 VPN/代理，或改用 LocalSend"
            rawError != null && ("econnrefused" in rawError.lowercase(Locale.US) || "refused" in rawError.lowercase(Locale.US)) ->
                "手机端未就绪或已取消发送，请在手机上重新点击发送"
            else ->
                "已连上热点(${localIp ?: gw})但无法直连手机，请保持手机在互传页或改用 LocalSend"
        }
        return "$base [$tag]"
    }

    fun friendlyTransferError(
        rawMessage: String,
        vpnActive: Boolean = false,
        networkLost: Boolean = false,
        diagnosticTag: String = ""
    ): String {
        val lower = rawMessage.lowercase(Locale.US)
        if (rawMessage.any { it in '\u4E00'..'\u9FFF' }) return rawMessage

        val suffix = if (diagnosticTag.isNotBlank()) " [$diagnosticTag]" else ""
        val msg = when {
            vpnActive ->
                "检测到手表开着 VPN，拦截了互传直连；请先关闭 VPN 后重试"
            networkLost ->
                "手表自动断开了临时热点，请关闭蓝牙共享网络后重试"
            "eperm" in lower || "operation not permitted" in lower || "binding socket to network" in lower ->
                "手表系统拒绝绑定直连网卡(EPERM)；请关闭手表 VPN/代理，或改用 LocalSend"
            "econnrefused" in lower || "connection refused" in lower ->
                "手机端已取消或未就绪，请在手机上重新发送"
            "connection abort" in lower || "connection reset" in lower || "broken pipe" in lower ->
                "连接被手机端中断，请在手机上重新发起发送"
            "failed to connect" in lower || "timeout" in lower || "timed out" in lower ->
                "连接手机直连通道超时；请关闭手表 VPN/蓝牙代理，或改用 LocalSend"
            "enetunreach" in lower || "network is unreachable" in lower || "ehostunreach" in lower ->
                "直连路由不可达，请确认手表 Wi-Fi 已开启后重试"
            "handshake" in lower || "ssl" in lower || "tls" in lower ->
                "安全握手失败，请在手机端重新发起互传"
            else ->
                "接收失败：$rawMessage"
        }
        return msg + suffix
    }
}
