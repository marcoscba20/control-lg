package com.controllg.remote.core.atv

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.net.ssl.KeyManager
import javax.net.ssl.KeyManagerFactory

/**
 * Certificado de cliente autofirmado (RSA 2048) que identifica a esta app ante el
 * televisor. Se genera una sola vez y se guarda: si cambiara, habría que emparejar de nuevo.
 */
class AtvCertificate(val certificate: X509Certificate, val privateKey: PrivateKey) {

    fun keyManagers(): Array<KeyManager> {
        val password = CharArray(0)
        val ks = KeyStore.getInstance("PKCS12").apply {
            load(null, null)
            setKeyEntry("client", privateKey, password, arrayOf(certificate))
        }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        kmf.init(ks, password)
        return kmf.keyManagers
    }

    companion object {
        /** Carga el certificado guardado en [dir] o crea uno nuevo. */
        fun loadOrCreate(dir: File, commonName: String = "atvremote"): AtvCertificate {
            val certFile = File(dir, "atv_client.crt")
            val keyFile = File(dir, "atv_client.key")
            if (certFile.exists() && keyFile.exists()) {
                runCatching {
                    val cert = CertificateFactory.getInstance("X.509")
                        .generateCertificate(ByteArrayInputStream(certFile.readBytes())) as X509Certificate
                    val key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes()))
                    return AtvCertificate(cert, key)
                }
            }
            val created = generate(commonName)
            dir.mkdirs()
            certFile.writeBytes(created.certificate.encoded)
            keyFile.writeBytes(created.privateKey.encoded)
            return created
        }

        fun generate(commonName: String): AtvCertificate {
            val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            val now = System.currentTimeMillis()
            val notBefore = Date(now - 24L * 3600 * 1000)
            val notAfter = Date(now + 10L * 365 * 24 * 3600 * 1000)

            val sigAlg = Der.seq(Der.oid("1.2.840.113549.1.1.11"), Der.NULL) // sha256WithRSAEncryption
            val name = Der.seq(Der.set(Der.seq(Der.oid("2.5.4.3"), Der.utf8(commonName))))
            val basicConstraints = Der.seq(
                Der.oid("2.5.29.19"),
                Der.octets(Der.seq(Der.bool(true), Der.int(BigInteger.ZERO))),
            )
            val tbs = Der.seq(
                Der.explicit(0, Der.int(BigInteger.valueOf(2))), // v3
                Der.int(BigInteger.valueOf(1000)),
                sigAlg,
                name,
                Der.seq(Der.time(notBefore), Der.time(notAfter)),
                name,
                kp.public.encoded, // SubjectPublicKeyInfo
                Der.explicit(3, Der.seq(basicConstraints)),
            )
            val signature = Signature.getInstance("SHA256withRSA").run {
                initSign(kp.private)
                update(tbs)
                sign()
            }
            val der = Der.seq(tbs, sigAlg, Der.bitString(signature))
            val cert = CertificateFactory.getInstance("X.509")
                .generateCertificate(ByteArrayInputStream(der)) as X509Certificate
            return AtvCertificate(cert, kp.private)
        }
    }
}

/** Codificación DER (ASN.1) mínima para armar el certificado. */
internal object Der {
    val NULL = byteArrayOf(0x05, 0x00)

    fun tlv(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(tag)
        val len = content.size
        when {
            len < 0x80 -> out.write(len)
            len < 0x100 -> { out.write(0x81); out.write(len) }
            len < 0x10000 -> { out.write(0x82); out.write(len shr 8); out.write(len and 0xFF) }
            else -> { out.write(0x83); out.write(len shr 16); out.write((len shr 8) and 0xFF); out.write(len and 0xFF) }
        }
        out.write(content)
        return out.toByteArray()
    }

    fun seq(vararg items: ByteArray) = tlv(0x30, items.fold(ByteArray(0)) { a, b -> a + b })
    fun set(vararg items: ByteArray) = tlv(0x31, items.fold(ByteArray(0)) { a, b -> a + b })
    fun int(v: BigInteger) = tlv(0x02, v.toByteArray())
    fun bool(v: Boolean) = tlv(0x01, byteArrayOf(if (v) 0xFF.toByte() else 0))
    fun utf8(s: String) = tlv(0x0C, s.toByteArray(Charsets.UTF_8))
    fun octets(b: ByteArray) = tlv(0x04, b)
    fun bitString(b: ByteArray) = tlv(0x03, byteArrayOf(0) + b)
    fun explicit(n: Int, inner: ByteArray) = tlv(0xA0 or n, inner)

    fun time(d: Date): ByteArray {
        val fmt = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        return tlv(0x17, fmt.format(d).toByteArray(Charsets.US_ASCII)) // UTCTime (válido hasta 2049)
    }

    fun oid(dotted: String): ByteArray {
        val parts = dotted.split(".").map { it.toLong() }
        val out = ByteArrayOutputStream()
        out.write((parts[0] * 40 + parts[1]).toInt())
        for (p in parts.drop(2)) {
            val stack = ArrayList<Int>()
            var v = p
            stack.add((v and 0x7F).toInt())
            v = v shr 7
            while (v > 0) {
                stack.add(((v and 0x7F) or 0x80).toInt())
                v = v shr 7
            }
            stack.reversed().forEach { out.write(it) }
        }
        return tlv(0x06, out.toByteArray())
    }
}
