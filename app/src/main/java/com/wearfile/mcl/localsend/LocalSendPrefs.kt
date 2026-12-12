package com.wearfile.mcl.localsend

import android.content.Context
import android.os.Build
import java.io.File
import java.security.SecureRandom

object LocalSendPrefs {
    private const val FILE = "wearfile_localsend"

    private fun prefs(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun alias(c: Context): String =
        prefs(c).getString("alias", null)?.takeIf { it.isNotBlank() }
            ?: defaultAlias().also { prefs(c).edit().putString("alias", it).apply() }

    fun setAlias(c: Context, alias: String) =
        prefs(c).edit().putString("alias", alias.trim().take(32)).apply()

    fun port(c: Context): Int = prefs(c).getInt("port", LocalSendProtocol.DEFAULT_PORT)
    fun setPort(c: Context, port: Int) = prefs(c).edit().putInt("port", port).apply()

    fun useHttps(c: Context): Boolean = prefs(c).getBoolean("https", true)
    fun setUseHttps(c: Context, enabled: Boolean) = prefs(c).edit().putBoolean("https", enabled).apply()

    fun quickSave(c: Context): Boolean = prefs(c).getBoolean("quick_save", false)
    fun setQuickSave(c: Context, enabled: Boolean) = prefs(c).edit().putBoolean("quick_save", enabled).apply()

    fun pin(c: Context): String = prefs(c).getString("pin", "").orEmpty()
    fun setPin(c: Context, pin: String) = prefs(c).edit().putString("pin", pin.trim()).apply()

    fun httpFingerprint(c: Context): String =
        prefs(c).getString("http_fp", null)?.takeIf { it.isNotBlank() }
            ?: randomHex(16).also { prefs(c).edit().putString("http_fp", it).apply() }

    fun certStoreFile(c: Context): File = File(c.noBackupFilesDir, "localsend_cert.p12")

    private fun defaultAlias(): String {
        val model = runCatching { Build.MODEL }.getOrNull()?.trim().orEmpty()
        return if (model.isNotBlank() && !model.equals("unknown", ignoreCase = true)) {
            model.take(24)
        } else {
            "WearFile"
        }
    }

    private fun randomHex(bytes: Int): String = ByteArray(bytes).also { SecureRandom().nextBytes(it) }
        .joinToString("") { "%02x".format(it) }
}
