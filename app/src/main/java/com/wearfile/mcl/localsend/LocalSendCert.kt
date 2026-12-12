package com.wearfile.mcl.localsend

import org.bouncycastle.asn1.ASN1EncodableVector
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.DERBitString
import org.bouncycastle.asn1.DERNull
import org.bouncycastle.asn1.DERSequence
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo
import org.bouncycastle.asn1.x509.Time
import org.bouncycastle.asn1.x509.V3TBSCertificateGenerator
import java.io.ByteArrayInputStream
import java.io.File
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Date
import java.util.Locale
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

data class LocalSendIdentity(
    val certificate: X509Certificate,
    val privateKey: PrivateKey,
    val fingerprint: String
) {
    fun serverSslContext(): SSLContext {
        val ks = KeyStore.getInstance("PKCS12").apply {
            load(null, PASSWORD)
            setKeyEntry(ALIAS, privateKey, PASSWORD, arrayOf(certificate))
        }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(ks, PASSWORD)
        }
        return SSLContext.getInstance("TLS").apply {
            init(kmf.keyManagers, null, SecureRandom())
        }
    }

    companion object {
        private const val ALIAS = "localsend"
        private val PASSWORD = "wearfile-localsend".toCharArray()
        private const val VALIDITY_MS = 10L * 365 * 24 * 60 * 60 * 1000L

        fun loadOrCreate(storeFile: File): LocalSendIdentity {
            if (storeFile.isFile) {
                runCatching { load(storeFile) }.getOrNull()?.let { return it }
            }
            val created = generate()
            runCatching { save(storeFile, created) }
            return created
        }

        fun generate(): LocalSendIdentity {
            val kpg = KeyPairGenerator.getInstance("RSA")
            kpg.initialize(2048, SecureRandom())
            val kp = kpg.generateKeyPair()

            val now = System.currentTimeMillis()
            val notBefore = Date(now - 24L * 60 * 60 * 1000L)
            val notAfter = Date(now + VALIDITY_MS)
            val serial = BigInteger(128, SecureRandom()).abs().max(BigInteger.ONE)
            val subject = X500Name("CN=WearFile LocalSend")
            val sigAlgId = AlgorithmIdentifier(PKCSObjectIdentifiers.sha256WithRSAEncryption, DERNull.INSTANCE)
            val pubKeyInfo = SubjectPublicKeyInfo.getInstance(kp.public.encoded)

            val tbsGen = V3TBSCertificateGenerator().apply {
                setSerialNumber(ASN1Integer(serial))
                setSignature(sigAlgId)
                setIssuer(subject)
                setStartDate(Time(notBefore))
                setEndDate(Time(notAfter))
                setSubject(subject)
                setSubjectPublicKeyInfo(pubKeyInfo)
            }
            val tbsCert = tbsGen.generateTBSCertificate()
            val tbsDer = tbsCert.encoded

            val signer = Signature.getInstance("SHA256withRSA").apply {
                initSign(kp.private)
                update(tbsDer)
            }
            val sigBytes = signer.sign()

            val certVec = ASN1EncodableVector().apply {
                add(tbsCert)
                add(sigAlgId)
                add(DERBitString(sigBytes))
            }
            val certDer = DERSequence(certVec).encoded
            val cert = CertificateFactory.getInstance("X.509")
                .generateCertificate(ByteArrayInputStream(certDer)) as X509Certificate
            return LocalSendIdentity(cert, kp.private, sha256HexUpper(cert.encoded))
        }

        fun sha256HexUpper(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02X".format(Locale.US, it) }

        fun clientTls(expectedFingerprint: String? = null): Pair<SSLContext, X509TrustManager> {
            val expected = expectedFingerprint?.trim()?.uppercase(Locale.US)
                ?.takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'A'..'F' } }
            val tm = object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<X509Certificate>?, authType: String?) = Unit
                override fun checkServerTrusted(chain: Array<X509Certificate>?, authType: String?) {
                    val leaf = chain?.firstOrNull()
                        ?: throw java.security.cert.CertificateException("Empty server certificate chain")
                    if (expected != null) {
                        val actual = sha256HexUpper(leaf.encoded)
                        if (!actual.equals(expected, ignoreCase = true)) {
                            throw java.security.cert.CertificateException("Certificate fingerprint mismatch")
                        }
                    }
                }
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
            val ctx = SSLContext.getInstance("TLS").apply {
                init(null, arrayOf<TrustManager>(tm), SecureRandom())
            }
            return ctx to tm
        }

        private fun load(file: File): LocalSendIdentity {
            val ks = KeyStore.getInstance("PKCS12")
            file.inputStream().use { ks.load(it, PASSWORD) }
            val cert = ks.getCertificate(ALIAS) as? X509Certificate
                ?: throw IllegalStateException("Missing certificate")
            val key = ks.getKey(ALIAS, PASSWORD) as? PrivateKey
                ?: throw IllegalStateException("Missing private key")
            cert.checkValidity()
            return LocalSendIdentity(cert, key, sha256HexUpper(cert.encoded))
        }

        private fun save(file: File, id: LocalSendIdentity) {
            file.parentFile?.mkdirs()
            val ks = KeyStore.getInstance("PKCS12").apply {
                load(null, PASSWORD)
                setKeyEntry(ALIAS, id.privateKey, PASSWORD, arrayOf(id.certificate))
            }
            val tmp = File(file.parentFile, ".${file.name}.tmp")
            tmp.outputStream().use { ks.store(it, PASSWORD) }
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        }
    }
}
