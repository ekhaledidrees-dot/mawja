package com.khaled.mawja

import android.content.Context
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec

/** هوية التطبيق أمام خدمة التصحيح في الهاتف نفسه. تُنشأ مرة وتبقى خارج النسخ الاحتياطي. */
class AdbKey(val private: PrivateKey, val certificate: Certificate) {
    companion object {
        fun load(context: Context): AdbKey {
            val keyFile = File(context.noBackupFilesDir, "adb.key")
            val certFile = File(context.noBackupFilesDir, "adb.crt")
            runCatching {
                val key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes()))
                return AdbKey(key, parse(certFile.readBytes()))
            }
            val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            val cert = selfSigned(pair.private, pair.public)
            keyFile.writeBytes(pair.private.encoded)
            certFile.writeBytes(cert)
            return AdbKey(pair.private, parse(cert))
        }

        private fun parse(bytes: ByteArray): Certificate =
            CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(bytes))

        /** شهادة X.509 موقّعة ذاتيًا. خدمة التصحيح تنظر إلى المفتاح العام فقط. */
        fun selfSigned(private: PrivateKey, public: PublicKey): ByteArray {
            val algorithm = der(0x30, der(0x06, hex("2A864886F70D01010B")), der(0x05)) // sha256WithRSAEncryption
            val name = der(0x30, der(0x31, der(0x30, der(0x06, hex("550403")), der(0x0C, "Mawja".toByteArray()))))
            val validity = der(0x30, der(0x17, "200101000000Z".toByteArray()), der(0x17, "491231235959Z".toByteArray()))
            val body = der(
                0x30,
                der(0xA0, der(0x02, byteArrayOf(2))), // v3
                der(0x02, BigInteger.ONE.toByteArray()),
                algorithm, name, validity, name,
                public.encoded,
            )
            val signature = Signature.getInstance("SHA256withRSA").run {
                initSign(private)
                update(body)
                sign()
            }
            return der(0x30, body, algorithm, der(0x03, byteArrayOf(0) + signature))
        }

        private fun der(tag: Int, vararg parts: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            val size = parts.sumOf { it.size }
            out.write(tag)
            if (size < 128) {
                out.write(size)
            } else {
                val bytes = BigInteger.valueOf(size.toLong()).toByteArray().dropWhile { it == 0.toByte() }.toByteArray()
                out.write(0x80 or bytes.size)
                out.write(bytes)
            }
            parts.forEach(out::write)
            return out.toByteArray()
        }

        private fun hex(text: String) = text.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }
}
