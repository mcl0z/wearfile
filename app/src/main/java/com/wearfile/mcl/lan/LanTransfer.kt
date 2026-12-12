package com.wearfile.mcl.lan

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.SecureRandom

object LanPrefs {
    private const val FILE = "wearfile_lan"
    const val DEFAULT_PORT = 8080

    private fun prefs(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun port(c: Context): Int = prefs(c).getInt("port", DEFAULT_PORT)
    fun setPort(c: Context, port: Int) = prefs(c).edit().putInt("port", port).apply()

    fun allowWrite(c: Context): Boolean = prefs(c).getBoolean("write", true)
    fun setAllowWrite(c: Context, v: Boolean) = prefs(c).edit().putBoolean("write", v).apply()

    fun pin(c: Context): String =
        prefs(c).getString("pin", null) ?: newPin().also { prefs(c).edit().putString("pin", it).apply() }

    fun regeneratePin(c: Context): String = newPin().also { prefs(c).edit().putString("pin", it).apply() }

    fun setPin(c: Context, pin: String) = prefs(c).edit().putString("pin", pin).apply()

    private fun newPin(): String = "%06d".format(SecureRandom().nextInt(1_000_000))
}

data class LanStatus(
    val running: Boolean = false,
    val url: String? = null,
    val failed: Boolean = false
)

object LanTransfer {
    private val _status = MutableStateFlow(LanStatus())
    val status: StateFlow<LanStatus> = _status.asStateFlow()

    internal fun publish(s: LanStatus) { _status.value = s }

    fun start(context: Context) {
        ContextCompat.startForegroundService(
            context, Intent(context, LanService::class.java).setAction(LanService.ACTION_START)
        )
    }

    fun stop(context: Context) {
        context.stopService(Intent(context, LanService::class.java))
    }

    fun localIp(): String? = runCatching {
        val all = NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .sortedByDescending { it.name.startsWith("wlan") }
        all.flatMap { it.inetAddresses.toList() }
            .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
            ?.hostAddress
    }.getOrNull()
}
