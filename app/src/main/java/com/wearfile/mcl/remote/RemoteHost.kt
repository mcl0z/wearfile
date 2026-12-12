package com.wearfile.mcl.remote

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class RemoteHost(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val host: String,
    val port: Int = 22,
    val username: String,
    val useKey: Boolean = false,
    val secret: String = "",
    val passphrase: String = ""
) {
    val title: String get() = name.ifBlank { "$username@$host" }
}

internal object SecretBox {
    private const val ALIAS = "wearfile_remote_secret"
    private const val PROVIDER = "AndroidKeyStore"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    fun encrypt(plain: String): String {
        if (plain.isEmpty()) return ""
        return try {
            val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
            val ct = c.doFinal(plain.toByteArray())
            "e:" + Base64.encodeToString(c.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(ct, Base64.NO_WRAP)
        } catch (_: Exception) {
            "p:" + Base64.encodeToString(plain.toByteArray(), Base64.NO_WRAP)
        }
    }

    fun decrypt(stored: String): String {
        if (stored.isEmpty()) return ""
        return try {
            when {
                stored.startsWith("e:") -> {
                    val (iv, ct) = stored.removePrefix("e:").split(":")
                    val c = Cipher.getInstance("AES/GCM/NoPadding")
                        .apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP))) }
                    String(c.doFinal(Base64.decode(ct, Base64.NO_WRAP)))
                }
                stored.startsWith("p:") -> String(Base64.decode(stored.removePrefix("p:"), Base64.NO_WRAP))
                else -> ""
            }
        } catch (_: Exception) {
            ""
        }
    }
}

object HostStore {
    private const val FILE = "wearfile_ssh"
    private fun prefs(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun list(c: Context): List<RemoteHost> = runCatching {
        val arr = JSONArray(prefs(c).getString("hosts", "[]"))
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            RemoteHost(
                id = o.getString("id"), name = o.optString("name"), host = o.getString("host"),
                port = o.optInt("port", 22), username = o.getString("user"), useKey = o.optBoolean("key"),
                secret = SecretBox.decrypt(o.optString("secret")), passphrase = SecretBox.decrypt(o.optString("pass"))
            )
        }
    }.getOrDefault(emptyList())

    fun get(c: Context, id: String): RemoteHost? = list(c).firstOrNull { it.id == id }

    fun save(c: Context, h: RemoteHost) {
        val all = list(c).filter { it.id != h.id } + h
        write(c, all.sortedBy { it.title.lowercase() })
    }

    fun delete(c: Context, id: String) {
        val h = get(c, id)
        write(c, list(c).filter { it.id != id })
        if (h != null) forgetHostKey(c, h.host, h.port)
    }

    private fun write(c: Context, hosts: List<RemoteHost>) {
        val arr = JSONArray()
        hosts.forEach { h ->
            arr.put(
                JSONObject().put("id", h.id).put("name", h.name).put("host", h.host).put("port", h.port)
                    .put("user", h.username).put("key", h.useKey)
                    .put("secret", SecretBox.encrypt(h.secret)).put("pass", SecretBox.encrypt(h.passphrase))
            )
        }
        prefs(c).edit().putString("hosts", arr.toString()).apply()
    }

    private fun fpKey(host: String, port: Int) = "fp:${host.lowercase()}:$port"
    fun knownFingerprint(c: Context, host: String, port: Int): String? = prefs(c).getString(fpKey(host, port), null)
    fun rememberHostKey(c: Context, host: String, port: Int, fp: String) =
        prefs(c).edit().putString(fpKey(host, port), fp).apply()
    fun forgetHostKey(c: Context, host: String, port: Int) = prefs(c).edit().remove(fpKey(host, port)).apply()
}
