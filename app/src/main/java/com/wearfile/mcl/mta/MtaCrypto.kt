package com.wearfile.mcl.mta

import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

class MtaSessionCrypto private constructor(private val keyPair: KeyPair) {

    val publicKeyBase64: String =
        Base64.getEncoder().encodeToString(keyPair.public.encoded)

    fun deriveSharedSecret(peerPublicKeyBase64: String): ByteArray {
        val peerDer = Base64.getDecoder().decode(peerPublicKeyBase64.trim())
        val peerPub = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(peerDer))
        val ka = KeyAgreement.getInstance("ECDH").apply {
            init(keyPair.private)
            doPhase(peerPub, true)
        }
        return runCatching { ka.generateSecret("TlsPremasterSecret").encoded }
            .getOrElse { ka.generateSecret() }
    }

    fun encryptP2pInfo(plain: MtaP2pInfo, peerPublicKeyBase64: String): MtaP2pInfo {
        val secret = deriveSharedSecret(peerPublicKeyBase64)
        return plain.copy(
            ssid = encryptString(plain.ssid, secret),
            psk = encryptString(plain.psk, secret),
            mac = encryptString(plain.mac, secret),
            key = publicKeyBase64
        )
    }

    fun decryptP2pInfo(incoming: MtaP2pInfo): MtaP2pInfo {
        val peerKey = incoming.key?.takeIf { it.isNotBlank() } ?: return incoming
        val secret = deriveSharedSecret(peerKey)
        return incoming.copy(
            ssid = decryptString(incoming.ssid, secret),
            psk = decryptString(incoming.psk, secret),
            mac = decryptString(incoming.mac, secret),
            key = null
        )
    }

    companion object {
        internal val FIXED_IV: ByteArray = "0102030405060708".toByteArray(Charsets.US_ASCII)

        fun generate(): MtaSessionCrypto {
            val kpg = KeyPairGenerator.getInstance("EC").apply {
                initialize(ECGenParameterSpec("secp256r1"))
            }
            return MtaSessionCrypto(kpg.generateKeyPair())
        }

        fun encryptString(plain: String, secret: ByteArray): String {
            val cipher = Cipher.getInstance("AES/CTR/NoPadding").apply {
                init(Cipher.ENCRYPT_MODE, SecretKeySpec(secret, "AES"), IvParameterSpec(FIXED_IV))
            }
            val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            return Base64.getEncoder().encodeToString(encrypted)
        }

        fun decryptString(cipherBase64: String, secret: ByteArray): String {
            val raw = Base64.getDecoder().decode(cipherBase64.trim())
            val cipher = Cipher.getInstance("AES/CTR/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, SecretKeySpec(secret, "AES"), IvParameterSpec(FIXED_IV))
            }
            return String(cipher.doFinal(raw), Charsets.UTF_8)
        }
    }
}
