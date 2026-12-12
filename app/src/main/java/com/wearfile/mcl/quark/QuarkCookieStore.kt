package com.wearfile.mcl.quark

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class QuarkCookieStore(context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "quark-cookies.bin"))
    private val alias = "wearfile_quark_cookies_v1"
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    fun read(): List<Cookie> = try {
        if (!file.baseFile.exists()) emptyList() else {
            require(file.baseFile.length() in 29..65536)
            val bytes = file.readFully()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            }
            val array = JSONArray(String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8))
            (0 until array.length()).mapNotNull {
                val item = array.getJSONObject(it)
                Cookie.parse(item.getString("origin").toHttpUrl(), item.getString("cookie"))
            }.filter { it.domain == "quark.cn" || it.domain.endsWith(".quark.cn") }
        }
    } catch (_: Exception) { clear(); emptyList() }

    fun write(cookies: List<Cookie>) {
        val array = JSONArray()
        cookies.forEach { cookie ->
            array.put(org.json.JSONObject().put("origin", "https://${cookie.domain}${cookie.path}")
                .put("cookie", cookie.toString()))
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val data = cipher.iv + cipher.doFinal(array.toString().toByteArray(Charsets.UTF_8))
        require(data.size <= 65536)
        val stream = file.startWrite()
        try { stream.write(data); file.finishWrite(stream) }
        catch (e: Exception) { file.failWrite(stream); throw e }
    }
    fun clear() { file.delete() }
}

