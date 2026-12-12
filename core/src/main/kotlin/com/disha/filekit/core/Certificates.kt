package com.disha.filekit.core

import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.util.Base64

internal object Certificates {
    private const val BEGIN = "-----BEGIN CERTIFICATE-----"
    private const val END = "-----END CERTIFICATE-----"

    fun open(name: String, bytes: ByteArray, compression: Compression): TextFile? {
        if (!name.endsWith(".crt", true) || bytes.firstOrNull() != 0x30.toByte()) return null
        try {
            validate(bytes)
        } catch (_: CertificateException) {
            return null
        }
        val base64 = Base64.getMimeEncoder(64, byteArrayOf(10)).encodeToString(bytes)
        return TextFile("$BEGIN\n$base64\n$END\n", compression = compression, derCertificate = true)
    }

    fun encode(text: String): ByteArray {
        val lines = text.trim().lines()
        if (lines.size < 3 || lines.first() != BEGIN || lines.last() != END) throw FileProblem("certificate")
        try {
            val bytes = Base64.getDecoder().decode(lines.subList(1, lines.lastIndex).joinToString(""))
            if (bytes.size > TextCodec.EDIT_LIMIT) throw FileProblem("tooLarge")
            validate(bytes)
            return bytes
        } catch (_: IllegalArgumentException) {
            throw FileProblem("certificate")
        } catch (_: CertificateException) {
            throw FileProblem("certificate")
        }
    }

    private fun validate(bytes: ByteArray) {
        val input = bytes.inputStream()
        val certificate = CertificateFactory.getInstance("X.509").generateCertificate(input)
        if (input.available() != 0 || !certificate.encoded.contentEquals(bytes)) throw CertificateException()
    }
}
