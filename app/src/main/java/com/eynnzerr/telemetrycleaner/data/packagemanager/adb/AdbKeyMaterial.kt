package com.eynnzerr.telemetrycleaner.data.packagemanager.adb

import java.io.File
import java.math.BigInteger
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64

/** One install's ADB identity used for Wireless debugging pairing and TLS authentication. */
internal data class AdbKeyMaterial(
    val privateKey: PrivateKey,
    val certPem: String,
    /** AOSP peer-info public key line: base64(android_pubkey) + " comment". */
    val publicKeyLine: ByteArray,
)

/**
 * Creates and loads the app's own ADB key pair. The key is never shared with another
 * installation, unlike bundled adbkey assets that would grant every user the same identity.
 */
internal object AdbKeyMaterialStore {
    private const val KEY_FILE = "adbkey"
    private const val CERT_FILE = "adbkey.cert"

    fun loadOrCreate(directory: File): AdbKeyMaterial {
        val keyFile = File(directory, KEY_FILE)
        val certFile = File(directory, CERT_FILE)
        if (keyFile.isFile && certFile.isFile) {
            return runCatching { load(keyFile.readText(), certFile.readText()) }.getOrNull()
                ?: create(directory)
        }
        return create(directory)
    }

    private fun load(privatePem: String, certPem: String): AdbKeyMaterial {
        val der = Base64.getMimeDecoder().decode(pemBody(privatePem))
        val key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(der))
        val cert = CertificateFactory.getInstance("X.509")
            .generateCertificate(certPem.byteInputStream(StandardCharsets.UTF_8))
        val publicKey = cert.publicKey as RSAPublicKey
        return AdbKeyMaterial(key, certPem, publicKeyLine(publicKey))
    }

    private fun create(directory: File): AdbKeyMaterial {
        directory.mkdirs()
        val random = SecureRandom()
        val keyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048, random) }.generateKeyPair()
        val privateKey = keyPair.private
        val certDer = selfSignedCertificate(keyPair, random)
        val certPem = pem("CERTIFICATE", certDer)
        val keyPem = pem("PRIVATE KEY", privateKey.encoded)
        val keyFile = File(directory, KEY_FILE)
        val certFile = File(directory, CERT_FILE)
        val tempKey = File(directory, "$KEY_FILE.tmp")
        tempKey.writeText(keyPem)
        tempKey.renameTo(keyFile)
        val tempCert = File(directory, "$CERT_FILE.tmp")
        tempCert.writeText(certPem)
        tempCert.renameTo(certFile)
        return AdbKeyMaterial(
            privateKey = privateKey,
            certPem = certPem,
            publicKeyLine = publicKeyLine(keyPair.public as RSAPublicKey),
        )
    }

    private fun pem(type: String, der: ByteArray): String {
        val body = Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(der)
        return "-----BEGIN $type-----\n$body\n-----END $type-----\n"
    }

    private fun pemBody(pem: String): String = pem.lineSequence()
        .filterNot { it.startsWith("-----") }
        .joinToString("")
        .trim()

    /** Builds AOSP's android_pubkey encoding: n0inv, modulus words, rr, exponent. */
    private fun publicKeyLine(rsa: RSAPublicKey): ByteArray {
        val encoded = AdbPairClient.androidPubkeyBytes(rsa.modulus, rsa.publicExponent)
        return (Base64.getEncoder().encodeToString(encoded) + " TelemetryCleaner@Android")
            .toByteArray(StandardCharsets.US_ASCII)
    }

    /** Minimal self-signed X.509 certificate for ADB TLS client authentication. */
    private fun selfSignedCertificate(keyPair: java.security.KeyPair, random: SecureRandom): ByteArray {
        val algorithm = sequence(oid("1.2.840.113549.1.1.11"), tag(0x05, ByteArray(0)))
        val name = sequence(set(sequence(oid("2.5.4.3"), utf8("ADB"))))
        val validity = sequence(
            tag(0x17, "250101000000Z".toByteArray(StandardCharsets.US_ASCII)),
            tag(0x17, "490101000000Z".toByteArray(StandardCharsets.US_ASCII)),
        )
        val serial = BigInteger(64, random).max(BigInteger.ONE)
        val tbs = sequence(
            tag(0xA0, integer(BigInteger.valueOf(2))),
            integer(serial),
            algorithm,
            name,
            validity,
            name,
            keyPair.public.encoded,
        )
        val signature = Signature.getInstance("SHA256withRSA").apply {
            initSign(keyPair.private)
            update(tbs)
        }.sign()
        return sequence(tbs, algorithm, tag(0x03, byteArrayOf(0) + signature))
    }

    private fun tag(tag: Int, content: ByteArray): ByteArray =
        byteArrayOf(tag.toByte()) + length(content.size) + content

    private fun length(size: Int): ByteArray {
        if (size < 0x80) return byteArrayOf(size.toByte())
        val bytes = BigInteger.valueOf(size.toLong()).toByteArray().dropWhile { it == 0.toByte() }
        return byteArrayOf((0x80 or bytes.size).toByte()) + bytes
    }

    private fun sequence(vararg parts: ByteArray) = tag(0x30, parts.reduce(ByteArray::plus))
    private fun set(vararg parts: ByteArray) = tag(0x31, parts.reduce(ByteArray::plus))
    private fun integer(value: BigInteger) = tag(0x02, value.toByteArray())
    private fun utf8(value: String) = tag(0x0C, value.toByteArray(StandardCharsets.UTF_8))

    private fun oid(value: String): ByteArray {
        val arcs = value.split('.').map(String::toLong)
        val out = ArrayList<Byte>()
        out.add((arcs[0] * 40 + arcs[1]).toByte())
        for (arc in arcs.drop(2)) {
            var current = arc
            val stack = ArrayDeque<Int>()
            stack.addFirst((current and 0x7F).toInt())
            current = current shr 7
            while (current > 0) {
                stack.addFirst(((current and 0x7F) or 0x80).toInt())
                current = current shr 7
            }
            stack.forEach { out.add(it.toByte()) }
        }
        return tag(0x06, out.toByteArray())
    }
}
