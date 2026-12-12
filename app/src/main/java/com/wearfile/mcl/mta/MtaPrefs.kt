package com.wearfile.mcl.mta

import android.content.Context
import android.os.Build

object MtaPrefs {
    private const val FILE = "wearfile_mta"
    private val MAC_REGEX = Regex("^([0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}$")

    private fun prefs(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun alias(c: Context): String =
        prefs(c).getString("alias", null)?.takeIf { it.isNotBlank() }
            ?: defaultAlias().also { prefs(c).edit().putString("alias", it).apply() }

    fun setAlias(c: Context, alias: String) =
        prefs(c).edit().putString("alias", alias.trim().take(24)).apply()

    fun quickSave(c: Context): Boolean = prefs(c).getBoolean("quick_save", false)
    fun setQuickSave(c: Context, enabled: Boolean) = prefs(c).edit().putBoolean("quick_save", enabled).apply()

    fun supports5Ghz(c: Context): Boolean = prefs(c).getBoolean("5ghz_v2", false)
    fun setSupports5Ghz(c: Context, enabled: Boolean) = prefs(c).edit().putBoolean("5ghz_v2", enabled).apply()

    fun manualP2pMac(c: Context): String = prefs(c).getString("p2p_mac", "").orEmpty()

    fun setManualP2pMac(c: Context, mac: String): Boolean {
        val cleaned = mac.trim().uppercase()
        if (cleaned.isEmpty()) {
            prefs(c).edit().remove("p2p_mac").apply()
            return true
        }
        if (!MAC_REGEX.matches(cleaned)) return false
        prefs(c).edit().putString("p2p_mac", cleaned).apply()
        return true
    }

    fun isValidMac(mac: String): Boolean =
        MAC_REGEX.matches(mac.trim()) && mac.trim() != MtaProtocol.DEFAULT_MAC_PLACEHOLDER

    private fun defaultAlias(): String {
        val model = runCatching { Build.MODEL }.getOrNull()?.trim().orEmpty()
        return if (model.isNotBlank() && !model.equals("unknown", ignoreCase = true)) {
            model.take(16)
        } else {
            "WearFile"
        }
    }
}
